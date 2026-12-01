# Rescue2 RDS-0 开放决策建议与验证门槛

状态：原始工程建议与实施状态记录；已实施项以本文件第 8 节及后续提交/测试证据为准，未解决的跨进程、持久化接管与启用安全事项仍保持开放  
日期：2026-11-30  
适用基线：`feature/lan-p2p-v2-only`，RDS-0 契约见 [RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md](RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md)

本文将 RDS-0 的七项 OPEN_DECISION 收敛为推荐默认方案。它们是架构建议，不是当前生产行为，也不授权本文件直接修改生产代码。RDS-1 可先模拟“当前行为”和“推荐目标行为”之间的差异，但在决策确认前不得把推荐目标伪装成已批准生产契约。

## 1. 决策摘要

| ID | 主题 | 推荐默认方案 | 需要明确的边界 |
|---|---|---|---|
| D1 | 同一任务并发执行 | 持久化原子 claim + 有期限 lease；同一时刻最多一个有效 owner | 不承诺跨崩溃 exactly-once；只读 Probe 可在 lease 过期后重试 |
| D2 | Replay 与 Consent 原子性 | 将“Replay 消费 + PENDING 建立”合并为一个持久化事务 | 两者不得继续依赖两个独立 SharedPreferences 文件的先后提交；实施细化见 [C02 SQLite 接收设计](RESCUE2_RDS_C02_SQLITE_INTAKE_DESIGN.md) |
| D3 | Store 跨实例/进程 | 明确只支持单 Android 应用进程；关键读改写操作由 SQLite transaction/唯一约束保证跨实例原子性 | 不支持多进程直接写同一业务状态，除非另行设计 IPC |
| D4 | Probe 超时/取消 | 有界 worker 池 + cooperative cancellation；不合作的 worker 占用隔离槽直到退出 | 超时返回不等于线程已退出；禁止无界创建 daemon thread |
| D5 | 取消与完成竞态 | 以持久化事务的先后顺序线性化；先成功提交者获胜 | 完成并保存报告后，迟到取消不能回滚完成 |
| D6 | SQLite 时钟注入 | 所有保留/过期清理统一注入 Clock；duration 继续用 monotonic clock | epoch wall clock 与 monotonic duration 不混用 |
| D7 | Inbox 满载 | 默认拒绝新报告并返回可重试的容量错误，不静默淘汰尚未确认处理的旧报告 | 若产品接受有损 inbox，必须定义可观测淘汰计数/告警和优先级 |

## 2. D1：任务并发执行与崩溃恢复

### 当前源码事实

`DiagnosticTaskRunAdapter.execute()` 在 Probe 执行前读取信任状态和 APPROVED 状态，但没有原子 claim。两个调用可以在都通过 APPROVED 检查后同时进入 Probe。runId 由 fingerprint + taskId 确定，因此两个执行可能竞争保存同一 runId；HistoryStore 的相同 runId 不同 JSON 会冲突，但这发生在 Probe 已经运行之后，不能防止重复执行。

ConsentStore 的 synchronized 只锁住当前 Java 对象实例；两个 Store 实例并不共享该 monitor。SharedPreferences 的“读状态—检查—写状态”不是跨实例的 compare-and-set 事务。

### 推荐目标

- 在持久化层提供 `claim(taskKey, ownerToken, now, leaseUntil)` 原子操作。
- 同一 taskKey 只能存在一个有效 owner；第二个并发 claim 必须得到 BUSY/ALREADY_CLAIMED，且不得进入 Probe。
- claim 必须有 lease，避免进程崩溃后永久锁死任务。
- owner 完成报告保存后，在一个可审计的状态转换中提交 COMPLETED；lease 失效后允许重新 claim。
- 因 Probe 是只读操作，允许崩溃恢复后重新执行；因此保证的是“同一时刻最多一个有效执行者”，不是“整个生命周期只执行一次”。
- claim token 必须与 taskKey 绑定，旧 owner 在 lease 被新 owner 接管后不得提交完成状态。

### 实现建议

优先将 Consent/Execution 状态迁入支持事务与唯一约束的 SQLite 表，或建立独立的 execution-claim 表并通过数据库事务与任务状态协调。不要仅增加一个进程内 static lock：它不能覆盖进程崩溃，也不能提供持久化恢复语义。

### 验收

1. 两个独立 Adapter/Store 实例在屏障后同时 claim，恰好一个成功。
2. 失败 claim 的 Probe 进入次数为 0。
3. owner lease 到期后可被新 owner 接管。
4. 旧 owner 在被接管后不能 markCompleted。
5. 完成报告保存失败时任务不能伪装成 COMPLETED。
6. 进程重启后未过期 lease 按策略仍有效；过期 lease 可恢复。

## 3. D2：Replay 消费与 Consent 注册原子性

### 当前源码事实

Verifier 成功后先由 ReplayStore 消费 taskId/nonce，再由调用方调用 ConsentStore.registerPending。两者位于独立 SharedPreferences。若 Replay commit 成功而 Consent 写入失败，重发会因 replay 拒绝，任务无法进入 PENDING。

### 推荐目标

将一次接收操作定义为单一持久化事务：

`validate signature/target/expiry → transaction { check+insert task replay key; check+insert nonce key; insert PENDING consent } → commit`

事务失败必须整体回滚：既不能留下已消费 Replay key，也不能留下无 Replay 保护的 PENDING。重复任务/nonce 由数据库唯一约束拒绝。验签与公钥信任检查可在事务外完成，但必须在事务提交前确认其结果仍有效；若信任撤销可并发发生，需明确撤销与接收的线性化策略。

### 实现建议

Replay ledger 与初始 consent row 使用同一 SQLite 数据库事务；不要尝试用两个 SharedPreferences 文件做补偿式双写。若短期不迁移，可增加持久化 intake journal，但必须定义恢复扫描和幂等修复，复杂度通常高于单库事务。

### 验收

- 注入 PENDING insert 失败：Replay task/nonce key 均不存在，重试可成功。
- 注入 Replay insert 失败：PENDING 不存在。
- 两个并发相同 taskId 或 nonce：最多一个事务提交成功。
- 进程在 commit 前崩溃：重启后两类记录均不存在；commit 后崩溃：两类记录均存在。
- 无效签名/错误目标/未信任管理员不能触发事务写入。

## 4. D3：跨实例与跨进程支持范围

### 推荐目标

第一阶段明确支持范围为**单 Android 应用进程内的多个对象实例**。不支持多个 Android 进程同时直接读写这些状态；若未来需要多进程，必须通过单一 Service/IPC 或专门设计的数据库事务协议。

关键 check-and-set、容量检查、去重、claim、状态转换必须由 SQLite transaction、唯一索引和条件更新保障，而不是依赖实例级 synchronized。

### 验收

- 两个数据库 helper/store 实例并发写入相同 task/event key，只允许一个创建成功。
- 并发容量边界下不超过配置上限。
- 多线程读写状态转换不存在非法终态回退。
- 若多进程不在支持范围，文档、Manifest 和测试明确该限制，不做多进程正确性宣称。

## 5. D4：Probe worker 生命周期与资源上界

### 当前源码事实

当前执行器每个 Probe 创建一个 daemon Thread。超时/取消时调用 `FutureTask.cancel(true)` 后立即返回，不等待 worker 退出。Probe 若忽略中断，可在调用方已记录 TIMEOUT/CANCELLED 后继续运行；后续任务仍可创建新线程。

### 推荐目标

- 使用固定上限的 worker 数量和有界队列，避免超时 Probe 无限累积线程。
- Probe 必须遵守 cooperative cancellation；每个 Probe 的接口契约要求检查中断/取消并尽快退出。
- 超时后结果可先记 TIMEOUT，但该 worker 槽在实际退出前不得释放给另一个任务；隔离池达到上限时新 Probe 以明确的资源繁忙结果拒绝/延后。
- 不尝试 Thread.stop 等不安全强杀。
- 记录 worker 退出延迟、超时后仍运行数量、拒绝数量；诊断报告不得包含敏感异常消息。
- 进程终止会杀死进程内 worker，但不能撤销 Probe 已经完成的只读操作；重启后由任务 lease/retry 规则处理。

### 验收

- Probe 忽略 interrupt 时，调用方在期限内获得 TIMEOUT，但 worker 仍被计入占用槽。
- 多次 timeout 不会让活跃 worker 数超过配置上限。
- worker 最终退出后槽位可复用。
- cancellation 可在 Probe 合作时快速退出。
- 任何情况下不创建无界新线程；资源耗尽状态可观测且不伪装 PASS。

## 6. D5：取消与完成竞态

### 推荐目标

采用持久化事务线性化规则：先成功提交的状态转换获胜。

- cancel 先提交：状态变为 CANCELLED，随后完成提交必须失败。
- 完成先提交（报告已持久化并成功完成状态转换）：迟到 cancel 返回“已完成/不可取消”，不得回滚历史报告。
- Probe 结束但报告尚未保存时，仍属于执行中；取消是否可中止保存阶段应由 claim/lease 状态规则决定。
- UI/API 返回值必须区分“取消成功”“已完成不可取消”“任务已过期”“任务不存在”。

### 验收

用 barrier 控制 cancel 与 complete 的提交顺序，验证每个顺序只有一个终态获胜；历史保存与任务终态保持一致，不允许 COMPLETED 但报告不存在。

## 7. D6：统一时钟

- 过期时间、创建时间、保留截止时间使用注入的 epoch Clock。
- 单次 Probe duration 和 timeout 使用 monotonic ticker（如 nanoTime 抽象），不使用可回拨 wall clock。
- SQLite 清理方法不得在内部直接读取系统时钟；测试传入固定时间。
- 同一 fixture 的 Python/Java 逻辑时间推进必须一致。

验收：固定 now 在 cutoff-1、cutoff、cutoff+1 三点验证清理；改变 wall clock 不应改变已开始 Probe 的 monotonic timeout。

## 8. D7：Inbox 容量与数据保留

### 推荐目标

默认不静默删除已接受报告。达到 inbox 上限时拒绝新 event，返回明确容量错误，发送端保留 outbox 并按退避策略重试。避免因接收端“成功接受后又自动淘汰”而造成不可见数据丢失。

若必须采用有损淘汰，需先定义：
- 哪些报告可淘汰（已读取/已聚合/过期优先级）；
- 淘汰计数和审计事件；
- 是否向发送端反馈可重试/永久拒绝；
- 去重 ledger 的保留期限是否长于可能重试窗口，避免淘汰内容后重复 event 被重新接纳。

### 验收

- Inbox 满载时新事件不导致旧的未确认报告被静默删除。
- 接收端拒绝容量后，发送端不标记 delivered。
- 清理后重复事件是否可再次接受由明确的去重保留期限决定，不能由数据库行恰好被删除而意外决定。

## 9. RDS-1 模型分层要求

RDS-1 应提供两套可比较执行模式：

1. `current_behavior`：忠实重放当前源码可观察行为，包括已发现的失败窗口和非原子操作；
2. `target_contract`：只实现经确认的推荐语义，用于验证设计是否闭合。

每个场景输出：
- fixtureVersion、scenarioId、seed；
- 输入事件轨迹；
- 每步状态快照；
- 关键副作用计数（Probe starts、history writes、transport sends、unique inbox events）；
- invariant violations；
- openQuestions；
- modelVersion。

不得只输出最终 PASS/FAIL；必须保留可复现的失败轨迹。当前行为模型和目标模型之间的差异应标为 `EXPECTED_GAP`，不自动算生产缺陷。

## 10. 确认与实施门槛

以下方案建议作为待确认项：

- D1–D7：本文件推荐默认方案；
- RDS-1：先实现纯 Python 确定性模型，不修改 Android 生产代码；
- RDS-2：用共用 fixture 建立 Robolectric 映射测试；
- 只有确认目标语义并由生产实现违反时，才登记 `PRODUCTION_DEFECT`；
- 在架构方案获确认前，不实施 SQLite 迁移、线程池重构或网络 Transport。

本文件及其索引/进度记录提交后，只代表建议稿已入库，不代表这些架构决策已获批准。


## 8. 2026-11-30 实施状态补记（非完整决策关闭）

本节只记录 RDS-1 自动巡检后已经进入代码的临时/阶段性措施；不把它们等同于原推荐目标全部完成。

| 决策 | 当前实施 | 尚未解决 |
|---|---|---|
| D1 任务并发执行 | Adapter 在 Probe 前执行 `APPROVED → RUNNING`；同进程跨 Store 实例由 ConsentStore 进程锁保证单赢家 | 没有 ownerToken/lease；进程崩溃后 RUNNING 无自动接管；不保证跨进程 |
| D2 Replay + Consent 原子性 | 已实现 SQLite 单库事务：task Replay、nonce Replay 与初始 PENDING 原子提交；ConsentStore 已迁移为 SQLite facade；旧 SharedPreferences 迁移及真实旧 key 兼容测试通过 | 跨 Android 进程端到端、真实设备升级、数据库损坏/断电恢复仍未验证；未来 schema 变更必须增加显式增量迁移 |
| D3 Store 跨实例/进程 | Replay、Consent 关键读改写已由进程级共享锁保护；支持同一应用进程多个 Store 实例 | 尚未迁入 SQLite 条件更新/事务；跨 Android 进程不支持 |
| D4 Probe worker | 进程级最多一个活动 Probe worker；槽位只在 worker 实际退出后释放；忙时后续 Probe 返回 `SKIPPED / WORKER_BUSY` | 不是完整 worker pool/有界队列；不能强杀永久忽略中断的 worker；进程内槽位不提供跨进程资源上限 |

相关实现及自动化 CI：
- C03 生产修复 `2fe315057f97` 与测试加固 `3c26e39fa7e5` 的 Push/PR Runs `46383626140`/`46383636857`、`46384086557`/`46384095754` 均成功。
- C04 单 worker 槽位修复 `0a6c43b8888e` 的 Push/PR Runs `46384503375`/`46384516314` 均成功。
- C05 原子 Claim 回归提交 `38e32d740df9` 的 Push/PR Runs `46383046872`/`46383054598` 均成功。

因此 D1/D3/D4 只能标记为“同进程范围内阶段性实现”，D2 仍未解决；持久化 lease、进程崩溃恢复和跨进程原子性仍是后续独立工作。


## 11. 2026-11-30 仿真试点阶段收敛说明

- RDS-1 的纯 Python 参考模型与 JSONL 场景继续作为可重复的行为模型；Robolectric/SQLite 测试负责验证 Android 适配器映射。两层证据不可互相替代。
- C02 已完成代码级原子接收修复：SQLite 单事务覆盖 task Replay、nonce Replay 和初始 PENDING；旧 SharedPreferences 迁移有真实历史 key 兼容测试。提交 `f014a212` 的 Push Run `46398184542` 与 PR Run `46398192956` 均成功；后续文档提交 `9e16b5a` 的 PR Run `46399502714` 也已全部 8 项成功。
- C03/C05 的并发保证只覆盖同 Android 进程内多 Store/Adapter 竞争；C04 的单 worker 槽位只覆盖单进程生命周期。没有跨进程 owner/lease、崩溃后自动接管或强制终止忽略中断 worker 的保证。
- 原始 D1—D7 建议不能整体标记为产品架构已冻结；本节只确认已落地并有测试证据的局部实现。Transport、管理员密钥生命周期、报告安全与用户授权体验仍须独立安全审查。
- 当前停止增加普通场景；仅当集中回归发现新的、可复现且影响安全/数据完整性的核心生产缺陷时，才追加专项测试。
