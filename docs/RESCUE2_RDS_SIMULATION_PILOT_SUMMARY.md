# Rescue2 RDS 仿真模拟试点总结

状态：首轮仿真试点、已确认生产缺陷集中修复及完整自动化回归均已收敛；远程诊断继续封存。
日期：2026-11-30
适用范围：Rescue2 Remote Diagnostic System（RDS）任务接收、Replay/Consent、Probe 生命周期、报告与批次回传的本地参考模型和 Android 自动化适配验证；不包括 LAN P2P 网络仿真。

## 1. 试点目标与最终结论

本试点用于在不接通远程 Transport、不开放远程任务执行入口、不进行真机验收的前提下，建立可重复的故障场景模型，并把关键状态语义映射到 Android Robolectric/SQLite 自动化测试中。目标是提前发现并修复已知生产代码问题，为未来单独评审是否恢复远程诊断减少遗留风险。

**阶段结论：**
- Python 参考模型、JSONL 场景、Android Robolectric/SQLite 适配测试及跨平台 CI 已形成可复用的分层验证路径。
- 已确认的 5 项生产缺陷（C02、C03、C04、C05、C09 Replay 双 key 容量边界）均已完成集中修复，并在对应 Android 生产适配器测试中验证；根因、修复提交和证据边界见缺陷台账。
- 测试夹具问题与 Maven Central HTTP 429 环境失败已单独归类，不计入生产缺陷；其余场景按模型/自动化证据边界归档，不能统一称为“全部真实故障已验证”。
- 本轮不再为追求场景数量而无限扩建仿真器。后续以缺陷台账复核、集中修复回归和最终总结为主；只有集中回归发现新的、可复现且影响安全或数据完整性的核心生产缺陷，才追加专项测试。

## 2. 验证分层与证据解释

| 层次 | 主要资产 | 能证明什么 | 不能证明什么 |
|---|---|---|---|
| RDS-1 Python 参考模型 | `tools/rescue2_diagnostic_simulator.py`、`tests/fixtures/rescue2_rds/*.jsonl`、`tests/test_rescue2_diagnostic_simulator.py` | 固定事件序列、状态转移、不变量和故障轨迹可重复；模型规则在 CI Runner 上通过 | Android SQLite/SharedPreferences/线程行为与模型完全一致；真实 Transport 或设备行为 |
| Android 自动化适配 | Robolectric、SQLite、Store/Adapter 单元测试 | 指定生产类在受控测试环境下满足测试断言；事务回滚、同进程并发、Store 重建等边界 | OS 强杀、断电、真实设备升级、OEM ROM、跨进程全链路、真实网络 |
| CI | GitHub Actions Push/PR 工作流 | 指定 SHA 的测试和构建在相应 Runner 上成功 | 真机验收、Transport 安全性、用户授权体验和部署可用性 |
| 真机/真实网络 | 本轮未执行 | 尚无本层证据 | 不得从前三层推导通过 |

模型与 Android 适配器应保持双向映射：模型输出目标状态和故障轨迹，Android 测试验证生产实现；模型通过不能替代生产测试，生产测试通过也不代表模型覆盖了所有状态。

## 3. C01—C13 场景覆盖台账

| 场景 | 关注点 | 当前证据与结论 | 关键边界 |
|---|---|---|---|
| C01 | 两个执行调用交错通过 APPROVED 检查 | Python 确定性交错模型表达修复前重复进入 Probe 的风险；生产侧重复执行风险由后续原子 Claim 测试/修复闭环 | 不能将抽象事件交错等同真实 Android 线程调度 |
| C02 | Replay 与 Consent 原子接收 | **已修复并关闭代码级缺陷**：task Replay、nonce Replay、初始 PENDING 在一个 SQLite 事务；容量拒绝不消耗 Replay；旧格式迁移、旧 key 兼容、畸形数据失败关闭与重试均有测试 | 不等同跨进程、OS 强杀、设备升级、断电或数据库损坏恢复 |
| C03 | 多 Store 实例读改写一致性 | 修复前 stale-read 轨迹保留；生产关键状态转换有同进程共享锁/SQLite 条件更新测试，双 Store 竞争测试通过 | 同 Android 进程范围；不证明跨进程全局事务 |
| C04 | Probe 超时后忽略 interrupt | 模型区分调用超时返回与 worker 实际退出；生产执行器加入进程级单 worker 槽位，worker 退出后才释放；繁忙时后续 Probe 跳过 | 无法强制终止永久忽略中断的线程；进程退出会结束该进程资源，但不代表持久化恢复 |
| C05 | 同一批准任务并发重复执行/状态竞争 | Android Adapter 使用 APPROVED→RUNNING 原子 Claim；并发单赢家测试通过，只有一个调用进入 Probe | 单进程多实例；无持久化 ownerToken/lease 或跨进程接管 |
| C06 | Outbox 发送成功、投递检查点前故障 | Python 参考模型覆盖发送成功后检查点失败、重启重投与接收端 eventId 去重 | 参考模型的模拟重启不等于真实 OS 进程/磁盘故障 |
| C07 | Inbox 写入失败与同 eventId 重试 | SQLite/Robolectric 使用故障触发器验证插入回滚、异常上抛、修复后重试成功且重复事件不增加行 | 不等同磁盘 I/O 故障、数据库损坏或设备断电 |
| C08 | 任务有效期边界 | 覆盖创建/到期边界及左闭右开判定；Android verifier 有对应自动化测试 | 不代表真实设备时钟漂移、可信时间源或密钥保护 |
| C09 | Outbox/Inbox/History/Consent/Replay 容量边界 | 模型与 Android 适配器覆盖容量上限、满载拒绝和 pending Outbox 保护等边界 | 不代表大规模真实设备数据量、磁盘满载或厂商 ROM 行为 |
| C10 | 报告保存成功但 markCompleted 失败 | Python 模型与 Android Adapter 故障测试覆盖报告和 Consent 终态分离失败窗口 | 不宣称报告与状态在跨数据库/跨组件层面具备统一事务 |
| C11 | Store 重建后的 Replay/Inbox 持久化去重 | 新建 Store/helper 后验证重复 task/event 被拒绝且原记录可读 | Store 实例重建不是 OS 强杀、设备重启或断电测试 |
| C12 | SQLite 清理时钟边界 | 注入时钟验证 cutoff-1 删除、cutoff 相等/之后保留；未投递 Outbox 保留 | 只控制相关 Store 墙钟读取，不等于 Executor 单调时钟或全链路逻辑时钟 |
| C13 | Outbox markDelivered 检查点失败与恢复重投 | MemoryStore 故障注入和 SQLite Outbox 重开测试验证同 eventId 重投去重与最终 Delivered | 不等同双端 SQLite + OS 强杀进程的端到端崩溃恢复 |

说明：场景编号沿用试点过程中的历史编号；部分编号最初描述的是修复前行为或风险模型，不能把编号存在本身视为生产实现已满足目标。详细提交、测试方法和 CI 记录以 [RDS-1 实施记录](RESCUE2_RDS1_REFERENCE_MODEL.md) 为准。

## 4. 已确认的生产缺陷与修复结果

逐项根因、修复提交、生产回归与边界归因见 [RDS 生产缺陷与问题归因台账](RESCUE2_RDS_DEFECT_LEDGER.md)。

### 4.1 C02：Replay 已消费但 Consent 注册失败

- 修复前问题：Replay 与 Consent 分属独立 SharedPreferences 写入；Replay 成功、Consent 因容量或写入失败时，任务没有 PENDING 记录却已消耗 Replay，重试会被拒绝。
- 修复：引入 `DiagnosticTaskIntakeStore`，将 task Replay、nonce Replay、初始 PENDING 和迁移 marker 放在 SQLite 事务中；失败时整体回滚。正式入口为 `DiagnosticTaskVerifier.verifyAndRegisterPending()`。
- 兼容：从旧 `rescue2_diagnostic_task_replay_v1` 与 `rescue2_diagnostic_task_consent_v1` 迁移；保留旧 prefs 作为迁移来源，不在本次迁移中清除。
- 证据：事务故障注入、容量释放后重试、task/nonce 冲突、畸形迁移回滚/修复重试、真实旧 ReplayStore key 迁移后拒绝重放测试均已加入；提交 `f014a212` 的 Push Run `46398184542` 与 PR Run `46398192956` 均成功。
- 结论：C02 代码级缺陷修复与本轮自动化退出门槛完成。未来 SQLite schema 变更仍必须增加显式增量迁移；当前 v1 的空 `onUpgrade()` 不是未来版本兼容实现。

### 4.2 C03/C05：同进程状态竞争与重复执行

- 生产状态转换使用进程级共享锁和 SQLite 条件更新，Adapter 通过 APPROVED→RUNNING 原子 Claim 保证同一批准任务的单赢家。
- 测试覆盖多个 Store facade/Adapter 调用竞争同一状态的场景；CI 通过。
- 不具备跨 Android 进程全局事务、持久化 ownerToken/lease、进程崩溃后的自动接管保证。

### 4.3 C04：超时 worker 生命周期

- 超时/取消会请求中断，但调用返回不意味着 worker 已退出。
- 单 worker 槽位只有在 worker 实际结束后释放；旧 worker 仍运行时后续 Probe 返回 `SKIPPED / WORKER_BUSY`，避免不断创建新 worker。
- 对永久忽略中断的 worker 不承诺强制终止；该限制必须保留在未来启用风险审查中。

### 4.4 其他场景

C07、C10、C11、C12、C13 等场景主要证明指定的事务、持久化和重试边界可被测试复现。除非对应记录明确标记生产缺陷和修复，不应将“测试覆盖”一律写成“生产缺陷已修复”。

## 5. CI 证据

关键最终证据：
- `f014a2128f6178eb1a5d28d1fb3240f8d28b3930`：Push Run [46398184542](https://github.com/shua00/rebackmyphone3/actions/runs/46398184542) 与 PR Run [46398192956](https://github.com/shua00/rebackmyphone3/actions/runs/46398192956) 均成功；包含 Android 单测/构建、Python、RDS 参考模型 Linux/Windows、LAN 三节点模拟器 Linux/Windows 与 Windows Socket Binding。
- `9e16b5a0b884b018b0a2466609bec89e3f51f3f5`：PR Run [46399502714](https://github.com/shua00/rebackmyphone3/actions/runs/46399502714) 的 8 个任务全部成功，Android Build 已完成。
- 文档收敛提交 `d7f1eb930c4c9eed7a559bf95475a907f5c8c32a` 的 PR Run `46401504092` 首次 Android Build 因 Maven Central HTTP 429 失败；仅重跑失败 Build Job `141789104104` 后成功，其他七项任务均成功。
- 缺陷台账与索引批量更新提交 `0a73777d3e27891a515e9b11c9ac64e2df13f027` 的 PR Run `46404799834`：Android Build、APK variant 标记与 Artifact 上传成功；Python、RDS Linux/Windows、三节点模拟器 Linux/Windows、Windows Socket Binding 全部成功（8/8）。
- 文档提交不改变前述生产代码测试证据的适用 SHA；CI 结果仅适用于对应提交与 Runner。

CI 成功只证明相应提交上的自动化任务与构建通过。不能将历史 Push 的 Android path-gate 跳过写成 Android Build 成功；应以同 SHA 的 PR Android Build 成功作为对应证据。

## 6. 未验证风险与未来启用门槛

以下项目仍未通过本试点验证，未来若恢复远程诊断，必须单独安排：

1. Android 真实进程被系统杀死、强制停止、设备重启和断电后的 SQLite 状态恢复。
2. 数据库损坏、磁盘空间不足、SQLite I/O 错误、升级中断及恢复/回滚。
3. 跨 Android 进程的 Replay/Consent/Adapter 并发和任务接管；持久化 ownerToken/lease 方案。
4. 管理员密钥真实配置、轮换、撤销、丢失恢复、设备身份和权限边界。
5. 真实 Transport 的身份认证、机密性、重放保护、超时、断线、重连、重复投递和限流。
6. OEM ROM、Doze、后台限制、电池优化和真实资源占用。
7. 报告脱敏、加密、留存、删除、访问审计和用户可见授权体验。
8. 威胁建模、独立安全审查、客户端/服务端 Kill Switch、紧急停用和版本回滚演练。

详见 [远程诊断启用前检查清单](RESCUE2_RDS_ENABLEMENT_CHECKLIST.md)。该清单不是启用授权。

## 7. 停止条件与后续流程（本轮已完成）

- C01—C13 场景目录和追溯入口已收敛；停止增加普通仿真场景。
- 生产缺陷台账已完成集中核对：5 项生产缺陷均有根因、修复提交、生产测试和证据边界；测试夹具问题、环境失败另行分类。
- 集中修复批次已完成 Android、Python、Linux/Windows 参考模型与三节点模拟器完整回归；最终文档收敛提交的 CI 亦已全部通过。
- 本总结与缺陷台账构成本轮试点复盘；未验证风险见第 6 节，复用经验见第 10 节。
- 远程诊断继续封存。恢复 Transport、开放远程任务执行入口或启动真机验收，必须另行取得明确授权。

## 8. 当前不可回退约束

- 远程 Transport 继续封存；不开放远程任务执行入口。
- 真机验收继续暂停。
- 旧版 `pull_logs_multi()` 批量日志拉取必须完整保留，不得借本模块重构修改或替换。
- 不把 Python 模型通过说成 Android 生产实现通过；不把 Robolectric/SQLite 测试说成 OS 强杀/断电测试；不把 CI 通过说成真机/真实网络验收。
- 不把同进程锁/SQLite helper 测试说成跨进程保证。


## 9. 2026-11-30 集中修复与最终回归收敛补记

### 9.1 已关闭的生产缺陷

本轮缺陷台账已确认 5 项生产缺陷全部完成生产代码修复与自动化回归：

| 缺陷 | 修复提交 | 生产回归结论 | 保留边界 |
|---|---|---|---|
| C02 Replay + Consent 非原子接收 | `ee8bbcc0a13461125fefba8374eb9245bd1329f4`；旧 Replay key 迁移兼容测试 `f014a2128f6178eb1a5d28d1fb3240f8d28b3930` | SQLite 单事务、失败回滚、容量拒绝后重试及旧数据迁移测试通过 | 不代表跨进程、OS 强杀、断电或数据库损坏恢复 |
| C03 多 Store 实例竞争 | `2fe315057f97f05710b8186645412d2abb0cfd52`；测试加固 `3c26e39fa7e5b793b6a6829ace298ea3c0cd7f95` | 双 Store 实例共享存储并发屏障测试通过 | 仅同进程静态锁范围 |
| C04 超时 Probe worker 重叠 | `0a6c43b8888ea35ff931f54bc5f0efdffebfe2ce` | worker 未退出时后续 Probe 返回 `SKIPPED / WORKER_BUSY` | 不强制终止永久忽略中断的 worker |
| C05 APPROVED 任务重复执行 | `e3f2c2372988fdc7ab0746b838f11a47f0d01906`；测试屏障修正 `88a2ef0aa1376f2ed2543690cfe08c71708d2ce5` | 两个独立 Store/Adapter 并发 Claim 只有一个进入 Probe | 单进程；无持久化 ownerToken/lease 或跨进程接管 |
| C09 Replay ledger 双 key 容量越界 | `be31e53e56d705dae1b6540fb369f90617ead273` | 1022/1023 双 key admission 边界测试通过 | 不代表真实磁盘满载或数据库 I/O 故障 |

测试夹具问题（TD-01/TD-02）与环境失败（EF-01/EF-02）不计入以上 5 项生产缺陷。

### 9.2 最终同 SHA CI

- 当前收敛 SHA：`fae26c0603c191c645481c766580a8100d5365b4`。
- PR Workflow Run [46407653100](https://github.com/shua00/rebackmyphone3/actions/runs/46407653100)：8/8 Job 全部 `success`。
- 包含 RDS 参考模型 Linux/Windows、三节点仿真 Linux/Windows、Python、Windows Socket Binding、Android Build、APK 变体标记和 Artifact 上传。
- Artifact：`app-diagnostic-and-slim-apks`，797,805 bytes，上传成功；该 Run 的 Artifact 当前未过期。
- 该结果是对应 SHA 的自动化与构建证据，不是设备级、Transport 或真机验收。

### 9.3 试点收敛结论

- 本轮 RDS C01—C13 场景记录和 5 项生产缺陷修复闭环已完成；不再扩展普通仿真场景。
- RDS 远程 Transport 继续封存，不开放远程任务执行入口；真机验收继续暂停。
- 旧版 `pull_logs_multi()` 批量日志拉取完整保留，不修改、不替换。
- 未来若要启用，必须按启用清单另行评审真实进程/设备故障、跨进程一致性、密钥与 Transport 安全、授权体验和回滚机制，并取得明确授权。


## 10. 仿真试点经验、投入收益与复用方法

### 10.1 本轮验证方法沉淀

1. **先定义边界与状态契约，再铺场景。** 将任务验签、Replay、Consent、Adapter、报告持久化等职责拆成明确状态、不变量和禁止行为，避免用“流程跑通”代替安全语义验证。
2. **参考模型与生产适配测试分层。** Python/JSONL 用于快速、确定性地表达事件序列和故障轨迹；Android Robolectric/SQLite 测试负责验证生产存储、线程和适配器行为。模型通过不自动代表生产实现通过。
3. **场景按故障注入和边界值组织。** 使用事务失败、重复事件、并发屏障、超时 worker、容量边界、重建 Store 等可重复触发点，而不是依赖偶发时序或人工观察。
4. **缺陷分类后集中修复。** 将生产缺陷、测试夹具错误、模型问题、环境/基础设施失败分开记录；生产缺陷必须关联根因、修复提交、生产回归和 CI 证据，避免为 Maven 429 等外部故障误改业务代码。
5. **同 SHA 回归与证据闭环。** 报告明确提交 SHA、工作流 Run、各平台任务和 Artifact 状态；失败只重跑必要任务，避免重复消耗构建资源。
6. **把未验证边界写进结论。** 同进程不等于跨进程，Store 重建不等于 OS 强杀，CI 不等于真机，模拟 Transport 不等于真实网络安全验证。

### 10.2 本轮可量化收益

- 在不连接远程 Transport、不开放任务执行、不做真机验收的前提下，发现并修复 5 项生产代码缺陷，覆盖原子接收、同进程竞争、worker 重叠、并发重复执行和 Replay 容量边界。
- 另行识别并修复 2 项测试夹具问题，避免把测试自身错误误判为产品缺陷；2 类 Maven Central HTTP 429 记录为环境失败，未污染生产代码判断。
- 建立 C01—C13 场景目录、Python 参考模型、JSONL fixtures、Android 生产适配器测试、缺陷台账、启用前检查清单和项目文档索引，后续可复用其分层验证与证据归档方式。
- Linux/Windows 双平台模型与三节点仿真任务、Python 检查、Windows Socket Binding、Android APK 构建均纳入 CI；最终收敛提交的 8 个任务全部成功。
- 这些收益是自动化测试与工程流程资产，不代表远程诊断已可安全上线；真实进程/设备、跨进程、Transport、安全审查和真机验证仍是未来独立工作。

### 10.3 迁移到其他模块的推荐模板

1. 建立模块范围、威胁/故障边界和状态契约。
2. 定义场景编号、输入事件、预期状态、不变量、注入点和可观察证据。
3. 先做小型参考模型，校验场景语义与覆盖完整性。
4. 将高风险不变量映射到生产代码的自动化适配测试。
5. 运行跨平台与目标构建 CI；失败先分类，不混淆产品、测试、模型和环境问题。
6. 建立缺陷台账，要求每项修复关联生产测试、提交和 CI 证据。
7. 集中修复后执行完整回归，形成明确的关闭标准与未验证风险清单。
8. 将“封存/启用/真机验收”作为独立决策门，不因仿真通过自动开放功能。
