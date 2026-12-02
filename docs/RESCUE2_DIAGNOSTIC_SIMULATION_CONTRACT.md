# Rescue2 诊断任务仿真契约（RDS-0）

状态：RDS 仿真契约基线；当前生产实现状态与历史差异见第 11 节  
日期：2026-11-30  
适用分支：`feature/lan-p2p-v2-only`  
源码核对基线：`2bf4ac58c17e3f75c0b3443e82910b46eb0c45d5`  
关联审查：[RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md](RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md)

> 本文冻结的是“当前组件可观察语义 + 仿真验证边界”，不是远程诊断产品规格，也不表示远程任务链路已经接通。若后续需要改变语义，必须先形成明确决策并同步修改生产代码、测试和契约，不能只在 Python 模型中实现。

## 1. 范围、非目标与证据等级

### 1.1 纳入范围

- 任务 envelope 的字段/时间边界、签名验证、防重放；
- 设备侧同意状态及持久化行为；
- 已批准任务的只读 Probe 选择、执行结果、超时/取消；
- 执行结果持久化和历史上限；
- 报告 outbox、有限批次发送、重试、inbox 去重和保留清理；
- 重启、并发、故障注入和时钟边界。

### 1.2 明确不纳入

- 真实任务网络下发、设备接收 UI、远程 Transport 或端到端可用性；
- Windows DPAPI 实际密钥保护、Android 厂商行为、Doze/进程回收和真实硬件 Probe；
- 任何 APK/真机验收；
- Rescue2 旧版批量拉日志能力。既有 `pull_logs_multi()` 及其协议、派发、超时和结果汇总必须完整保留，和本试点隔离；
- 恢复或解除 `RESCUE2_DIAGNOSTICS_ARCHIVE.md` 所记录的远程诊断封存状态。

### 1.3 证据标签

每条结果必须标注其证据类型：

- `IMPLEMENTATION_FACT`：当前源码直接定义的行为；
- `CONTRACT_INVARIANT`：契约明确要求的安全/可靠性性质；
- `OPEN_DECISION`：当前实现未提供、必须先决策的语义；
- `MODEL_DEFECT`：参考模型违背已冻结契约；
- `TEST_DEFECT`：测试或 fixture 构造错误；
- `PRODUCTION_DEFECT`：生产实现被确定性测试证明违反已批准契约；
- `ENVIRONMENT_FAILURE` / `INCONCLUSIVE`：环境失败或证据不足。

不得把 `OPEN_DECISION` 或单纯模型观察直接计入生产缺陷台账。

## 2. 任务协议与验证边界

当前 Python 协议和 Android envelope 均采用 schema v1。关键限制以各自生产实现为准，跨语言 fixture 应覆盖一致性，不得从一端推断另一端未实现的安全能力。

当前已核实的 Python 协议约束包括：

- taskId、目标参与者、Probe ID 使用受限 token；目标最多 64 个，Probe 最多 16 个；
- 仅允许只读 Probe allowlist；
- 任务 TTL 为 1,000 ms 至 30 min；
- nonce 长度 22 至 64，字符集为字母、数字、下划线和连字符；
- 有效时间区间为左闭右开：`createdAt <= now < expiresAt`；
- JSON 字段集合必须精确匹配 schema，任务 JSON 有大小限制。

Android verifier 的顺序语义为：解析 envelope → canonical JSON 检查 → 有效期 → 目标参与者 → 管理员信任 → 签名验证。只有验证通过后才调用 ReplayStore 的一次性消费逻辑。无效签名、错误目标、过期任务和未信任管理员不得进入同意待处理状态。

`verifyAndConsume()` 成功只代表验证并消费 replay token，不代表 ConsentStore 已成功注册。当前调用方若在两步之间失败，存在“replay 已消费、PENDING 未注册”的故障窗口；该窗口必须独立注入测试，不能把两个 Store 假设为一个原子事务。

## 3. 任务同意状态机：当前实现事实

Android `DiagnosticTaskConsentStore.State` 当前包括：

| 状态 | 含义 | 当前持久化/查询语义 |
|---|---|---|
| `PENDING` | 等待设备侧明确决定 | 持久化 |
| `APPROVED` | 设备已批准 | 持久化 |
| `RUNNING` | Adapter 已原子 Claim，任务执行中 | 持久化 |
| `REJECTED` | 设备拒绝 | 持久化终态 |
| `CANCELLED` | 设备取消 | 持久化终态 |
| `COMPLETED` | 执行及报告保存后标记完成 | 持久化终态 |
| `FAILED` | Probe/执行过程失败 | 持久化终态 |
| `EXPIRED` | 当前时间已到达/超过任务到期时间 | 查询时推导；当前不会由 getState 写回 |

当前允许的显式转换：

| 起始状态 | 操作 | 结果 |
|---|---|---|
| 不存在 | registerPending（验证成功、replayProtected、任务仍有效且容量允许） | PENDING |
| PENDING | approve | APPROVED |
| PENDING | reject | REJECTED |
| PENDING / APPROVED / RUNNING | cancel | CANCELLED |
| APPROVED | claimApproved | RUNNING |
| RUNNING | markCompleted | COMPLETED |
| RUNNING | markFailed | FAILED |

其余转换当前应返回失败/不改变状态。REJECTED、CANCELLED、COMPLETED、FAILED 为终态；取消与完成/失败之间由进程级共享锁串行化，先成功提交者获胜。

时间语义：
- PENDING/APPROVED/RUNNING 在 `expiresAt <= now` 时，`getState()` 返回 EXPIRED；该查询不会回收 RUNNING 或重新开放任务。
- EXPIRED 不等于已写入一个 EXPIRED 持久化状态；
- registerPending 会拒绝当前已过期任务；
- 过期记录的清理发生在注册过程的容量扫描中，不应假设每次查询都会清理。

容量边界：
- 活跃任务（PENDING/APPROVED/RUNNING）上限 64；
- 保留任务记录上限 256；
- 任务记录由管理员 fingerprint + taskId 定位；
- ReplayStore 上限 1,024 个有效 ledger entry（task/nonce key 各自参与计数逻辑），容量满时 fail-closed。

### 3.1 状态机实现边界

`RUNNING` 已由 Adapter 原子 Claim 引入；当前没有独立 `CLAIMED`、`RETRYABLE` 状态，也没有任务级重试/lease 协议。Claim 使用同进程共享锁保护 `APPROVED → RUNNING`，不覆盖进程崩溃后的恢复，也不提供跨 Android 进程原子性。任务若在 RUNNING 时进程退出，当前没有自动 lease 回收；到期查询可显示 EXPIRED，但不会自动重置为 APPROVED。

历史状态说明（已由后续 C02 修复）：旧版 Replay 消费与 Consent 注册曾是两个独立 SharedPreferences 操作，存在双写失败窗口。当前正式接收入口 `verifyAndRegisterPending()` 将 task Replay、nonce Replay 与初始 PENDING 放在同一 SQLite 事务中；旧 SharedPreferences 仅作为迁移来源保留。C02 自动化迁移与故障注入测试通过，但跨 Android 进程、真实设备升级、OS 强杀/断电和数据库损坏恢复仍未验证。RDS-1 应保留修复前故障轨迹作为历史基线，不得描述为当前生产行为。

## 4. Probe 执行和历史保存语义

当前执行器对每个 Probe 的结果状态为：

- `PASS`、`FAIL`、`SKIPPED`、`TIMEOUT`、`CANCELLED`；
- 稳定失败码包括 `CANCELLED`、`TIMEOUT`、`NOT_APPLICABLE`、`SECURITY_REJECTED`、`IO_FAILURE`、`INTERRUPTED`、`PROBE_FAILED`、`WORKER_BUSY`；
- 每个 Probe timeout 范围 1–120,000 ms；默认 5,000 ms；
- 每个执行计划最多 128 个 case；每个 case 的 metrics 最多 32 项，值为非负整数；
- Probe 依次执行，不并行调度；Probe 不支持时记为 SKIPPED。

取消/超时语义：
- 执行器通过 FutureTask 和 daemon worker 执行单个 Probe；
- 超时或取消时调用 `cancel(true)`，随后立即返回 TIMEOUT/CANCELLED；这不保证 worker 已退出；
- 进程级单 worker 槽位限制最多一个 Probe worker 存活；若旧 worker 忽略中断仍占用槽位，后续 case 返回 `SKIPPED / WORKER_BUSY`，不会再创建线程；
- worker 只有实际退出后才释放槽位；若永久不退出，后续诊断会持续跳过，直到进程退出或该 worker 自行结束；
- 外层循环继续记录后续 case；取消标志会使后续 case 快速返回 CANCELLED。

历史保存语义：
- `DiagnosticRunRecorder` 先完成执行，再调用 Store.save；保存抛错时执行调用失败；
- `DiagnosticTaskRunAdapter` 在报告成功保存后才调用 `markCompleted`；
- 若报告已保存而状态更新失败，调用抛出异常，但报告可能已经存在；这不是可回滚的单一事务；
- HistoryStore 以 runId 幂等保存：相同 runId + 相同 JSON 可视为重复成功；相同 runId + 不同内容抛出冲突；
- 历史最多保留 100 条，保留期 30 天；当前清理使用系统墙钟。

Adapter 在开始 Probe 前检查管理员信任和 APPROVED 状态，再调用 `claimApproved()` 执行 `APPROVED → RUNNING` 原子 Claim；同一进程内多个 Store 实例只有一个调用能进入 Probe。该锁不覆盖跨进程与进程崩溃恢复；不能将其描述为持久化 lease 或全生命周期 exactly-once。

## 5. 报告批次投递状态机

### 5.1 Outbox

当前持久化字段的可观察投递状态：

- `PENDING`：direction=out 且 delivered=0；
- `DELIVERED`：direction=out 且 delivered=1。

发送中的状态不是持久化状态。当前顺序是 enqueue 本地持久化 → flush 取 pending → Transport.send → markDelivered。

语义：
- Transport 不存在或发送抛出异常时，记录保留在 outbox；
- flush 受 limit 限制（1–256）；一次发送失败会停止本轮后续发送；
- 发送成功但 markDelivered 前进程崩溃，恢复后该 event 仍是 PENDING，允许再次发送；
- 因此是 at-least-once，不是 exactly-once；
- 接收端必须按稳定 eventId 做持久化幂等去重；
- outbound pending 上限 128；队列满时拒绝新入队，不得静默丢弃未发送报告。

### 5.2 Inbox

当前接收顺序：
1. batchId 必须匹配当前 coordinator；
2. Membership 必须确认 participant 属于预期成员；
3. createdAt 不得超过当前 Clock + 5 分钟；
4. Store 原子插入 eventId；已存在时返回 DUPLICATE，否则 ACCEPTED。

可观察结果：`ACCEPTED`、`DUPLICATE`、`UNEXPECTED_PARTICIPANT`、`WRONG_BATCH`。

LocalStore 使用 eventId 全局主键（不是 batchId + eventId 复合键）。Inbox 上限 512；超过上限时按 createdAt/sequence 清理最旧 inbox 行。Inbox/已 delivered outbox 保留 14 天；未 delivered 的 outbox 不因该保留清理规则删除。

接收端“持久化去重”是契约重点：重复 eventId 不得再次暴露为新报告。必须测试重复消息、重启后重复消息，以及 inbox 写入失败后重试。

### 5.3 当前批次组件边界

`DiagnosticBatchCoordinator.Transport` 是注入接口，不是已实现网络通道。仿真中的 FakeTransport 只能模拟接口行为和故障点，不得据此声称真实网络链路已验证。

## 6. 统一时间、随机数和确定性要求

- 任务协议、Verifier、ConsentStore、ReplayStore、Coordinator 的测试事件均显式传入逻辑时间；
- Python 参考模型必须使用整数 epoch milliseconds 逻辑时钟，不直接读取 wall clock；
- 随机事件必须记录 seed；相同 fixture + 相同 seed 必须产生相同事件轨迹与状态快照；
- 生产适配器当前仍有系统时钟直调：`DiagnosticRunHistoryStore` 与 `DiagnosticBatchLocalStore` 的清理/保存时间使用 `System.currentTimeMillis()`。在注入时钟改造完成前，不能把这些 SQLite 适配器描述为全链路时间确定性；
- `DiagnosticExecutor` 的 timeout/duration 使用 `System.nanoTime()`，不是 epoch clock。模型可用逻辑 tick 表示，但生产映射测试必须显式区分 wall-clock deadline 与 monotonic duration。

## 7. 不变量与测试断言

下表中的“当前已实现”仅指源码行为；“目标”若当前尚未保证，必须先标为 OPEN_DECISION。

| ID | 不变量/性质 | 现状 |
|---|---|---|
| RDS-I01 | 无效签名、错误目标、未信任管理员、过期任务不进入 PENDING | 当前验证链路要求 |
| RDS-I02 | 同一 taskId 或 nonce 在有效期内不能被重复消费 | ReplayStore 完整读改写由进程级共享锁保护；同进程多 Store 实例回归已通过；跨进程不保证 |
| RDS-I03 | 只有明确 APPROVED 的任务才进入 Adapter 执行 | Adapter 当前检查 |
| RDS-I04 | Probe 只能从注册只读目录选择 | Adapter 当前白名单目录选择 |
| RDS-I05 | 任务执行具有唯一 owner，不发生并发重复 Probe | Adapter 在 Probe 前执行 APPROVED→RUNNING 原子 Claim；同进程多 Store 实例单赢家测试通过；跨进程不保证 |
| RDS-I06 | 报告保存成功后才标记 COMPLETED | Adapter 当前顺序；两步非原子 |
| RDS-I07 | Probe timeout/cancel 返回后不存在残留 worker | 不保证零残留；忽略中断的 worker 可暂时存活，但进程级最多 1 个；槽位占用时后续 Probe 跳过并标记 WORKER_BUSY |
| RDS-I08 | 报告先持久化再尝试发送 | Coordinator/Store 当前接口契约 |
| RDS-I09 | 发送失败或发送后崩溃不得丢失 pending 事件 | at-least-once 目标；依赖 durable Store |
| RDS-I10 | 接收端 eventId 重复不重复入 inbox | Store 当前接口契约；重启/持久化故障待测 |
| RDS-I11 | Outbox/Inbox/History/Consent/Replay 均有界 | 各组件定义容量；边界清理待测 |
| RDS-I12 | 所有时间边界可用固定逻辑时钟复现 | 纯模型目标；SQLite/Executor 适配器尚未完全满足 |

特别说明：RDS-I05、I07、I12 不得因 Python 模型“通过”而被认定生产实现已满足。需要明确的生产侧测试或架构决策。

## 8. RDS-1/RDS-2 故障场景清单

| Case ID | 注入场景 | 必须观察/记录 | 归因注意 |
|---|---|---|---|
| RDS-C01 | 两个执行调用竞争同一 APPROVED 任务的原子 Claim | Probe 实际进入次数、状态、历史记录数 | 当前 Adapter 在 Probe 前执行 APPROVED→RUNNING；同进程多 Store 实例仅一个调用进入 Probe，回归已通过；跨进程原子性、持久化 owner/lease 与崩溃恢复仍未保证 |
| RDS-C02 | 修复前 Replay 已消费、Consent 注册失败；修复后在 SQLite intake 三个写入检查点注入失败 | 修复前重放失败窗口；修复后 task Replay、nonce Replay、PENDING 是否整体回滚；释放容量后能否重试；旧数据迁移后是否拒绝重放 | 修复前轨迹保留为历史缺陷基线；当前生产实现必须以单事务原子接收，Robolectric/SQLite 与 CI 已通过；不代表真实设备升级/跨进程/断电验证 |
| RDS-C03 | 两个 ReplayStore/ConsentStore 实例并发读改写 | 最终 key/state、重复消费次数、提交结果 | 修复前模型保留 stale-read 基线；当前同进程使用进程锁，适配器测试要求单赢家；跨进程不保证 |
| RDS-C04 | Probe 忽略 interrupt，超过 timeout 后继续运行 | API 返回时间、worker 退出时间、后续 Probe 是否被 WORKER_BUSY 跳过、活动 worker 上限 | 区分结果状态与 worker 生命周期；不能声称强制终止 worker |
| RDS-C05 | cancel 与 Probe 正常完成同时发生 | Probe 完成、run 结果、Consent 最终状态、历史保存 | 当前同进程状态转换由共享锁线性化，先成功提交者获胜；取消若先提交，报告仍可能保存但 COMPLETED 转换失败 |
| RDS-C06 | Transport.send 成功后、markDelivered 前崩溃 | outbox 状态、恢复后发送次数、接收端 eventId 数 | 允许重复传输，要求 inbox 幂等 |
| RDS-C07 | Inbox 持久化失败，随后同 eventId 重试 | 首次结果、重试结果、inbox 行数 | 不得将“发送端收到异常”误当已接受 |
| RDS-C08 | 任务有效期边界 now=createdAt、expiresAt-1、expiresAt | verify/consent 状态 | 左闭右开 |
| RDS-C09 | outbox/inbox/history/consent/replay 达到上限及上限+1 | 接受/拒绝、清理顺序、保留项 | 不得静默丢弃 pending outbound |
| RDS-C10 | 保存报告成功、markCompleted 失败 | 历史记录、Consent 状态、调用异常 | 两步不是事务 |
| RDS-C11 | 进程重启后重放同一 task/event | Replay/Inbox 持久化去重结果 | Store 持久化适配器测试 |
| RDS-C12 | SQLite 清理时钟边界与逻辑时钟偏移 | cutoff-1/精确 cutoff/cutoff+1 的实际删除结果；pending Outbox 是否保留 | 生产 Store 使用墙钟；注入时钟验证 SQLite 适配器，不等同于 Executor 单调时钟或全链路逻辑时钟 |
| RDS-C13 | 接收端已接受 eventId，但发送端 markDelivered 检查点失败；Coordinator/SQLite Store 重建后重投 | 同 eventId 重投结果、Inbox 唯一行数、Outbox 最终状态 | MemoryStore 故障注入与 SQLite Outbox 重开分别覆盖；不等同于双端 SQLite + OS 强杀端到端崩溃测试 |

### C12 适配器验证范围

- Batch Store 保留期为 14 天，按 `created_at_ms < now - RETENTION_MS` 删除 Inbox 与已投递 Outbox；未投递 Outbox 必须保留。
- Run History 保留期为 30 天，按 `started_at_ms < now - RETENTION_MS` 删除；`saved_at_ms` 不参与过期判定。
- 两个 SQLite Store 的默认公开构造器仍使用系统墙钟。包内测试构造器允许注入固定 `TimeSource`，用于验证 cutoff 前一毫秒删除、cutoff 精确相等保留、cutoff 后一毫秒保留。
- 该测试 seam 只控制 SQLite 清理墙钟，不统一 `DiagnosticExecutor` 的 `System.nanoTime()`，也不声称系统时钟回拨/跳变已解决。

## 9. 跨语言 JSONL Fixture 格式

RDS-1 采用 UTF-8 JSON Lines。每行是独立 scenario，字段固定如下：

```json
{
  "fixtureVersion": 1,
  "scenarioId": "RDS-C06-send-before-mark-crash",
  "seed": 20261130,
  "clockStartEpochMs": 1796030400000,
  "events": [
    {"seq": 1, "atMs": 0, "type": "OUTBOX_ENQUEUE", "eventId": "evt-001"},
    {"seq": 2, "atMs": 10, "type": "TRANSPORT_SEND_RESULT", "eventId": "evt-001", "result": "SUCCESS"},
    {"seq": 3, "atMs": 11, "type": "PROCESS_CRASH", "point": "BEFORE_MARK_DELIVERED"},
    {"seq": 4, "atMs": 100, "type": "PROCESS_RESTART"},
    {"seq": 5, "atMs": 110, "type": "FLUSH", "limit": 1}
  ],
  "expected": {
    "deliverySemantics": "AT_LEAST_ONCE",
    "transportSendCountMin": 2,
    "receiverUniqueEventCount": 1,
    "pendingAfterRecovery": 0
  },
  "tags": ["outbox", "crash-recovery", "idempotency"]
}
```

字段约束：
- `fixtureVersion` 必须显式版本化；
- `scenarioId` 稳定且唯一；
- `seed` 必须固定并写入失败报告；
- `clockStartEpochMs` 为逻辑时钟起点；所有事件时间使用相对 `atMs`；
- `seq` 严格递增；事件数组顺序就是执行顺序，同一时刻不依赖系统线程调度；
- `type` 使用注册事件名；未知事件必须报 fixture/schema 错误，不得静默忽略；
- `expected` 只写契约已定义的可观察结果。未决语义写入 `openQuestions`，不得伪造 expected；
- Python 和 Java/Robolectric 必须读取同一份 fixture；两端输出规范化事件轨迹和状态快照供比较。

首批事件类型建议限定为：
`TASK_VERIFY`、`REPLAY_CONSUME`、`CONSENT_REGISTER`、`CONSENT_APPROVE`、`CONSENT_REJECT`、`CONSENT_CANCEL`、`TASK_EXECUTE`、`PROBE_START`、`PROBE_FINISH`、`PROBE_IGNORE_INTERRUPT`、`HISTORY_SAVE`、`CONSENT_COMPLETE`、`OUTBOX_ENQUEUE`、`TRANSPORT_SEND_RESULT`、`MARK_DELIVERED`、`INBOX_ACCEPT`、`PROCESS_CRASH`、`PROCESS_RESTART`、`CLOCK_ADVANCE`、`STORE_FAILURE`。

## 10. 必须先决策的开放问题

1. **任务并发执行语义（部分已实现）**：同进程唯一执行者已通过 `APPROVED → RUNNING` 原子 Claim 实现；仍需决策是否支持跨进程 Claim、持久化 owner/lease、RUNNING 崩溃恢复及取消/完成竞态的恢复策略。
2. **Replay + Consent 原子性**：是否需要单一事务/协调记录，避免 replay 消费成功但 PENDING 注册失败？
3. **跨实例一致性**：同一应用进程内多个 Store 实例、跨进程访问是否属于支持范围？若属于，SharedPreferences 的同步模型是否足够？
4. **Probe worker 生命周期**：是否要求 timeout/cancel 返回前确认 worker 退出？若 Probe 无法中断，如何限制残留资源与并发数？
5. **取消与完成竞态**：谁优先？若 Probe 已完成且历史已保存，随后取消请求应如何返回？
6. **SQLite 时间注入**：是否为 HistoryStore/BatchLocalStore 引入可注入 Clock，或将真实适配器测试与纯逻辑模型明确分层？
7. **Inbox 淘汰语义**：容量达到上限时当前策略会淘汰最旧 inbox 记录；是否接受，是否需要按 batch 或未读取状态保护？

在这些问题有明确决策前，模型只重放当前可观察行为，不自行设计答案。

## 11. 阶段门槛

- **RDS-0（本文）**：状态/事件/边界/未决问题文档化；完成源码映射；不改生产代码。
- **RDS-1**：建立独立 Python 参考模型和最小 JSONL fixture；模型自身测试先通过；不接入真实网络。
- **RDS-2**：Python 与 Robolectric 共用 fixture；逐项确认模型与生产组件映射；缺陷按证据分类。
- **RDS-3**：固定 seed 随机序列、容量/并发/重启矩阵和 CI 集成；另行评估是否推广公共工具。
- 只有在 RDS-0 未决决策得到明确处理后，才可把相关目标提升为冻结不变量。

## 12. 本阶段变更记录

本文件为 RDS-0 契约基线草案。当前没有修改 Android/Python 生产逻辑、测试或 CI workflow；没有创建远程 Transport；没有恢复远程诊断开发；没有执行真机验收。


## 13. 2026-11-30 当前生产语义与仿真证据更新

本契约前文的“当前实现”描述包含 RDS-1 试点启动时的历史快照。后续实现已改变部分语义，阅读时必须以本节和对应实现/测试为准：

- C02：当前 intake 由 `DiagnosticTaskIntakeStore.acceptOnceAndRegisterPending()` 在一个 SQLite 事务中写入 task Replay、nonce Replay 和 PENDING；旧 SharedPreferences 只用于首次迁移，迁移 marker 与数据写入在同一事务。旧格式 key、Consent 状态导入、重复任务拒绝、畸形迁移失败关闭均有自动化测试。
- C03/C05：同进程多 Store 状态转换与 Adapter 单赢家 Claim 已有测试；不能推导为跨 Android 进程保证。
- C04：单进程 Probe worker 槽位在 worker 实际退出后释放；超时返回不等于线程已停止，忽略中断的 worker 无法被强制杀死。
- C07/C10/C11/C12/C13：Inbox 插入失败回滚与 eventId 去重、报告保存/完成提交失败、Store 重建持久化去重、SQLite 清理边界、Outbox 检查点失败后重投均有模型或适配器测试；各项证据边界见 `RESCUE2_RDS1_REFERENCE_MODEL.md`。
- `f014a212` 的 Push Run `46398184542` 与 PR Run `46398192956` 均全绿；文档收敛提交 `9e16b5a` 的 PR Run `46399502714` 也全部 8 项成功。CI 成功仅证明对应 Runner 上的自动化测试/构建通过。
- 远程 Transport 继续封存，真机验收暂停；旧版 `pull_logs_multi()` 保持不变。
