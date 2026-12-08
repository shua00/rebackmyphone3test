# Rescue2 诊断任务链路仿真可行性审查

审查日期：2026-11-30  
审查分支：`feature/lan-p2p-v2-only`  
审查基线：`933271050f61948ce47ae00bc11ec29574f2564c`  
审查方式：只读源码与测试审查；未修改生产代码、测试或 CI；未执行真机操作。

> 历史可行性审查快照（2026-11-30）：本文第 7 节“下一步先做 RDS-0”是当时的建议；RDS-0/RDS-1 后续已有独立契约、模型与证据文档。当前诊断功能是否解封、是否允许生产实施，以生产治理总控及 Rescue2 诊断归档为准；不得直接按本文旧“下一步”启动开发。

## 1. 结论摘要

**结论：适合开展第二个仿真试点，但应限定为“诊断任务生命周期与报告批次投递模型”，不能把它描述为远程诊断端到端仿真或可用性验收。**

现有代码已经提供了若干边界清晰、可注入依赖的核心组件：

- `DiagnosticTaskEnvelope` / Python `diagnostic_task_protocol.py`：有界任务协议与字段验证。
- `DiagnosticTaskVerifier`、`DiagnosticTaskReplayStore`：签名、目标、有效期和一次性消费检查。
- `DiagnosticTaskConsentStore`：设备侧任务同意状态。
- `DiagnosticTaskRunAdapter`、`DiagnosticExecutor`、`DiagnosticRunRecorder`：探针选择、执行、取消/超时和结果持久化。
- `DiagnosticBatchEnvelope` / Python `diagnostic_batch_protocol.py`、`DiagnosticBatchCoordinator`：报告 envelope、持久化优先、有限批次 flush 和接收去重。

但 `docs/RESCUE2_DIAGNOSTICS_ARCHIVE.md` 已明确：新诊断链路处于封存/暂停状态，Transport 仍是抽象接口，尚无完整远程任务下发、设备接收、授权执行和报告回传链路。此审查不改变该产品状态，也不建议现在恢复远程诊断功能开发。

## 2. 范围和不可越界事项

本试点只研究可确定性验证的状态与故障行为：

1. 签名任务验证后的状态流转；
2. 设备明确同意、拒绝、取消、过期和完成；
3. 有界只读 Probe 的执行结果；
4. 超时、取消、执行异常和历史保存失败；
5. 报告本地 spool、重试、重复投递、接收去重和保留期限。

不模拟或宣称验证以下真实系统行为：

- Windows DPAPI 的实际密钥保护能力；
- Android 厂商系统、权限、进程回收、Doze、后台限制和真实硬件 Probe；
- Wi-Fi/LAN Socket、网络切换和真实远程 Transport；
- APK 安装、设备实际授权 UI 与管理员身份文件的人工核对；
- Rescue2 旧版批量拉取日志功能。该功能是既有能力，必须完整保留，和新诊断链路分开。

## 3. 已有代码与测试资产

### 3.1 可复用的生产组件

| 组件 | 当前职责 | 仿真适配性 |
|---|---|---|
| `DiagnosticTaskEnvelope` | 任务 schema、目标/探针列表、有效期、nonce | 高；纯数据协议 |
| `DiagnosticTaskVerifier` | 规范 JSON、签名、目标、有效期和管理员信任验证 | 高；密码学本身使用测试密钥，信任状态可注入 |
| `DiagnosticTaskReplayStore` | taskId/nonce 一次性持久化 | 高；需要可控持久化与并发模型 |
| `DiagnosticTaskConsentStore` | PENDING/APPROVED/REJECTED/CANCELLED/COMPLETED/EXPIRED | 高；适合状态机模型 |
| `DiagnosticExecutor` | 顺序执行 Probe，支持超时、取消、跳过和稳定失败码 | 高；Probe 可替身化 |
| `DiagnosticTaskRunAdapter` | 将已验证任务、同意状态与探针执行连接 | 中高；依赖 Android Context/Build 元数据，可在领域层抽离 |
| `DiagnosticRunRecorder` / History Store | 执行结果持久化、幂等保存、历史上限与过期清理 | 高；Store 接口可替换 |
| `DiagnosticBatchCoordinator` | 本地先入队、有限 flush、接收成员校验和事件去重 | 很高；Store/Transport/Membership/Clock 均可注入 |
| `DiagnosticBatchLocalStore` | SQLite spool、队列上限、收件箱上限和保留清理 | 高；需要可控时钟和故障注入 |

### 3.2 当前已有测试

Android/Robolectric 测试已覆盖任务 envelope、签名验证、防重放、同意状态、任务执行适配器、Probe 选择、执行器超时/取消/异常、历史记录、批次协调器和本地存储等主题。代表文件包括：

- `DiagnosticTaskEnvelopeTest.java`
- `DiagnosticTaskVerifierTest.java`
- `DiagnosticTaskReplayStoreTest.java`
- `DiagnosticTaskConsentStoreTest.java`
- `DiagnosticTaskRunAdapterTest.java`
- `DiagnosticExecutorTest.java`
- `DiagnosticBatchCoordinatorTest.java`
- `DiagnosticBatchLocalStoreTest.java`
- `DiagnosticRunHistoryStoreTest.java`

Python 侧已有：

- `tests/test_diagnostic_task_protocol.py`
- `tests/test_diagnostic_batch_protocol.py`
- `tests/test_rescue2_admin_identity.py`
- `tests/test_rescue2_legacy_log_pull_diagnostics.py`

Python 协议测试可验证跨语言 schema 一致性；管理员身份测试使用注入的测试 Protector，不等于 Windows DPAPI 实际运行验证。

### 3.3 当前 CI 证据

提交 `3338da5da01c0a1f3330d85f7c3374d75918f353` 的 Push Run [46360121483](https://github.com/shua00/rebackmyphone3/actions/runs/46360121483) 与 PR Run [46360127794](https://github.com/shua00/rebackmyphone3/actions/runs/46360127794) 均最终 `completed/success`。Build Job 实际执行 `gradle testDebugUnitTest assembleDebug` 和 `gradle assembleRelease -PincludeDiagnostics=false`，两次 Gradle 构建均成功。

这证明当前 CI 中的 Android 单元测试任务和构建流程通过，不代表真实 Android 设备、DPAPI、网络传输或远程诊断端到端链路通过。

封存记录曾指出 2026-11-27 快照的 `DiagnosticTaskConsentStoreTest` 有两项失败；后续当前分支的完整 CI 已成功。历史失败作为快照记录保留，当前不再据此认定测试仍失败；本次没有追溯那两项历史修复的具体提交链。

## 4. 适合建模的状态与事件

### 4.1 任务状态机

当前实现公开的同意状态为：

`PENDING → APPROVED → COMPLETED`

以及终态：

`PENDING → REJECTED`、`PENDING/APPROVED → CANCELLED`、`PENDING/APPROVED → EXPIRED`

仿真应逐条验证合法/非法转换、时间边界（有效期采用左闭右开）、持久化重启、状态容量上限和撤销管理员信任后的行为。不能擅自添加生产代码尚未定义的状态或重试语义。

### 4.2 执行器状态

每个 Probe 的可观察结果包括 PASS、FAIL、SKIPPED、TIMEOUT、CANCELLED，并携带稳定失败码、耗时和受限指标。仿真事件可包括：

- Probe 不支持；
- Probe 正常完成；
- Probe 抛出 IO、安全或普通异常；
- Probe 超时；
- 执行中取消；
- 取消与完成同时到达；
- Probe 忽略中断；
- 历史保存成功、失败或重复保存。

### 4.3 批次回传状态

现有协调器提供 at-least-once 投递语义：先持久化，再发送；发送失败保留队列；接收端用 eventId 去重。可建模：

- Transport 离线、恢复、发送异常；
- 发送成功后、标记 delivered 前进程崩溃；
- 同一 eventId 重复到达；
- 未知参与者、错误 batchId、未来时间戳；
- 有界 flush、队列容量、收件箱容量和保留期限；
- 接收端持久化失败与发送端重试。

不要将 at-least-once 描述为 exactly-once 网络投递；正确目标是允许重复传输、接收端幂等。

## 5. 只读审查发现的风险线索

以下是需要通过专门测试确认的风险，不是本次已确认生产缺陷：

1. **并发重复执行风险**：`DiagnosticTaskRunAdapter.execute()` 在执行前检查 `consentStore.isApproved()`，执行完成后才调用 `markCompleted()`。当前状态枚举没有 RUNNING/CLAIMED 状态，也没有跨调用原子 claim。若同一任务被并发调用，两个调用理论上可能同时通过 APPROVED 检查并执行 Probe。需先确认真实调用入口是否可能并发，再用屏障测试复现。
2. **Replay 消费与 Consent 注册之间的失败窗口**：`verifyAndConsume()` 先持久化消费 taskId/nonce，随后由调用方注册 PENDING。若中间注册失败，重发同一任务会被 replay guard 拒绝，可能形成“已消费但未进入待批准队列”的丢失窗口。需审计实际接线并设计失败注入测试。
3. **Replay/Consent 跨实例原子性**：两个 Store 实例各自的 Java `synchronized` 锁并不共享；SharedPreferences 的读-改-写流程未提供跨实例 compare-and-set。并发实例下的一次性消费和状态转换需要压力/竞态测试，不能只依赖单实例顺序测试。
4. **超时后工作线程生命周期**：`DiagnosticExecutor` 超时/取消时调用 `FutureTask.cancel(true)`，但不等待 Probe worker 退出。若 Probe 忽略中断，daemon worker 可能在用例已返回 TIMEOUT/CANCELLED 后继续运行。需测量线程残留、资源上限和后续任务影响。
5. **批次投递的崩溃窗口**：Transport 发送成功但本地 `markDelivered` 尚未提交时崩溃，恢复后会重发。此行为符合 at-least-once，但必须有接收端持久化去重和稳定 eventId；应加入明确的 crash-after-send 场景。
6. **时钟边界分散**：Coordinator 注入 Clock，但 SQLite LocalStore 的清理使用 `System.currentTimeMillis()`。若要模拟过期/保留策略，必须为模型和 Store 提供统一可控时钟，或将此处明确列为真实持久化适配器测试，而非假称整个链路已时间确定性化。

这些风险应先补测试、判定是否为生产缺陷，再决定是否修改实现。不得把模型发现直接计入生产缺陷台账。

## 6. 推荐的第二模块试点方案

### 仿真基础设施复用边界

LAN P2P 当前的 `ThreeNodeLanSimulator`、`Path`、`Route`、`Node` 和网络路径/ACK 场景是强业务语义模型，不应复制到 Rescue2。第二模块可复用的是工程方法与工具，而不是 LAN 网络业务模型：

- 直接复用：`tools/run_unittest_report.py`、机器可读测试报告、CI Job 接入模式、固定 seed、逻辑时钟、事件轨迹、状态快照、不变量断言、故障注入和失败分类规则。
- 有条件复用：若当前三节点模型中某个时钟/事件追踪工具确实与网络语义无关，可先抽出最小纯工具并保留原测试；不能为了“通用化”重构现有稳定模型。
- 不复用：节点/路径/路由、广播域、单播 ACL、ACK 路径退休和网络拓扑模型。
- 建议先创建独立的 Rescue2 诊断任务参考模型；先用跨语言 JSON 事件轨迹/fixture 约束 Python 模型与 Java/Robolectric 生产测试，再根据第二个试点的真实复用需求决定是否抽取公共库。

这样可以避免“通用仿真框架”先于第二个业务试点过度设计，也能防止 Python 参考模型与 Android 生产实现长期语义漂移。

### 阶段 RDS-0：模型契约与边界冻结

- 建立任务状态表、批次投递状态表和事件字典；
- 明确所有时间使用注入时钟，所有持久化/传输/Probe 使用可替换接口；
- 定义不变量：未批准不执行、无效/重放任务不进入待批准、每个任务最多一个执行所有者、报告先落盘后发送、接收端 eventId 幂等、队列/历史有界；
- 先审查真实调用入口和历史失败，不更改产品功能。

### 阶段 RDS-1：确定性参考模型

优先建一个小而明确的模型，覆盖：

- 任务验证/重放/同意状态转换；
- 执行器超时、取消和中断不响应；
- 批次 outbox、重试和 inbox 去重；
- 逻辑时钟、固定 seed、事件轨迹、故障注入和状态快照。

模型只实现已经由生产代码/协议定义的语义；新增 RUNNING 状态等设计必须先形成决策，不能在模型中暗自“修正”生产行为。

### 阶段 RDS-2：模型自身测试与生产映射

- 每个不变量先由模型测试验证；
- 将相同事件轨迹整理为跨语言 JSON fixture，Python 模型和 Java/Robolectric 测试共享输入/预期；
- 对生产类补充确定性测试：并发 claim、replay/consent 故障窗口、worker 忽略中断、发送后崩溃重投；
- 模型失败归类为 MODEL_DEFECT；测试构造问题归类为 TEST_DEFECT；只有生产实现违反已冻结契约才登记 PRODUCTION_DEFECT。

### 阶段 RDS-3：扩展与验收

- 小规模随机事件序列、固定 seed 重放；
- 任务数量、Probe 数、并发调用、队列上限和故障次数边界；
- Android/Robolectric 与 Python 协议测试回归；
- CI 运行稳定后才评估是否推广公共报告工具。
- DPAPI、真实 Android Probe、用户同意 UI 和真实网络 Transport 另列真实环境验收，不由仿真代替。

## 6.1 真实调用入口与接线审查补充

继续检查了当前分支的 Rescue2 主菜单、管理员身份模块和 Android 诊断包：

- `rescue2.py` 的 G 菜单（`menu_g_admin_identity()`）当前只创建/读取管理员身份并导出公钥文件；没有调用 `DiagnosticTaskEnvelope`、`sign_task_envelope()` 或任务下发逻辑。
- `Rescue2AdminIdentity.sign_task_envelope()` 方法存在，但本轮扫描的 Rescue2 主入口中没有找到调用点。
- Android 侧存在 `Rescue2AdminTrustActivity`（公钥导入/撤销）和诊断历史界面；本轮检查的诊断 Activity/组件中没有发现生产任务接收入口调用 `DiagnosticTaskVerifier.verifyAndConsume()`、`DiagnosticTaskConsentStore.registerPending()` 或 `DiagnosticTaskRunAdapter.execute()` 的接线。
- `DiagnosticBatchCoordinator.Transport` 仍是接口注入点；当前诊断包内没有具体网络 Transport 实现。
- 因此目前可核实的是“身份导出/信任管理 + 任务协议/验证/同意/执行原型 + 报告批次协调抽象”，不是已连通的远程任务链路。前述并发和失败窗口应视为组件级风险线索；在真实接线出现前，不应将它们定性为用户可触发的生产故障。

这进一步收窄了试点范围：先对孤立领域组件做确定性模型和契约测试，暂不模拟网络任务分发，也不新增远程诊断功能入口。

## 7. 本次审查决定

- **可行性：通过，有条件开展小规模仿真试点。**
- **当前是否恢复远程诊断产品开发：否。** 继续遵守 `RESCUE2_DIAGNOSTICS_ARCHIVE.md` 的封存状态和 LAN P2P 优先级。
- **是否修改生产代码：否。** 本次仅审查与形成计划。
- **是否修改旧日志功能：否。** `pull_logs_multi()` 及其既有协议、派发、超时和结果汇总必须完整保留。
- **下一步：** 先做 RDS-0，重点审计真实调用入口、任务执行并发和 replay/consent 失败窗口；在模型契约冻结前不启动大规模场景建设。
