# LAN P2P 仿真器与 Android 生产测试追踪矩阵

> 快照日期：2026-12-01（T1—T16 专题追踪矩阵；非当前全项目状态）  
> 分支：feature/lan-p2p-v2-only  
> T1—T16 代码测试基线：`0bd146ef0f676effe059c1874840952ef06d462d`（T16 实现提交）；阶段文档在整理前的快照提交：`950fe32ddf23f32cdb066aec9097f9c1a5cb4956`。  
> 目的：明确 Python 三节点参考模型、Android 生产代码、Robolectric/SQLite 测试和真实设备验收之间的证据关系。不得把某一层的通过外推为其他层通过。

## 1. 分层原则

| 层级 | 主要作用 | 可证明 | 不能证明 |
|---|---|---|---|
| Python 三节点仿真 | 确定性拓扑、方向性 ACL、消息/分片故障注入、Outbox/ACK 状态机 | 场景状态转换和模型不变量 | Android API、真实 UDP、路由器/OEM 行为 |
| Android 纯逻辑/Robolectric | 生产策略、路径身份、Socket 绑定计划、Store 状态与 SQLite 事务 | 被测生产类的代码级行为 | 真实设备网络栈和系统调度 |
| Android Build/CI | 跨平台编译、单元测试和制品生成 | 当前提交的自动化构建与测试 | 真机可用性、实际功耗、网络稳定性 |
| 真机验收 | Android Network、热点、VPN、路由器和设备组合 | 指定设备/系统/拓扑下的现场行为 | 未测试设备/拓扑的普遍保证 |

## 2. 场景到生产代码的映射

| 仿真主题 | 参考模型/场景 | Android 生产实现 | 对应测试文件 | 当前证据判断 |
|---|---|---|---|---|
| 路径发现与路由选择 | T1/T3/T6：广播域、单向发现、路径候选、路由复用 | LanAdaptiveRouteSelector、LanChatCachedRoutePolicy、LanNetworkPath | LanAdaptiveRouteSelectorTest、LanChatCachedRoutePolicyTest、LanNetworkPathTest | 逻辑策略已测；真实发现广播方向仍需设备验证 |
| 广播入口与 Socket 绑定 | T3/T6：AP/STA 入口、方向性可见性 | LanChatBroadcastIngressPolicy、LanSocketBinding | LanChatBroadcastIngressPolicyTest、LanSocketBindingTest、LanSocketBindingBroadcastListenerTest | 接入策略和绑定计划已测；真实网卡接收行为未测 |
| 路径/监听器生命周期 | T3/T5：多路径独立、路径代际、监听器替换 | LanChatPathRegistry、LanChatListenerRuntime、LanPathLifecycle、LanPathResourceOwner | LanChatPathRegistryTest、LanChatListenerRuntimeTest、LanPathLifecycleTest、LanPathResourceOwnerTest | 大量同进程策略/生命周期测试；不等于 OS 进程强杀或设备重启 |
| 并发派发与资源所有权 | T5：路径写入、服务关闭、旧 Owner 迟到 | LanDispatchGate、LanPathResourceOwner | LanDispatchGateTest、LanPathResourceOwnerTest | 同进程锁/门控逻辑已测；真实线程调度时序仍需设备日志 |
| Outbox/ACK/重试 | T2/T4/T8：ACK 丢失、重复、恢复、固定收件人、冷却和预算 | LanChatStore、LanChatRetryPolicy、TrackingService ACK/Outbox 流程 | LanChatStorePersistenceTest、LanChatRetryPolicyTest、LanChatStoreCachedRouteTest | SQLite 状态和策略已测；TrackingService 全网络链路不是同一测试范围 |
| 长文本分片编码/重组 | T9：缺片、重复、乱序、ACK 丢失和最终 ACK 探测 | LanP2pFragments | LanP2pFragmentsTest | UTF-8、长度边界、Base64、SHA-256、非法 Unicode 已直接测试 |
| 接收端分片持久化 | T9/T10：部分分片持久化、运行时重建、完整后清理 | LanChatStore 的 lan_chat_fragment_sessions / lan_chat_fragments / lan_inbox | LanChatStoreFragmentSessionTest | SQLite 关闭/重开、重复/冲突、上限、TTL、Inbox 后清理已测 |
| 现场拓扑交叉可靠性 | T8：热点/VPN方向恢复、主副路由切换、Outbox原ID | 路径注册、缓存路由、Outbox 恢复策略 | 多个策略/Store 测试与 Python 组合场景 | 参考模型交叉验证；尚非真实热点/VPN/双路由现场验收 |

## 3. 已核对的代表性 Android 测试规模

以下为本次追踪抽查的选定测试文件中的 @Test 方法数，不是整个仓库所有 Android 测试的总数：

| 测试文件 | 测试方法数 |
|---|---:|
| LanAdaptiveRouteSelectorTest | 4 |
| LanChatBroadcastIngressPolicyTest | 6 |
| LanChatCachedRoutePolicyTest | 6 |
| LanChatPathRegistryTest | 27 |
| LanChatListenerRuntimeTest | 28 |
| LanDispatchGateTest | 11 |
| LanPathResourceOwnerTest | 2 |
| LanSocketBindingTest | 2 |
| LanSocketBindingBroadcastListenerTest | 2 |
| LanChatStorePersistenceTest | 30 |
| LanChatRetryPolicyTest | 5 |
| LanP2pFragmentsTest | 4 |
| LanChatStoreFragmentSessionTest | 3 |
| **合计（本次抽查文件）** | **130** |

Python 三节点专项当前为 57 项（T14—T16 未再扩张，Linux/Windows 均 57/57）；最新完整 Python CI 共 606 项通过，其中包含独立 Rescue2 参考模型测试，不能把 606 全部计作 LAN P2P 测试。T1—T5 的 572 项是历史完整 Python 回归集合，不能与当前 606 项简单相加。

## 4. 明确未覆盖的关键边界

1. **TrackingService 端到端分片网络链路**：当前未使用真实 DatagramSocket/Network/Executor 完整跑通 fragment ingress → SQLite partial cache → reassembly → Inbox commit → final ACK 的集成测试。T9/T10 分别验证模型、生产分片原语和 SQLite Store，不能冒充端到端集成。
2. **真实广播方向性**：Python ACL 是注入矩阵，不模拟 Android Wi-Fi 驱动、AP 客户端隔离、路由器固件或 OEM 广播接收差异。
3. **VPN 行为**：模型仅注入路径方向可见性；没有模拟 VpnService、V2RayNG 应用分流、系统路由表、Network.bindSocket 或端口占用。
4. **进程/系统故障**：Python restart_node 是运行时对象替换并恢复模型持久层；SQLite Store close/reopen 是代码级重开。两者都不等于 Android OS 强杀、设备重启、断电或多进程竞争。
5. **设备资源成本**：模型计数是逻辑操作数；Python CPU/tracemalloc 是 CI Runner 测试进程指标。当前没有 Android CPU/RSS/电量/真实网络字节的设备遥测。
6. **真实设备矩阵**：ZTE、Note8、R4X 的热点、双路由、VPN 和路径切换仍需用户重新授权后真机验收；当前真机验收暂停。

## 5. 下一步建议

- 优先评估是否把 TrackingService 的分片接收协调逻辑抽成可测试的纯逻辑/Store 协调器，再对接真实 Socket 入口；不要为了测试而大规模重构 TrackingService。
- T1—T16 当前回归基线已通过。后续生产代码修改必须先有可复现的不变量违例，再按 PRODUCTION_DEFECT / MODEL_DEFECT / TEST_DEFECT / ENVIRONMENT_FAILURE 分类；不为测试数量而增加场景。
- 只有模型与 Android 生产适配测试均通过且用户明确授权后，才启动真机验收；真机结论按设备、Android 版本、网络拓扑逐项记录。当前仍暂停。


## 6. T11 多收件人分片状态对齐

- 生产 SQLite 以 message_id + peer_id 为目标状态主键；fragment ACK bitmap 是每个目标独立字段。
- Python 模型现以 outbox_targets / acked_targets / dispatched_targets 表达同一语义；message 级集合只作为兼容聚合视图。
- 新增 T11 场景在 Sender runtime 重建后分别恢复两个目标，验证 B 的 ACK 不会关闭 C 的 Outbox。


- T11 额外保证：多收件人恢复 API 的返回值也必须 target-scoped；message 级 ACK 聚合只能用于兼容展示，不能作为目标完成判据。


- T12 补充验证普通消息也使用同一 per-target 语义：一个目标 ACK 丢失、另一个目标已完成时，Outbox 恢复只影响指定目标。


## 7. T13 固定收件人快照

- 模型固定收件人集合与生产固定目标消息语义对齐；快照在 Sender runtime 重建后持久化。
- 多收件人测试必须在首次发送前注册完整集合；迟到设备不允许加入已经创建的 message_id。


## 8. T13 固定收件人快照的生产追踪边界

- T13 Python 模型将固定收件人集合写入发送端模拟持久状态；显式冻结完整收件人集合，或旧单目标 API 首次发送时隐式冻结 singleton；Sender runtime 重建后仍拒绝迟到设备。
- T13 没有修改 Android 生产代码，因此 56/56 是模型契约回归证据，不得据此声称 Android SQLite Outbox 已新增或完成同等快照持久化实现。
- T14 已核验固定目标快照与空目标首次发现窗口语义，并补齐 Python 模型与 Android SQLite/Robolectric 直接测试；未发现新生产缺陷。T15 应对 `markPeerRouteRegistryAdmitted()` 做事务级故障注入，验证路由 admission 与发现窗口 target admission 的提交/回滚原子性。
- 真机验收仍暂停；不以模型快照或 CI 通过替代真实设备证据。


## 9. T14 有界首次发现窗口的生产追踪（历史记录，已被后续实现取代）

> 历史记录说明（2026-12-01 复核）：本节保留当时 T14/T15 的实现与测试记录，不代表当前生产实现。后续 route/recipient admission 解耦已取代本节所述的 route admission → addDiscoveryPeerToOpenMessages() 路径；当前 route admission 不扩张既有消息 target。当前规则与证据以第 17—20 节及提交 5baecd3、f6e5b4c、665863a 为准。

- 生产路径：`TrackingService.persistPendingLanChat()` → `LanChatStore.enqueueWithRecipientSnapshot()`；首次真实广播 dispatch → `beginOrReadDiscoveryWindow()`；认证 Peer route admission → `markPeerRouteRegistryAdmitted()` → 同事务 `addDiscoveryPeerToOpenMessages()`。
- 已知目标在消息创建时固定；空目标路径只在首次真实广播开始后的有界窗口内接纳新验证 Peer；deadline=0 排队期间不加入；过期后 finalize 并拒绝迟到 Peer。Store close/reopen 后 deadline 与 target rows 保留。
- Python T14 模型和 Android 两项 SQLite/Robolectric 测试已对齐该语义。Linux/Windows 57/57；Push/PR Run `46432572545`、`46432588638` 均 8/8 成功。
- T15 已验证 route admission 与 recipient admission 在单个 SQLite 事务中的故障回滚语义。T16 补齐普通消息 ACK 在开放 discovery window 内创建 target 的正向测试，并验证 ACK 不延长 deadline。


## 10. T15 路由准入与发现目标准入的事务原子性（历史记录，已被后续实现取代）

> 历史记录说明（2026-12-01 复核）：本节保留当时 T14/T15 的实现与测试记录，不代表当前生产实现。后续 route/recipient admission 解耦已取代本节所述的 route admission → addDiscoveryPeerToOpenMessages() 路径；当前 route admission 不扩张既有消息 target。当前规则与证据以第 17—20 节及提交 5baecd3、f6e5b4c、665863a 为准。

- 生产方法：`LanChatStore.markPeerRouteRegistryAdmitted()` 先更新 peer 的 `verified_route_admitted`，再调用 `addDiscoveryPeerToOpenMessages()`，两者处于同一 SQLite transaction。
- 成功测试验证 route flag 与 `lan_outbox_targets` 同时提交；故障测试使用 SQLite trigger 拒绝 target INSERT，确认 route flag 回滚、target row 不存在；移除 trigger 后重试两者共同提交。
- ACK 路径审查：普通 ACK 只更新已有 target，或在开放 discovery window 内创建 target；广播分片 ACK 仅允许首轮片段 0..7 在窗口内创建临时 target，并限制最多 64 个；后续 fragment ACK 只更新既有 target。
- 新增测试：`verifiedPeerRouteAdmissionAndDiscoveryTargetJoinCommitAtomically()`、`failedDiscoveryTargetInsertRollsBackVerifiedPeerRouteAdmission()`。
- CI：Push Run `46434952057`、PR Run `46434965796` 均 8/8 成功；Linux/Windows 57/57；Android `testDebugUnitTest`、`assembleDebug` 成功。
- 本批只修改测试，没有修改 Android 生产逻辑；Robolectric/CI 不代表真机网络或 OS 进程故障验证。


## 11. T16：普通消息 ACK 在有界发现窗口内准入

- 生产入口：`TrackingService.processAuthenticatedLanChatAck()` 在调用 Store 前验证 ingress context 与 ACK 来源；优先要求当前 path-scoped authenticated route，兼容 fallback 仅在单 Listener 且 endpoint 与成功发送证据匹配时启用。
- 持久化边界：`LanChatStore.acknowledge()` 只更新既有目标，或在 `state=discovery_pending` 且 `delivery_deadline_ms>0`、当前时间早于 deadline 时创建新 target；deadline=0、窗口关闭或过期时拒绝未知 Peer。
- Android 测试：`ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline()` 覆盖排队期拒绝、窗口内正向 admission、重复 ACK、target 唯一性、deadline 不延长及过期拒绝。
- 本轮抽查 Android `LanChatStorePersistenceTest` 现为 30 项；本追踪矩阵抽查文件合计 130 项。此数字仅表示本文件列出的抽查集合，不等于完整 Android 测试总数。
- 提交 `0bd146ef0f676effe059c1874840952ef06d462d`；Push Run `46437440435` 8/8 Job 成功。未修改生产代码，未增加 Python 三节点场景；CI/Robolectric 不代表真机验收。


## 12. T1—T16 阶段回归基线（2026-11-30）

- 代码测试基线：T16 测试实现提交 `0bd146ef0f676effe059c1874840952ef06d462d`；T1—T16 回归结果适用于该代码基线。文档快照提交 `950fe32ddf23f32cdb066aec9097f9c1a5cb4956` 仅用于标识本次文档校正的父版本，不作为代码测试基线。
- T1—T16 针对性系统回归：Python 三节点 Linux 57/57、Windows 57/57；完整 Python 验证 606 项通过；Android `testDebugUnitTest` 与 `assembleDebug` 成功；Windows Socket Binding 成功。
- 文档提交 CI Run [46443766460](https://github.com/shua00/rebackmyphone3/actions/runs/46443766460) 8/8 Jobs 成功；APK Artifact `app-diagnostic-and-slim-apks` 797,823 bytes。
- 完整 Python 606 项包含多个独立项目验证（含 Rescue2 参考模型），不是 LAN P2P 专项测试数。LAN P2P 三节点专项仍为 57 项。
- 选定 Android 测试文件抽查共 130 个 `@Test` 方法；不等于整个 Android 仓库测试总数。
- 当前无新增生产缺陷；两项已确认生产缺陷均已修复并有 SQLite/Robolectric 回归证据。Secondary Worker bounded join 保留 INCONCLUSIVE。
- 真机、OEM Socket、热点/VPN/双路由真实广播行为及设备 CPU/RSS/耗电/网络流量均未验证。


## 13. R-06：authenticated receive teardown 的生产追踪

- 生产入口链：Secondary Listener receive loop → `handleSecondaryLanRealtimePacket()` 窄入口 → 原 `handleLanRealtimePacket()` → `handleAuthenticatedLanPacket()` → `chat.message` 分支 → `lanChatIoExecutor.execute()` → `persistIncomingLanChat()` → `LanChatStore.storeIncoming()` → 成功后尝试 `sendLanChatReceiveAck()` / `sendAuthenticatedChatAck()`。
- Service teardown 链：`LanDispatchGate.closeService()` 关闭 Service Epoch 并撤销 Path Owner → ingress Socket/Listener teardown → 通信 Executor shutdown → `closeLanChatStoreAfterExecutors()` 等待相关 Executor terminated → 清空 `lanChatStore` 引用并 close SQLite。
- accepted-task 证据：`TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck` 在 IO task 已被接受后暂停 SQLite commit；Destroy 后继续持久化成功；Store 引用直到 IO Executor terminated 才清空；旧 Lease 无法发送 ACK。
- late-submission 证据：`TrackingServiceLifecycleTest.destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop` 在有效帧进入原 handler 前暂停；Destroy 先 shutdown IO Executor，随后 handler 的提交被拒绝，receive reservation 清理，发送端无 ACK。
- 注入边界：`persistIncomingLanChat(..., displayName)` 仅改为 package-private 以便测试子类在真实 IO Executor 内设置屏障；默认生产实现和 SQLite 提交代码未改变。Python 静态契约同步验证该窄边界，避免将可测试性误记为生产行为变更。
- 当前 L2 结论：完整普通消息 accepted-task drain、late-task rejection、ACK 抑制及 Store reference close ordering 已有回归证据；未覆盖所有 fragment/peer/ACK executor 级联组合、Android OEM 线程退出时延和真实网络行为。R-06 保持 OPEN，不预先增加 bounded join。
- CI Run [46566357188](https://github.com/shua00/rebackmyphone3/actions/runs/46566357188) 8/8 Jobs success；Android `:app:testDebugUnitTest`、Debug/精简 Release APK、Python 609 项、Windows Socket、双平台模拟器及 Rescue2 参考模型通过；Artifact ID `15447868131`。

## 14. R-06：authenticated fragment receive teardown 的生产追踪

- 生产入口链：Secondary Listener receive loop → handleSecondaryLanRealtimePacket() → 原 handleLanRealtimePacket() → authenticated chat.fragment 分支 → lanChatIoExecutor.execute() → processAuthenticatedLanChatFragment() → LanChatFragmentReceiveCoordinator.receive() → LanChatStore.storeIncomingFragment() → fragment ACK → 完整组装 → persistIncomingLanChat() → LanChatStore.storeIncoming() → 仅在 ingress context 仍有效时发送最终 chat.ack。
- accepted-fragment-task 证据：TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck 使用多片有效认证 UDP 数据报；每片 fragment ACK 在分片缓存持久化后发出；最后一片在 Inbox commit 前暂停，Destroy 后释放，Inbox commit 成功，Store 引用在 IO Executor terminated 后才清空，最终 chat.ack 被撤销的 Service Epoch/Lease 阻止。
- ACK continuation 链：入站 chat.fragment.ack 与 chat.ack 在 lanChatAckExecutor；分片 ACK bitmap 更新后才提交给 lanChatFragmentSendExecutor 做窗口推进。Destroy 时两者 shutdown，续传任务在执行前再次检查 Service/Ingress 状态；拒绝或失效时持久化 ACK bitmap 保留供恢复。
- Peer 链：peer.hello 的持久化/应答工作在 lanChatPeerExecutor；peer.ack 的 Peer route commit 在 lanChatControlExecutor。异步任务在修改路由或回复前重新验证接收时的 ingress context。
- onDestroy() 关闭 Service Epoch 并撤销 Path Owner，随后关闭 ingress 并 shutdown 通信 Executor；closeLanChatStoreAfterExecutors() 等所有相关 Executor terminated 后才清空 Store 引用并关闭 SQLite。
- 当前 L2 证据覆盖已接受的有效分片任务 drain、fragment ACK 与 final ACK 分层、Destroy 后 final ACK 抑制及 Store close ordering；尚未覆盖所有 ACK/Peer Executor 组合级联交错、Android OEM 线程退出时延和物理网络行为。R-06 保持 OPEN。


## 15. R-06：Fragment ACK 到 Fragment Send Executor 的 teardown 追踪

- 入站 ACK 入口：Secondary receive loop → authenticated chat.fragment.ack decode → lanChatAckExecutor.execute() → processAuthenticatedLanChatFragmentAck()。
- ACK 持久化顺序：验证当前 ingress route/受限 discovery endpoint → runLanChatTargetAckMutation() → LanChatStore.acknowledgeTargetFragment() → SQLite fragment_ack_bitmap commit → scheduleLanChatFragmentWindowAdvance()。
- 续传提交顺序：scheduleLanChatFragmentWindowAdvance() 校验 Service/Ingress → active/pending coalescing key → executeLanChatFragmentAdvance() → 默认生产实现 lanChatFragmentSendExecutor.execute(task)。
- 新增确定性屏障：TrackingServiceLifecycleTest.destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap 在 ACK bitmap commit 后、Fragment Send Executor 提交前暂停；Service Destroy 关闭该 Executor 后释放，确认提交被 RejectedExecutionException 拒绝，生产 catch 清理 active/pending key，SQLite ACK bitmap 保持原值。
- 测试边界 executeLanChatFragmentAdvance(Runnable) 只包装原 Executor.execute；生产默认实现没有额外调度层、线程或队列。测试没有证明重启后实际恢复发送或下一窗口 UDP 成功。
- 最终 CI Run [46573259712](https://github.com/shua00/rebackmyphone3/actions/runs/46573259712) 8/8 Jobs success；Android testDebugUnitTest、Debug APK、精简 Release APK、Python、Windows Socket、双平台三节点模拟器、双平台 Rescue2 参考模型全部通过。Artifact ID 15452006126，815,178 bytes，SHA-256 c583e5f552b4a13744e49b79fc88f731aae914989f32094133b2401caf2149a5。
- 当前 L2 证据证明 ACK bitmap 先持久化、后续传提交被关闭拒绝时状态保留；仍需验证 Service 重建后的位图恢复/续传，以及 Peer/Control Executor 的组合交错。R-06 保持 OPEN。


## 16. R-06-A / R-06-B 剩余恢复与 Executor 路径复核

- ACK bitmap durable recovery：LanChatStorePersistenceTest.broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable → closeStore() → 新 LanChatStore 实例打开同一数据库 → 按 Peer 读取原 bitmap。该测试已覆盖 SQLite 持久化恢复。
- Outbox recovery path：Primary / Secondary Listener 成功绑定 → retryPendingLanChatMessages(true) → lanChatSendExecutor → transmitLocalUdpMessage() → loadTargetFragmentAckBitmap(messageId, peerId) → 选择当前 8-fragment window，跳过 bitmap 中已确认片段。生产路径已复核。
- ACK-driven continuation path：processAuthenticatedLanChatFragmentAck() → durable bitmap commit → scheduleLanChatFragmentWindowAdvance() → Fragment Send Executor；跨 Service 重建后真实 UDP 发出仍未由单个端到端测试覆盖。advanceLanChatFragmentWindow() 拒绝 loopback / 非 site-local 来源，因此 loopback 生命周期测试不能作为该闭环证据。
- Peer/Control path：peer.hello → lanChatPeerExecutor；peer.ack → lanChatControlExecutor → LanChatStore.upsertPeer() → LanChatPathRegistry.recordVerifiedPeer() → markPeerRouteRegistryAdmitted() → 延迟 peer recovery。关键异步阶段均重新验证接收时的 ingress context；Destroy 先关闭 Service Epoch，再关闭执行器和 Scheduler。
- 结论：没有发现已确认的 Peer/Control 销毁后副作用或 Store 生命周期缺陷。当前是 L2 持久化与生产调用链审查证据，不代表跨 Service 真实 UDP、OEM、物理 LAN/Wi-Fi/热点验收。


## 17. R-08：Peer 路由准入与消息收件人准入边界复核（2026-12-01）

- 复核发现两处生产注释仍沿用旧语义：将 `markPeerRouteRegistryAdmitted()` 描述为把新 Peer 加入所有开放 discovery snapshot。当前实现并无此行为；`upsertPeer()` 和 route Registry admission 只建立/提升经过认证的路由，不修改现有消息的收件人集合。
- 历史校正：LanChatStore 的路由准入注释已表达 route/recipient 分离；但在本次基线 5c5ce52，TrackingService.initializeLanChatRecipientSnapshot() 的方法注释仍写着“newly verified peers can join it”，与实际代码不符。该源码注释尚待下次相关代码变更时顺手修正；route admission 本身不调用消息目标扩张逻辑。
- 已有 L2 证据：`LanChatStorePersistenceTest.verifiedPeerRouteAdmissionDoesNotJoinAnAlreadyBroadcastMessage` 验证 route admission 本身不创建 target；`ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline` 验证普通消息 ACK 仅在开放窗口内创建 target，且不延长 deadline；fragment ACK 首轮准入另由 `admitBroadcastFragmentAckTarget()` 限制在首轮 0..7 片段和开放窗口内。
- 本批未伪造 TrackingService 普通 chat.ack 正向集成证据。现有 Secondary Listener UDP 生命周期测试使用 loopback；生产 Path Registry 明确拒绝 loopback 作为可信 Peer Route，因此不能直接把该测试的 loopback 地址登记为已验证路由。不得放宽生产 site-local/loopback 安全校验来迁就测试。
- 剩余测试缺口：在不放宽生产地址校验的前提下，提供可控的 site-local UDP 端点/网络命名空间，或复用真实可绑定的测试网卡地址，贯通 Secondary Listener → authenticated chat.ack → 路由来源校验 → Store target admission；分别验证窗口开放与关闭两种状态。
- 证据分级：当前 Store/Robolectric 测试与生产代码静态追踪属于 L2；本轮没有新增真实 UDP 正向 ACK 集成测试，也没有真实 LAN/OEM 验收。R-08 保持 OPEN。


## 18. R-08：普通 authenticated chat.ack 的 Secondary UDP → SQLite 生产追踪

- 生产入口链：`startSecondaryLanChatListener()` → Secondary receive loop → `handleSecondaryLanRealtimePacket()` → `handleLanRealtimePacket()` → `handleAuthenticatedLanPacket()` 的 `chat.ack` 分支 → `lanChatAckExecutor` → `processAuthenticatedLanChatAck()` → `runLanChatTargetAckMutation()` → `LanChatStore.acknowledge()` → `lan_outbox_targets`。
- 入口校验：协议 HMAC 解码、目标 Peer ID 与本机 ID 匹配、状态必须为 `stored`、来源 UDP 端口属于 8888/8887/8889/8890；异步 ACK 任务还要求原 ingress context 仍然 current。
- 准入规则：若存在 path-bound verified route 或允许的 persisted successful-send endpoint，按既有固定目标规则确认；否则只有该 message 自身 discovery window 仍开放时，认证 ACK 才可创建 message-scoped target。普通 ACK 不创建 reusable route，也不延长 discovery deadline。
- route grace：首轮发现 ACK 仍给并行 `peer.ack` 一次 200ms 机会；grace 结束后重新读取 discovery state。窗口仍开则消息级 ACK 可以继续；窗口关闭或 storage check 失败则拒绝。
- 正向/负向证据：`TrackingServiceLifecycleTest.ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow` 使用真实 Secondary Listener、loopback UDP 8887→8888、HMAC authenticated frame 与生产 ACK Executor；检查唯一 `acked` target、`verifiedChatPeers` 不包含发送方、过期窗口不创建 target。
- 根因及修复：首次 CI 测试暴露 grace 后无 route 时仍拒绝 discovery ACK 的生产缺陷；`f6e5b4c98a0b26742e2858c2806ce4d78efbb259` 允许仍开放的消息级 discovery ACK 进入 Store，同时保留窗口过期拒绝。
- 最终 CI Run [46584247215](https://github.com/shua00/rebackmyphone3/actions/runs/46584247215) 8/8 Jobs success；Android testDebugUnitTest、Debug APK、`includeDiagnostics=false` 精简 Release APK、Python、Windows Socket、双平台模拟器和 Rescue2 模型通过；Artifact ID `15455763058`，815,755 bytes。
- 证据等级 L2：真实生产 Secondary receive loop + authenticated UDP + ACK Executor + SQLite；loopback 仍不是物理 LAN，R-08 保持 OPEN。


## 19. R-08：固定收件人快照的普通 ACK 负向生产追踪

- 在第 18 节普通 authenticated `chat.ack` 生产入口测试中，增加非空固定收件人快照场景：`enqueueWithRecipientSnapshot()` 预先冻结 Peer A；Peer B 不在快照内。
- Peer B 通过真实 Secondary UDP Listener 发送有效 HMAC `chat.ack`，经过相同认证入口与 `lanChatAckExecutor`；`processAuthenticatedLanChatAck()` 因消息不处于 `discovery_pending` 且无 Peer B 的 route / persisted endpoint 而拒绝。
- SQLite 断言：`lan_outbox_targets` 仍只有 Peer A，Peer A 保持 pending；没有新增 Peer B target，也没有将 Peer A 错误标记为 acked。
- 生产状态机：非空快照插入固定 targets 后将 Outbox state 设为 pending；空快照保留 discovery_pending，首次实际广播才建立有界 deadline。因此未知 Peer 只能在空快照消息的有效发现窗口内按该 message ACK 加入。
- 与第 18 节的开放窗口准入和过期窗口拒绝一起，形成普通 ACK 收件人准入三态的 L2 生产入口证据。
- CI Run [46584899400](https://github.com/shua00/rebackmyphone3/actions/runs/46584899400) 8/8 Jobs success；Artifact ID `15456921876`，815,850 bytes。
- R-08 仍保留真实多 Android 群聊、物理 LAN/Wi-Fi/热点/VPN/OEM 验收风险；loopback L2 不升级为 L4/L5。

## 20. R-08：首次广播 flight 与后续 retry flight 的语义边界（2026-12-01）

- 本节以分支基线 5c5ce52f28d5cee6b61a8ae5fd676d0c9e235ba0 的生产源码为准；本节是当前语义审查，不改变协议或运行行为。
- 已知目标：消息创建时固定收件人快照；普通 ACK 不得扩张非空快照。空目标消息：首次实际发送时才启动有界 discovery window；窗口关闭后拒绝迟到 ACK。
- 普通 chat.ack：在空快照消息的 discovery window 仍开放时，可建立仅属于该 message 的临时 target；它不是“首次广播 flight”证明。
- 分片 ACK：LanChatStore.admitBroadcastFragmentAckTarget() 当前检查消息仍为 discovery_pending、deadline 尚未到期、分片数有效、Peer 尚无 target、扇出未超限，并要求 fragmentIndex 位于 0..7。通过后将 ACK 对应位图置位并固定该消息的 endpoint。
- 关键限制：fragmentIndex=0..7 只能说明 ACK 指向首个 8 片窗口中的片段，不能证明 ACK 来自首次实际广播 flight。生产 ACK 帧/Store admission 当前没有可核验的 flight ID、发送回合 nonce 或等价 token；同一索引在后续 retry 中再次发送时，接收方 ACK 无法仅凭索引区分 flight。
- 因此，当前代码可证明的是“发现窗口内、首个 8 片索引范围的有效分片 ACK 可以建立 message-scoped target”，不能把它提升为“仅首次广播 flight 收到的 ACK 可以加入，后续 retry 才发现的 Peer 绝不加入”。
- 未决产品/协议契约：若产品目标要求严格 first-flight-only，需要先定义 flight 身份与重放/兼容规则，再评估最小协议字段和持久化变化；不能用 fragment index、ACK 到达时间或当前 discovery deadline 代替 flight identity。若接受“窗口内有效 ACK 即可加入”，则应将 Store 注释与测试名称按真实契约表述，避免误称 first-flight proof。
- 当前决定：不改生产协议、不新增测试 seam、不扩大测试矩阵；保留为 R-08 OPEN 的独立语义风险。后续决策应先明确允许的加入条件，再决定实现或仅校正文案。
- 关联证据：普通 ACK 三态生产入口测试与固定快照负向测试见第 18、19 节；八片 flight 选择性重传测试见风险图谱 R-08 增量记录。上述测试证明 ACK/窗口/位图行为，不证明 flight identity。


## 21. R-06：生命周期交错证据校正（2026-12-01）

> 本节更新 R-06 的当前证据判断。第 13—16 节保留各自形成时的历史记录；若其“尚未覆盖”描述与本节冲突，以本节的后续复核结论为准。

- **普通消息 accepted-task drain：** `TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck`。真实生产 Secondary receive loop 收到有效认证 `chat.message`；IO task 已接受并暂停于 SQLite commit 前，Destroy 后释放仍提交成功；Store 引用保持到相关 Executor terminated，旧 ingress Lease 阻止 ACK。
- **普通消息 late submission：** `TrackingServiceLifecycleTest.destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop`。有效帧已由真实 receive loop 收到，Destroy 发生在 handler 执行前；Executor shutdown 后提交被拒绝、receive reservation 清理且不发成功 ACK。
- **认证分片接收：** `TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck`。多片有效认证 UDP 分片进入生产接收路径；最后一片在 Inbox commit 前暂停，Destroy 后释放仍完成 SQLite Inbox commit；Store 不提前关闭，最终 chat.ack 被撤销的 Service Epoch/Lease 阻止。
- **分片 ACK → Fragment Send Executor：** `TrackingServiceLifecycleTest.destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap`。ACK bitmap 在 SQLite 中提交后才尝试安排 continuation；Destroy 关闭 Fragment Send Executor 后，迟到提交被拒绝，active/pending coalescing key 被清理，已提交 bitmap 保留。
- **旧 Listener / Lease / Owner 隔离：** `LanChatListenerRuntimeTest` 覆盖 stale receive loop 无法移除 replacement、旧 Lease 无法移除新 Lease、同一路径 Generation handoff 不影响健康路径，以及 Owner 与 Lease 的撤销关系。Service recreation 测试另验证新 Service 获得新的 instance identity。
- **当前可证明：**上述是 L2 生产入口/运行时组件自动化证据，覆盖 R-06 的主要 Destroy 交错与旧实例隔离；没有发现 Store use-after-close、Destroy 后错误 ACK 或旧实例清理新资源的已确认生产缺陷。
- **仍不可证明：**所有 Peer/Control/ACK/Fragment Executor 的全排列交错、跨 Service 重启后的真实 UDP continuation 闭环、Worker 在 `onDestroy()` 返回前必定退出、Android OEM 的 Socket close/interrupt 线程退出时延，以及物理 LAN/Wi-Fi/热点行为。
- **治理结论：**不为测试数量扩展 Executor 全排列；不预先添加 bounded join。只有新证据表明旧 Worker 造成资源污染、Store 生命周期越界或真实线程泄漏，才重新开启生产改动评估。OEM/真机验证须另行明确授权。
- 本轮为只读审查后的 docs-only 证据校正，没有修改生产/测试代码，也没有运行新 CI；历史 CI 结果不得表述为本次提交的验证结果。


## 22. R-03：Challenge ACK 认证与诊断事件链只读复核（2026-12-01）

- **准入策略入口：** `peer.ack` 在 `handleAuthenticatedLanPacket()` 中读取 pending latch、挑战 Ingress、预期 Peer/endpoint 和当前接收 Path；调用 `LanPeerChallengeAckPolicy.evaluate()`。策略检查发生在 Peer SQLite upsert 前，涵盖 live ingress、pending nonce、challenge ingress/path 匹配、Ingress current、Peer ID、self Peer、来源端口、定向 Peer 和 endpoint 精确匹配。
- **挑战上下文绑定：** nonce 在发送前绑定发起挑战的 `LanChatDispatchContext`；ACK 必须由对应的当前 ingress socket/path/generation/resource lease 接收。异步 Control Executor 执行前再次检查 `verifiedIngressContext.isCurrent()`。
- **准入提交顺序：** ACK 通过策略后，Control Executor 先 `store.upsertPeer()`，再检查 Ingress current，调用 `lanChatPathRegistry.recordVerifiedPeer()`，再检查 Ingress current，调用 `store.markPeerRouteRegistryAdmitted()`，再次检查 Ingress current，最后才更新兼容缓存、释放 latch 并触发 Peer recovery。未发现本轮源码审查可证明的准入顺序绕过。
- **已有日志关联：** `peer.hello TX`、`peer.challenge timeout`、`peer.ack rejected` 和 `peer route verified` 使用同一 nonce 派生的短 challenge ID；拒绝原因通过 `LanPeerChallengeAckPolicy.Rejection` 枚举。拒绝日志按 nonce 去重。
- **可观测性缺口 1：** `sendPeerHello()` 对多个端口发送逐个捕获异常，但循环后无论是否至少一个数据报成功，都写 `peer.hello TX`。当前事件不能严格证明成功发送。
- **可观测性缺口 2：** Peer SQLite upsert 失败、Path Registry admission 失败、durable admission marker 失败、Control Executor 拒绝及部分 stale-context 早退日志没有统一 challenge ID / stage / reason，事件链可能在 ACK 接收后中断。
- **可观测性缺口 3：** 同一广播 challenge nonce 只记录第一次拒绝，避免日志放大，但会隐藏该 nonce 下其他 Peer 的拒绝原因。
- **测试边界：** `LanPeerChallengeAckPolicyTest` 是纯策略测试；`tests/test_lan_chat_ingress_ownership_contract.py` 是源码契约测试，验证 nonce/Ingress 绑定、策略接线、日志字段和 route admission 顺序。当前没有实际 FileLogger 输出的运行时集成测试，也没有本轮新 CI。
- **安全边界：** 不得为了提高日志可见性而放宽 nonce、Peer ID、端口、endpoint、Path/Lease/Generation 或 Registry admission 条件。日志缺口不等于认证漏洞。
- **下一步建议：** 若用户批准实施，先设计最小诊断修正：区分 HELLO 发送尝试/成功/失败；给异步 admission 失败出口补充同一 challenge ID 与阶段原因；对广播挑战拒绝采样增加有界性说明或计数。只修改必要日志与测试，不增加线程、队列、定时器或新依赖。
- 本节为只读审查记录；未修改生产/测试代码、未运行 CI、未执行真机验收。


## 23. R-03：最小诊断修正实施与 CI 证据（2026-12-01）

### 生产行为调整

- `TrackingService.sendPeerHello()`：在创建 DatagramPacket 后、调用 guarded `sendLanUdpPacket()` 前增加尝试计数；只有调用正常返回才增加成功计数。若 `sentCount == 0`，输出带 challenge ID 的 `dispatch_failed`，清理本次 pending challenge，不安排无意义的 ACK timeout，也不输出成功 TX 事件。
- 至少一个数据报成功时保留 challenge 和 timeout；TX 事件增加 `status=partial|sent`、`attempted`、`sent`。这些字段只反映本机 Socket dispatch 调用结果，不宣称远端收到。
- HELLO per-port failure、HELLO creation failure、timeout scheduling failure均有 challenge ID。timeout scheduling failure使用 stage 事件，并清理 pending challenge。
- 新增一个包内私有辅助方法 `logPeerChallengeStageFailure()`，统一记录 `challenge/stage/peer/reason/path/generation`。它覆盖 Store 不可用、Store upsert false、Registry RuntimeException、durable Registry marker false、Control Executor rejected，以及 Store/Registry/marker 前后的关键 stale Ingress 早退。
- Directed Challenge 在 pending map 清理前保存短 challenge ID，供异步 Control Executor 失败事件继续关联。

### 不变量与复杂度核对

- `LanPeerChallengeAckPolicy` 和其决策顺序未改；nonce、Peer ID、来源端口、定向 endpoint、Ingress socket/path/generation/resource lease 验证未放宽。
- Store → Path Registry → durable admission marker → peer cache/latch/recovery 的成功顺序未改。
- 广播拒绝仍按 nonce 做一次性去重，没有新增每 Peer map 或采样状态。
- 没有新增生产类、线程、Executor、队列、定时器、持久化字段或依赖；新增 1 个局部日志辅助方法。
- 与实施前 HEAD `2f86ff9` 比较：TrackingService +75/-14（净增 61 行）；Python 源码契约测试 +41/-2（净增 39 行）。

### 测试与 CI

- 新增 Python 契约测试：`test_peer_challenge_dispatch_result_requires_successful_datagram`、`test_peer_ack_admission_failures_keep_the_challenge_correlation`；并将 Registry 失败顺序断言调整为统一 stage failure helper。
- CI Run [46630574162](https://github.com/shua00/rebackmyphone3/actions/runs/46630574162)，HEAD `44b0665488c3eaed9d1036a8ec9f017ac37f7358`，Run conclusion success，8/8 Jobs success。
- Python：611 tests，1 skipped；Android `testDebugUnitTest` + `assembleDebug` 成功；Slim Release `assembleRelease -PincludeDiagnostics=false` 成功；Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型、Windows Socket Binding 全部成功。
- APK Artifact ID `15479513344`，816,894 bytes；SHA-256 `cbfd130e5f81d1bc116aa938159e9494a711059a1bda071166b8c069006d337e`。
- 曾有前一 Run 46629579104 第一次 Android 单测运行失败于 R-06 的 `destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap` Destroy 后 bitmap 读取断言；同一 Run 的第二次 Build Job 重跑成功。包含最终 helper 命名/代码的 Run 46630574162 首次执行即成功。此现象留作 R-06 时序敏感测试观察，本批不借机扩展 R-06 范围。

### 尚未证明

- 没有实际 FileLogger 输出的运行时集成断言；当前新增测试验证源码契约和关键日志关联字段。
- 没有双端真实日志的 challenge ID 端到端闭环证据。
- 没有热点、VPN、双路由、多网卡、OEM 实机验收。
- 因此 R-03 保持 OPEN，当前状态：`L2_SOURCE_CONTRACT_AND_CI_CONFIRMED / RUNTIME_LOG_INTEGRATION_UNPROVEN / FIELD_VALIDATION_PENDING`。


## 24. R-03：阶段失败日志进入 FileLogger 持久化通道（2026-12-01）

### 实施内容

- `TrackingService.logPeerChallengeStageFailure()` 将日志调用由 `FileLogger.logD("CHAT", ...)` 改为 `FileLogger.log(this, "CHAT", ...)`。
- 现有 `FileLogger.log()` 会同步追加内存快照，并把文件写入任务提交到现有单线程 `fileExecutor`；未新增日志设施、线程、队列、定时器、依赖或生产测试钩子。
- 新增 Robolectric 测试：创建真实 Robolectric `TrackingService`，反射调用私有阶段失败辅助方法，使用唯一 challenge ID 验证 `FileLogger.getMemoryLogs()` 中存在对应事件。
- Python 源码契约增加断言：辅助方法必须使用 `FileLogger.log(this, "CHAT", ...)`，且不得使用 `FileLogger.logD()`。

### 证据边界与后续

- **CI 已通过：** Run `46638431702`，HEAD `3eab3694192ef714e507d6ee9428720afa40faef`，8/8 Jobs success。Android Build Job 成功执行 `gradle testDebugUnitTest assembleDebug` 及 `gradle assembleRelease -PincludeDiagnostics=false`；Python 全量 unittest、Windows Socket Binding、三节点模拟器（Linux/Windows）、Rescue2 诊断模拟器（Linux/Windows）均成功。Artifact `15482377597`（816,843 bytes）。Robolectric 断言覆盖实际辅助方法到 FileLogger 内存快照的运行时调用链；它不等待文件 Executor 完成，也不直接证明 `device_log.txt` 已落盘。
- 磁盘写入仍由现有异步 FileLogger 管线执行；后续需在设备上确认日志文件及 Rescue2 既有拉取链能看到 challenge/stage/reason/path/generation。
- 不改变 ACK 认证策略、nonce 与 Ingress 绑定、Peer/endpoint 校验、Registry admission 顺序及拒绝去重策略。
- 真实双端日志关联、热点/VPN/双路由/多网卡/OEM 验收仍未完成；R-03 继续保持 OPEN，不得升级为现场闭环完成。
