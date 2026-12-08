# LAN P2P 模拟器与生产路径风险图谱（初版）

> 建立日期：2026-12-01  
> 分支：feature/lan-p2p-v2-only  
> 文档性质：T1—T16 / R-03 / R-06 / R-08 历史风险登记与证据导航，不是当前全项目风险总表、测试报告或产品验收结论。  
> 模型/测试基线：T1—T16 代码测试基线 0bd146ef0f676effe059c1874840952ef06d462d。  
> 历史源码审计基线：2a874df5ddc7324139c77d31b3f88841a89c097b（R-08 多目标投递只读审计快照，不代表当前 HEAD）。
> 最近证据更新提交：2ae70308dcddc86847a79fd15016258899eab078；该提交包含此前多轮生产代码与测试变更，不能据此声称当前 HEAD 已完成全量源码复审。
> 本轮校正范围：文档风险编号、状态与证据导航；不修改生产代码。  
> 历史源码抽查（该次风险图谱更新时）：TrackingService.java Blob b1daa13b10c2909815dabde1804db62ec1fdb298；LanPeerChallengeAckPolicy.java Blob b6ff3a8e29cbd7e6cbeea5b5f032ab931c8bdab2；LanChatStore.java Blob 1e042d78c55cda2ddd0a73a0bc86ac73c5dc7218。当前全局风险和阶段状态以生产 GOVERNANCE_MASTER 与专题风险台账为准。  
> 重要边界：本图谱把已有测试证据、源码审计、现场日志线索和未知项分开登记；风险被登记不代表已经复现、修复或验证。

## 1. 用途与判定规则

本图谱是项目级工程方法在 LAN P2P 首个模块上的第一轮实际应用。目的不是继续堆叠测试数量，而是把“风险—触发条件—后果—防护—测试—证据—剩余缺口”连接起来，帮助决定下一项工作应先验证什么。

- 风险优先级采用定性判断，不虚构发生概率或精确分数。
- 静态源码审计、模型测试、生产类测试、主机 Socket 测试和真机证据必须分开。
- 一项机制“有测试”不代表风险链全部闭合；必须核对测试是否覆盖该风险的触发条件和后果。
- INCONCLUSIVE 表示证据不足，不得强行升级为生产缺陷或关闭。
- 本图谱不授权启动真机验收；真机工作仍需用户明确授权。

## 2. 证据层级速查

| 层级 | 证据含义 | 当前项目中可用的代表性证据 |
|---|---|---|
| L1 | 纯逻辑/场景模型 | T1—T16 三节点模型，Linux 57/57、Windows 57/57 |
| L2 | 真实生产代码自动化测试 | Android Java、Robolectric、SQLite、Store/策略/生命周期测试 |
| L3 | 主机平台 Socket 集成 | Windows Socket Binding 等主机级测试；只证明对应主机测试范围 |
| L4 | Android 平台真实运行测试 | 当前没有足以覆盖本图关键网络风险的完整 Android 平台网络证据 |
| L5 | 多型号/OEM 真机验证 | 当前真机验收暂停；未形成新的 L5 证据 |

CI 的 606 项 Python 测试包含多个独立集合，不是 606 项 LAN P2P 测试；LAN P2P 三节点专项是 57 项。Android 选定测试文件的 130 个测试方法也只是抽查集合，不是整个 Android 测试总数。

## 3. 风险总览

| 风险 ID | 风险主题 | 触发条件/薄弱边界 | 潜在影响 | 当前优先级 | 当前判断 |
|---|---|---|---|---|---|
| R-01 | Primary Listener Lease 捕获失败后退避计数失效 | Socket 发布后、Ingress Context 捕获前 Lease 变 stale | 反复按首档间隔重建 Listener，资源与日志开销增加 | 已修复（L2） | 修复提交与 Android 单测/构建 CI 通过；L4/L5 仍未验证 |
| R-02 | 多路径运行态与持久化 Peer 提示的职责边界 | 同一 Peer 在多个路径同时完成认证；Service 重建后旧路径身份失效 | 若把运行态认证状态持久化，可能错误复用旧 Lease/Generation；单行 Peer 提示只保留一个兼容候选 | 已澄清（非当前缺陷） | 多路径认证路由留在运行时 Registry；SQLite 单行仅作最新 Peer 级候选/单监听兼容提示，重启后必须重新挑战 |
| R-03 | 发现方向成功不等于双向认证路由成立；诊断链已补充，运行时/现场证据仍缺 | 收到 HELLO/ACK，但挑战未完成异步持久化或 Registry admission | 候选被误当作可用路由；真实现场故障仍可能缺少运行时日志闭环 | 高（协议不变量保留；现场待证） | HELLO TX 区分 failed/partial/sent；ACK 后失败阶段关联 challenge/stage/reason/path/generation；阶段失败改走 FileLogger 持久化日志 API；Robolectric 实际调用辅助方法并断言内存快照的测试已加入，待 CI。磁盘异步写入落盘、双端日志闭环及热点/VPN/多网卡现场仍未验证 |
| R-04 | Outbox 恢复事件/探测频率可能在异常环境中放大 | 多个网络回调、ACK timeout、Peer 恢复和 Listener 重建交叠 | 重复调度、无效探测、CPU/日志/Socket 开销上升 | 中 | 单飞、合并、目标级预算等防护已存在；真实事件风暴与设备成本未测 |
| R-05 | Inbox 已提交且缓存清理后 final ACK 丢失，completion probe 无法恢复 | final chat.ack 丢失后，发送端只重发最后一片；接收端原 partial session 已清理 | 发送端 Outbox 长期未确认，接收端重建无效 partial session | 已修复（L2） | 修复及 Android 生产协调层回归通过 Run 46476367356；L4/L5 仍未验证 |
| R-06 | Secondary Listener Worker 退出时限与 OEM 行为未证明 | Socket close/interrupt、Worker finally、Service Destroy、资源重绑交错 | Worker 短暂晚退；极端平台行为仍可能影响资源回收 | 中（外部验证残余） | L2 已覆盖普通消息、分片接收、分片 ACK continuation 的关键 Destroy 交错，以及旧 Listener/Lease/Owner 防止污染替代资源；未发现 Store use-after-close、错误 ACK 或旧实例误删新实例。Worker bounded exit 与 OEM 时延仍未证明 |
| R-07 | STA/AP、双路由、VPN 和客户端隔离真实行为与模型存在差距 | Android Network、VPN 分流、AP 驱动、路由器隔离/转发变化 | 路径发现不对称、错误接口发送或真实链路不可达 | 高 | L1/L2 规则覆盖部分条件；真实环境证据缺失 |
| R-08 | 群聊/多目标语义与真实多 Android 群聊仍有距离 | 成员加入/退出/离线与消息发送并发，多个目标独立 ACK；ACK 与已预留数据报交错 | 迟到成员收到旧消息、一个 ACK 错误清除其他目标、冗余数据报、部分失败被误报 | 中 | 收件人准入与 route admission 已分离；目标级 ACK/dispatch、固定快照与空目标发现窗口三态契约、Store fail-closed、Path Gate/Lease、Socket close 与 Generation replacement 已有 L2 证据；真实多 Android 群聊仍未验收 |
| R-09 | 设备资源预算缺少真实基线 | 多路径、群聊规模、重试和长期后台运行叠加 | 空闲唤醒、Socket/线程、网络流量或电量超预算 | 中 | CI/模型计数不能替代 Android CPU、RSS、电量和真实流量测量 |

## 4. 风险详情与证据链

### R-01 — Primary Listener Lease 捕获失败后退避计数失效（已修复，L2）

- 触发链：Socket/Path 发布成功 → 第 9766 行将 udpBindFailCount 清零 → 第 9773—9777 行捕获 Ingress Context 失败并抛出 SocketException → 通用异常分支不递增计数 → 第 10102—10103 行继续按计数计算退避。
- 直接源码证据：TrackingService.java Blob 51a731754c57e2af81af8400b17fa549ebed1ea3，行 9763—9777、10031—10035、10102—10103。
- 现有防护：Listener Instance/Owner/Lease、Path Gate、Socket publication 检查、最终资源撤销及指数退避框架。
- 修复：新增 LanChatListenerRetryBackoff；只有精确 Ingress Context/Lease 捕获成功后才清零；启动与接收阶段失败统一计数，主动停止/网络代际交接不计失败。
- 状态：FIXED_AUTOMATED_REGRESSION_PASSED（L2）。修复提交 724bda901c2e4586fa2dcf5b27413dd745c7148a；Run 46470964419 8/8 success。详见缺陷台账 LAN-POSTT16-PROD-003。
- 下一步：先添加直接生产代码回归，再修复重置时机和统一失败归因；不增加周期扫描、不改变正常网络代际交接语义。

### R-02 — 多路径运行态与持久化 Peer 提示的职责边界（设计边界已澄清）

- 观察：同一稳定 Peer ID 可在 STA/AP 等多个 Path Identity 上同时完成认证；运行时 Registry 以 Peer ID → Path Fingerprint → PeerRoute 保存多条路由。SQLite 的 lan_peers 以 peer_id 为主键，只保留最新 Peer 级 endpoint/认证上下文提示。
- 直接源码证据：LanChatStore.java Blob 1e042d78c55cda2ddd0a73a0bc86ac73c5dc7218，建表第 164 行附近；upsertPeer() 第 2269 行起，insertWithOnConflict(... CONFLICT_REPLACE) 在第 2299 行附近。
- 关键设计依据：LanPathIdentity 明确声明只在 Service 生命周期内有效，不得持久化为身份或授权凭据；PeerRoute 绑定当前 Listener Generation，RouteBinding 还绑定当前 Listener/Socket。
- 为什么不直接扩表：把多个已认证 PathRoute 连同旧 Path Fingerprint、Listener Generation 或 Lease 写入 SQLite，Service/进程重建后这些运行态凭据已失效；持久化并恢复为可信路由会违反 fail-closed 契约。当前 SQLite 行是候选/兼容提示，不是重启后可直接发送的授权。
- 状态：DESIGN_BOUNDARY_CLARIFIED / NOT_A_CONFIRMED_DEFECT。多路径认证状态应只存在于当前 Service 的 Registry；持久层保留一个 Peer 级候选提示是当前兼容设计。Service 重建后必须重新发现/挑战/准入。
- 已有证据：LanChatPathRegistryTest 覆盖同一 Peer 的 STA/AP 双路径及并发准入；LanChatStoreCachedRouteTest 覆盖 Registry admission 前不可用、精确 Service Instance/Generation/Path/Endpoint 匹配及租约过期拒绝。

### R-03 — HELLO/ACK 方向性不能替代挑战认证

- 触发链：一端收到 peer.hello 并发出 peer.ack，但 ACK 未沿原挑战身份返回、nonce 不匹配或未通过 Registry admission。
- 现场线索：2026-11-29 双端日志审查中，出现 HELLO RX/ACK TX，但未观察到对应的 ACK RX/route verified 完整闭环；该日志仅说明当次现场缺少成功证据，不能单独证明协议实现缺陷。
- 已有安全防护（保持不变）：Peer Route 与 Path Identity/Socket/Lease/Generation 绑定；挑战 ACK 必须匹配 nonce/challenge 并经 Registry admission；未经准入的持久化 Peer 仅可作为挑战候选。
- 本轮最小实现：
  - 新增纯策略 `LanPeerChallengeAckPolicy`，生产 ACK 处理路径调用它分类现有准入条件；不改变 nonce、Peer、endpoint、Path/Lease/Generation 或 Registry admission 的授权规则。
  - 对仍然 pending 的挑战，拒绝日志每 nonce 最多一条，包含短 challenge ID、reason、Peer/expected Peer、expected endpoint、Ingress Path 和 Generation。
  - HELLO TX、挑战超时、route verified 记录相同短 challenge ID；超时记录区分“无响应”，拒绝日志区分“有响应但不接受”。未知/过期 nonce 不逐包记录，避免日志放大。
  - Java 策略测试覆盖广播挑战、定向 Peer/endpoint 精确匹配、无效端口、空/本机 Peer、无效 ingress、缺失/过期挑战上下文及 stale ingress；Python 源码契约测试保护生产接线和拒绝原因集合。
- 修改文件：`TrackingService.java`（Blob `b1daa13b10c2909815dabde1804db62ec1fdb298`）、`LanPeerChallengeAckPolicy.java`（Blob `b6ff3a8e29cbd7e6cbeea5b5f032ab931c8bdab2`）、`LanPeerChallengeAckPolicyTest.java`、`tests/test_lan_chat_ingress_ownership_contract.py`。
- CI：Run [46512374585](https://github.com/shua00/rebackmyphone3/actions/runs/46512374585) 8/8 Jobs success，Android Build APK、变体标记和 Artifact 上传成功；随后 Run [46512453217](https://github.com/shua00/rebackmyphone3/actions/runs/46512453217) 在最新 HEAD 上通过 Python 源码契约检查。后一个 Run 的 Android Job 因只修改 Python 测试而按 path filter 跳过，不能单独作为 Android 证据；Android 证据来自前一个完整 Run。
- 状态：IMPLEMENTED_L2_CI_PASSED / FIELD_EVIDENCE_INCOMPLETE；仍是可观测性风险，不计作已确认生产缺陷。
- 剩余缺口：没有 L4 Android 平台网络证据或 L5 OEM 真机证据。CI 通过不证明现场热点、VPN 分流、STA/AP、双路由或客户端隔离问题已解决。
- 下一步：在后续获准现场验收中，以 challenge ID 串联两端事件；若失败，先按 reason 分类并核对两端 Path/Lease/Generation，再决定是否需要生产逻辑修改。

### R-04 — Outbox 恢复调度与资源开销（连续失败唤醒子风险已修复，整体事件风暴仍待现场校准）

- 已有防护：单飞重试、重复计划合并、目标级持久化 attempt/next_retry 时间、恢复事件冷却、每批和总自动重试预算、ACK 与路由刷新分离。
- 已有证据：Android Store/RetryPolicy 测试和 T2/T4 模型场景覆盖目标级状态、冷却、预算和恢复；参见缺陷台账与生产追踪矩阵。
- 缺口：现场日志曾出现扫描/探测较频繁的线索，但没有把每次唤醒原因、目标 attempt、next_retry、ACK 状态和 route refresh 全部关联；不能仅凭日志行密度判断退避无效。
- 状态：PROTECTED_BUT_NOT_FIELD_CALIBRATED。
- 下一步：未来出现真实问题时先增加结构化计数/事件关联，再决定是否调整调度策略；避免现在就套用固定 2/5/15/30 秒建议。

### R-05 — Durable Inbox 完成后 final ACK 丢失的恢复缺陷（已修复，L2 CI 通过）

- 发现链：完整 fragment set → 重组通过 → Inbox commit 成功 → partial session 删除 → final chat.ack 丢失 → 发送端 completion probe 只重发最后一片 → 接收端修复前重新创建只有最后一片的 session → session 数量不足，不能重发 final ACK。
- 生产证据：修复前 TrackingService.java Blob `663789cf3691a68a03d8c5694a87cf12305eca8b`，第 9258—9271 行；发送端 completion probe 同 Blob 第 8927—8933 行；LanChatStore.java 修复前 Blob `1e042d78c55cda2ddd0a73a0bc86ac73c5dc7218`，第 1978—2086 行。
- 根因：接收端没有将 durable Inbox 作为已完成消息的权威状态用于 final ACK 重放；partial session 清理后，完成探测被当成新会话的一片。
- 修复提交：`18f05fc5377d6c485f9bf02f0cef424edc6f8322`。Store 在创建 partial session 前查询 Inbox，要求创建时间、UTF-8 字节长度和 SHA-256 完全匹配才返回 `delivered`；冲突消息拒绝。生产协调组件在 `delivered` 情况下重发 fragment ACK 与最终 chat ACK，不重建缓存、不重复写 Inbox。
- 新增生产协调 seam：`LanChatFragmentReceiveCoordinator`；TrackingService 仍持有 Socket、Executor、Ingress Lease 和 ACK 实际发送权。
- 新增测试：`LanChatFragmentReceiveCoordinatorTest`、`LanChatStoreDeliveredFragmentTest`；覆盖乱序完成、Inbox commit 失败、final ACK 丢失后的 completion probe、stale ingress 和冲突摘要拒绝。
- 状态：FIXED_L2_CI_PASSED。修复提交 `18f05fc5377d6c485f9bf02f0cef424edc6f8322`；最终验证 Run `46476367356` 的 8/8 Jobs 全部成功，Android Build APK、变体标记和 Artifact 上传均成功。详见缺陷台账 `LAN-POSTT16-PROD-004`。
- 证据边界：源码控制流确认 + 生产协调层/SQLite/Robolectric 自动化回归 + Android CI 构建测试达到 L2；Linux/Windows 模型与 Windows Socket 检查另有通过证据，但不提升为 Android 平台 L4。尚无 L4/L5 设备证据。
- 下一步：R-05 不再需要重复修复或重跑同一 CI。转向 R-03：审计 challenge/ACK/route admission 的事件关联和拒绝原因可观测性；先读现有日志与生产实现，确认缺口后再决定最小改动。

### R-06 — Secondary Listener Worker 生命周期（核心 L2 交错已覆盖；退出时限/OEM 边界仍开放）

- 审计范围：secondary worker reservation/start/receive/finally、路径撤销、stop、Socket close、Service onDestroy，以及 Runtime/Path Owner 生命周期。
- 已确认的生产防护：Worker/Socket/Lease/Instance 按身份发布与撤销；stop 先 revoke Owner/Lease，再 close Socket、interrupt Worker，finally 只能 compare-and-remove 自己的 Instance；Service Epoch 关闭后不再安排重试。
- 普通消息：`destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck` 验证已接受的有效 `chat.message` 在 Destroy 后仍完成 SQLite commit，Store 引用保持到 IO Executor terminated，旧 ingress Lease 阻止 ACK；`destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop` 验证 Destroy 后晚到任务提交被拒绝、reservation 清理且不发成功 ACK。
- 分片接收：`destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck` 验证多片有效认证分片在 Destroy 后完成 Inbox commit，Store 不提前关闭，旧 ingress Lease 阻止最终 chat.ack。
- 分片 ACK 续传：`destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap` 验证 fragment ACK bitmap 先持久化；Destroy 关闭 Fragment Send Executor 后，迟到 continuation 被拒绝、active/pending coalescing key 清理，bitmap 保留。
- 旧实例隔离：`LanChatListenerRuntimeTest` 覆盖 stale receive loop 无法移除同路径 replacement、旧 Lease 无法移除新 Lease、Generation handoff 不干扰健康的其他路径、Owner 撤销与 Lease 绑定。另有 Service recreation 测试确认新实例身份与 live lifecycle state 独立。
- 结论：上述证据已覆盖此前列为待补的 fragment receive 与 Fragment Send continuation 关键交错；不应再笼统描述为“分片和多 Executor 级联未覆盖”。但这些测试不等于穷举所有 Peer/Control/ACK/Fragment executor 的所有排列，也不证明跨 Service 的真实 UDP 续传闭环。
- 剩余边界：Worker 没有 bounded join，因而无法证明它一定在 `onDestroy()` 返回前终止；已观察到受控处理回调下 Worker 可短暂晚于 Destroy 返回。当前没有证据表明这导致 Store use-after-close、旧 Worker 污染新 Listener 或实际线程泄漏。Android OEM 对 Socket close/interrupt 的实际退出时延仍未验证。
- 状态：`L2_CORE_DESTROY_INTERLEAVINGS_CONFIRMED / STALE_INSTANCE_ISOLATION_CONFIRMED / WORKER_EXIT_BOUND_UNPROVEN / OEM_FIELD_VALIDATION_PENDING / NO_CONFIRMED_PRODUCTION_DEFECT`。
- 下一步：不新增 Executor 全排列测试，不预先添加 bounded join。只有发现可复现的资源污染、Store 访问越界或真实线程泄漏证据时，才重新开启生产修复评估。OEM/真机验证仍需用户明确授权。

### R-07 — 真实网络拓扑与平台差异

- 已有证据：三节点模型明确区分广播域、单播 ACL 和方向性；Android 路径选择/Socket binding 等生产策略有单测。
- 缺口：真实 Android Wi-Fi 驱动、STA/AP 同时工作、AP 客户端隔离、双路由转发、V2RayNG/VPN 分流、系统 Network 绑定和端口占用并未由 L1/L2 证据覆盖。
- 状态：REAL_ENVIRONMENT_GAP。
- 下一步：先用已保存的 ZTE/Note8/R4X 日志校准模型假设；真机矩阵仍需用户明确授权后执行。

### R-08 — 群聊与多目标隔离（目标级 ACK/dispatch 与收件人窗口契约已有 L2 证据；真实多 Android 仍待验收）

- 路由准入与消息收件人准入已分离：route admission 不再扩张旧消息 target；Python rescue2.py、chat.py、server2.py 的 peer recovery 同样不再通过 route-based fan-out 添加旧消息目标。
- 已知 Peer 的收件人快照在消息创建时固定；非空快照进入 pending，未知 Peer 的 ACK 不扩张集合。只有空快照保留 discovery_pending，并在首次实际广播后打开有界发现窗口；窗口内认证消息 ACK 可建立仅属于该消息的临时目标。该三态契约已有真实 Secondary UDP 入口 L2 测试。
- 目标级 ACK/dispatch 协调、Store fail-closed 查询、多目标长消息 ACK 交错、八片 flight 选择性重传、生产 Path Datagram Sender、Path Lease/Path Gate、Socket close 与 Path Generation replacement 均已有 L2 自动化证据。
- 最近完整 CI Run [46557916573](https://github.com/shua00/rebackmyphone3/actions/runs/46557916573) 8/8 Jobs success；Android 单测/Debug 与精简 Release 构建、Python、Windows Socket、双平台模拟器和 Rescue2 参考模型通过。
- 当前状态：目标级 Store/dispatch 与普通 ACK 收件人三态契约均已有 L2 证据；真实多 Android 群聊、热点/VPN/双路由仍未验收。
- **策略决策已更新（2026-12-08）：** R-08 采用 WINDOW 单策略，不实现 FIRST_FLIGHT；不再把缺少 flight identity 视为产品语义缺陷。fragment ACK 的索引范围/窗口/endpoint 校验仍须按既定规则验证，但不要求它证明来自首次实际广播而非后续 retry。
- **当前真实实现差距：** Android 与 Python 仍固定 10 秒，并在首次实际发现发送时写入 deadline；当前决策要求消息创建时快照可配置时长并持久化绝对 deadline，且配置变化不影响已创建消息。默认时长候选 2/5/10 秒尚未定稿。
- **窗口关闭边界：** 只拒绝新增 Peer；已准入目标的 ACK、重试、恢复继续。物理多 Android 行为仍待获准验收；不把 R-06 Service Destroy 生命周期测试归入本风险。R-08 保持 OPEN。

### R-09 — 真实设备资源基线

- 已有证据：CI 有测试耗时、Artifact 大小和部分 Python 进程指标；模型可统计逻辑操作次数。
- 缺口：Android 设备 CPU/RSS/电量/空闲唤醒/真实 UDP 字节与包数尚未采集。
- 状态：BASELINE_MISSING。
- 下一步：在明确设备验收批次中先测基线，再讨论预算；不凭模型或 CI Runner 数据设定设备阈值。

## 5. 第一轮实施顺序（不扩大测试数量）

1. R-01 已完成 L2 修复与自动化回归；仍待 L4/L5 设备证据。
2. R-02 已完成职责边界澄清：不持久化运行态多路径认证路由；后续只有真实需求要求跨 Service 保留多个候选 endpoint 时，才单独设计非授权候选表。
3. R-05 已修复并通过 L2 CI（Run `46476367356`）；不代表已取得 Android 平台或 OEM 真机证据。
4. R-03 优先改善事件关联和拒绝原因可观测性；不改变认证不变量。
5. R-04 连续失败恢复唤醒已完成 L2 修复；更广泛的事件风暴与真实设备资源基线仍待后续现场证据。
6. R-06 已有有效认证消息 accepted-task drain、late submission rejection 与 ACK 抑制的 L2 证据；下一步只评估 fragment/多 executor 级联边界及 Worker 退出上界，不预先增加 bounded join。
7. R-07、R-09 等待明确授权的真实环境验证；真机验收当前暂停。
8. R-08 的固定收件人快照、空目标首次发现窗口、普通 ACK 三态准入及 ACK/dispatch 隔离已有 L2 生产入口/loopback 证据；剩余真实多 Android 群聊与物理网络行为待获准验收.

## 6. 与其他文档的关系

- LAN_P2P_SIMULATION_DEFECT_LEDGER.md：缺陷事实、根因、修复和回归证据的权威台账。
- LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md：仿真模型、Android 生产类测试与真机边界映射。
- LAN_P2P_SIMULATOR_PHASE_REVIEW_2026-11-30.md：T1—T16 阶段复盘，不因本图谱建立而改变历史结论。
- PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md：项目级方法原则、原文讨论与渐进应用路线。
- README.md：项目文档总索引。

## 7. 更新规则

- 新增风险必须说明触发条件、后果、已有防护、证据层级、未覆盖范围和下一步。
- 风险关闭必须有修复前失败、修复后通过、相关旧场景回归和适用证据等级；静态审计不能单独关闭行为风险。
- 风险状态变化时同步更新本图谱与缺陷台账；只属于未知环境差异的风险不强行登记为生产缺陷。
- 每轮只选择最高收益且证据足够的一项推进；若没有新证据，不为保持活跃而增加测试。


### R-08 补充 — 目标级 ACK/dispatch 竞态已修复（L2）

- 原始竞态：`markAttempt()` 的 SQLite reservation commit 与 UDP dispatch 之间，ACK executor 可以先将同一目标置为 acked；发送路径若不复核目标状态，仍会发出已无必要的数据报。
- 当前生产防护：`LanChatTargetDispatchCoordinator.dispatchIfPending()` 在目标级公平锁内先复核最终 ACK，再按需复核当前 fragment ACK，最后只发送一个数据报；最终 ACK 与 fragment ACK 的 SQLite 写入通过同一目标锁执行。
- 覆盖范围：主路径单播/分片/完成探测、备用路径单播/分片/完成探测、ACK 驱动分片续传；首次广播没有确定 Peer ID，不伪造目标锁，仍依靠首轮消息级 ACK 建立 message-scoped target。
- 并发边界：锁按 messageId + peerId 隔离；不同 Peer 不共享目标锁；不把 SQLite transaction 跨越 Socket send；不锁整个 fragment window；原 Path Generation/Lease Gate 仍负责网络资源有效性。
- CI Run [46536308733](https://github.com/shua00/rebackmyphone3/actions/runs/46536308733) 8/8 Jobs success，包含 Android testDebugUnitTest、Debug/精简 Release APK、Python、Linux/Windows 三节点模拟器、Rescue2 双平台模型及 Windows Socket Binding。
- 状态：`FIXED_L2_COORDINATOR_CI_PASSED / L4_L5_PENDING`。协调器单测直接覆盖生产 seam，但未在真实 Android 网络上执行 TrackingService + DatagramSocket 注入；Store fail-closed SQL 查询已由 `LanChatStorePersistenceTest` 的两项 SQLite/Robolectric 测试覆盖，Run 46537380201 8/8 Jobs success。不得把本条 L2 结论扩展为真实多 Android 群聊验收。


### R-08 补充 — Store 状态查询已获得 SQLite/Robolectric 直接回归

- `targetDispatchStateQueriesTrackFinalAndFragmentAcks` 验证 pending、单片 ACK 与 final ACK 的读取语义。
- `targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows` 验证目标缺失、位图格式异常和 SQLite 读失败均 fail closed。
- Run [46537380201](https://github.com/shua00/rebackmyphone3/actions/runs/46537380201) 8/8 Jobs success，Android 单测、Debug APK、精简 Release APK 及上传成功。
- 更新后剩余缺口：真实 TrackingService/DatagramSocket 注入、完整 8-fragment flight 的全部 ACK 排列、空目标发现窗口的更强冻结契约、L4/L5 设备证据。


### R-08 补充 — 多目标长消息 ACK 交错联合测试

- `perTargetCoordinatorKeepsLongMessageFragmentAcksIsolatedAcrossPeers` 使用真实 `LanChatStore` SQLite/Robolectric 与生产 `LanChatTargetDispatchCoordinator`，模拟同一消息两个 Peer、每目标 10 片的 ACK/dispatch 交错。
- 测试证明 Peer A 的 fragment ACK 等待 A 当前数据报时，Peer B 仍可 dispatch；A 的 fragment ACK 只阻止 A 对应片段；A 的 final ACK 和 completion-probe 禁止不影响 B 的未确认片段。
- Run [46538201678](https://github.com/shua00/rebackmyphone3/actions/runs/46538201678) 8/8 Jobs success，Android 单测与 Debug/精简 Release APK 成功。
- 剩余缺口：这不是实际 TrackingService + DatagramSocket 的网络注入，也未穷举 8-fragment flight 所有 ACK 顺序；真机验收仍暂停。


### R-08 补充 — 八片 flight 选择性重传顺序测试

- `eightFragmentFlightInterleavesAcksAndSelectivelyResendsOnlyMissingParts` 覆盖首轮 0..7 flight、flight 内 fragment 2/7 ACK 到达、同窗口重试只发送剩余 6 片、全部 bitmap ACK 后 completion probe、final ACK 后禁止 probe。
- Run [46538930829](https://github.com/shua00/rebackmyphone3/actions/runs/46538930829) 8/8 Jobs success，Android 单测及 Debug/精简 Release APK 成功。
- 当前 L2 已覆盖 Store + coordinator 的多 Peer 隔离和八片 flight 选择性重传；仍缺真实 DatagramSocket 网络注入及 L4/L5 真机证据。


### R-08 风险图谱增量 — 目标 dispatcher 与真实 UDP loopback（2026-12-01）

- 新增生产目标发送 seam `LanChatTargetDatagramDispatcher`；TrackingService 的固定目标数据报发送与 ACK mutation 共用该 seam。生产 sender callback 仍调用原 `sendLanUdpPacket`，Path Gate / Path Generation 所有权未转移。
- L2 loopback 测试真实使用 DatagramSocket 收包，并与 SQLite target 状态、同目标 ACK 排队和不同 Peer 并发交错：A 的发送完成后 ACK 获得 gate，A 后续数据报被抑制；B 在 A 被阻塞期间仍可发送。
- 测试夹具曾两轮失败：临时端口不属于生产允许的 Peer endpoint 端口，Store 因没有合法 target row 正确 fail-closed；第三轮改用协议端口 8888 作为 route metadata、临时端口作为真实 loopback 接收端后通过。不要把夹具错误记为生产故障。
- Run [46543929483](https://github.com/shua00/rebackmyphone3/actions/runs/46543929483) 8/8 Jobs success；Artifact 814,591 bytes，ID `15438231484`。
- 尚未覆盖真实 TrackingService 实例、`LanChatDispatchContext`、`LanDispatchGate` 与 `LanPathLifecycle` 的组合，也未覆盖真实 Wi-Fi/热点、丢包/乱序、Socket close 或 path-generation 变化。R-08 继续 OPEN。


### R-08 增量 — Path Lease / Path Gate 已加入真实 loopback 时序（2026-12-01）

- 真实 DatagramSocket loopback 发送现在经过实际 `LanChatDispatchContext.dispatch()`，由真实 `LanChatListenerRuntime.Lease`、`LanPathVersion`、`LanPathResourceOwner`、`LanPathLifecycle` 和 `LanDispatchGate` 授权。
- 目标级 ACK gate 与 Path Gate 两层均参与同一发送时序：A 发送回调被屏障暂停时 ACK 排队；B 独立目标发送可成功；A 释放并完成首包后 ACK 落账；A 后续数据报不再抵达 loopback receiver。
- Run [46544902240](https://github.com/shua00/rebackmyphone3/actions/runs/46544902240) 8/8 Jobs success；Artifact 814,824 bytes，ID `15437912998`。
- 剩余缺口从“没有 Path Gate 组合证据”收窄为“尚未运行真实 TrackingService 私有 sender wrapper；尚无物理 LAN / Wi-Fi / 热点 / 路径切换 / UDP 丢包乱序和 Socket close 注入”。R-08 保持 OPEN。


### R-08 风险图谱增量 — 生产 Path Datagram Sender 可直接测试（2026-12-01）

- 新增 `LanChatPathDatagramSender`，把 `LanChatDispatchContext.dispatch()`、`LanDispatchGate` 授权、Socket close 检查与 `DatagramSocket.send()` 封装为可直接测试的生产 helper；TrackingService 私有 `sendLanUdpPacket()` 保留诊断计时/日志并委托此 helper。
- loopback 测试现在调用与生产完全相同的 `LanChatPathDatagramSender` 实例方法，而非测试代码复制路径授权逻辑；目标 ACK dispatcher 与 Path Sender 两层生产 seam、SQLite、真实 DatagramSocket 同时参与。
- Run [46546196901](https://github.com/shua00/rebackmyphone3/actions/runs/46546196901) 8/8 Jobs success；Artifact 815,114 bytes，ID `15438663045`。
- Run [46545875291](https://github.com/shua00/rebackmyphone3/actions/runs/46545875291) 的 3 项 Python 失败为旧静态契约仍在检查已移动的源码语句，已同步更新并在后续 Run 全绿。
- 剩余缺口：完整 TrackingService logging wrapper、物理 LAN / Android Wi-Fi/热点切换、Path Generation 并发撤销、UDP 丢包/乱序/Socket close 和 OEM 真机行为。R-08 保持 OPEN。


### R-08 风险图谱增量 — Path Lease 撤销后不产生 UDP 数据报（2026-12-01）

- 真实 loopback 集成测试在成功发送 A/B 数据报后，通过 Path Gate 写锁撤销 ResourceOwner 并移除原 Listener Lease；随后对仍 pending 的 Peer B 调用同一生产目标 dispatcher + Path Sender。
- Path Sender 对 stale `LanChatDispatchContext` 拒绝发送，抛出 `SocketException`，loopback receiver 未收到第三个数据报。证明目标级状态通过不代表路径授权自动通过。
- Run [46546941058](https://github.com/shua00/rebackmyphone3/actions/runs/46546941058) 8/8 Jobs success；Artifact 815,155 bytes，ID `15439595433`。
- 仍未覆盖真实物理网络切换、Android Wi-Fi/热点事件、socket close 与网络丢包/乱序。R-08 保持 OPEN。

## 2026-12-01 R-08 补充记录

风险图新增 Socket close 与旧 Context 跨 Generation 借用风险的 L2 验证证据；仍保留 TrackingService 生命周期及真实网络层证据缺口。


### R-06 风险图谱增量 — Secondary Listener 销毁与 Store drain（2026-12-01）

- `TrackingServiceLifecycleTest.destroyRevokesAndStopsSecondaryListenerWorker` 通过真实 Service Destroy 编排验证 Secondary Owner revoke、Socket close、Runtime Lease/Instance remove、Worker interrupt/exit。
- CI Run [46552854642](https://github.com/shua00/rebackmyphone3/actions/runs/46552854642) 8/8 Jobs success；Android 单测、Debug 与精简 Release 构建、APK Artifact upload 成功（Artifact ID `15442885277`）。
- 风险边界：测试 Worker 是受控替身，不是生产 receive loop；生产 stop 路径没有 join Secondary Worker。Socket close/interrupt 预期唤醒 receive，但不能将预期等同于完整线程退出证明。
- Store 关闭顺序仍是 Executor shutdown → 等待 accepted tasks drained → close SQLite。检查到的 packet dispatch 对 shutdown rejection 有显式处理；目前没有证据证明 Store 会被晚到任务访问。后续应针对真实 receive loop 正在处理数据报时的 Destroy 交错补证，而非先改生产逻辑。
- R-06 继续 OPEN；物理 LAN/Wi-Fi/热点/OEM 验收仍未启动。


- 测试名称已由 `destroyRevokesAndStopsSecondaryListenerWorkerBeforeStoreDrain` 收窄为 `destroyRevokesAndStopsSecondaryListenerWorker`，避免暗示未被直接断言的 Store drain 顺序；rename-only 提交 `72e9ed0b` 的 CI Run [46555653201](https://github.com/shua00/rebackmyphone3/actions/runs/46555653201) 8/8 Jobs success（Artifact ID `15443426810`）。


### R-06 风险图谱增量 — 生产 Secondary receive loop 的 Destroy 交错（2026-12-01）

- 通过真实 `startSecondaryLanChatListener()` 启动生产接收循环，并向 loopback UDP 8888 发送数据报；测试在包处理入口阻塞后执行真实 Service Destroy。
- 已验证 Destroy 会 revoke Owner、close Socket、remove Runtime Lease/Instance、interrupt 正在处理数据报的 Worker；释放屏障后真实 receive loop 退出。
- 新观察：Secondary Worker 没有 join，故当处理回调尚未返回时，Service Destroy 可以先返回，Worker 短暂存活。不能将“socket closed”误读为“线程已终止”。
- 测试使用无效帧，未进入 authenticated packet 的 Store/ACK/异步持久化分支；因此 Store drain 与有效消息处理中 Destroy 的竞态仍未证明。
- CI Run [46557916573](https://github.com/shua00/rebackmyphone3/actions/runs/46557916573) success，Android 单测/Debug/精简 Release、Python、Windows Socket、双平台模拟器和 Rescue2 参考模型通过；Artifact ID `15444421479`。
- 后续重点：用有效认证帧覆盖 Destroy 后的 Store 读取、Executor 提交拒绝、ACK 不发送及 Store close 时序。先测试再决定是否需要 Worker bounded join；不要无证据加阻塞等待。


### R-06 风险图谱增量 — 有效 authenticated message 的 Store drain 与 late rejection（2026-12-01）

- `destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck`：有效 `chat.message` 已进入生产 IO Executor；Destroy 后继续完成 SQLite inbox commit，Store 引用在 Executor termination 前保持，旧 ingress Lease 阻止 `chat.ack`。
- `destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop`：有效认证帧在真实 receive loop 已收到、handler 尚未执行时遇到 Destroy；Executor 已 shutdown，晚到提交被拒绝，接收 reservation 清理，无成功 ACK。
- 源码关闭顺序与测试相符：Service Epoch/Path Owner revoke → ingress teardown → Executor shutdown → 等待相关 Executor terminated → Store reference clear → SQLite close。
- CI Run [46566357188](https://github.com/shua00/rebackmyphone3/actions/runs/46566357188) 8/8 Jobs success；Android 单测/Debug/精简 Release、Python 609 项、Windows Socket、双平台模拟器与 Rescue2 参考模型通过；Artifact ID `15447868131`，815,456 bytes。
- 当前没有发现生产 Store use-after-close 或 Destroy 后误发 ACK；R-06 仍保留 Worker bounded join/OEM 退出边界，不因 L2 证据关闭风险。


### R-06 增量：有效认证分片的 Destroy / Store / ACK 交错（2026-12-01）

- destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck 使用真实 Secondary receive loop + loopback UDP + 多片有效认证 chat.fragment，确认每片先获得 fragment ACK；最后一片在生产 Inbox commit 前暂停。
- Destroy 后释放已接受的 IO 任务，真实 Inbox SQLite commit 成功；Store 引用保持到 IO Executor terminated 后才清空；旧 ingress Lease 阻止最终 chat.ack。因此 fragment ACK 只代表分片缓存已持久化，不代表整条消息最终送达。
- 首轮 CI 失败原因为测试发送端使用随机临时 UDP 源端口，不符合生产分片接收端口白名单；测试发送端改用 8887 后通过。没有生产代码修复。
- 最终 CI Run [46570411051](https://github.com/shua00/rebackmyphone3/actions/runs/46570411051) 8/8 Jobs success；Artifact ID 15449692479，815,544 bytes，SHA-256 faf7a9136bbb09e2bb18308ce4c3b8ea568f6fa9c65fe8080aaa55dd310121f8。
- 证据等级 L2；未发现 Store use-after-close 或 Destroy 后最终 ACK 越权，不登记生产缺陷。fragment ACK / Peer route Executor 的所有组合级联尚未逐一实测，R-06 保持 OPEN。


### R-06 增量：Fragment ACK → Fragment Send Executor Destroy 交错（2026-12-01）

- 新增确定性测试 destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap：真实 Secondary Listener + loopback UDP + 有效认证 chat.fragment.ack；在 ACK bitmap SQLite 提交完成、Fragment Send Executor.execute 即将发生时暂停。
- Destroy 先关闭 Fragment Send Executor，再释放提交屏障；生产提交边界收到 RejectedExecutionException，现有 catch 清理 active/pending 合并键，持久化 bitmap 保留。
- 生产代码只增加包内 executeLanChatFragmentAdvance(Runnable) 测试边界，默认仍直接委托原 Fragment Send Executor；没有新增运行时线程/队列。没有发现生产缺陷。
- CI Run [46573259712](https://github.com/shua00/rebackmyphone3/actions/runs/46573259712) 8/8 Jobs success；Artifact ID 15452006126，815,178 bytes。
- 证据等级 L2。未覆盖下一窗口实际 UDP 发送、跨 Service 重启恢复和 Peer/Control Executor 全组合交错；R-06 保持 OPEN。


### R-06 剩余计划复核 — 自动化范围收敛（2026-12-01）

- R-06-A：现有 broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable 已覆盖逐 Peer ACK bitmap 持久化及 SQLite close/reopen 恢复；生产 Listener 恢复入口安排 Outbox retry，统一发送路径重新读取 bitmap 并按 8 片窗口跳过已 ACK 分片。无需重复增加 Store 重启测试。
- R-06-B：只读追踪 peer.hello → Peer Executor、peer.ack → Control Executor → Path Registry / Peer recovery。任务在执行前后校验原 ingress context；销毁先关闭 Service Epoch，再 shutdown Peer/Control/Send/Scheduler，调度包装层在执行时再次检查 serviceDestroyed。未发现可确认的生产缺陷。
- 不新增 Executor 全排列测试，不添加 bounded join，不为 loopback 测试放宽 advanceLanChatFragmentWindow() 的 site-local 来源限制。
- **R-06 自动化收尾计划已收敛；风险项仍 OPEN（外部验证残余）**：尚无单个跨 Service 真实 UDP 续传闭环；Secondary Worker 在 OEM 上的实际退出时延、物理 Wi-Fi/热点行为仍需未来真机验收。L2 不等于 L4/L5。


### R-08 风险图谱增量 — 普通 chat.ack 首次发现窗口准入（2026-12-01）

- 新增真实生产入口测试 `ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow`：Secondary Listener 收到 HMAC 认证普通 `chat.ack`，经生产 ACK Executor 后落入真实 SQLite Store。
- 测试开放窗口用例最初失败，确认生产缺陷：`processAuthenticatedLanChatAck()` 的 200ms route grace 结束后，无 reusable route / persisted endpoint 时仍拒绝 ACK，即使消息自身 discovery window 仍开放。
- 修复后：窗口仍开放时接受该条消息的 authenticated ACK，创建 message-scoped `acked` target；不提升 `verifiedChatPeers` / reusable route；不改变 deadline。窗口过期后仍拒绝迟到 ACK。
- 这修正了此前“普通 ACK 正向测试必须使用 site-local route 才能证明准入”的判断：本语义验证的是消息级发现 ACK，不要求先创建可信 Peer route；没有放宽 Path Registry 的 loopback 安全约束。
- CI Run [46584247215](https://github.com/shua00/rebackmyphone3/actions/runs/46584247215) 8/8 Jobs success，Android 单测、Debug/精简 Release APK、Python、Windows Socket、双平台三节点模拟器及 Rescue2 模型通过；Artifact ID `15455763058`。
- 证据等级 L2；未覆盖物理 LAN / Wi-Fi / 热点 / VPN / OEM。R-08 保持 OPEN，不能将 loopback 结果升级为 L4/L5。


### R-08 风险图谱增量 — 固定快照未知 Peer ACK 不扩张（2026-12-01）

- 扩展真实 Secondary Listener 测试：非空快照中只有 `ordinary-chat-fixed-peer`；未列入快照的发送方通过认证普通 `chat.ack` 进入生产入口后，SQLite target 集合仍只有原 Peer，状态仍为 pending。
- 同一生产入口测试现覆盖三种状态：固定快照拒绝未知 Peer；空快照开放发现窗口允许消息级临时 ACK target；空快照发现窗口过期后拒绝迟到 ACK。
- 契约结论：已知 Peer 在消息创建时形成固定收件人快照；只有空快照进入首次发现窗口，窗口内的有效 ACK 可按 message_id 建立临时目标。Peer route admission 不扩张旧消息；消息级 ACK 也不升级 reusable Peer route。
- CI Run [46584899400](https://github.com/shua00/rebackmyphone3/actions/runs/46584899400) 8/8 Jobs success；Artifact ID `15456921876`，815,850 bytes。
- L2 自动化契约覆盖已齐；R-08 仍因真实多 Android 群聊、物理 LAN/Wi-Fi/热点/VPN/OEM 行为未验收而保持 OPEN。当前不启动真机验收。


### R-06 证据校正补充（2026-12-01）

- 本轮复核分支 HEAD：`636f4bac8dcc836aa8b98470f232d222210e78e0`。本次只校正风险描述与证据导航，没有修改生产代码或测试代码。
- 进一步确认 `TrackingServiceLifecycleTest` 已覆盖普通消息 accepted-task drain / late rejection、认证分片 accepted-task drain、fragment ACK bitmap 持久化后 continuation 被 Destroy 拒绝；`LanChatListenerRuntimeTest` 已覆盖旧实例/Lease 无法移除 replacement、同一路径代际交接及独立路径隔离。
- 因此，旧记录中“尚未覆盖分片消息全链路”及“下一步再评估是否补 fragment receive/ACK 交错”的表述已由本补充及 R-06 主节收敛。历史增量保留为当时审查快照，不应覆盖本次更新后的结论。
- 没有运行新 CI；历史 Run 证据仍只适用于其各自提交。Worker 退出时限、OEM 行为和物理网络验证继续保持未证明。


### R-03 诊断完整性复核（2026-12-01，只读）

- 当前生产策略 `LanPeerChallengeAckPolicy.evaluate()` 在 `store.upsertPeer()` 之前执行，检查 live ingress、pending nonce、挑战 Ingress、Path/Socket/Generation/Lease 匹配、Ingress current、Peer 身份、来源端口及定向 Peer/endpoint。未发现本轮静态审查可证明的准入绕过。
- 已有挑战事件关联：HELLO TX、pending challenge timeout、pending challenge ACK rejection、route verified 使用 `peerChallengeTraceId(nonce)`；拒绝日志按 nonce 去重。Java 策略测试覆盖广播/定向挑战、身份/端口/路径/生命周期拒绝；Python 源码契约检查生产接线和关键日志字段。
- **缺口 A — HELLO TX 语义不精确：** `sendPeerHello()` 对每个端口的 `sendLanUdpPacket()` 失败分别捕获后继续；循环结束仍写入 `P2P peer.hello TX`，没有累计成功数据报数。因此全端口发送失败时也可能留下 TX 事件。应区分“尝试发送”与“至少一个数据报成功提交给 Socket”。
- **缺口 B — ACK 后续失败未贯穿 challenge ID：** Control Executor 中的 Store upsert 失败、Path Registry admission 失败、`markPeerRouteRegistryAdmitted()` 失败、Control Executor rejected，以及部分 stale-context 早退路径，没有统一输出 challenge ID + 阶段结果。因而 TX/ACK 收到后不出现 route verified 时，不能仅凭当前日志稳定区分具体失败阶段。
- **缺口 C — 广播挑战拒绝采样：** `pendingPeerChallengeRejectionLogged.putIfAbsent(nonce,...)` 对同一 nonce 只保留首个拒绝原因。它能限制日志放大，但多个不同 Peer 在同一广播挑战下被拒绝时，后续原因不可见。该行为是当前限流取舍，不应误称为完整逐 Peer 诊断。
- **证据边界：** 当前 Java 测试验证策略决策；Python 测试是源码契约检查，断言生产代码包含关联日志字段/调用顺序。未发现实际 FileLogger 输出的运行时集成测试，也没有双端真实日志的 challenge ID 闭环验证。
- **判断：** 这是可观测性完整度问题，不是已确认的认证安全缺陷。不要改变 nonce、Peer/endpoint、Ingress Lease/Generation 或 Registry admission 规则来修复日志问题。
- **建议的最小后续设计（尚未授权实施）：** 统一使用已有短 challenge ID；HELLO 事件记录 attempted/succeeded datagram 计数或明确区分 TX_ATTEMPT/TX_PARTIAL/TX_FAILED；异步 admission 各失败出口记录有限状态阶段与 reason；广播挑战拒绝保留有界的每 Peer 首次拒绝摘要，或明确记录 dropped-rejection count。不得增加线程、队列、周期任务或新的日志存储系统。
- 本轮只读；没有修改生产代码/测试代码，没有运行 CI，也没有现场验收。


### R-03 最小诊断修正实施记录（2026-12-01）

- 当前实现提交：`44b0665488c3eaed9d1036a8ec9f017ac37f7358`；CI Run [46630574162](https://github.com/shua00/rebackmyphone3/actions/runs/46630574162) 全部 8 个 Jobs success。
- `sendPeerHello()` 现在分别统计实际进入 guarded socket dispatch 的 `attemptedCount` 和正常返回的 `sentCount`。零成功时输出 `dispatch_failed` 并清理本次 pending challenge；有成功但部分失败时 TX 标记 `status=partial`；全部成功标记 `status=sent`。成功只表示本机发送调用正常返回，不表示对端已收到。
- HELLO 单端口失败、HELLO 创建失败、超时任务调度失败均带短 challenge ID；超时调度失败也记录 stage。
- ACK 后的 Store unavailable/write failure、异步 Control Executor rejection、Registry failure、durable Registry marker failure，以及关键阶段的 stale Ingress 早退，统一调用 `logPeerChallengeStageFailure()`，记录 challenge ID、stage、reason、Peer、Path、Generation。Directed Challenge 的短 ID 在 pending nonce 清理前捕获，避免异步任务失去关联。
- 原有 `pendingPeerChallengeRejectionLogged` 按 nonce 去重策略保持不变；没有增加逐 Peer 拒绝状态、线程、队列、定时器、持久化字段、类或依赖。认证策略、nonce/Ingress 绑定、Peer/endpoint 校验、Registry admission 顺序均未放宽或改变。
- **改动规模（相对 R-03 实施前 HEAD 2f86ff9）：** `TrackingService.java` +75/-14，净增 61 行；`tests/test_lan_chat_ingress_ownership_contract.py` +41/-2，净增 39 行；新增生产类 0，新增辅助方法 1，新增线程/队列/定时器/依赖均为 0。
- **CI 证据：** Python 611 tests passed（1 skipped）；Android `testDebugUnitTest`、`assembleDebug` 成功；`assembleRelease -PincludeDiagnostics=false` 成功；Linux/Windows 三节点模拟器、Rescue2 参考模型、Windows Socket Binding 全部成功。Artifact ID `15479513344`，816,894 bytes，SHA-256 `cbfd130e5f81d1bc116aa938159e9494a711059a1bda071166b8c069006d337e`。
- **测试观察：** 前一轮 CI Run 46629579104 第一次 Android 单测运行中，R-06 的 `destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap` 在 Destroy 后 bitmap 读取断言失败；同一 Run 的第二次 Build Job 重跑成功。最终包含本轮最新代码的 Run 46630574162 第一次执行即全部通过。该时序敏感现象作为 R-06 测试观察保留；本批没有修改该测试或 R-06 生产代码。
- **剩余证据边界：** 新增测试仍是 Python 源码契约断言，不是实际 FileLogger 输出的运行时集成测试；尚未证明双端真实日志的 challenge ID 闭环，也未完成热点/VPN/多网卡/OEM 现场验证。因此 R-03 不关闭，状态为 `L2_SOURCE_CONTRACT_AND_CI_CONFIRMED / RUNTIME_LOG_INTEGRATION_UNPROVEN / FIELD_VALIDATION_PENDING`。


### R-03 持久化日志可见性补强（2026-12-01）

- `logPeerChallengeStageFailure()` 已从 `FileLogger.logD()` 切换到 `FileLogger.log(this, ...)`。前者只进入 Logcat；后者同步更新现有内存快照，并把写文件任务提交给 FileLogger 既有单线程 Executor。
- 新增 Robolectric 测试，反射调用实际 TrackingService 辅助方法，并断言唯一 challenge ID 出现在 `FileLogger.getMemoryLogs()`；Python 源码契约同时约束该辅助方法必须调用 `FileLogger.log(this, "CHAT", ...)` 且不得调用 `logD()`。
- **CI 证据：** Run `46638431702`（HEAD `3eab3694192ef714e507d6ee9428720afa40faef`）8/8 Jobs 成功；Build Job 执行 `gradle testDebugUnitTest assembleDebug` 与 `gradle assembleRelease -PincludeDiagnostics=false`，Python 全量 unittest、Windows Socket Binding、三节点模拟器 Linux/Windows、Rescue2 诊断模拟器 Linux/Windows 均成功。Artifact `15482377597`，816,843 bytes。**证据边界：** Robolectric 断言验证实际辅助方法到 FileLogger 内存快照；不等待异步文件 Executor，因此不证明 `device_log.txt` 已落盘。真实设备 Rescue2 拉取、双端 challenge ID 闭环和网络拓扑现场验证仍待完成。R-03 保持 OPEN。
