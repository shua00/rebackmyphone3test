# LAN P2P 仿真缺陷与问题台账（T1—T16）

> 建立日期：2026-11-30  
> 适用分支：`feature/lan-p2p-v2-only`  
> 依据：`docs/LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md`、三节点仿真专题文档、生产追踪矩阵及已记录 CI 证据（T1—T16 快照，主要更新至 2026-12-01）。本台账不是当前全项目风险总表；后续 TS-NET/Stage 0 风险以生产治理总控和当前专题台账为准。  
> 说明：本台账从 T1—T5 第一版台账扩展而来，不代表历史证据已全部补齐。缺失的 Case ID、日志、具体发现时间等均标为待补证；不推测、不补造。状态按已有记录登记，后续可在补齐证据后修订。

## 1. 汇总

| 分类 | 本版登记数 | 当前判断 |
|---|---:|---|
| `PRODUCTION_DEFECT` | 6 | 包含 T1—T16 恢复冷却缺陷、Listener Lease 退避缺陷、分片最终 ACK 恢复缺陷，以及连续 Outbox 恢复失败固定 500ms 唤醒风险；均已按各自条目记录修复与 L2 证据 |
| `MODEL_DEFECT` | 3 | ACK 在途事件路径身份及多收件人状态聚合问题；均已修正并有跨平台 CI 回归证据 |
| `TEST_DEFECT` | 6 | 包括测试时间线、候选缓存、Gate API、Socket 资源构造、T6 ACL 矩阵和 T10 Store 构造器问题；均已修正并按各自证据关闭 |
| `ENVIRONMENT_FAILURE` | 1 | Maven Central HTTP 429 依赖仓库限流 |
| `INCONCLUSIVE` | 1 | Secondary Worker 缺少显式 bounded join；当前证据不足以认定生产缺陷，保留观察 |

> 数量是本台账当前登记条目数，不是对所有历史测试失败的完整计数。多个测试失败若属于同一根因，应关联到同一缺陷 ID；后续发现重复条目需合并。

## 2. 已确认生产缺陷

> 两项生产修复均修改 `app/src/main/java/com/example/devicefinder/LanChatStore.java`；对应 SQLite/Robolectric 回归方法及完整修复 SHA 已列于各缺陷条目。

### LAN-T4-PROD-001 — Peer 恢复后冷却截止时间无法查询

- 状态：VERIFIED
- 主分类：`PRODUCTION_DEFECT`
- 次级标签：`PERSISTENCE`、`RECOVERY`、`SCHEDULING`
- 模块：`LanChatStore` SQLite 恢复调度查询
- 发现阶段：Android Robolectric/SQLite 自动化
- 首次发现日期：2026-11-30（具体首测时间待补）
- 发现证据：CI Run [46339125458](https://github.com/shua00/rebackmyphone3/actions/runs/46339125458)，其中 `peerRecoveryCooldownDeadlineSurvivesStoreRestart` 失败；386 tests 中 1 项失败。
- 根因：Peer 恢复事件将目标 `attempt_count` 清零，但旧 `nextPeerRecoveryEventEligibleAtMs()` 仍要求计数达到自动重试上限，导致刚恢复目标的持久化冷却截止时间无法被调度器查询。
- 修复：固定目标查询改为结合未 ACK 状态、`last_recovery_at_ms` 与 Outbox 可投递状态，不再依赖已被恢复流程清零的计数。
- 修复提交：`ed2c01d74e52c8cf2b2bc31e2e00064b4c4db6ce`（生产代码修复，`LanChatStore.java`）；回归：`peerRecoveryCooldownDeadlineSurvivesStoreRestart`，覆盖 Store 重建、冷却期、再次耗尽及新截止时间。
- 回归：`peerRecoveryCooldownDeadlineSurvivesStoreRestart`，覆盖 Store 关闭重建、恢复后计数清零、冷却期内再次耗尽、截止时间查询及冷却前后恢复行为。
- 验证：Run [46340572203](https://github.com/shua00/rebackmyphone3/actions/runs/46340572203) 对当时最新进度文档 HEAD 全部成功，包含 Python、Windows Socket Binding、Android 变更检测、APK Build、变体标记和上传。
- 真机验证：未执行；不属于本条自动化关闭条件，但相关网络恢复行为仍受整体真机验收边界约束。
- 结论：生产缺陷，已修复并通过生产类自动化回归。

### LAN-T4-PROD-002 — Discovery 恢复后全局冷却截止时间无法查询

- 状态：VERIFIED
- 主分类：`PRODUCTION_DEFECT`
- 次级标签：`PERSISTENCE`、`RECOVERY`、`SCHEDULING`
- 模块：`LanChatStore` Discovery 阶段恢复调度查询
- 发现阶段：Android Robolectric/SQLite 自动化
- 首次发现日期：2026-11-30（具体首测时间待补）
- 根因：Discovery 阶段恢复会将消息级 `retry_attempt_count` 清零，但旧 `nextRecoveryEventEligibleAtMs()` 仍依赖该计数达到上限，导致全局调度无法查询恢复后的冷却截止时间。
- 修复：Discovery 阶段按 `last_event_retry_at_ms`、无固定目标约束和 Outbox 状态查询，不再依赖已清零的重试计数。
- 修复提交：`3c61885609c8ba7b94b9b24b8f810c98c395504c`（生产代码修复，`LanChatStore.java`）；回归：`discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`，覆盖 Store 重建、冷却期、再次耗尽及新截止时间。
- 回归：`discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`；同时扩展 Peer 级/全局查询和 Store 重启后的冷却边界验证。
- 验证：Run [46340572203](https://github.com/shua00/rebackmyphone3/actions/runs/46340572203) 全部成功。此前 Peer 缺陷首轮失败 Run [46339125458](https://github.com/shua00/rebackmyphone3/actions/runs/46339125458) 是发现同类问题的证据；不得误称该 Run 已通过。
- 真机验证：未执行。
- 结论：生产缺陷，已修复并通过生产类自动化回归。


## 2.1 T16 后只读源码审计：Listener 启动失败计数被提前清零

### LAN-POSTT16-PROD-003 — Primary ingress Lease 捕获失败后退避计数失效

- 状态：FIXED_AUTOMATED_REGRESSION_PASSED
- 主分类：PRODUCTION_DEFECT
- 次级标签：LISTENER_LIFECYCLE、LEASE、RETRY_BACKOFF
- 发现方式：2026-12-01 只读源码复核；本条是 T1—T16 基线之后新增的审计发现，不属于 T1—T16 原始两项生产缺陷统计。
- 源码文件：app/src/main/java/com/example/devicefinder/TrackingService.java
- 修复提交：`724bda901c2e4586fa2dcf5b27413dd745c7148a`；修复前审计源码 Blob SHA：`51a731754c57e2af81af8400b17fa549ebed1ea3`
- 修复实现：
  - 新增 `LanChatListenerRetryBackoff`，保留原策略 5 秒首档、3 倍递增、5 分钟封顶。
  - TrackingService 不再在 Socket 发布后清零；仅在精确的 Ingress Context/Lease 捕获成功后调用 `markReady()`。
  - Bind、Lease 捕获和接收循环失败统一计数；主动停止、Service 销毁和网络代际交接不计作重试失败。
  - Beacon 与 Outbox 恢复调度移到 Ingress Lease 验证成功之后。
  - 诊断字段 `udp_bind_fail` 改为读取新的退避组件计数，保持诊断输出兼容。
- 根因：将“Socket 已发布”误当作“Listener 已成功进入可接收状态”，在 Ingress Context/Lease 验证完成前重置失败计数；同时 Lease 捕获失败走通用异常路径，没有纳入统一失败计数。
- 证据边界：当前修复通过 L2 Android 生产类单元测试与构建；不代表已在 Android 平台网络层或所有 OEM 真机复现/验证。
- 建议修复边界（尚未实施）：只有在 Socket 发布、Lease 注册、Ingress Context 捕获且 Listener 进入有效接收状态后，才重置失败计数；所有启动阶段失败统一进入失败计数/退避策略。不得为了修复而增加周期扫描或常驻线程。
- 回归测试：`LanChatListenerRetryBackoffTest` 覆盖首档、连续失败递增、5 分钟上限及成功就绪后重置。
- CI：Run [46470964419](https://github.com/shua00/rebackmyphone3/actions/runs/46470964419)，8/8 Jobs success；Android Build 执行 `gradle testDebugUnitTest assembleDebug` 和 `gradle assembleRelease -PincludeDiagnostics=false`，均成功。
- 结论：生产代码控制流缺陷已修复，并通过 L2 自动化回归；L4/L5 设备证据仍缺失。不得把本次修复外推为所有 Android/OEM 环境均已验证。


### LAN-POSTT16-PROD-004 — 分片 Inbox 已提交且缓存清理后，最终 ACK 丢失无法通过完成探测恢复

- 状态：FIXED_L2_CI_PASSED
- 主分类：`PRODUCTION_DEFECT`
- 次级标签：`FRAGMENT_RECEIVE`、`DURABLE_INBOX`、`FINAL_ACK_RECOVERY`
- 发现方式：2026-12-01 R-05 生产接收链源码审计；非 T1—T16 原始缺陷。
- 修复前源码证据：
  - `TrackingService.java` Blob `663789cf3691a68a03d8c5694a87cf12305eca8b`，第 9258—9271 行：Inbox commit 成功后删除 fragment session，再发送最终 `chat.ack`。
  - `LanChatStore.java` Blob `1e042d78c55cda2ddd0a73a0bc86ac73c5dc7218`，第 1978—2086 行：无 partial session 时收到片段会创建新的 session。
  - `TrackingService.java` 同一修复前 Blob，第 8927—8933 行：发送端在所有 fragment ACK 已确认但 final ACK 未到时，会重发最后一个 fragment 作为 completion probe。
- 触发序列：
  1. 接收端收齐所有片段，完成重组并成功写入 durable Inbox。
  2. 接收端删除 partial fragment session。
  3. 最终 `chat.ack` 因丢包/Socket 路径失效未到达发送端。
  4. 发送端依照既有 selective-repeat 逻辑发送最后一个 fragment completion probe。
  5. 修复前接收端没有检查对应 Inbox 是否已存在，而是为该 message_id 新建只有最后一片的 partial session；片段数量不足，直接返回，不再发送最终 ACK。
- 根因：接收端把“partial session 已清理”误当作“完成探测无需恢复”的前提；没有把 durable Inbox 作为已完成消息的权威幂等状态用于 final ACK 重放。
- 影响：在 Inbox 已可靠提交但最终 ACK 丢失的窗口内，发送端可能反复探测却无法获得最终 ACK，导致发送端 Outbox 长期保持未确认；接收端还会无意义地重建不完整 fragment session。
- 修复提交：`18f05fc5377d6c485f9bf02f0cef424edc6f8322`。
- 修复实现：
  - `LanChatStore.storeIncomingFragment()` 在创建 partial session 前查询同一 receiver/sender/message 的 durable Inbox。
  - 只有 Inbox 的 `created_at_ms`、UTF-8 字节长度和 SHA-256 均与本次已认证 fragment 元数据一致时，返回新状态 `delivered`；消息 ID 相同但正文摘要或创建时间不同则 fail closed 返回 `rejected`。
  - 新增 `LanP2pFragments.matchesBodyDigest()`，避免重复实现摘要逻辑。
  - 新增 `LanChatFragmentReceiveCoordinator`，生产 TrackingService 与 Robolectric 测试共用 fragment 持久化、ACK、重组、Inbox commit、缓存清理和 final ACK 顺序。Socket、Executor、Ingress Lease 所有权仍留在 TrackingService。
  - 对 `delivered` completion probe，重新发送 fragment ACK 和最终 chat ACK，不重新创建 partial session、不重复写 Inbox。
- 新增回归：`LanChatFragmentReceiveCoordinatorTest` 覆盖乱序完整接收、Inbox commit 失败后重试、final ACK 丢失后 completion probe、stale ingress；`LanChatStoreDeliveredFragmentTest` 覆盖已提交 Inbox 的相同摘要识别和冲突拒绝。
- CI：Run [46476367356](https://github.com/shua00/rebackmyphone3/actions/runs/46476367356)，8/8 Jobs success。Android 变更检测、Python validation、Linux/Windows 三节点模拟器、Windows Socket Binding、Rescue2 参考模型 Linux/Windows 均通过；Android `Build APK`、`Label APK variants`、`Upload APK` 均成功。
- 中间 Run 归因：`46475190574` 暴露旧 Python 源码契约测试假设过时；`46475719416` 是 Python-only 检查，Android 因路径过滤跳过，不能作为 Android 验收；`46475971599` 的 Android 测试失败来自测试 fixture 只提供 2 片却声明 601 字节正文（按 300 字节/片需 3 片），属于 TEST_DEFECT，不是生产修复回归失败；将 fixture 调整为恰好 600 字节/2 片后，由 `46476367356` 完成全量必要验证。
- 证据边界：达到 L2（真实 Android 生产代码协调层、SQLite/Robolectric 回归和 Android CI 构建/测试）；同一 Run 还通过 L1/L3 相关模拟器与主机 Socket 检查，但这些不替代 Android 网络平台证据。尚无 L4/L5 设备证据。
- 结论：真实生产缺陷已修复，并通过 L2 自动化回归与完整必要 CI；不得外推为所有 Android/OEM 网络环境均已验证。不得与模型缺陷或环境失败混计。


## 2.2 R-03 认证挑战链可观测性审计（非生产缺陷）

### LAN-OBS-R03-001 — Peer Challenge ACK 拒绝原因与事件关联不足

- 状态：IMPLEMENTED_L2_CI_PASSED / FIELD_EVIDENCE_PENDING
- 主分类：`OBSERVABILITY_GAP`，不计入 `PRODUCTION_DEFECT` 数量。
- 风险关联：`LAN_P2P_SIMULATOR_RISK_GRAPH.md` 的 R-03。
- 发现依据：2026-11-29 现场日志中有 HELLO RX / ACK TX，但未形成可审计的 ACK RX / route verified 完整闭环；该现象本身不证明认证协议存在缺陷。
- 原有安全不变量保留：HELLO/ACK 方向性不能代替挑战响应；ACK 必须关联当前 nonce、挑战 ingress、Socket、Path、Lease/Generation，并满足广播/定向挑战各自的 Peer 与 endpoint 条件；Registry admission 仍是可用路由的必要条件。
- 最小实现：
  - 抽出纯逻辑 `LanPeerChallengeAckPolicy`，生产 `TrackingService` 直接调用；策略只分类既有判定结果，不放宽任何准入条件。
  - 对仍处于 pending 状态的挑战，拒绝日志最多每 nonce 一条，记录短 challenge ID、拒绝原因、Peer/预期 Peer、预期 endpoint、Ingress Path 和 Generation。
  - HELLO TX、挑战超时和 route verified 日志增加可关联的短 challenge ID；route verified 仍只在原有持久化与 Registry admission 成功后记录。
  - 过期/未知 nonce 不产生无限制逐包日志；超时日志用于区分“未收到响应”与“收到但拒绝”。
- 修改文件：`TrackingService.java`、新增 `LanPeerChallengeAckPolicy.java`；新增 `LanPeerChallengeAckPolicyTest.java`；更新 `tests/test_lan_chat_ingress_ownership_contract.py`。
- 代码批次：策略与生产接入提交从 `32e5fc7c72b52fd49d23777aa9f52af43da963e4` 起；挑战超时/发送关联随后补齐；当前验证 HEAD 为 `1df38df4da389c2e7357b4ea55eb82f27d0a0dfb`。
- CI 证据：
  - Run [46512374585](https://github.com/shua00/rebackmyphone3/actions/runs/46512374585)，提交 `ff096739e1f2c75ab5dc58dcdd02a4069d314269`：8/8 Jobs success；Android `Build APK`、`Label APK variants`、`Upload APK` 均成功，Java 策略测试随 Android 单元测试执行。
  - Run [46512453217](https://github.com/shua00/rebackmyphone3/actions/runs/46512453217)，当前 HEAD `1df38df4da389c2e7357b4ea55eb82f27d0a0dfb)：Python validation success，覆盖随后补充的策略拒绝原因源码契约断言；Android 因本次仅修改 Python 测试而按 path filter 跳过。
- 证据边界：达到 L2（真实生产 ACK 判定路径调用的纯策略单测 + Android 构建/单测 CI + Python 源码契约）；未取得 L4 Android 网络平台证据或 L5 OEM 真机证据。不能据此宣称现场热点/VPN/多网卡发现问题已解决。
- 后续：在获准的真实网络验收或已有日志复核中，用 challenge ID 对照两端日志；若仍无法闭环，再按具体拒绝原因审计路径/Lease/Registry，不预先改变认证规则。

## 3. 模型缺陷

### LAN-T2-MODEL-001 — ACK 在途事件未绑定原路径身份

- 状态：FIXED（模型回归与跨平台 CI 已验收）
- 主分类：`MODEL_DEFECT`
- 次级标签：`NETWORK`、`EVENT_IDENTITY`、`PATH_RETIREMENT`
- 现象：模型中的 ACK 在途事件未绑定其原始路径身份；路径退休后，事件仍可能沿已失效路径被投递。
- 根因：事件模型缺少原路径身份关联，无法在路径退休/代际变化时正确判定在途事件是否仍有效。
- 修正：为在途事件补充路径身份约束，并补充模型测试，验证路径退休后旧路径事件不能错误投递。
- 生产代码修复：无；这是模型语义问题，不得计入生产缺陷。
- 该历史条目的精确提交/Case/Run 仍待补证；本台账不补造历史标识。
- 结论：已知模型缺陷，已按项目进度记录修正；在证据补齐前不将本条升级为具备完整追溯证据的 VERIFIED。

## 4. 测试缺陷

### LAN-TST-001 — 多路径时间线未计入发现成本

- 状态：FIXED（具体完整证据待补）
- 主分类：`TEST_DEFECT`
- 现象：测试构造的多路径时间线未把路径发现成本纳入逻辑时间线，导致时间/成本断言前置条件不准确。
- 处理：修正测试时间线构造，并重新验证受影响场景。
- 生产代码修改：无。
- 精确 Case、修正提交和 Run：待补证。

### LAN-TST-002 — 候选缓存测试前置条件构造不正确

- 状态：FIXED（具体完整证据待补）
- 主分类：`TEST_DEFECT`
- 现象：测试没有准确构造候选缓存状态，导致测试前提与目标场景不一致。
- 处理：修正候选缓存前置条件，重新执行受影响测试。
- 生产代码修改：无。
- 精确 Case、修正提交和 Run：待补证。

### LAN-TST-003 — Gate API 返回类型使用错误

- 状态：FIXED
- 主分类：`TEST_DEFECT`
- 现象：测试调用 Gate API 时对返回类型的使用不正确。
- 处理：修正测试调用/断言，使其符合 API 实际返回契约。
- 生产代码修改：无；进度记录中的其他 Gate 接线提交不能与此测试问题混为一谈。
- 关联线索：进度文档记录过 Gate API 调用修正提交 `9822bcc3e2e65fccb2bcd2ea6ca055984c3c84ae`，但需复核该提交是否就是本条对应修正，暂不强行绑定。
- 精确 Case 和 CI Run：待补证。

### LAN-TST-004 — 测试异常处理/资源构造错误

- 状态：FIXED
- 主分类：`TEST_DEFECT`
- 次级标签：`TEST_COMPILATION`、`RESOURCE_LIFECYCLE`
- 现象：T5 测试在 `withPathWrites` 的 Runnable mutation 内调用声明抛出受检 `Exception` 的 `socket()` 辅助方法，造成 Android 单元测试编译失败；测试资源的创建位置也需调整以避免排队 mutation 被拒绝时泄漏 Socket。
- 证据：Run [46347382698](https://github.com/shua00/rebackmyphone3/actions/runs/46347382698) 与 [46347416645](https://github.com/shua00/rebackmyphone3/actions/runs/46347416645) 的 Android 单元测试编译失败；进度文档定位到 `LanChatListenerRuntimeTest.java:772`。
- 修正：将 DatagramSocket 创建移到排队 mutation 外；Socket attach、Runtime Instance 安装和 Lease 发布仍留在 Path Write Gate mutation 内；promotion 被拒绝后显式关闭预创建 Socket。
- 修正提交：`22dcb5c3cd90e2523dfccf1c2faa6937431c98d4`、`40dc350d5656e8eea1ca49ef420aac2fe8d82cf2`。
- 回归验收：Run [46348339155](https://github.com/shua00/rebackmyphone3/actions/runs/46348339155) 全部成功；Python 572 tests、Windows Socket Binding、Android 变更检测、APK Build（含 `testDebugUnitTest` 与 `assembleDebug`）、变体标记及 Artifact 上传均通过。
- 生产代码修改：无。

### LAN-TST-005 — T6 方向性广播 ACL 测试未显式拒绝反向路径

- 状态：FIXED（修正后 CI 待验收）
- 主分类：`TEST_DEFECT`
- 现象：新增的单向发现与热点主机测试只配置了允许方向，未对反向方向显式写入拒绝规则。
- 根因：方向性 ACL API 对未配置的路径对保留旧的同广播域默认行为；测试把“未配置”误当成“拒绝”。
- 处理：在单向发现用例中显式设置反向 allowed=false；热点用例改为对所有 Peer 方向建立完整允许/拒绝矩阵。
- 生产代码修改：无；不属于模拟器生产缺陷或 Android 生产缺陷。
- 发现证据：提交 `b18f31f8ba56fbfd898f5323ff5a32c46de1d81e` 的 CI Run `46414194601`，Linux/Windows 三节点仿真各有 2 项新增测试失败。
- 修正：提交 `2f1d4e2de3f1b01af9b39fe7023228861067e89f` 显式设置反向拒绝，并将热点场景改为完整方向矩阵。
- 回归证据：Run `46414597680` completed/success；Linux/Windows 三节点仿真、完整 Python、Windows Socket Binding、Rescue2 模型双平台、Android Build、变体标记和 Artifact 上传均成功。
- 结论：测试前置条件问题，已修正并通过跨平台专项回归。

## 5. 环境故障

### LAN-ENV-001 — Maven Central HTTP 429 依赖限流

- 状态：RESOLVED_BY_RETRY（历史环境事件）
- 主分类：`ENVIRONMENT_FAILURE`
- 次级标签：`DEPENDENCY_REPOSITORY`、`RATE_LIMIT`
- 现象：CI 从 Maven Central 获取依赖时收到 HTTP 429。
- 证据：进度文档记录 Run [46242251682](https://github.com/shua00/rebackmyphone3/actions/runs/46242251682) 第一次尝试因 HTTP 429 限流失败，第二次尝试成功。
- 处理：重试后成功；未修改生产代码或 CI 配置。
- 结论：外部依赖仓库限流，不是生产缺陷、模型缺陷或测试断言失败。

## 6. 未决观察项

### LAN-OBS-001 — Secondary Worker 缺少显式 bounded join

- 状态：INCONCLUSIVE / 保留观察
- 主分类：`INCONCLUSIVE`
- 现状：Secondary stop 当前采用 revoke → close socket → interrupt worker → compare-remove Instance；Socket close 预期可唤醒阻塞 receive，但 worker finally 的完成属于异步收尾。
- 已有证据：T5 Runtime/Gate 确定性自动化覆盖 Owner、Lease、Instance、角色交接和 Service Destroy 竞争；Run [46348339155](https://github.com/shua00/rebackmyphone3/actions/runs/46348339155) 全部成功。
- 缺失证据：真实 Android Network 绑定、Socket 关闭/端口重绑、Service 回调调度及 OEM 行为尚未真机验证。
- 归因纪律：当前不能证明它是生产缺陷；不得为追求台账闭合而强行定性。
- 后续：在用户明确授权真机验收后观察 worker 退出时延、Socket 释放与端口重绑；如出现可复现超时，再升级为生产缺陷调查。

## 7. 本版统计口径与待补工作

1. 当前明确登记的生产缺陷为 2 项，均有生产 SQLite/Robolectric 回归及对应 CI 验收证据。
2. 模型缺陷 3 项、测试缺陷 6 项、环境故障 1 项、未决观察 1 项，分别统计，不计入生产缺陷数；以本节汇总表为当前登记口径。
3. T1—T5 Python 仿真 572 tests 是测试通过数，不是缺陷数，也不是生产缺陷数。
4. 后续应从 Git 提交、测试报告和 CI 日志补齐模型/测试条目的准确 Case ID、发现提交、修正提交和 Run；不得用当前 HEAD 的绿灯代替历史具体提交证据。
5. 本版不提供“历史所有测试问题总数”或“各类缺陷占比”，因为现存资料不足以证明完整性。
6. 本台账不代表真机验收完成。真机观察项仍以用户明确授权为前提。


## 8. T6/T7/T8 继续维护规则

- 新增拓扑与可靠性场景若发现问题，先区分生产逻辑、模型语义、测试构造和环境故障；不能把模型测试失败直接计入生产缺陷。
- T7 的资源计数属于模型逻辑操作指标；不将其解释为 Android 设备 CPU、RSS、耗电或真实网络流量。
- T8 的 ACK 丢失、热点/VPN 方向恢复和主副路由迁移均为确定性模型场景；真实系统行为仍按真机验收计划独立判定。


## 9. T9 分片可靠性测试问题登记

- T9 首轮新增模型/生产原语测试的失败，必须分别归类为 MODEL_DEFECT、TEST_DEFECT 或 PRODUCTION_DEFECT；不得把 Python 模型正确性替代 Java 生产原语证据。
- 生产分片 ACK bitmap 仍需由现有 LanChatStorePersistenceTest 的 SQLite/Robolectric 用例验证；新增 LanP2pFragmentsTest 只验证生产编码/重组原语，不覆盖真实 UDP Listener、Socket 绑定和设备网络。


## 10. T10 接收端分片 SQLite 适配测试

- 新增测试文件：`app/src/test/java/com/example/devicefinder/LanChatStoreFragmentSessionTest.java`。
- 目标是验证生产 SQLite partial-fragment session 与 T9 模型的持久化假设一致；所有测试均为 Robolectric/SQLite 代码级证据。
- 若出现失败，按生产存储缺陷与测试构造问题分别登记；不把单元测试通过表述为真实进程强杀、断电或网络链路通过。


### LAN-TST-006 — T10 SQLite fragment-session test used a non-existent Store constructor

- 状态：FIXED（CI 已验收）
- 主分类：`TEST_DEFECT`
- 现象：新增 LanChatStoreFragmentSessionTest 最初使用了不存在的二参数 LanChatStore(Context, String) 构造器。
- 根因：测试作者误以为 Store 暴露了数据库名注入构造器；生产类只提供 LanChatStore(Context)，并使用固定 DB_NAME。
- 处理：改用生产公开构造器 LanChatStore(Context)，继续通过既有固定测试数据库名做清理和隔离。
- 生产代码修改：无。
- 发现方式：提交 `3acdd3d70773d3cb0396559d7a4f6a094afea8d3` 后的代码审查，早于 CI 结果；不将其误记为生产缺陷。
- 修正提交：`a64f93024e79825b87129ae6d951cfa16c6dbe63`。
- 失败证据：初始提交 `3acdd3d70773d3cb0396559d7a4f6a094afea8d3` 的 Run `46420173782` 在 Android Build 编译时报构造器参数不匹配；其他非构建任务成功。
- 回归证据：修正提交 Run `46420427947` completed/success，8/8 Job 成功；Android testDebugUnitTest、assembleDebug、APK 标记和 Artifact 上传成功。


### LAN-MD-002 — T11 模型将多收件人 ACK 错误聚合到 message_id

- 状态：FIXED（CI 已验收）
- 主分类：`MODEL_DEFECT`
- 现象：同一 message_id 发送给多个固定收件人时，旧模型使用 message 级 acked/outbox 集合；任一收件人 ACK 后可能让其他收件人的分片恢复被误判为已完成。
- 根因：参考模型未表达生产 LanChatStore 的 (message_id, peer_id) 目标状态主键。
- 修复：增加 outbox_targets、acked_targets、dispatched_targets 作为权威状态；旧 message 级集合仅保留为聚合兼容视图；普通 ACK、分片 ACK、Outbox 恢复和不变量均按目标隔离。
- 新增测试：同一消息向 Peer B/C 发送 10 片，分别丢失不同片段；Sender runtime 重建后分别恢复，验证一个目标完成不会改变另一个目标状态。
- 生产代码修改：无；这是 Python 参考模型缺陷，不是 Android 生产缺陷。
- 修复提交：`12de7117c5d8bc2826ce844aa1a23d7495993c4c`；Run `46422441815` completed/success，8/8 Job 成功，Linux/Windows 三节点专项 53/53。


### LAN-MD-003 — T11 fragment recovery 返回值读取 message 聚合 ACK

- 状态：FIXED（CI 已验收）
- 主分类：`MODEL_DEFECT`
- 现象：Peer B 已 ACK 某 message_id、Peer C 仍未收到最终 ACK 时，C 的 recover_fragmented 可能因 message 级 acked 聚合存在而返回成功。
- 根因：目标级状态已引入，但 recover_fragmented 的结果判断仍读取兼容聚合集合 sender.acked。
- 修复：返回值改为检查 (target_peer_id, message_id) 是否存在于 sender.acked_targets。
- 新增断言：B 已 ACK、C 最终 ACK 丢失时 C 恢复返回 0 且保留 Outbox；C 最终 ACK 到达后才返回 1。
- 生产代码修改：无；仅修正 Python 参考模型。
- 修复提交：`9665e4e24fd28e3dc86c7eba37c3a48701614568`；Run `46423138448` completed/success，8/8 Job 成功，Linux/Windows 三节点专项 53/53。


## 11. T11/T12 多收件人状态模型修复证据

- LAN-MD-002：修复提交 `12de7117c5d8bc2826ce844aa1a23d7495993c4c` 引入目标级 outbox/acked/dispatched 状态；Run `46422441815` 8/8 成功。
- LAN-MD-003：修复提交 `9665e4e24fd28e3dc86c7eba37c3a48701614568` 将分片恢复返回值改为 target-scoped；Run `46423138448` 8/8 成功。
- T12 普通消息目标隔离测试：PR Run `46423810631` completed/success，8/8 Job 成功，Linux/Windows 三节点专项 54/54；已验收。


## 12. T13 固定收件人快照契约

- 模型层要求消息首次发送前冻结固定收件人集合；首次单目标 send 隐式冻结为 singleton。
- 迟到设备不应获得旧 message_id 的 Outbox/dispatch/ACK 状态。
- 快照在 Sender runtime 重建后必须保持不变。
- 新增两项回归：显式多收件人快照在 Sender runtime 重建后拒绝迟到设备；旧单目标 API 首次发送隐式冻结 singleton 并拒绝后续迟到设备。
- 生产代码修改：无；T13 是 Python 模型契约增强，不登记为生产缺陷。
- 修复/实施提交：`119b4756b20667a4d1687290c6e3fc4477c2adad`。
- CI：PR Run `46424785348` completed/success，8/8 Job 成功；Linux/Windows 三节点专项均 56/56，完整 Python、Windows Socket Binding、Rescue2 模型双平台、Android Build、APK 标记和 Artifact 上传均成功。
- Artifact：`app-diagnostic-and-slim-apks`，797,881 bytes。
- 结论：T13 已验收；该契约与产品“消息创建后收件人不可扩张”约束一致，不代表 Android 生产 Outbox 已由本批新增代码修改，也不代表真机通过。


## 14. T14/T15 发现窗口与路由准入核验（未发现新缺陷）

- T14 核验空目标消息只在首次真实广播后的有界发现窗口接纳新验证 Peer；排队阶段 deadline=0 不加入，窗口过期后拒绝迟到 Peer。T14 增加 Python 模型和 Android SQLite/Robolectric 测试。
- T15 通过 SQLite trigger 故障注入验证 `markPeerRouteRegistryAdmitted()` 中 route admission 与 discovery target admission 同事务提交/回滚；失败时两者均回滚，移除故障后重试成功。
- ACK 准入审查：普通 ACK 不得在关闭窗口后创建新 target；广播分片 ACK 的临时 target 仅允许在开放窗口内由首轮分片 ACK 创建，并受 fragment index、端口、消息长度及 64 target 上限约束；后续 fragment ACK 只更新既有 target。
- T14/T15 均未发现新的 PRODUCTION_DEFECT、MODEL_DEFECT 或 TEST_DEFECT；没有修改 Android 生产逻辑，不增加缺陷计数。
- T15 Push/PR Run `46434952057` / `46434965796` 均 8/8 成功，Linux/Windows 57/57，Android 单测与 APK 构建成功。
- 下一步 T16 补齐普通消息 ACK 在开放窗口内创建 target 的正向测试，并验证 ACK 不延长 discovery deadline。


## 15. T16 普通消息 ACK 有界发现窗口准入

- 新增 Android SQLite/Robolectric 测试：`ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline()`。
- 覆盖 deadline=0 时拒绝未知 Peer；开放窗口内 ACK 正向创建 target；重复 ACK 幂等且不产生重复目标；ACK 不延长 deadline；窗口过期后拒绝新 Peer。
- 生产入口审查：`TrackingService.processAuthenticatedLanChatAck()` 在写入 Store 前校验当前 ingress context，并要求 path-scoped authenticated route 或受限的单 Listener persisted-send-endpoint 证据；不可信来源在 Store 持久化前拒绝。
- 本批未发现生产、模型或测试缺陷；只新增必要的 Android 持久化测试，没有修改生产代码，也没有增加 Python 三节点场景。
- Push Run `46437440435` completed/success，8/8 Job 成功；Linux/Windows 三节点、完整 Python、Windows Socket Binding、Rescue2 模型双平台和 Android Build 均成功。
- 结论：T16 已完成。下一步为 T1—T16 有针对性的系统回归；不扩大场景数量，不把 CI 通过表述为真机通过。


## 16. R-04 连续 Outbox 恢复失败的固定间隔唤醒风险（2026-12-01）

### LAN-POSTT16-PROD-005 — 持续恢复失败时固定 500ms 重试可能形成资源放大循环

- 状态：FIXED_L2_CI_PASSED
- 主分类：`PRODUCTION_DEFECT`
- 次级标签：`OUTBOX_RECOVERY`、`RETRY_BACKOFF`、`RESOURCE_BUDGET`
- 风险关联：`LAN_P2P_SIMULATOR_RISK_GRAPH.md` 的 R-04（连续失败恢复唤醒子风险）。
- 发现方式：2026-12-01 只读源码审计；属于 T1—T16 基线后的生产风险审计，不计入 T1—T16 原始缺陷统计。
- 触发条件：LAN 路径仍可用，但 SQLite 持久化读取持续失败、恢复批处理异常或执行队列持续拒绝任务；旧逻辑每次失败后固定等待 500ms 再唤醒恢复。
- 潜在影响：持续异常时约每秒两次触发恢复尝试，增加 CPU、SQLite 和日志压力。此风险不同于无 LAN 路径时的周期扫描；原有无路径停止/事件驱动约束仍然保留。
- 已有防护：`lanChatRetryInFlight` 单飞、恢复事件合并、Peer 级事件、每批有界处理、无路径时不持续重试及 retry budget。此次修复补足的是“路径仍可用但恢复持续失败”的失败间隔上界。
- 修复前最小反例：恢复任务在可用路径上执行；每批因持久化/批处理/队列异常失败；失败回调固定安排 500ms 后再次恢复；异常持续存在时重复上述序列。
- 修复提交：
  - 生产实现：`fd4d0be54409260810ee802bc0564414c72cded2`。
  - Java 饱和输入回归：`0c4da120dc774e931cdffa66ee67e118c5ae9f47`。
  - Python 源码契约修正：`4bef12fe62933472a1fb85e57c3b4b4c679448e2`。
- 修复实现：连续失败采用有界指数退避：500ms、1s、2s、4s、8s、16s、32s，之后封顶 60s；增加单个 pending failure wake 合并标志；每个批次开始记录失败计数快照，只有批次成功且期间没有更新的失败计数时才通过 CAS 清零，避免并发失败被成功批次错误覆盖。Scheduler 不可用时保留 Handler fallback；Service 销毁时清理 pending 标志与计数。
- 回归测试：`LanChatRetryPolicyTest` 覆盖各退避档位、60s 上限及 `Integer.MAX_VALUE` 饱和输入；Python 源码契约检查覆盖 pending wake 合并、失败计数、退避计算、fallback、清理和仅成功批次重置计数。
- CI 证据：
  - Run [46515546603](https://github.com/shua00/rebackmyphone3/actions/runs/46515546603)，HEAD `0c4da120dc774e931cdffa66ee67e118c5ae9f47`，8/8 Jobs success。
  - Android `Build APK`、`Label APK variants`、`Upload APK` 全部成功；Java 单测随 Android build 执行。
  - Python validation、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 诊断参考模型、Windows Socket Binding、Android 变更检测均成功。
  - 中间 Run [46515256125](https://github.com/shua00/rebackmyphone3/actions/runs/46515256125) 的失败来自旧 Python 源码契约仍要求固定 delay 直接传给 Handler；属于测试契约过时，不是 Java 生产代码失败。随后 Python 契约更新 Run [46515414902](https://github.com/shua00/rebackmyphone3/actions/runs/46515414902) 成功，但该 Python-only Run 的 Android job 按路径过滤跳过；Android 生产代码的完整验证以最终 Run [46515546603](https://github.com/shua00/rebackmyphone3/actions/runs/46515546603) 为准。
- 证据边界：达到 L2（真实 Java RetryPolicy、TrackingService 生产接线、Android 单测和 APK 构建）；同一 CI 另有 L1/L3 相关模型与主机 Socket 检查。尚无 L4 Android 平台网络或 L5 OEM 设备资源测量。
- 结论：连续失败的固定 500ms 恢复唤醒风险已修复并通过完整必要 CI。此结论不等于所有 Outbox 调度事件风暴、真实设备 CPU/电量成本或现场网络异常均已校准；这些仍按 R-04 的剩余范围观察。


## 17. R-08 多目标投递、收件人生命周期与 ACK/dispatch 竞态（2026-12-01）

- 初始只读审计基线：`2a874df5ddc7324139c77d31b3f88841a89c097b`；修正前代码基线：`5e050e9aca1434efa356fa342f93067b3ab9aa2e`。
- 本轮生产修正：`5baecd3c4367eb48bf0977cfaba063a06359bcb8`；Android Store 回归更新：`b730b1c5b41fee25202d0855330772d3a8b34f31`。
- 变更范围仅 `LanChatStore.java` 与 `LanChatStorePersistenceTest.java`；没有改动 `TrackingService` 的 Socket/Lease/Executor 资源所有权，也没有启动真机验收。

### 已有目标级不变量

Android `LanChatStorePersistenceTest` 已覆盖固定目标快照重启持久化、离线无 endpoint 目标保留、逐目标 ACK/重试预算、Peer-scoped recovery、分片 ACK bitmap 隔离与持久化、并发 Inbox 去重。它们是 L2 SQLite/Robolectric 证据，不等于真实多 Android 群聊。

### 空目标发现窗口：修正路由准入与消息收件人准入混用

原实现的 `markPeerRouteRegistryAdmitted()` 在成功标记路由后，还调用 `addDiscoveryPeerToOpenMessages()`，把新 Peer 插入所有仍开放的空目标消息。这个动作只证明 Peer 路由已进入 Registry，并不证明该 Peer 收到某一条特定消息，因此会让路由后来出现的设备成为旧消息的重试收件人。

本轮已删除 `addDiscoveryPeerToOpenMessages()`，`markPeerRouteRegistryAdmitted()` 现在只更新与 Peer、endpoint、Path Fingerprint、Listener Generation、Service Instance 完全匹配的路由准入提示，不再改变任何 Outbox target。路由认证和消息收件人准入由此分离。

空目标消息仍保留首次实际广播打开的有界发现窗口；窗口内只有消息级 ACK 路径可创建 message-scoped target：普通 authenticated `chat.ack`，以及长消息首轮 authenticated fragment ACK。窗口关闭后拒绝迟到 ACK/fragment ACK。这里的 ACK 是针对 message ID 的接收证据，不再把单纯 route admission 当成收件人证据。后续新消息仍可使用已验证路由形成自己的目标快照。

新增/调整 Android 回归：
- `verifiedPeerRouteAdmissionDoesNotJoinAnAlreadyBroadcastMessage`：路由准入成功后旧消息 target 仍为空；同一 Peer 对该消息提交 ACK 后才创建 ACKed target。
- `firstDiscoveryWindowSurvivesReopenWithoutRouteBasedRecipientAdmission`：发现窗口 deadline 在 Store 重开后保持不变，且路由信息本身不会填充 target；窗口到期后结算为 `waiting_peers`。
- `ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline`、`broadcastFragmentAckAdmissionIsBoundedAndCannotReopenFrozenMessages` 保留消息级 ACK/fragment ACK 的有界准入保护。

**剩余语义边界**：空目标消息仍允许首次广播后的发现窗口内，通过该消息自身的 authenticated ACK/fragment ACK 识别实际接收者。若“发送时冻结”被解释为严格禁止任何首次广播之后才收到重试广播的 Peer 成为目标，则还需把首个广播 flight 与后续重试区分开，并设计消息级 flight/challenge 证据；本轮没有声称已解决这一更强语义，也没有贸然关闭首次发现和恢复能力。

### ACK 与 UDP dispatch 窄竞态

`markAttempt()` 的 SQLite 事务提交 attempt reservation 后，`TrackingService` 才执行最后 Path/Route 检查并调用 UDP send。独立 ACK 处理可能在两者之间把目标置为 ACKed；发送线程没有在 datagram 前重新检查 target ACK 状态，因此可能额外发送一个冗余数据报。该竞态不会把 Peer A 的 ACK 应用到 Peer B；Inbox 幂等保护重复显示。

分类：`BOUNDED_REDUNDANT_SEND_RACE / TEST_GAP`，不是已证实消息丢失或跨目标污染。暂不增加跨 ACK/Socket 的新锁或把 SQLite 写事务跨越 UDP send；这类改动可能扩大锁范围或阻塞接收线程。后续若要补证，应把生产 dispatch 逻辑抽出可控 seam，用 barrier 精确暂停在 attempt commit 与 datagram send 之间，注入 ACK 并断言额外发送行为。不能用纯压力循环替代确定性时序测试。

### CI 与证据边界

- 本轮代码提交的 GitHub workflow 查询未返回关联 PR workflow run，commit status 也没有 check records；因此 **CI 尚未验证**，不能将本轮修正标记为通过。需要下一次 PR synchronize/CI 运行后核验 Android 单测、APK build 及必要 Python/模拟器 jobs。
- 当前 Store 不变量保留 L2 历史证据；本轮新增测试代码尚未获得新的 L2 CI 结果。没有 L4 Android 平台网络证据或 L5 OEM 真机证据。
- 多 Android 群聊、成员离开/显式移除、真实网络分区、部分送达 UI 与设备资源成本仍未验收；真机验收继续暂停。

### 当前结论

- 路由准入不再能单独扩张旧消息目标：生产代码与回归已提交，CI 待验证。
- 消息级 ACK/fragment ACK 仍提供首次发现窗口内的消息特定收件人证据；更强的“只允许首个广播 flight 的成员”语义尚未实现。
- ACK/dispatch 窄竞态保留为有界冗余发送与确定性测试缺口，暂不扩大生产改动。

## 18. R-08 跨端收件人准入与 ACK/dispatch 窄竞态补证（2026-12-01）

- 在 Android 修正 route admission 隐式扩张 target 后，继续沿同一调用链检查 Python 三个端点。发现 rescue2.py、chat.py、server2.py 的 Peer recovery 仍导入并调用 add_discovery_targets_for_peer()，会在路由发现时把新 Peer 加入所有开放的空目标消息。
- 已统一修正：三个 Python 服务的 _resume_pending_v2_for_peer() 不再因路由发现调用该 helper，且不再导入它。lan_p2p_core.add_discovery_targets_for_peer() 暂保留为兼容 shim，只结算已过期发现窗口并返回 0，不再插入 Outbox target。消息级 acknowledge_outgoing_message() 和分片 ACK 路径仍负责 message-scoped recipient evidence。
- Python 回归已调整：Peer 在首次 dispatch 前发现不打开窗口；窗口打开后 route presence 仍不创建 target；只有针对该 message ID 的 authenticated ACK 才能建立 ACKed target。过期窗口仍终结为 waiting_peers。
- Android 源码契约断言已同步为 markPeerRouteRegistryAdmitted() 不写 lan_outbox_targets，且 addDiscoveryPeerToOpenMessages 已不存在。
- CI：初始旧契约失败已定位为 4 项 Python 断言过时（仍要求旧 helper 存在/被调用）；修正后 Run 46525181109 完整通过 Python validation、Linux/Windows 三节点模拟器、Windows Socket Binding、Linux/Windows Rescue2 reference model。该 Run 的 APK job 按路径过滤跳过，因为该提交没有 Android 路径变更；后续 Android 测试提交将触发 APK build。

### ACK 与 UDP dispatch 窄竞态：确定性屏障测试

- TrackingService 当前先调用 store.markAttempt() 提交 attempt reservation，再调用 sendLanUdpPacket()；期间 ACK control path 可独立提交 store.acknowledge()。发送路径在这两步之间没有重新读取目标 ACK 状态。
- 新增 Android Store 并发回归 ackCommittedAfterAttemptReservationMayStillAllowAlreadyReservedDatagram：sender thread 提交 attempt 后由 CountDownLatch 暂停；测试线程提交 delayed ACK；随后放行发送并记录一个短消息 datagram。断言 Outbox target 已是 acked，但该次已预留发送仍发生。该测试以确定性屏障复现当前有界冗余发送，不依赖随机压力。
- 新增 Python 源码契约，确认生产 TrackingService 的 reservation-before-send 顺序，并要求上述屏障回归存在。该测试明确记录当前行为，不伪称已经修复。
- 范围：短消息路径的单个已预留 datagram。分片路径按当前 8-fragment flight 执行，竞态期间可能多发一个 flight 内尚未发送的分片；本轮测试不把短消息结果外推为分片路径上界。
- 分类：BOUNDED_REDUNDANT_SEND_RACE / DETERMINISTIC_REPRODUCED_L2_PENDING_CI。当前没有证据表明该竞态造成跨 Peer ACK 污染或 durable message loss。暂不引入跨 Socket/ACK 的锁，也不把 SQLite transaction 延伸到 UDP send。
- 下一步如要修复，应先比较 per-target dispatch gate 与 ACK admission gate 的锁范围、DatagramSocket.send 延迟和控制线程阻塞风险；本轮先建立可复现证据，不扩大生产改动。

## 19. R-08 ACK/dispatch 目标级协调修复（2026-12-01）

- 分类：`PRODUCTION_DEFECT / BOUNDED_REDUNDANT_SEND_RACE`。
- 状态：`FIXED_L2_COORDINATOR_CI_PASSED`。
- 发现边界：`LanChatStore.markAttempt()` 提交 attempt reservation 后，发送线程与独立 ACK executor 之间存在窄窗口；ACK 可先将目标置为 acked，而已预留的发送仍继续执行，产生一个不必要的数据报。没有证据表明该竞态造成跨 Peer ACK 污染或 durable message loss。
- 生产修复：
  - 新增 `LanChatTargetDispatchGate`，按 `(messageId, peerId)` 建立公平锁；只保留正在等待/执行的 entry，退出后按引用计数回收。
  - 新增 `LanChatTargetDispatchCoordinator`，将最终目标状态复核与单个数据报发送置于同一目标锁内；ACK 持久化也使用相同锁。不同 Peer 仍可并行。
  - `TrackingService` 的固定目标普通单播、长消息分片、完成探测、备用路径发送和 ACK 驱动续传均经过统一 dispatch seam；Peer HELLO/Beacon、Peer ACK、接收侧 Chat ACK 回复等控制报文不纳入消息目标锁。
  - 普通最终 ACK、已有目标的 fragment ACK，以及首次广播 fragment ACK 创建临时目标的写入，均在相同 `(messageId, peerId)` 锁下执行。
  - `LanChatStore.isTargetAcked()` 与 `isTargetFragmentAcked()` 对目标缺失、位图缺失/格式错误或读取异常 fail closed；最终 ACK 检查始终优先。已确认的单个 fragment 只阻止该 fragment 重发，不阻止其他 fragment；完成探测可绕过 fragment bitmap 检查，但不能绕过最终 ACK 检查。
  - SQLite 事务没有跨越 UDP send；目标锁只覆盖一次数据报，不锁住整个 8-fragment flight，也不替代原 Path Generation/Resource Lease Dispatch Gate。
- 修改文件：`LanChatTargetDispatchGate.java`、`LanChatTargetDispatchCoordinator.java`、`LanChatStore.java`、`TrackingService.java`；对应 Java 单测及 Python 源码契约测试。
- 关键提交：生产接线 `c419c0ee37a8f474759af50d193318788af993a0`；Python 源码契约更新 `506a944fbae28d61e453c23c56e3a68293d6ea34`、`49c37735b38d72c49df7d79aaf579497b300f8a7`；补充边界测试与最终验证 HEAD `635148617660b14318c3abf0befa7f4265c130db`。
- 回归测试 `LanChatTargetDispatchCoordinatorTest`：
  - `finalAckSuppressesTheProductionDispatchSeam`；
  - `ackWaitsForOnlyCurrentDatagramThenBlocksNext`（CountDownLatch 固定数据报在途窗口，确认 ACK 排队并在当前数据报完成后生效）；
  - `fragmentAckSkipsOnlyThatFragmentAndAllowsCompletionProbe`；
  - `finalAckStillBlocksCompletionProbe`；
  - `unreadableFragmentStateFailsClosedForThatFragment`；
  - `unrelatedTargetsRemainIndependent`。
- CI：Run [46536308733](https://github.com/shua00/rebackmyphone3/actions/runs/46536308733)，最终 HEAD `635148617660b14318c3abf0befa7f4265c130db`，8/8 Jobs success。Python validation、Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型和 Android Build 全部通过。Android 日志确认 `testDebugUnitTest`、`assembleDebug`、`assembleRelease -PincludeDiagnostics=false` 成功；诊断 Debug APK 与精简 Release APK 已上传。Artifact `app-diagnostic-and-slim-apks`，813,936 bytes，SHA-256 `2ec1f48957c9c8f0229af4dc6b07454b43ff34b74671979a7e2f6a8c7250c21a`。
- 中间失败归因：Run `46535548809`、`46535869386` 暴露 Python 源码契约仍匹配旧的直接 `sendLanUdpPacket()` 调用；更新测试以检查生产 coordinator seam 后，Run `46536046540` 的 Python validation 通过。最终完整证据以 Run `46536308733` 为准；没有删除或跳过失败测试。
- 证据边界：达到 L2（生产 TrackingService 调用的协调器 seam、确定性并发单测、Android testDebugUnitTest 与 APK 构建）。协调器测试使用可控状态读接口，不是对真实 TrackingService + DatagramSocket 的端到端网络注入；新增 Store SQL 只读查询尚需更直接的 SQLite/Robolectric 专项验证。没有 L4 Android 网络平台证据或 L5 多 OEM 真机证据。
- Store fail-closed 查询的 SQLite/Robolectric 测试已补：`targetDispatchStateQueriesTrackFinalAndFragmentAcks`、`targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows`。Run [46537380201](https://github.com/shua00/rebackmyphone3/actions/runs/46537380201) 在新 HEAD `c6ae8dc2a60fb7488ef1879c78f6d686d8c223c5` 上 8/8 Jobs success，Android `testDebugUnitTest`、Debug/精简 Release APK 及上传均成功。后续仍需验证多目标长消息 ACK 交错和空目标发现窗口的更强冻结语义；真机验收继续暂停。


### R-08 Store 查询边界补证（2026-12-01）

- 新增 SQLite/Robolectric 测试 `targetDispatchStateQueriesTrackFinalAndFragmentAcks`：pending target 可发送；fragment ACK 只确认对应 bit；最终 ACK 后目标与所有分片均视为不可发送。
- 新增 `targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows`：目标不存在、fragment bitmap 格式错误、目标表读取失败均拒绝 dispatch。
- 完整 CI Run [46537380201](https://github.com/shua00/rebackmyphone3/actions/runs/46537380201)，HEAD `c6ae8dc2a60fb7488ef1879c78f6d686d8c223c5`，8/8 Jobs success；Android `testDebugUnitTest`、`assembleDebug`、`assembleRelease -PincludeDiagnostics=false` 成功，APK 上传成功。Artifact ID `15435535877`，813,921 bytes。
- 状态：`STORE_QUERY_L2_REGRESSION_PASSED`。该测试证明 Store 查询的 SQLite/Robolectric 边界，不代表真实 UDP 网络端到端或真机验收。


### R-08 多目标长消息 ACK 交错补证（2026-12-01）

- 新增 Android SQLite/Robolectric + 生产协调器联合测试：`perTargetCoordinatorKeepsLongMessageFragmentAcksIsolatedAcrossPeers`。
- 场景：同一 message ID 有 Peer A/B 两个固定目标，每个目标初始化 10 片 bitmap；Peer A 的 fragment 0 正在发送时，A 的 fragment ACK 排队；Peer B 的 fragment 0 仍能独立 dispatch；释放 A 的数据报后，A 的 fragment ACK 提交，A 的 fragment 0 后续重发被阻止、fragment 1 可继续；A 的 final ACK 不阻止 B 的 fragment 1。
- 测试同时断言 A 的 final ACK 阻止 completion probe，且 A/B 各自数据报计数独立。
- 中间 Run `46538150170` 因测试末尾断言误用 messageId/peerId 参数顺序而失败；已修正断言，未修改生产代码。最终 Run [46538201678](https://github.com/shua00/rebackmyphone3/actions/runs/46538201678) 对 HEAD `02f8f013a8d4c3b402e8b3ce087b88ba0a1437fb` 8/8 Jobs success，Android `testDebugUnitTest`、Debug/精简 Release APK 与 Artifact 上传均成功。
- Artifact `app-diagnostic-and-slim-apks`，813,962 bytes，ID `15435293681`。
- 证据边界：该测试是 SQLite/Robolectric + coordinator 联合时序测试，覆盖目标隔离与分片 ACK 交错；不是真实 TrackingService UDP Socket 注入，也未覆盖真实 8 片窗口中所有 ACK 排列。L4/L5 仍未验证。


### R-08 八片 flight 内 ACK 交错与选择性重传补证（2026-12-01）

- 新增 SQLite/Robolectric + 生产协调器测试：`eightFragmentFlightInterleavesAcksAndSelectivelyResendsOnlyMissingParts`。
- 先发送 0..7 首轮 flight；在发送中分别确认 fragment 2 和 7；重试同一窗口时仅 0、1、3、4、5、6 六片允许发送，已确认的 2、7 被跳过。
- 将 0..9 bitmap 全部确认后，final chat.ack 尚未到达时 completion probe 仍可发送；最终 ACK 提交后 completion probe 被阻止。
- CI Run [46538930829](https://github.com/shua00/rebackmyphone3/actions/runs/46538930829)，HEAD `6f54a4317756d304deba61912012fd8bbcc69bb7`，8/8 Jobs success。Android `testDebugUnitTest`、Debug/精简 Release APK 和上传成功。Artifact `app-diagnostic-and-slim-apks`，813,853 bytes，ID `15435587092`。
- 证据边界：这是 SQLite/Robolectric + 生产 coordinator 的确定性选择性重传测试；不等于真实 UDP 丢包/乱序注入或真机验收。


### R-08 生产目标 dispatch seam + 真实 UDP loopback 集成证据（2026-12-01）

- 提取极薄生产类 `LanChatTargetDatagramDispatcher`：统一承载目标级 ACK 状态检查/数据报发送回调，以及 ACK mutation 的同目标互斥入口；不接管 SQLite、Socket、Path Generation、重试策略或线程。
- `TrackingService.dispatchLanChatTargetPacket()` 现委托给该 dispatcher；回调仍调用原 `sendLanUdpPacket(context, packet, kind)`，所以生产路径继续保留 `LanChatDispatchContext` 与既有 `LanDispatchGate/LanPathLifecycle`。ACK mutation 也委托到同一个 dispatcher 的 `runExclusive()`。
- 新增 `LanChatTargetDatagramDispatcherTest.realLoopbackDatagramIsSerializedWithAckAndIsolatedPerPeer`：真实 `DatagramSocket` loopback + SQLite/Robolectric + 生产 dispatcher；Peer A 首个数据报发送回调持有目标门闩时，A 的 ACK 确实排队；Peer B 在 A 仍被阻塞时通过独立门闩发送；放行 A 后 ACK 落账；后续 A 发送被抑制；接收端只收到 A 首包与 B 首包，没有收到 A 的重发包。
- 测试路由元数据使用协议允许的 8888 端口，实际 loopback 接收 Socket 仍绑定随机临时端口，避免占用应用监听端口；数据库清理使用生产数据库名 `lan_p2p_delivery.db`。
- CI 过程如实记录：Run [46543013184](https://github.com/shua00/rebackmyphone3/actions/runs/46543013184) 首轮失败；Run [46543397752](https://github.com/shua00/rebackmyphone3/actions/runs/46543397752) 修正 DB 清理名后仍失败，根因是测试夹具将临时 UDP 端口写入路由元数据，生产 Store 按协议端口白名单拒绝建立 target，fail-closed 行为正确；Run [46543929483](https://github.com/shua00/rebackmyphone3/actions/runs/46543929483) 修正路由夹具后 8/8 Jobs success。
- 最终代码提交 `d40a7c6779921b98be6b9da0d55d3fda95353081`；Artifact `app-diagnostic-and-slim-apks`，814,591 bytes，ID `15438231484`。
- 证据边界：当前达到 L2 真实 UDP loopback + SQLite/Robolectric + 生产目标 dispatcher；测试没有实例化真实 `TrackingService`，也没有经过真实 `LanChatDispatchContext.dispatch()` / `LanDispatchGate` / `LanPathLifecycle`，更不代表 Wi-Fi/热点/多路由或 OEM 真机验收。R-08 继续 OPEN。


### R-08 loopback 测试增加真实 Path Lease / Path Gate 授权（2026-12-01）

- 在既有 `LanChatTargetDatagramDispatcherTest.realLoopbackDatagramIsSerializedWithAckAndIsolatedPerPeer` 中，真实 UDP 发送 callback 进一步经过 `LanChatDispatchContext.dispatch()` 和 `LanDispatchGate`；测试构造真实 `LanChatListenerRuntime.Lease`、`LanPathVersion`、`LanPathResourceOwner` 与 `LanPathLifecycle`，Socket 实际向 loopback receiver 发包。
- 因此该测试现在同时覆盖：SQLite 目标状态、生产目标 dispatcher、同目标 ACK 等待/落账、跨 Peer 独立并发、真实 UDP 数据报抵达，以及实际 Path Lease / Path Gate 授权。
- 不覆盖：真实 `TrackingService` 实例与其私有 `sendLanUdpPacket()` wrapper 的执行；也不覆盖 Android Wi-Fi/热点、物理网卡变化、丢包/乱序/Socket close 或真实多路径 OEM 行为。
- 代码提交 `db956549ceb1921f570621eeb668e9752278c8f7`；CI Run [46544902240](https://github.com/shua00/rebackmyphone3/actions/runs/46544902240)，8/8 Jobs success；Debug 单测、Debug/精简 Release APK、变体标记及上传成功。Artifact 814,824 bytes，ID `15437912998`。
- 证据等级仍为 L2 集成证据，但已包含真实 Path Context / Path Gate 授权；R-08 继续 OPEN，不能当作真实 LAN 或真机验收。


### R-08 提取并测试生产 Path Datagram Sender（2026-12-01）

- 将 `TrackingService.sendLanUdpPacket()` 中实际路径授权与 `DatagramSocket.send()` 提取为 `LanChatPathDatagramSender`；该类持有既有 `LanDispatchGate` / `LanPathLifecycle` 引用，但不拥有 Socket、Lease、Service、线程或 retry。
- `TrackingService.sendLanUdpPacket()` 保留输入预检查、发送耗时和日志，实际数据报动作委托给 `lanChatPathDatagramSender.send(dispatchContext, packet)`。
- loopback 集成测试调用同一个生产 `LanChatPathDatagramSender`，不再在测试中手写/复制 `LanChatDispatchContext.dispatch()`；它与 `LanChatTargetDatagramDispatcher`、真实 `LanChatStore`、真实 UDP Socket、Path Lease / Path Gate 在同一测试时序中组合。
- CI Run [46545875291](https://github.com/shua00/rebackmyphone3/actions/runs/46545875291) 因 3 条 Python 源码契约仍检查旧方法体位置而失败（Android Build 被跳过），不是运行时测试失败；已更新契约，检查 Service 委托、Path Sender 的 Context/Path Gate/Socket send，以及测试调用同一 helper。
- 修正后提交 `324ce9d95533271cadc70cde6841edd58d607e68`；CI Run [46546196901](https://github.com/shua00/rebackmyphone3/actions/runs/46546196901)，8/8 Jobs success；Android 单测、Debug/精简 Release APK、变体标记和上传成功。Artifact 815,114 bytes，ID `15438663045`。
- 证据边界：测试调用的是 TrackingService 实际使用的 Path Datagram Sender 类，但没有实例化完整 `TrackingService` 或执行其私有 logging wrapper；真实 Wi-Fi/热点/物理路径切换、丢包/乱序/Socket close 仍未覆盖。R-08 继续 OPEN。


### R-08 Path Lease 失效后真实 UDP 数据报抑制（2026-12-01）

- 在 `LanChatTargetDatagramDispatcherTest.realLoopbackDatagramIsSerializedWithAckAndIsolatedPerPeer` 继续增加路径撤销场景：先通过真实 Path Sender 发出 A/B 两个 loopback 数据报；随后在 `LanDispatchGate.withPathWrite()` 内 revoke `LanPathResourceOwner` 并移除对应 `LanChatListenerRuntime.Lease`；再通过目标 dispatcher + 同一个生产 `LanChatPathDatagramSender` 尝试向仍 pending 的 Peer B 发送。
- 生产 Path Sender 因 captured context 已失效抛出 `SocketException`，接收端未收到第三个数据报。该断言覆盖“目标状态仍允许发送，但 Path Lease 已撤销时，Path Gate 必须阻止真实 UDP 发包”。
- CI Run [46546941058](https://github.com/shua00/rebackmyphone3/actions/runs/46546941058)，8/8 Jobs success；Android 单测、Debug/精简 Release APK、变体标记与上传成功。Artifact 815,155 bytes，ID `15439595433`。
- 证据等级仍为 L2 loopback 集成；覆盖 ResourceOwner revoke / Lease remove 后的 stale-context 拒绝，不等同于物理网络切换或真实 Socket close/丢包/乱序。R-08 继续 OPEN。

## 2026-12-01 R-08：Socket close / Path Generation replacement loopback

- [x] 新增 `socketClosedWhileTargetDispatchIsHeldFailsWithoutReportingSuccess`：目标级 dispatch 持锁期间关闭真实 loopback sender Socket，验证生产 `LanChatPathDatagramSender.send()` 抛出 `SocketException`，不报告成功、不产生接收数据报、不误改 ACK 状态。
- [x] 新增 `oldContextCannotBorrowReplacementLeaseAfterPathGenerationChanges`：通过真实 `LanDispatchGate.withPathWrite()` 撤销旧 ResourceOwner、移除旧 Lease、退休并重建同一逻辑 Path；验证 Generation 前进、旧 Context 仍 stale、旧 Context 无法借用新 Lease，而新 Context 可以完成 loopback UDP。
- [x] 两项测试复用 `LanChatTargetDatagramDispatcher`、`LanChatPathDatagramSender`、`LanChatDispatchContext`、`LanDispatchGate`、`LanPathLifecycle` 和真实 DatagramSocket；未改生产代码、未实例化整个 TrackingService、未引入新的授权抽象。
- [x] 测试编译修正：`withPathWrite()` 返回 void；断言改为既有 API。修正提交 `0fdd1c8b189db12c65424fc4f0d5e6096d94ddd4`。
- [x] CI Run [46549826826](https://github.com/shua00/rebackmyphone3/actions/runs/46549826826)：8/8 Jobs success；Android Build、APK variant labeling、Artifact upload 全部成功。Artifact `app-diagnostic-and-slim-apks`，ID `15441405319`，815,109 bytes，SHA-256 `78957a2a248f3a29c1ae97f41fff27fe8211d2eaaff860dc8b348768f34732fe`。
- 证据等级：L2（Android 单测/CI 中的真实 UDP loopback + 生产目标 dispatch 与 Path Sender + Path Lease/Generation/Lifecycle）。不等于真实 LAN/Wi-Fi/热点/VPN/OEM 网络验收，也不覆盖物理网络丢包/乱序。
- 未覆盖边界：完整 TrackingService 实例及真实服务销毁/网络回调时序尚未集成验证；不因本轮测试通过而关闭 R-08。真机验收继续暂停。


### R-06 TrackingService Secondary Listener 销毁边界（2026-12-01）

- 新增测试提交：`54b801c0cab5c2dd053de92d38961ede1193e150`，测试名 `destroyRevokesAndStopsSecondaryListenerWorker`；只修改 `TrackingServiceLifecycleTest.java`，未改生产代码。
- 测试通过 Robolectric 创建真实 `TrackingService` 并执行 `controller.destroy()`，验证 Secondary Listener 的 Owner 撤销、Socket 关闭、Runtime Instance/Lease 移除、Worker 收到 interrupt 并退出。
- CI Run [46552854642](https://github.com/shua00/rebackmyphone3/actions/runs/46552854642) 8/8 Jobs success；`:app:testDebugUnitTest`、Debug APK、`includeDiagnostics=false` Release APK 均成功；Artifact ID `15442885277`，上传包 815,109 bytes。
- 证据等级 L2（Robolectric Service lifecycle + 受控 Worker/真实 DatagramSocket）。Worker 是可控替身，不是完整真实 Secondary receive loop；不能据此声称覆盖数据报处理中的所有退出交错。
- 源码审计：`onDestroy()` 先关闭 Service Epoch 并撤销 Path Owner，再关闭 Secondary Socket、interrupt Worker、移除 Runtime Instance，然后 shutdown 通信 Executor；Store 在已接受的 Executor 任务全部终止后关闭。Secondary Worker 未被 join，因此“Worker 一定先于 Store drain 退出”尚未被直接证明。
- 已检查的 packet dispatch 分支对 Executor shutdown 的 `RejectedExecutionException` 有显式处理；已接受任务由 Executor termination 等待覆盖，销毁后被拒绝的接收/ACK工作不发成功 ACK，发送端可重试。当前未发现 Store 被关闭后仍有已接受任务访问它的证据，暂不判定生产缺陷。
- 后续缺口：真实 Secondary receive loop 正在处理数据报时触发 Destroy 的交错，以及 Worker 是否能在 Service Destroy 返回后短暂存活。R-06 保持 OPEN；真机验收继续暂停。


- 名称准确性修正：提交 `72e9ed0b74aedc6ddb7f2fed9c325b7f0507643f` 将测试名收窄为 `destroyRevokesAndStopsSecondaryListenerWorker`，因为测试未直接观测 Worker 与 Store drain 的先后顺序；只改测试方法名，无行为变化。CI Run [46555653201](https://github.com/shua00/rebackmyphone3/actions/runs/46555653201) 8/8 Jobs success，Android 单测与两种 APK 构建成功，Artifact ID `15443426810`。


### R-06：真实 Secondary receive loop 与 Destroy 中数据报处理交错（2026-12-01）

- 生产测试提交：`39803b09546ee3fb0853f1bd271665a6f4ae6843`，在 `TrackingService` 增加包内可覆盖的窄入口 `handleSecondaryLanRealtimePacket(...)`，默认直接委托原 `handleLanRealtimePacket(...)`；Secondary Listener 的真实接收循环改为经该入口分发。没有改变协议处理策略，也没有重构 Service。
- 新增测试：`TrackingServiceLifecycleTest.destroyStopsProductionSecondaryReceiveLoopDuringPacketProcessing`。通过真实 `startSecondaryLanChatListener()` 启动生产 Worker，绑定 loopback UDP 8888，发送真实 UDP 数据报；测试 Service 子类仅在包处理入口设置屏障，确保 Destroy 发生在接收循环已收到数据报、正在处理的时刻。
- Destroy 后断言：Service 撤销 Secondary Owner、关闭真实 Socket、移除 Runtime Lease/Instance、向正在处理数据报的 Worker 发出 interrupt；处理屏障释放后，Worker 继续走原处理函数并退出真实 receive loop。
- 该测试明确观察到：Service Destroy 可以在 Secondary Worker 的处理回调仍被人为阻塞时返回；Worker 并未被 join，释放屏障后才退出。这不是自动判定生产缺陷，但确认了“Worker 可能短暂晚于 Destroy 返回”的真实生命周期边界。
- 数据报内容是无效帧；测试没有触发真实 authenticated message 的 Store 写入/ACK/异步持久化，因此**没有证明 SQLite Store drain 覆盖了正在处理的有效消息**。这仍是 R-06 下一项重点。
- 静态契约同步：提交 `02bfdea26385c1f12af315fc9e7f3c48a0eb92ab` 将旧的“receive loop 直接调用处理函数”断言更新为“receive loop 调用窄入口、窄入口委托原处理函数”；同时修复测试反射 helper 对 Service 子类父类字段的读取。
- 测试屏障修正：提交 `aa336b22f7dce528af4fc5935a4323d2c1de0fb0`，将 interrupt 通知放到捕获 `InterruptedException` 的时刻，而不是释放处理屏障之后。
- CI Run [46557916573](https://github.com/shua00/rebackmyphone3/actions/runs/46557916573) 总体 success；Python 全量测试、Windows Socket、双平台三节点模拟器、双平台 Rescue2 参考模型、Android `:app:testDebugUnitTest`、Debug/精简 Release 构建和 Artifact 上传全部成功。Artifact ID `15444421479`，815,470 bytes，SHA-256 `573f2471e58204a51db5dd2ae8948c0a909bf87ad1a2cfabc33dfd75a5fa1b7c`。
- 证据等级 L2：Robolectric Service lifecycle + 真实 loopback DatagramSocket/生产 Secondary receive loop + 可控 packet-processing barrier。不是物理 LAN/Wi-Fi/热点/OEM 证据。R-06 保持 OPEN。


### R-06：有效 authenticated chat.message 的 Destroy / Store / Executor 交错补证（2026-12-01）

- 本轮是风险补证与回归，不是新增已确认生产缺陷；只增加包内可覆盖的 `persistIncomingLanChat(..., displayName)` 测试注入边界，默认仍执行原有 SQLite 持久化。
- `destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck`：真实 Secondary receive loop 接收有效认证 `chat.message`；消息任务进入 `lanChatIoExecutor` 后在 SQLite commit 前暂停。Service Destroy 后释放任务，`storeIncoming()` 返回成功；Store 引用在 IO Executor terminated 前保持，旧 ingress Lease 阻止 ACK。
- `destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop`：有效认证数据报已由生产 receive loop 收到，但处理入口暂停至 Destroy 之后；已 shutdown 的 IO Executor 拒绝晚到提交，pending receive reservation 被移除，发送端未收到 `chat.ack`。
- 源码交叉核对：`onDestroy()` 对所有通信 Executor 调用 shutdown；`closeLanChatStoreAfterExecutors()` 等待 Scheduler、Persist、Immediate、Send、Control、ACK、Fragment Send、Peer、Probe、IO、Maintenance 等 Executor terminated 后才清空 Store 引用并关闭 SQLite。ACK 发送还需当前 ingress context/Path Gate 授权。
- 结果：未复现 Store use-after-close、late task 未捕获拒绝或 Destroy 后误发成功 ACK；不登记生产缺陷。Secondary Worker 仍可能在处理屏障释放前短暂晚于 Destroy 返回，尚无证据证明这会导致泄漏或污染替代 Instance。
- CI Run [46566357188](https://github.com/shua00/rebackmyphone3/actions/runs/46566357188) 8/8 Jobs success；Android 单测、Debug/精简 Release APK、Python 609 项、Windows Socket、双平台模拟器、Rescue2 参考模型通过；Artifact ID `15447868131`，815,456 bytes，SHA-256 `cfb6ab597de766ec736c32937fbb670e0247c0d4e0689fd273b5ffad4045fb20`。
- 证据等级 L2（Robolectric Service lifecycle + 真实生产 Secondary receive loop + loopback UDP + authenticated protocol frame + Executor/SQLite 屏障）；不代表物理 LAN/Wi-Fi/热点/OEM 设备验收。R-06 保持 OPEN。


### R-06：分片接收 Destroy 交错测试夹具修正（2026-12-01）

- 初次提交 922fbe673778cd2b1ed833a92db6be5075c9a4f1 的新测试未收到第一片 fragment ACK，CI 定位为测试发送端使用随机临时 UDP 源端口；生产分片入口只接受 8888、8887、8889、8890。
- 修正提交 7ea9af0f417189e61e21360f75264c5f261c9593 将测试 Socket 固定到允许的 8887 端口，随后真实生产 Secondary receive loop 的多片认证分片生命周期测试通过。
- 此项是测试夹具配置错误，不是生产协议缺陷；没有改动生产端口校验、消息处理或 ACK 策略。
- 最终 CI Run [46570411051](https://github.com/shua00/rebackmyphone3/actions/runs/46570411051) 8/8 Jobs success；Artifact ID 15449692479，815,544 bytes。
- 当前不新增生产缺陷记录；保留 R-06 的 ACK/Peer Executor 组合交错与 OEM 生命周期边界为未覆盖风险。


### R-06：Fragment ACK 续传提交测试夹具/契约修正（2026-12-01）

- 本批早期 CI 首先暴露 Python 静态契约仍要求 schedule 方法内直接调用 lanChatFragmentSendExecutor.execute()；生产代码为建立最薄测试边界而改为 executeLanChatFragmentAdvance()，默认边界仍直接委托原 Executor。Python 契约已同步验证两层关系。
- Android 单测编译又发现新测试残留一处未导入的 assertEquals；改为 assertTrue 表达式，未修改生产行为。
- 最终 CI Run [46573259712](https://github.com/shua00/rebackmyphone3/actions/runs/46573259712) 8/8 Jobs success，Android 单测与两种 APK 构建均通过。
- 以上均为测试契约/测试代码问题，不登记为生产缺陷。新测试确认 Executor 拒绝后 ACK bitmap 保留、coalescing key 清理。


### R-06 剩余计划复核（2026-12-01）

- 复核现有 broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable：两个 Peer 的 fragment ACK bitmap 在 Store close/reopen 后分别保持原值；该覆盖已存在，不新增重复测试。
- 复核生产恢复链：Listener 绑定成功后触发 Outbox recovery；统一发送路径重新读取 per-target bitmap，并按 8 片窗口跳过已确认分片。真实跨 Service UDP 续传尚未由单个集成测试证明，不能登记为完整网络闭环。
- 复核 Peer/Control Executor：peer.hello / peer.ack 工作在修改 peer 路由、Registry 或安排 recovery 前后重新验证 ingress context；Destroy 先关闭 Service Epoch，再关闭 Executor 和 Scheduler；Store 在相关 Executor drain 后关闭。
- 未发现新的可确认生产缺陷。loopback 被生产续传入口按地址策略拒绝属于测试拓扑限制，不是生产缺陷；不得为测试而放宽地址校验。Peer/Control 全组合竞态与 OEM 线程退出时延保留为未覆盖风险。


### R-08：普通 chat.ack discovery-window 准入缺陷（2026-12-01）

- **状态：已修复，回归测试通过。**
- **症状：** 空收件人快照消息已经打开首次发现窗口，真实 Secondary Listener 收到有效认证普通 `chat.ack`，但 SQLite 中没有建立 message target。
- **根因：** `processAuthenticatedLanChatAck()` 将 `discoveryAck` 只用于等待 200ms 并行 Peer route 握手；复核任务以 `allowDiscoveryGrace=false` 重新进入后，仍因缺少 reusable route / persisted send endpoint 无条件拒绝，没有把仍开放的 message discovery window 作为该消息自身的准入依据。
- **影响：** Store 层 `LanChatStore.acknowledge()` 虽已支持在开放窗口中创建消息级临时 ACK target，但普通 `chat.ack` 的真实生产接收入口无法触达该能力；广播首次发现时普通 ACK 可能无法完成该消息的可靠送达确认。
- **修复：** 在 route grace 后再次确认该消息的 discovery window 仍开放时，允许通过 `runLanChatTargetAckMutation()` 调用 `store.acknowledge()`；只建立该 message 的 ACK target，不创建 reusable Peer route、不延长窗口。窗口关闭时仍拒绝。
- **回归：** `TrackingServiceLifecycleTest.ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow` 通过真实 Secondary UDP Listener + HMAC frame + ACK Executor + SQLite 验证开放窗口准入、Peer route 不提升和过期窗口拒绝。
- **提交：** 测试 `6448135a0a44ebb95e10266ebad27075afbd4771`；生产修复 `f6e5b4c98a0b26742e2858c2806ce4d78efbb259`。
- **CI：** Run [46584247215](https://github.com/shua00/rebackmyphone3/actions/runs/46584247215) 8/8 Jobs success；Artifact ID `15455763058`。
- **证据等级：** L2。没有物理 LAN / OEM / L4-L5 证据；不把此项修复描述为整条 LAN P2P 已验收。


### R-08：固定收件人快照的生产入口负向回归（2026-12-01）

- **性质：** 收件人冻结不变量的新增负向回归证据，不是新生产缺陷。
- **测试：** `TrackingServiceLifecycleTest.ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow` 新增非空快照场景：快照中只有固定 Peer A，未知 Peer B 通过真实 Secondary UDP Listener 发送有效 HMAC `chat.ack`。
- **断言：** ACK 到达后 SQLite 目标集合仍只包含 Peer A，Peer A 状态仍为 pending；Peer B 未被添加，也没有误 ACK Peer A。
- **三态契约：** 非空快照固定且拒绝未知 Peer；空快照开放窗口允许消息级 ACK 加入临时目标；空快照过期窗口拒绝迟到 ACK。
- **CI：** Run [46584899400](https://github.com/shua00/rebackmyphone3/actions/runs/46584899400) 8/8 Jobs success；Artifact ID `15456921876`。
- **证据等级：** L2，真实生产 Secondary receive loop + authenticated UDP + ACK Executor + SQLite。真实多 Android 群聊及物理 LAN/OEM 仍未验收。
