# TrackingService 核心基座实施进度与跨对话接续记录

> 建立日期：2026-12-01  
> 本文件是 TrackingService 专题的唯一进度接续入口。每批结束、CI 结果变化、审计基线变化或准备中断前更新。  
> 文档语言：中文；类名、方法名、协议字段、分支名、SHA、CI Run 保留原样。  
> 当前阶段：TS-DB-07 已收敛为 Python Outbox 容量/TTL 候选；隔离 CI 通过，Draft PR #2 等待独立审查  
> 当前代码修改授权：TS-DB-07 仅授权测试仓库隔离分支验证 Python Outbox 200 条/8 MiB/7 天 TTL 候选；生产仓库代码、Inbox/Peer 清理、自动终态清理与 SQLite 维护均未获实现授权。

---

## 1. 当前实时基线

| 项目 | 当前值 |
|---|---|
| 仓库 | `shua00/rebackmyphone3` |
| 分支 | `feature/lan-p2p-v2-only` |
| 建档时 HEAD | `a5b4e36be4a02fe3b1bd460252f423ba82a34566` |
| HEAD 提交说明 | `Record R-03 full CI success` |
| TrackingService 路径 | `app/src/main/java/com/example/devicefinder/TrackingService.java` |
| TrackingService Blob SHA | `8be30a62c67033284ff141fd04ce508866f11101` |
| 文件行数 | 11,161（按换行分割计数） |
| 生产代码修改 | 0 |
| 测试代码修改 | 0 |
| 构建/依赖修改 | 0 |

重要：本表是本轮文档建档时的快照，不保证后续分支 HEAD 不变。每次继续工作必须重新读取远端 HEAD 和目标文件 SHA；若 SHA 变化，先判断风险台账哪些结论仍成立。

## 2. 本批完成记录

### TS-DOC-01：建立 TrackingService 专题文档体系

- 状态：已完成（文档体系已提交并回读核验）。
- 目标：建立治理总纲、审计风险台账、实施进度和资源所有权/生命周期四份文档，并更新 `docs/README.md`。
- 修改范围：仅 `docs/`。
- 明确未修改：`TrackingService.java`、LAN P2P 生产代码、测试代码、Manifest、构建脚本、CI workflow 和依赖。
- 设计要求：
  - 将 TrackingService 定位为长期 Android 核心 Service 入口/组合根；
  - 不限制未来健康、运动及其他功能扩展，但不提前建设通用插件框架；
  - 功能组件不反向依赖 TrackingService，不争夺全局生命周期；
  - 基座稳定性治理不得成为 LAN P2P 停摆的前置条件；
  - 风险台账必须区分历史线索、当前确认、实施和验证证据。
- 建档提交：`22007aecf07f959b98c78044bd08cd8d86bbcb2c`（四份专题文档 + README 索引，docs-only）。
- 进度记录校正提交：`65c1d2b1759f6781d61fe9a0e5959f96027bfc82`。
- CI：截至本次回读，未发现该提交关联的 workflow run；因此不宣称 CI 通过。未运行生产代码测试，符合 docs-only 范围。

## 3. 审计工作状态

- 首轮 TrackingService 单文件静态审计曾覆盖约 11,161 行的分段读取，并形成风险线索。
- 本轮已重新核对分支 HEAD 和目标文件 Blob SHA，确认当前文件 Blob 为 `3cd9def09d8f63c1e46cc0df13dba9814e1c67ea`。
- 旧审计发现尚未逐项在该快照上重新定位，因此统一登记为 `NEEDS_REVALIDATION`，不得直接进入生产修复。
- 当前尚无本专题新建的自动化测试、真机测试或资源测量结果。

## 4. 下一批工作计划

### T0-A：按当前 SHA 复核高优先级风险（只读）

1. 生命周期注册/销毁竞态：NetworkCallback、Receiver、LocationListener。
2. LanChatStore 与 reportExecutor 的关闭/写入顺序。
3. WifiLock 的获取、延迟释放和并发所有权。
4. 无有效 LAN 路径 sentinel 与 Listener/Lease 创建、发布和重试。
5. 日志上传期间文件增长与 clear/delete 的原子性。
6. 主/次 Listener 的发现、首发、Peer 接入和路径降级完整链路。

每项必须记录方法、调用入口、状态条件、退出路径、关联类/测试和当前 SHA 下的代码定位。先不改代码。

### T0-B：提出第一批修复候选

- 将确认的问题按根因分组，而不是按方法逐个打补丁。
- 优先选择改动面最小、能覆盖完整根因的修复。
- 明确是否触及 LAN P2P 生产路径以及需要哪些回归。
- 提供代码增删、状态/线程/队列变化预算和回滚方式。
- 等待用户对具体代码批次单独批准。

### 后续阶段

按 [治理总纲](TRACKING_SERVICE_STABILITY_GOVERNANCE.md) 的 T1—T6 推进。优先级允许依据新证据调整，但不得跳过复核、测试和记录。

## 5. 每批必须填写的记录

| 字段 | 要求 |
|---|---|
| 批次 ID / 目标 | 一个紧密相关的问题组 |
| 基线 HEAD / 文件 SHA | 精确到提交和 Blob |
| 问题与根因 | 证据、触发条件、影响 |
| 方案比较 | 最小修复、薄边界提取、更大调整 |
| 修改文件 | 实际变更清单 |
| 复杂度预算 | 代码、状态、线程、队列、定时器、依赖变化 |
| 测试 | 命令、通过/失败/跳过数、覆盖边界 |
| CI | Run ID、结论、关键任务 |
| 设备证据 | 设备、Android 版本、网络矩阵、构建标识 |
| 资源结果 | 可测量项及前后对比；不可得项明确标注 |
| 回滚/兼容 | 回滚点、服务端兼容、数据迁移 |
| 风险状态 | PROPOSED / NEEDS_REVALIDATION / CONFIRMED / APPROVED / IMPLEMENTED / VERIFIED |
| 下一步 | 唯一明确接续节点 |

## 6. 当前暂停/恢复规则

- 当前批次只建立文档，不代表生产代码修复已获批准。
- 用户说“继续”时，默认从本文件“下一批工作计划”接续；若需要改代码，仍须先提交具体方案并获得明确批准。
- 若 LAN P2P 工作期间发现 TrackingService 基础缺陷，先判断是否影响当前生产路径；可并行做只读复核和测试准备，不应擅自扩大代码改动。
- 若出现高危数据损坏、安全或生命周期问题，应明确说明并提出优先处理方案。
- 任何新功能（包括健康、运动）进入实现前，先定义权限/同意、数据生命周期、资源预算、故障隔离和验证契约。

---

## 关联文档

- [治理总纲](TRACKING_SERVICE_STABILITY_GOVERNANCE.md)
- [审计与风险台账](TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md)
- [状态与资源所有权/生命周期契约](TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md)
- [项目文档总索引](README.md)


---

## TS-DB-06：长期运行与 SQLite 存储压力验证（2026-12-02）

- 状态：隔离自动化验证通过；真机长期运行验收未执行。
- 测试仓库：`shua00/rebackmyphone3test`
- 分支：`test/ts-db-06-storage-pressure`
- 最终代码提交：`e17ba9a649ceef7260e8be10a9e277fbbd5a1c9b`
- 新增测试：`LanChatStoreLongRunPressureTest.java`，4 项规模/恢复测试。
- CI Run：`46833148923`，`completed / success`，7 个跨平台非 Android Job + Android build 全部成功。
- Android 验证：`:app:testDebugUnitTest`、Debug APK、production-slim Release APK、Artifact 上传成功。
- 关键数据：Outbox 600 终态 + 1 Pending；Inbox 800；Peer 300；Fragment 32 会话上限/超限/惰性过期清理通过。具体耗时、SQLite page_count、文件大小和解释见 [TS-DB-06 验证记录](TS_DB_06_STORAGE_PRESSURE_VALIDATION.md)。
- 归因：本轮两次失败均为测试夹具/测试代码问题（协议元数据构造、移除旧变量残留、单片 fixture 被正确判定 complete）；最终修正使用生产协议编码器生成多片 payload。未发现因此需要修改生产数据库逻辑的证据。
- 生产仓库/生产代码/生产测试/生产文档：均未修改；未创建生产 PR；未触发生产 CI。
- 结论：自动化验证通过不等于真机性能验收通过，也不等于已解决 Inbox/Peer/Outbox 历史无限增长。暂不实施自动清理或 VACUUM。
- 下一步：不扩展历史清理设计；当前只完成 TS-DB-07 Python Outbox 候选的独立审查。其他历史数据保留问题继续登记在 TS-DB-05 风险台账。



## TS-DB-01～TS-DB-07：数据库生命周期、完整性与长期存储治理（2026-12-02）

本节将前序分段审计、隔离测试与当前结论统一登记。生产代码基线：分支 feature/lan-p2p-v2-only，HEAD 684d65c66b02847b0368051bcda628becfb89419；TrackingService Blob 8be30a62c67033284ff141fd04ce508866f11101。除 TS-DB-06 明确标注的隔离测试外，以下结论均不是设备级运行时证明。

| 专题 | 当前结论/证据 | 状态 | 下一步 |
|---|---|---|---|
| TS-DB-01 Store 关闭等待 | 已检查 sendReport()/flushPendingReports() 及 TrackingService 内 Store 直接引用；未发现 reportExecutor 报告路径直接访问 LanChatStore。不能仅因 reportExecutor 未纳入 Store drain 就认定 DB 并发关闭缺陷 | NO CONFIRMED DEFECT (static audit) | 动态验证 DB-LC-01：Listener 退出与 Store close 的边界 |
| TS-DB-02 销毁与延迟任务入队 | 已核对 onDestroy 顺序、Scheduler/执行器关闭、Discovery/Outbox/Fragment 等任务的拒绝处理；未确认延迟任务在销毁后重新入队的缺陷 | NO CONFIRMED DEFECT (static audit) | 对 Handler postDelayed 检查与提交之间窗口做故障注入 |
| TS-DB-03 Store 引用与关闭 | volatile 引用、执行器 drain、关闭线程清空引用后 close 的顺序已核对；新旧 Service helper 交叠仍需动态验证 | NO CONFIRMED DEFECT (static audit) | 验证 DB-LC-01：Listener join 超时后是否仍可能进行同步 DB 操作 |
| TS-DB-04 SQLite 事务原子性 | Outbox+recipient snapshot、ACK、Inbox persist-before-ACK、Fragment assemble/commit/ACK 的事务和幂等路径已静态核对 | NO CONFIRMED DEFECT (static audit) | 断电/强杀进程/磁盘写失败故障注入尚未执行 |
| TS-DB-05 长期存储增长 | Android Outbox 有待发送硬上限/7 天 TTL、终态仅手动清理；Python Outbox 原生产基线无待发送容量/TTL；Android Inbox 与 Python received_chat_messages 无清理；Peer 历史行参与收件人快照 | CONFIRMED (static audit) | Python Outbox 容量/TTL 由 TS-DB-07 隔离候选处理；Inbox/Peer/终态历史/SQLite 空间风险保留登记，是否另立专题以后按实际需求决定 |
| TS-DB-06 存储压力验证 | 测试仓库隔离分支 test/ts-db-06-storage-pressure；Run 46833148923，8/8 Jobs 成功；Android Robolectric 覆盖 Outbox 600、Inbox 800、Peer 300、Fragment 32 会话上限/TTL；未覆盖 Python DB | VERIFIED (isolated automated CI, Android only) | 生产/真机长期运行、设备性能与 Python DB 压力未验收；Robolectric 数字不可当作手机性能结论 |
| TS-DB-07 Python Outbox 容量/TTL | 测试仓库隔离候选 Run 46855931048，8/8 Jobs；Python 619 tests（1 skipped），Android unit tests 与 Debug/Release APK 成功；Draft PR #2 Open/Draft、未合并，独立审查尚未提交 | VERIFIED (isolated automated CI; independent review pending) | 完成 PR #2 独立审查；生产同步必须另行授权。Inbox/Peer/终态历史/SQLite 空间策略仅登记风险，不纳入本专题 |

### TS-DB-07 当前范围与红线

1. 本专题只治理 Python Outbox Pending 容量（200 条/8 MiB）与 7 天 TTL 候选；容量满时拒绝新消息，不驱逐已有 Pending。
2. TTL 到期将未完成消息标记 expired，保留 Outbox/recipient 历史；过期后普通 ACK、分片 ACK 和 bitmap 恢复不得复活消息。
3. Inbox 去重、Peer 身份、终态 Outbox 历史、SQLite 文件缩容仅保留风险登记，不在 DB-07 设计或实施清理。
4. 不设计接收端消息年龄拒收、旧版 sender 兼容窗口或 Inbox 墓碑期限；7 天 Outbox TTL 不得推导为 Inbox 可删除期限。
5. 不修改生产代码。生产同步须另行明确授权，且先完成隔离分支独立审查。

### 证据边界

- TS-DB-01～04 是当前代码快照上的静态调用链审计结论，不等于动态故障注入通过。
- TS-DB-06 是隔离测试仓库的 Robolectric/CI 证据，不等于生产分支测试或真机性能验收。
- TS-DB-05 是长期增长风险确认，不代表已经发生用户数据丢失。
- TS-DB-07 的 Python Outbox 容量/TTL 候选仅在测试仓库隔离分支通过自动化 CI，独立审查待完成；生产代码未修改。Inbox 去重、Peer 身份、终态历史和 SQLite 空间策略只登记风险，不属于 DB-07。
- 详细审计与候选策略：[TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md)。已纠正 Outbox 清理调用链：ChatActivity 存在用户确认的手动终态清理，不存在自动清理。


---

## TS-LC-01/02：注册销毁竞态与单次定位资源所有权（2026-12-03）

- **范围**：仅测试仓库隔离分支；生产仓库、生产分支及生产代码均未修改。
- **测试仓库**：`shua00/rebackmyphone3test`
- **隔离分支**：`test/ts-lc-01-02-registration-race`
- **基线**：分支创建基线 `85b9472b8f121d8dd5d18b2df485c1998cf35add`；TrackingService 初始 Blob `8be30a62c67033284ff141fd04ce508866f11101`。
- **候选实现**：
  - `ServiceRegistrationGate` 以同步门闩串行化 NetworkCallback、电池 Receiver、持续定位和单次定位注册与 Service teardown；不创建线程、定时器或轮询。
  - NetworkCallback 双回调注册仍保留成对失败回滚。
  - 单次定位 Listener、timeout Handler、timeout Runnable 由 Service 持有；成功、超时和销毁路径清理。
  - 发现手动、UDP、HTTP 多入口可能在同一请求未结束时重复触发单次定位，覆盖唯一资源引用。新增在途请求合并保护，避免旧 Listener/Handler 脱离 Service 清理。
- **代码提交**：
  - `d387fec45f9f544e74fc93ac210d62293e1c3c64`：单次定位重复触发保护。
  - `d1ea3d567665caa31e5565aeb5f02afa57634f67`：TrackingService Lifecycle Robolectric 回归测试。
- **CI**：
  - Run `46976862938`（#55）：8/8 Jobs 成功，首次候选 Android build 成功。
  - Run `46978758573`（#56）：8/8 Jobs 成功，源代码候选构建成功；该 Run 不包含后续新增的 Lifecycle 测试。
  - Run `46978812786`（#57）：8/8 Jobs 成功；`:app:testDebugUnitTest`、Debug APK、`includeDiagnostics=false` Slim Release APK 和 Artifact 上传均成功。
  - Artifact：`app-diagnostic-and-slim-apks`，820,041 bytes，ID `15658735762`。
- **测试覆盖**：
  - `ServiceRegistrationGateTest` 验证注册先行时 close 等待、close 后拒绝注册、close 幂等。
  - `TrackingServiceLifecycleTest.repeatedLocateOnceTriggersKeepOneServiceOwnedRequestAndDestroyClearsIt` 通过真实 Service 方法入口验证重复触发不覆盖 Listener/Handler/Runnable，销毁后资源字段清空。
- **未覆盖边界**：
  - 尚未对 Android ConnectivityManager 两类 NetworkCallback 的真实注册/部分失败进行平台级故障注入。
  - 尚未对电池 Receiver 注册失败做独立故障注入；单次定位已增加成功回调先行/超时先行的顺序回归，但测试按同一线程顺序注入回调，不等同于真实线程并发竞争或系统 Handler 调度压力。
  - Robolectric/CI 不等于真机、OEM ROM、后台限制或真实网络验收。
  - 当前测试证明单次定位在途资源的合并与销毁字段清理，不证明所有平台回调时序。
- **状态**：隔离候选代码与自动化 CI 通过；NetworkCallback、Battery Receiver 已有平台注册/注销及销毁后拒绝重注册的 Robolectric 入口级覆盖。注册失败故障注入、定位成功/超时竞争和独立审查仍未完成。不得标记为生产已修复。
- **下一步**：优先补第二个 NetworkCallback 注册失败回滚和电池 Receiver 注册失败；随后复核 Android 主 Looper 串行回调契约及真实系统调度边界，再进行独立审查。生产同步必须另行取得明确授权。


### TS-LC 补充边界复核

- `registerLanHotspotStateReceiver()` 未使用统一门闩，但保留了注册后发布字段、复查 `serviceDestroyed` 并立即 unregister 的闭环；暂未发现需要重复套门闩的证据。
- `acquireFreshLocation()` 另有一条报告 worker 内部临时 Listener 路径：等待上限为 3 秒，`finally` 中移除 Listener；它不使用 60 秒独立 Handler，也不属于本轮单次定位请求字段。报告执行器在 Service 销毁时使用 `shutdown()`，已接受的 worker 可完成自身清理。该路径目前属于有界 worker-owned 资源，不作为本轮已确认泄漏；后续若改变 report worker 的取消/等待策略，必须重新核对其 Listener 生命周期。


### TS-LC 后续入口级回归（2026-12-03）

- 新增测试：`TrackingServiceLifecycleTest.networkCallbackPairUsesPlatformRegistrationAndIsUnregisteredOnDestroy`。
- 通过 Robolectric `ShadowConnectivityManager` 检查 TrackingService 实际注册的默认网络回调与 Wi-Fi LAN 回调均进入平台回调集合，Service destroy 后两者均注销。
- CI Run `46980004316`（#58）：8/8 Jobs 成功；Python 619 tests（1 skipped），Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型、Windows Socket Binding、Android `:app:testDebugUnitTest`、Debug APK、Slim Release APK 均通过。
- Artifact：`app-diagnostic-and-slim-apks`，820,021 bytes，ID `15659391620`。
- 已覆盖：NetworkCallback 双回调正常注册/销毁注销；Battery Receiver 正常注册/销毁注销；销毁后实际注册入口拒绝重注册。
- 仍未覆盖：第二个 NetworkCallback 注册失败回滚的故障注入、电池 Receiver 注册失败故障注入、定位成功与 60 秒超时竞争、真实设备/OEM 行为。


### TS-LC 注册入口销毁后拒绝重注册回归（2026-12-03）

- 新增测试：`TrackingServiceLifecycleTest.actualRegistrationEntrypointsRejectCallsAfterServiceDestroy`。
- 测试先通过 TrackingService 实际入口注册 NetworkCallback 成对观察器和 Battery Receiver，再销毁 Service；随后再次调用 `registerNetworkCallback()`、`registerBatteryMonitor()`、`startLocationUpdates()`、`requestSingleLocationAndReport()`。
- 断言：Service 实际 `ServiceRegistrationGate` 已关闭；两个平台 NetworkCallback 未重新注册；Battery Receiver 未重新注册；单次定位 Listener/timeout Handler/timeout Runnable 未重新创建。
- 测试修订过程曾出现 Java checked-exception lambda 编译错误（Run `46981660567`、`46981733238`、`46982004523` 的 Android build 失败）；均为测试断言编译问题，已将反射结果先捕获到局部变量。未修改生产代码逻辑。
- 最终提交：`081394a4b21ed9d28c71f25a3832eeab3d0791f4`。
- 最终 CI Run `46982332551`（#63）：8/8 Jobs 成功；Python、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型、Windows Socket Binding、Android 单元测试与 APK 构建/上传全部通过。
- Artifact：`app-diagnostic-and-slim-apks`，820,036 bytes，ID `15661360964`。
- 本测试只证明正常注册后销毁，以及销毁后入口拒绝再次注册；不证明注册过程与销毁真正并发交错时的 Android 平台行为，也不覆盖平台注册失败注入。


### TS-LC 单次定位成功/超时终态顺序回归（2026-12-03）

- 新增测试：`TrackingServiceLifecycleTest.locateOnceSuccessAndTimeoutCallbacksAreIdempotentInEitherOrder`。
- 覆盖顺序 A：真实非空 GPS `Location` 回调先到，验证 `lastLocation` 更新、Listener/timeout Handler/timeout Runnable 清理；再直接投递旧 timeout Runnable，验证不重复执行终态操作。
- 覆盖顺序 B：timeout Runnable 先执行，再直接投递旧 LocationListener 回调，验证已终态请求不再处理回调且资源字段保持清空。
- 该测试把 `reportInFlight` 预置为 true，避免真实 report I/O；因此只验证单次定位状态机和资源清理，不验证报告网络请求次数或上报结果。
- 代码提交 `6449bed12bcb44473d93bc8f15a2538d4f688b48` 的 Run `46984574887`（#64）8/8 Jobs 成功，Android 单元测试、Debug APK、Slim Release APK 均通过；Artifact 819,974 bytes，ID `15661870742`。
- 为避免用 null Location 冒充成功定位，随后修正为非空 GPS Location 并增加 `lastLocation` 断言；修正提交 `0453b00a78e277f81d497571c5fbcfec14ca6762`，Run `46985323618`（#65）最终 8/8 Jobs 成功，Android `:app:testDebugUnitTest`、Debug APK、`includeDiagnostics=false` Slim Release APK 均通过。Artifact `app-diagnostic-and-slim-apks`，820,048 bytes，ID `15662725327`。
- 真实 LocationListener 和 timeout Handler 均指定主 Looper；本测试的两个回调顺序是确定性顺序注入，不是多线程并发测试。真实设备/OEM Handler 调度仍待验证。


### TS-LC 注册失败回滚与重试故障注入（2026-12-03）

- 新增 `TrackingServiceLifecycleTest.secondNetworkCallbackRegistrationFailureRollsBackFirstAndAllowsRetry`：
  - 先让默认网络 Callback 注册成功，再在 Wi-Fi Callback 注册前注入异常。
  - 断言默认网络 Callback 已注销、两个 Service Callback 字段均清空。
  - 随后重试，断言两个 Callback 均成功注册；Service destroy 后再次确认两个平台 Callback 均注销。
- 新增 `TrackingServiceLifecycleTest.batteryReceiverRegistrationFailureClearsStateAndAllowsRetry`：
  - 在平台 Receiver 注册调用前注入异常。
  - 断言失败 Receiver 未出现在平台注册集合，Service 的 `batteryMonitor` 字段清空。
  - 随后重试，断言新 Receiver 已成功注册；finally destroy 负责正常注销。
- 最小生产候选修正：Battery Receiver 注册异常时将 `batteryMonitor` 置为 null，避免保留未注册的 Receiver 引用；NetworkCallback 成对注册的既有 catch/rollback 逻辑经故障注入得到覆盖。
- 为故障注入增加两个 package-private 窄测试钩子：Wi-Fi Callback 注册前钩子和 Battery Receiver 平台注册封装。Wi-Fi Callback 仍在原注册方法内直接调用 `ConnectivityManager.registerNetworkCallback()`；未引入新线程、定时器或第三方依赖。
- 最终候选提交 `074e11a36af347622a6ccac9ed5e7458279901fa`，Run `46987199352`（#66）8/8 Jobs 成功；Android `testDebugUnitTest`、Debug APK、`includeDiagnostics=false` Slim Release APK 均通过；Python 619 tests（1 skipped）、Linux/Windows 三节点模拟器、Rescue2 模型、Windows Socket Binding 全部通过。
- Artifact：`app-diagnostic-and-slim-apks`，820,293 bytes，ID `15663451556`。
- 测试边界：Robolectric 注入注册 API 抛异常，验证状态回滚和重试；不代表 Android OEM/真实设备系统服务异常行为已验证。注册与 Service destroy 真正并发交错、Receiver 在平台调用“部分成功后再抛异常”等情况仍未覆盖。
- 当前状态：TS-LC-01/02 隔离候选自动化 CI 已通过；独立审查仍未完成，真机/OEM验证未完成。不得据此宣称生产已修复或同步。


### TS-LC 注册门闩销毁边界收紧（2026-12-03）

- 复核发现候选 `onDestroy()` 先调用 `super.onDestroy()`、随后才关闭 `ServiceRegistrationGate`。为消除销毁入口已开始但注册门闩仍开放的窗口，调整为首先执行 `registrationGate.close()`，然后调用 `super.onDestroy()`，再继续资源清理。
- `ServiceRegistrationGate.close()` 与 `runIfOpen()` 使用同一同步锁；若注册先取得锁，注册动作完成后 close 才能返回；若 close 先取得锁，后续注册入口将被拒绝。该机制不引入新线程、定时器或轮询。
- 调整提交：`296d787a17a8f4b5ee15d8a796ef4d6451dce8fa`。
- Run `46990351406`（#67）8/8 Jobs 全部成功；Android `testDebugUnitTest`、Debug APK、Slim Release APK 均通过；Python、Linux/Windows 三节点模拟器、Rescue2 模型和 Windows Socket Binding 均通过。
- Artifact：`app-diagnostic-and-slim-apks`，820,254 bytes，ID `15664691767`。
- 证据边界：CI证明该顺序调整在现有 Robolectric/构建测试下通过；未证明真实多线程注册-destroy交错、Android平台服务阻塞/异常、OEM行为及现场资源表现。
- 当前状态：TS-LC-01/02隔离候选自动化验证持续通过；独立审查和真机/OEM验证仍未完成。生产仓库代码未修改，禁止将隔离候选描述为生产已修复。


### TS-LC 注册-destroy 并发集成测试首轮结果（2026-12-03）

- 新增测试提交：`77784073164f73392c84598bff3e435eba896b4c`，目标是在实际 `TrackingService.registerNetworkCallback()` 注册流程暂停于第二个平台 Callback 前时，由另一线程触发 Service destroy，验证销毁等待注册门闩释放并最终注销两个 Callback。
- 首轮 Run `46991195711`（#68）Android 测试编译失败：测试类缺少 `assertEquals` 静态导入。该问题仅为测试代码编译错误。
- 补充静态导入提交：`c057b5cddfcef1c8fb4f43d2d6c6423e12693c75`。
- Run `46991777341`（#73）非 Android 7 个 Job 全部成功；Android `testDebugUnitTest` 失败，失败测试为 `serviceDestroyWaitsForInFlightPlatformRegistrationAndThenUnregistersBoth`，断言位置 `TrackingServiceLifecycleTest.java:1373`：销毁线程在100ms等待窗口内已返回，与“注册仍持有门闩时销毁应等待”的预期不符。
- 当前只确认测试断言失败；尚未确认是 Robolectric ServiceController 的线程调用约束、测试屏障接线问题还是候选生命周期实现问题。不得将该失败简单归类为测试假阳性，也不得据此直接修改生产候选逻辑。
- 下一步先检查 destroy 线程捕获的异常和 Robolectric 生命周期调用约束，必要时将平台生命周期销毁调度到主线程，同时保留注册线程并发阻塞；之后重跑 Android 单测和完整 CI。
- 本次并发集成测试尚未通过，因此 TS-LC-01 的真实 Service 注册-destroy 并发覆盖仍未关闭。生产仓库代码未修改。


### TS-LC 注册-destroy 并发集成回归通过（2026-12-03）

- 前一版测试把 `ServiceController.destroy()` 放在后台线程调用；该调用方式不符合本轮 Robolectric 生命周期测试的线程约束，且旧断言在检查销毁线程异常之前就先判断等待结果，诊断信息不足。
- 测试调整：注册仍在独立线程中执行，并在第二个 NetworkCallback 平台注册前由测试钩子阻塞；Robolectric 测试线程本身调用 `controller.destroy()`；独立释放线程延迟约150ms放行注册。测试测量 destroy 调用耗时，验证其等待注册门闩释放后才完成，并断言两个平台 Callback 均已注销。
- 调整提交：`7d8b510c579d9e07ef627ca74c0619e922eef764`。
- CI Run `47008816846`（#74）：8/8 Jobs 全部成功。Python、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型、Windows Socket Binding、Android `:app:testDebugUnitTest`、Debug APK、Slim Release APK（`includeDiagnostics=false`）均通过。
- Artifact：`app-diagnostic-and-slim-apks`，820,289 bytes，ID `15672973545`。
- 本次E3证据证明：在Robolectric中，实际TrackingService注册入口持有门闩并阻塞期间，Service销毁调用等待门闩释放；注册完成后销毁注销两项NetworkCallback。它不等于Android真机系统服务阻塞、OEM调度或热点/网络环境验证。
- 当前状态：TS-LC-01/02隔离候选自动化CI通过；注册-destroy确定性并发回归已通过。独立审查、真机/OEM和现场网络验证仍未完成。生产仓库代码未修改，未获得生产同步授权。
