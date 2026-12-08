# LAN P2P 三节点确定性仿真

> 本文记录 T1—T16 三节点模型与历史场景，不等于 2026-12-08 TS-NET-01 全量验收或 Stage 0 Exit。当前阶段和授权以生产 GOVERNANCE_MASTER 为准。

## 目的与运行

将 ZTE、Redmi Note 8、Redmi 4X 的多路径通信场景转成可重复的逻辑时间测试，减少反复手工切网、逐条发消息和收集日志的成本。

仿真器位于仓库根目录 `lan_p2p_three_node_simulator.py`，测试位于 `tests/test_lan_p2p_three_node_simulator.py`。

```bash
python tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py
```

该命令与当前 .github/workflows/build.yml 的三节点模拟器回归入口一致；runner 使用 unittest discovery 从 tests 目录加载指定文件，不依赖 tests 目录具有 __init__.py。

## S1 基础模型语义

### 节点与路径身份

- 节点：`zte`、`note8`、`r4x`。
- 每条路径有稳定的 Path Identity、当前 IP、子网和广播域。
- 路由同时保存本端 `path_id` 与对端 `target_path_id`；不能只靠 IP 反查路径，因为同一设备的 STA/AP 可能出现相同或重叠地址。
- 路径撤销同时清除本节点以该路径为发送路径的路由，以及其他节点指向该路径身份的路由；不会按 IP 删除无关路径。

### 广播发现与单播可达性严格分离

- 广播发现由源/目标路径的广播能力、广播域和方向性广播阻断共同决定。
- 单播可达性由 `(source, source_path, target, target_path)` 四元组显式控制，默认不可达。
- 相同广播域只代表模型允许广播发现，不代表单播必然可达。
- 显式单播可达也不代表广播发现一定成功。
- 参考三机拓扑显式配置六个有向单播方向，不再用“同广播域”隐式推导单播可达。

### 消息、持久化与 ACK 阶段

模型分别记录：
1. `dispatched`：发送端成功完成模型中的 UDP dispatch。
2. `durable_messages`：接收端按消息 ID 幂等持久化。
3. `ack_sent`：接收端在持久化后生成/发送 ACK。
4. `acked`：发送端实际收到并接受 ACK。
5. `outbox`：尚未得到发送端 ACK 确认的消息，包括尚未 dispatch 或已 dispatch 但 ACK 丢失的消息。

因此，`send()` 返回的 delivered 表示本轮数据已到达接收端持久化阶段，不等于发送端已经收到 ACK；ACK 丢失时消息仍保留在 Outbox。

## 已覆盖场景

1. 首次发现慢、第二次已验证路由复用快。
2. 三机共享 LAN 下六个有向通信方向独立验证。
3. IP 子网相同但广播域不同，不能据此推断广播发现成功。
4. 广播发现成功不代表单播可达。
5. 单播可达不代表广播发现成功。
6. 单向单播 ACL 不被误报为双向成功。
7. 路由绑定对端精确 Path Identity，而不只是 endpoint IP。
8. R4X 切换网络只撤销受影响路径的路由。
9. 路径恢复后 Outbox 补发，ACK 后清队列。
10. ACK 丢失时区分 dispatch、接收持久化、ACK 发送和发送端 ACK 接收，并验证接收端幂等。
11. 不变量断言拒绝“未 dispatch 却已 ACK”和“已 dispatch、未 ACK、却不在 Outbox”等非法状态。
12. 发送端 Node 重建后从独立仿真持久层恢复未 ACK Outbox，并可继续补发。
13. 接收端 Node 重建后保留已持久化消息与 ACK 发送记录，重复投递不再次持久化。

## 不变量

- 路由的源路径身份必须仍属于路由持有者。
- 路由的目标路径身份必须仍属于对应 Peer。
- 已 ACK 消息必须曾成功 dispatch，且不能继续留在 Outbox。
- 已 dispatch 但未 ACK 的消息必须留在 Outbox。
- 接收端 ACK 发送记录必须有对应的持久化记录。
- 发送端 ACK 记录必须能在其他节点找到接收端持久化与 ACK 发送证据。
- 接收端以消息 ID 幂等持久化，重复发送不能重复增加持久化记录。
- Node 运行时对象替换后，持久状态必须从独立仿真存储重新装载；路由缓存和重复投递诊断集合不随重启保留。

## 重要边界

该仿真器是**场景参考模型/回归预言机**，不是 Android 网络栈或真实路由器的模拟器，也不直接证明生产 Java 调用链已经正确。

不能由该模型代替的设备层验证包括：

- Android `Network.bindSocket()` 和 OEM 对 wildcard/exact bind 的实际行为；
- STA/AP 同时工作时的驱动、接口和广播收包差异；
- 一级/二级路由器真实桥接、VLAN、NAT、客户端隔离和广播过滤；
- V2RayNG/VPN 对系统路由和 Network 枚举的实际影响；
- Android 7.1.2 的 Connectivity 回调和线程调度行为。

## 后续接入要求

后续应把模型中的每个关键不变量映射到生产 Java 单元测试或源码契约测试，至少包括：

- RouteBinding 必须绑定准确 Listener、Socket、PathVersion 和 Owner；
- 发送失败后备用路径必须通过准确 RouteBinding 重新授权，不能只换目标 IP；
- 不完整网络快照不得被误判为完整路径退休；
- 路径变更只撤销受影响 Path Identity；
- UI 按稳定 Peer ID 合并候选，但保留多 endpoint 的路径归属；
- 配对 COMMIT 必须通过候选 endpoint 所属的 Network path 发送；
- 首次发现与已验证路径复用分别度量，修复不得退化稳定单路径 O(1) 快路径。


## S2：STA+AP 同路径多角色 Listener 生命周期

### 角色模型

- 一个逻辑路径由 `LanChatListenerKey(pathFingerprint, role)` 唯一标识 Listener 资源。
- 当前角色：`UNICAST` 与 `BROADCAST_INGRESS`。
- 同一路径不同角色可以同时注册，各自持有独立 Socket、Lease、receive-loop Instance。
- 同一路径同角色替换时只替换该角色；旧 Lease/Instance 的 compare-and-remove 不得删除新实例，也不得影响另一角色。
- 一个 DatagramSocket 仍只能归属一个 ListenerKey，禁止同一 Socket 被多个角色重复认领。
- 旧单路径 API 默认映射到 `UNICAST`，保持既有调用兼容。
- 逻辑路径退休必须同时撤销两个角色；Socket close 与线程 join 仍由调用方在锁外执行。

### 生产 Java 对应验证

- `LanChatPathRegistry` 的 Listener 索引改为 ListenerKey；路径路由绑定继续明确使用 UNICAST Listener，避免广播入口被误用为发送出口。
- `LanChatListenerRuntime` 的 Lease、Socket ingress 索引和 receive-loop Instance 使用角色身份；Socket 到 Lease 仍为 O(1) IdentityHashMap 查询。
- `LanChatDispatchContext` 捕获并校验精确 ListenerKey，旧 API 默认 UNICAST。
- 生产 Java 测试覆盖同路径双角色并存、单角色替换、stale Lease close、单角色移除、路径级双角色退休，以及 DispatchContext 角色校验。

### 边界

本阶段只完成 Listener 身份与生命周期基础层，不创建 AP 第二个真实 UDP Socket，不改变广播收包行为，也不接入 TrackingService 的 AP 双 Socket 启动流程。下一步必须审查 TrackingService 的创建/停止/销毁调用点，确保路径退休和 Service Destroy 对双角色执行完整清理，再考虑 AP 双 Socket 实际接入。


### S2 补充：BROADCAST_INGRESS 只接收、不直接发送

- DispatchContext 可以捕获并校验 BROADCAST_INGRESS Socket 的 ListenerKey，供接收侧协议入口识别来源。
- `LanChatDispatchContext.dispatch()` 明确拒绝 BROADCAST_INGRESS；该角色不能直接成为 payload/ACK 发送出口。
- 需要回复时，必须通过同一逻辑路径上独立的 UNICAST Lease/RouteBinding 重新授权，不能把 wildcard ingress Socket 当作单播发送路径。
- 生产 Java 测试验证 BROADCAST_INGRESS Context 即使仍 current，也不能触发发送回调。


### S3 第三步：广播入口到同路径单播回复授权

- `LanChatDispatchContext.captureUnicastReplyContext(runtime, ingress)` 为 BROADCAST_INGRESS 提供显式的 UNICAST 回复 Context 解析入口。
- 解析前要求 ingress Context 仍然 current，角色必须是 BROADCAST_INGRESS，PathVersion、Service Epoch 与 ingress ResourceOwner 有效。
- 只接受同一 `pathFingerprint` 且 PathVersion 完全一致的 UNICAST Lease；UN​​ICAST ResourceOwner 必须独立有效，返回的 Context 绑定确切 UNICAST Socket/Lease。
- 不复用 ingress ResourceOwner 作为发送授权，不允许跨路径、跨 PathVersion 或 stale ingress 解析回复 Context。
- 新增 Java 单测验证同路径同版本解析成功、返回 UNICAST Lease，以及 ingress Owner 退休后拒绝解析。

本步只建立并验证 Context 解析边界；尚未修改 TrackingService 的 `peer.hello` 异步处理、receive-loop 角色捕获或启动 AP wildcard Socket。


## 分批测试矩阵与执行记录

| 批次 | 场景范围 | 当前状态 | 主要证据/后续 |
|---|---|---|---|
| T1 | 三机六个有向方向、广播域/单播独立、路径身份与局部退休 | 基础场景已覆盖 | 对应本文件“已覆盖场景”及 Python/Java 回归 |
| T2 | 首次发现、已验证路由复用、租约过期重新发现、ACK 丢失与幂等补发 | 本轮扩展中 | `test_first_message_discovers_and_second_reuses_verified_route`、`test_verified_route_reuse_and_expiry_are_deterministic`、ACK 丢失用例 |
| T3 | 双路由、广播域隔离、方向性 ACL、STA/AP 路径候选 | 部分覆盖 | 继续补充真实拓扑组合与路径切换矩阵 |
| T4 | 断网、恢复、Outbox 补发、重复/延迟/乱序与预算边界 | 基础恢复已覆盖 | 后续补充故障时间线、预算和退避约束 |
| T5 | Listener 双角色、并发替换、Owner 退休、Service Destroy 与组合故障 | 生产 Java 部分已覆盖，场景组合待补 | 不以仿真通过替代 Android 真机验收 |

### T2：首次发现、路由复用与租约过期

- 增加显式逻辑时钟推进 `advance_time(delta_ms)`，不使用真实 sleep，不依赖 CI 执行速度。
- 新增 `test_verified_route_reuse_and_expiry_are_deterministic`：第一次发送按发现成本计时，第二次按已验证路由复用成本计时；推进到租约到期后，第三次必须重新发现并生成新的 route.verified 事件。
- 该用例同时检查发现事件计数和时钟推进事件，避免只凭最终消息成功判断路径生命周期正确。
- 本轮模型参数是逻辑时间成本，不代表真实设备毫秒性能；其用途是锁定相对行为和状态转换。
- ACK 丢失、接收端持久化幂等及 Outbox 恢复已有独立测试；T2 组合回归仍需在后续批次继续增强。
- 本批代码提交：`507134fc`（逻辑时钟）、`8706b84b`（租约到期回归用例）；最终验收以这两项变更之后的分支 HEAD CI 为准。


### T2 补充：ACK 丢失、重复投递与持久化幂等

- 将接收端处理从“Set 去重的隐式效果”提升为显式模型行为：首次收到 message_id 记录 `message.persisted`；相同 ID 再次到达记录 `message.duplicate`，不重复产生持久化事件。
- 新增接收端 `duplicate_deliveries` 账本，并增加不变量：重复投递记录必须对应已持久化消息。
- 扩展 ACK 丢失回归：第一次 UDP dispatch 后，接收端已持久化并发出 ACK，但 ACK 在网络中丢失，发送端 Outbox 保留；恢复后再次投递同一 message_id，接收端识别重复并再次 ACK，发送端清除 Outbox。
- 断言同一 message_id 只产生一次 `message.persisted`、恰好记录一次 `message.duplicate`，最终 sender ACKed 且 Outbox 不再包含该消息。
- 该场景验证的是协议层幂等状态模型，不等于真实 SQLite 崩溃恢复、事务原子性或 Android 数据库实现已经通过；这些仍需生产实现测试。

### T2 补充：发送端/接收端运行时重建

- 将 Outbox、发送端 ACK/dispatch 账本、接收端持久消息和 ACK 发送账本放入与 Node 对象分离的仿真持久状态容器。
- `restart_node(peer_id)` 会创建新的 Node 实例，并从持久状态容器重新绑定这些账本；网络路径作为外部网络快照保留，路由缓存和重复投递诊断集合清空。
- 发送端重启用例验证未 ACK 消息仍在 Outbox，恢复网络后能够补发并清队列。
- 接收端重启用例验证已持久化消息仍可去重；发送端重试后接收端记录 duplicate，而 `message.persisted` 仍恰好一次。
- 这是可替换 Node 实例的内存仿真持久层，不是磁盘文件、SQLite 或进程级 crash consistency 模拟；不能据此宣称真实数据库重启恢复已验证。


### T2 补充：ACK 延迟、在途与重复 ACK

- ACK 从同步立即确认扩展为独立网络在途队列 `pending_acks`；队列记录逻辑到达时间、发送端、接收端和消息 ID。
- `ack_delay_ms` 控制 ACK 延迟，虚拟时钟推进时只投递已到期 ACK；ACK 未到达前发送端必须继续保留 Outbox。
- 在途 ACK 属于网络状态，不归属任一 Node 运行时对象；发送端重启后，到期 ACK 应更新新建的 Node 实例并清理持久 Outbox。
- `duplicate_acks` 可注入重复 ACK；首个 ACK 完成确认，后续 ACK 只记录 `ack.duplicate`，不得重复改变 Outbox 或确认状态。
- 这些测试验证确定性协议时序和对象生命周期，不模拟真实 UDP 丢包概率、线程调度、Android进程杀死或 SQLite事务时序。


## T2 补充：多消息 ACK 乱序与接收端重启

- 在途 ACK 按各自逻辑到期时间排序投递，不再依赖入队顺序；相同到期时间保持稳定顺序，确保仿真可重复。
- 新增多消息场景：先发送的消息 ACK 延迟更长，后发送的消息 ACK 延迟更短；两者同时到达观察窗口时，必须先确认后者，再确认前者。
- 逐条检查消息 ID 独立清理 Outbox，不能因 ACK 乱序串扰其他消息。
- 新增接收端 Node 重建期间 ACK 在途场景：接收端已持久化并发出 ACK 后重启，网络中的 ACK 仍可到达发送端；重启后的接收端仍保留持久化与 ACK 发送账本。
- 该模型把已发出的 ACK 视为独立网络在途包；尚未模拟 ACK 的实际 UDP 路径绑定、网络断开时丢包/重传和路由切换，不能据此推断真实链路在切网时必然保留在途数据包。


## T2 生产 Outbox 重试预算持久化边界（Android Store）

本节是生产 SQLite Store 的 Robolectric 回归，不属于纯 Python 网络仿真：

- 单个固定接收目标最多成功预留 `MAX_AUTOMATIC_RETRY_ATTEMPTS` 次发送尝试；本项目当前值为 8。第 8 次允许，第 9 次必须拒绝，达到上限后消息进入 `retry_paused`。
- 测试使用不同端点隔离预算计数与同端点退避时间，避免把两类规则混为一谈。
- Peer 恢复事件只重置该 Peer 已耗尽且未 ACK 的目标；已 ACK 目标必须保持 `acked`。
- 恢复重置写入持久化冷却时间；冷却窗口内重复回调不得再次重置预算。
- 这些测试验证 SQLite 状态与事务边界，不模拟真实网络恢复事件的识别准确性，也不证明设备切网后必然可达。


## T2 补充：ACK 在途期间路径退休与丢包

- 审查发现，原在途 ACK 只记录逻辑到期时间、两端 Peer 和消息 ID，没有记录 ACK 实际经过的两端路径身份；因此即使原路径被 detach，ACK 仍可能在虚拟时间到期后错误送达。
- 现在 ACK 按原数据路由的反向路径发送，并记录 ACK 发送端路径与接收端路径的精确 identity。任一端对应路径退休时，相关 ACK 在途包立即丢弃并记录 `ack.dropped_path_retired`，不会跨网络切换自动迁移。
- 新增双向路径退休回归：分别退休 ACK 发送端（原消息接收端）的路径、ACK 接收端（原消息发送端）的路径；确认 ACK 被丢弃、发送端 Outbox 保留，路径恢复后同一消息幂等补发，新的 ACK 最终清除 Outbox。
- 增加不变量：任何仍在队列中的 ACK 必须引用两端当前有效路径，路径退休后不得留下悬空在途包。
- 这是明确的仿真假设：路径 identity 退休代表旧 UDP 路径失效，因此旧路径上的在途 ACK 丢失；它不推断所有 Android 网络切换都必然丢包，也不模拟操作系统 UDP 缓冲区、真实路由收敛或网络栈竞态。


## T2 组合回归：选择性 ACK 丢包、双端重启与幂等恢复

- 新增同一发送端到两个接收端的并行 ACK 在途场景：两个 ACK 分别绑定不同目标路径。
- 退休其中一个接收端的精确路径时，只丢弃绑定该路径的 ACK；另一个目标的 ACK 保留并按到期时间正常到达，验证故障隔离不会误伤无关链路。
- 在 ACK 丢失后同时重启发送端与接收端，验证发送端 Outbox 和接收端持久去重账本恢复，未确认消息仍待补发。
- 恢复原目标路径后使用同一 message_id 补发；接收端识别为重复消息，不重复持久化，新的 ACK 到达后发送端清除 Outbox。
- 此场景仍是逻辑模型：重启只替换 Node 运行态对象，持久账本由独立模拟容器承载；不代表磁盘 SQLite 崩溃一致性（该边界由 Android SQLite Store 测试覆盖）。


### T2 组合回归验收记录：选择性 ACK 丢包与双端重启

- 场景测试提交：`810761b9`；逻辑时序修正：`868ed4ea`。
- 同一发送端向 ZTE、R4X 并行发送；两条 ACK 分别绑定不同目标路径。退休 ZTE 路径只丢弃 ZTE ACK，R4X ACK 仍正常到达。
- 同时重启发送端 Note8 和接收端 ZTE，验证未确认 Outbox 与接收端持久去重账本恢复。
- 恢复 ZTE 路径后以相同 message_id 补发，接收端不重复持久化，新 ACK 到达后 Outbox 清理。
- CI Run `46325905134` 全部任务成功：Python、Windows Socket Binding、Android 变更检测、APK 构建、变体标记与制品上传。
- 自动化场景验收通过；不代表真实 Android 进程崩溃恢复或切网 UDP 行为已验证。

## T2 组合补测：ACK 乱序、路径退休与双端重启交叉隔离

- 新增 test_ack_reordering_path_retirement_and_dual_restart_are_isolated，把此前分别验证的 ACK 到期排序、选择性路径退休、发送端/接收端重启和幂等补发放入同一时序。
- 先向 ZTE 发送 5000ms 延迟 ACK 的消息，再向 R4X 发送 100ms 延迟 ACK 的独立消息；退休 ZTE 精确路径后，只允许 ZTE ACK 被丢弃，R4X ACK 保留。
- 在 ACK 在途期间同时重启 Note8 与 ZTE；推进 100ms，验证较早到期的 R4X ACK 仍正常完成；再推进至旧 ZTE ACK 原定到期时刻，确认它不会因时间推进而复活，Note8 Outbox 仍保留该消息。
- 恢复 ZTE 原路径身份后，以相同 message_id 补发；验证接收端持久账本去重、message.persisted 仍恰好一次，新 ACK 到达后只清理对应 Outbox。
- 该用例补齐了“乱序 + 选择性丢包 + 双端重启 + 恢复”的交叉时序；仍是确定性模型测试，不替代真实 Android 进程崩溃、SQLite crash consistency 或 UDP 切网真机测试。
- 测试提交：0245d31e；最终验收以本提交及随后文档提交对应的最新 HEAD 完整 CI 为准。


## T3 首批：双广播域候选路径与方向性 ACL 故障切换

- 新增 `test_dual_broadcast_domains_use_independent_paths_with_directional_acl`，为 A、B 两端各配置 LAN1、LAN2 两条独立路径，两个广播域和单播 ACL 分别建模。
- 先验证 LAN1 上 A→B 可达；该方向成功不意味着 B→A 自动可达，反向发现必须单独通过反向 ACL。
- 仅开放 LAN2 的 B→A 后，反向消息应经 LAN2 成功；验证同网段以外的广播域不会被错误混用。
- 随后撤销 A→B 的 LAN1 ACL，发送端必须清除不可用的缓存路由，并通过独立 LAN2 候选路径重新发现、发送成功。
- 该测试验证双路径候选、方向性 ACL 和缓存路由失效后的备选路径恢复；尚未模拟 Android 多 Network socket 绑定、真实路由优先级、漫游切换时序和 AP/STA 并发广播接收。
- 测试提交：`8e5fccd14ab2a7bcba96f4845ffc7b6a44c6e3b3`；最终以随后文档 HEAD 的完整 CI 为准。


## T3 第二项：STA/AP 双接口路径隔离与独立恢复

- 新增 `test_sta_and_ap_paths_are_isolated_and_independently_recoverable`，为 ZTE 同时配置 STA（router2）和 AP（自身热点）两条不同广播域路径；Note8 只位于 STA 广播域，R4X 只位于 AP 广播域。
- 分别验证 Note8→ZTE 通过 `zte-sta`，R4X→ZTE 通过 `zte-ap`；两条路径不能因为目标 Peer 相同而混用。
- 退休 ZTE 的 AP 路径后，R4X 发送失败且其 AP 路由失效；Note8 的 STA 路由仍正常，证明局部路径退休不影响另一接口。
- 重新挂载同一 AP path identity 后，R4X 可重新发现并恢复发送；不要求重建或扰动 STA 路径。
- 该场景验证模型内 STA/AP 广播域与路径身份隔离，不覆盖 Android 同时持有多个 Network、WifiManager/ConnectivityManager 回调竞态、热点客户端隔离及真实 AP/STA 并发能力。
- 测试提交：`dcdd725385e8532855ab0d74c9226a003f6a9914`；最终以最新文档 HEAD 的完整 CI 为准。


## T3 补充：ACK 反向单播 ACL 与在途撤销

- 数据消息成功单播只表示接收端收到并完成模型持久化；不能据此推断 ACK 的反向链路可达。
- ACK 作为独立反向控制数据报，使用原数据路由的反向精确 Path Identity，并在 ACK 到达时重新检查 `_can_unicast(ack_source, ack_source_path_id, ack_target, ack_target_path_id)`。
- 反向 ACL 未开放或 ACK 在途期间被撤销时，ACK 包被丢弃并记录 `ack.dropped_unicast_acl`；发送端保持 Outbox，不得误记 ACKed。
- 反向 ACL 恢复后，发送端使用相同 message_id 补发；接收端按持久化账本去重，再次发出 ACK，最终清理 Outbox。
- 自定义拓扑若预期 ACK 成功，必须显式配置反向单播 ACL。三机参考拓扑原本就是双向 ACL，因此既有多数 ACK 生命周期用例无需改变；方向性 ACL 用例则明确断言单向数据 dispatch 成功但 ACK 返回失败。
- 新增回归覆盖：反向 ACL 从未开放、ACK 在途期间撤销、恢复后同 ID 幂等补发。ACK 的可达性按到达时网络状态判断；这是一项确定性仿真规则，不等同于真实 UDP 网络中间设备的精确过滤时序。


## T3 组合补测：STA/AP 并行消息、选择性 ACK 丢失与局部恢复

- 新增 `test_sta_ap_parallel_delivery_isolates_retired_ack_and_recovers_idempotently`，让 Note8 经 ZTE STA 路径发送、R4X 经 ZTE AP 路径发送，两条路径同时连接同一个 ZTE Peer，但具有不同广播域和精确 Path Identity。
- 两条消息分别安排不同 ACK 到期时间；退休 ZTE AP 路径只丢弃 AP 路径上的在途 ACK，STA ACK 仍按期到达并清理 Note8 Outbox。
- 推进至旧 AP ACK 到期时间，确认旧包不会复活，R4X Outbox 保留未确认消息。
- 仅恢复 AP Path Identity 后，以相同 message_id 补发；ZTE 接收端识别重复消息，不重复持久化，ACK 到达后 R4X Outbox 清理。
- 该用例将 STA/AP 路径隔离、ACK 到期排序、路径退休、选择性丢包、局部恢复和接收端幂等放入同一确定性时间线；不代表真实 Android 双接口并发或真实 UDP 切网行为已获验证。


### 并行 ACK 时间线的测试建模注意事项

- 新组合场景中，首次路由发现会推进逻辑时钟（默认每条新路由 1,200ms）；若只按 ACK delay 设置较短间隔，后续消息的路由发现可能使前一条 ACK 在第二次发送结束前就已到期。
- 因此构造并行在途 ACK 时，必须把发现成本纳入时间线计算，先明确每次发送后的 `now_ms` 与各 ACK 的 `due_at`，再断言队列长度和到达顺序。该规则避免把已正常到达的 ACK 误判为丢失。


## 2026-11-30：T3 已验证单播与广播发现故障隔离、同 Peer 多路径并发消息

### 本批覆盖

- 新增 `test_verified_unicast_route_survives_broadcast_discovery_outage_until_lease_expiry`：先完成广播发现并验证双向单播路由，再阻断广播发现。有效租约内继续使用缓存路由成功，且不产生新的发现事件；租约过期后无法重新发现，消息保留在 Outbox。
- 新增 `test_same_peer_parallel_messages_isolate_path_retirement_and_recover_one_id`：同一对节点在 LAN1/LAN2 两个广播域分别建立路径。第一条消息经 LAN1 发出并等待 ACK；撤销 LAN1 正向 ACL 后，第二条消息经 LAN2 成功发出。退休接收端 LAN1 路径只丢弃第一条 ACK，LAN2 消息仍正常确认。恢复 LAN1 后，仅补发原 message_id，接收端去重且持久化仍恰好一次。
- 两项测试共同验证：广播发现是路由建立/更新机制，不应被误当作已验证单播路由每次发送的前置条件；同 Peer 的不同路径和消息 ACK 应按精确路径身份隔离。

### 模型边界

- 广播中断仅通过仿真器的广播可达开关表达；有效路由租约期间的单播可用性由显式 ACL 控制。
- 不模拟真实 Android 网络切换时系统是否保留 socket、内核路由、ARP/邻居缓存或 UDP 在途包；不据此推断 Wi-Fi STA/AP 的真实并发表现。
- 本批仅增加 Python 场景回归和文档，没有修改 Android 生产代码。


## 2026-11-30：T3 多路径缓存候选优先级与无发现故障切换

### 场景与结论

- 新增 `test_multiple_verified_paths_prefer_newest_and_fallback_without_rediscovery`。
- 在 LAN1、LAN2 两条路径均可达时，分别建立两条有效路由缓存，避免为了建立第二条路径而先淘汰第一条缓存。
- 验证发送端按 `verified_at_ms` 从新到旧选择候选，优先复用最近验证的 LAN2，发送过程中不触发新的广播发现。
- 再撤销 LAN2 正向 ACL，验证该失效候选被局部清除，发送端直接回退到仍有效且仍在缓存中的 LAN1，不需要重新广播发现。
- 本测试覆盖的是当前模拟器已实现的候选排序策略，不代表真实网络中“最近验证路径”一定具有最低延迟或最高吞吐。

### 测试设计修正记录

- 首轮测试曾通过关闭 LAN1 ACL 来迫使第二次发送发现 LAN2；该操作会正确淘汰 LAN1 路由缓存。仅重新开放 ACL 不会自动恢复已淘汰的缓存，因此“无需重新发现回退 LAN1”的首轮断言不成立。
- 修正后在两条 ACL 均开放时分别建立两个有效候选，再单独撤销优先候选 LAN2，准确测试多候选排序和候选失效回退。
- 这次失败属于测试前置条件构造错误，不是模拟器路由逻辑回归。

### 边界

- ACL撤销是仿真器的确定性故障注入，不模拟真实路由器ACL动态更新通知；发送端在下一次发送尝试时才发现该候选不可用。
- 多路径同时可用时的策略是最近验证优先；未来若引入RTT/丢包率/接口优先级策略，应另设策略测试，不应把当前行为误认为质量感知选路。


## T3 补充：多路径租约独立到期与广播恢复重新发现（2026-11-30）

- 新增 `test_multiple_path_leases_expire_independently_and_rediscover_after_all_expire`。
- 先后建立 LAN1、LAN2 两条已验证路由，故意错开 500ms，使两条租约具有不同的到期时刻。
- LAN1 到期时，验证 LAN2 仍可独立复用，不触发广播发现，也不错误刷新 LAN1 的租约。
- LAN2 也到期后，同时阻断两个广播域，验证两个过期候选均不能继续承载消息，发送失败且 Outbox 保留。
- 恢复广播后，使用相同 message_id 重新发现并成功完成 ACK，验证新路由租约刷新、Outbox 清理及仿真不变量。
- 本测试验证多候选路由租约按各自时间独立生效；不推断真实网络中的路由质量、自动漫游或 Android 网络栈行为。


## T3 补充：恢复路径重新验证与旧缓存候选竞争（2026-11-30）

- 新增 `test_restored_path_gets_fresh_route_and_outcompetes_older_cached_path`。
- 先建立 LAN1 旧路由，再独立验证 LAN2，确认新候选按 `verified_at_ms` 优先于仍有效的旧候选。
- 退休 LAN2 的目标 Path Identity 后，确认其缓存候选被精确清除，LAN1 仍可无发现回退。
- 以相同 Path Identity 重新挂载 LAN2、但改变 endpoint IP 后，旧路由不会自动复活；必须重新发现并生成新租约。
- 新验证的 LAN2 路由随后重新取得优先级，且缓存 endpoint 更新为新 IP；测试通过复用耗时断言验证发送使用已验证缓存，而非悄然重新发现。
- 该场景验证的是模拟器缓存候选排序和精确路径退休/重建语义，不代表 Android 真实网络回调顺序或路由收敛时间。


## T4 补充：多消息 Outbox 在单目标路径中断后的选择性恢复（2026-11-30）

- 新增 `test_multi_message_outbox_recovers_selectively_after_peer_path_outage`。
- Note8 连续向 ZTE 发送两条消息、向 R4X 发送一条消息，三条均已持久化接收且 ACK 在途。
- 退休 ZTE 的 STA Path Identity 后，仅丢弃绑定 ZTE 路径的两条 ACK；发往 R4X 的 ACK 继续在途。
- 推进逻辑时间，确认 R4X 消息独立 ACK 并清理 Outbox，而两条 ZTE 消息仍保留待补发。
- 恢复 ZTE 原路径后，仅对 ZTE 执行 Outbox 恢复；两条原 message_id 均由接收端去重并重新 ACK，重复调用恢复不再发送。
- 以 `message.persisted` 事件计数验证每条消息只持久化一次，并确认 R4X 消息未被重复投递、所有 Outbox 和在途 ACK 最终清空。
- 该测试覆盖仿真器中的目标隔离、ACK路径绑定、选择性补发和幂等去重；不模拟真实 Android 设备的网络回调时序、系统 UDP 缓冲或断网期间应用进程是否存活。


## T4 补充：多接收目标的 Peer 级恢复预算隔离（2026-11-30）

本场景由生产 SQLite Store 回归测试验证，不由 Python 网络仿真器替代：

- 新增 `peerRecoveryResetsOnlyItsOwnExhaustedTargetInMultiRecipientMessage`，同一消息固定三个接收目标：一个已 ACK、两个分别耗尽预算且未 ACK。
- 仅触发目标 A 的真实 Peer 恢复事件，断言 A 的计数重置、目标 B 仍保持 8 次耗尽且不能预留发送，已 ACK 目标状态和计数保持不变。
- 在 A 的冷却窗口内重复恢复回调，确认不再次重置。
- 随后单独触发目标 B 的恢复事件，确认 B 才能恢复发送预留；A 与已 ACK 目标不受影响。
- 该测试覆盖共享 Outbox 消息状态与每目标独立重试 epoch 的交叉边界，避免消息级重新打开误解读为所有目标都可发送。
- 测试通过 Robolectric/SQLite 直接检查持久化目标状态；仍不等价于真实 Android 网络回调和多设备同时在线的端到端测试。


## T4 补充：单个 Peer 恢复事件跨多条 Outbox 消息的隔离（2026-11-30）

- 新增生产 SQLite/Robolectric 测试 `onePeerRecoveryEventResetsOnlyThatPeersTargetsAcrossMultipleMessages`。
- 两条消息均包含同一返回在线 Peer 和一个仍离线 Peer；第一条消息的返回在线 Peer 已 ACK，第二条尚未 ACK。
- 触发一次返回在线 Peer 的恢复事件，验证只重置该 Peer 在第二条消息中的耗尽目标；第一条已 ACK 目标保持 ACK，两个消息中的离线 Peer 仍保持耗尽预算。
- 验证恢复后只能为第二条消息的未 ACK 返回在线目标预留发送；已 ACK 目标和仍离线目标均不能预留。
- 再次在冷却窗口内触发同一 Peer 恢复事件，不会重复重置。
- 此测试补齐了“恢复事件跨多条消息”的生产持久化边界；不替代真实设备网络恢复、广播发现和 UDP 端到端验证。

## 2026-11-30：生产 Outbox Peer 恢复冷却持久化回归

- 新增 SQLite/Robolectric 测试 `peerRecoveryCooldownDeadlineSurvivesStoreRestart`，验证 Peer 恢复事件写入的冷却时间在 `LanChatStore` 关闭并重新创建后仍然有效。
- 首次恢复后，按 Peer 查询与全局查询均返回同一持久化可恢复时间；冷却期内再次触发恢复返回 0，不会重置预算；到达冷却截止时刻后才允许开启下一恢复轮次。
- 本测试只验证生产 SQLite 持久化与调度截止时间，不把 Peer Retry Budget 移植进 Python 网络仿真器；仿真器仍只负责网络路径、消息和 ACK 时序模型。
- 本批不修改生产策略或 APK 运行代码，仅增加回归测试与文档。

## 2026-11-30：Peer 恢复冷却调度查询缺陷与修正

- 首轮回归 `peerRecoveryCooldownDeadlineSurvivesStoreRestart` 在 CI 暴露了真实生产逻辑缺陷：恢复事件将 `attempt_count` 清零并持久化 `last_recovery_at_ms`，但 Peer 级/全局冷却截止查询仍要求 `attempt_count>=8`，导致刚恢复的目标不再被查询到，调度器无法获知其冷却截止时间。
- 修正 `LanChatStore.nextPeerRecoveryEventEligibleAtMs()` 与 `nextRecoveryEventEligibleAtMs()`：对于有固定目标的消息，按未 ACK 状态、持久化恢复时间和 Outbox 可投递状态查询，不再要求当前 attempt_count 仍达到上限。发现阶段无固定目标的消息仍使用独立的消息级重试计数条件。
- 扩展回归：Store 关闭重建后，在冷却期内模拟该目标再次耗尽预算，确认 Peer 级与全局查询仍返回相同截止时间；截止前恢复事件不生效，截止时才允许重置。
- 此问题属于生产调度查询逻辑，不是测试时钟或外部依赖故障；修正触及生产 SQLite 查询，但不改变重试上限、冷却时长或网络发送行为。

## 2026-11-30：固定目标与发现阶段恢复冷却调度统一修正

- 扩展审计发现相同缺陷也存在于 discovery-only Outbox：全局恢复事件会将 `retry_attempt_count` 清零，但全局 `nextRecoveryEventEligibleAtMs()` 的发现阶段分支仍要求计数达到上限，导致冷却截止时间丢失。
- 已修正 Peer 固定目标和 discovery-only 两条查询分支：冷却截止时间以持久化恢复时间戳为准；固定目标只纳入未 ACK 且 Outbox 可投递记录，发现阶段仍只纳入无固定目标且处于可恢复状态的 Outbox。
- 新增 `discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`，与 `peerRecoveryCooldownDeadlineSurvivesStoreRestart` 配对覆盖两种重试账本。两者均验证 Store 重建、冷却期内再次耗尽、截止时间查询和到期后的新恢复轮次。
- 生产修复提交：`ed2c01d7`（Peer 目标查询）、`3c618856`（发现阶段全局查询）；回归扩展提交：`619e94ba`、`c1562d7e`。代码提交 `c1562d7e` 对应 PR Run `46340182933` 已完整通过，含 APK Build、variant labeling 和 upload。



## T5：Listener 生命周期、角色交接与 Service Destroy 竞态（2026-11-30）

T5 的主要验证位于 Android 生产类 Java Runtime/Gate 测试，而不是 Python 网络拓扑仿真器。原因是 Owner、Lease、Instance、Socket 和 Worker 的所有权/并发 admission 必须直接针对生产实现验证。

### 已覆盖的确定性边界

- 双角色路径退休与恢复：UN​​ICAST 与 BROADCAST_INGRESS 按各自角色维护资源；旧 Worker 延迟 finally 不能删除新 PathVersion 的 Lease/Instance。
- Service Destroy 与排队路径发布：Destroy 持有 Service Write Gate 时，排队的 Path Write mutation 必须等待；Destroy 完成后 mutation 被拒绝，不得发布 Listener。
- Owner 撤销与迟到 Attach：Owner 撤销后，Socket/Worker Thread attach 必须失败。
- Secondary Listener 收尾：审计 revoke → close socket → interrupt worker → compare-and-remove 顺序；Worker finally 再次执行身份受限清理，Destroy 后不得安排 retry。
- Primary/Secondary 双向交接：旧角色先撤销 Owner 并释放资源，再由新角色取得相同 UNICAST key；旧 Worker 延迟 finally 不得移除替代 Instance。
- Service Destroy 抢占 Secondary → Primary promotion：Destroy 获胜时，排队 promotion 不得执行发布，Runtime/Registry 不得残留新 Instance/Lease。

### 关键实现边界与观察项

- 当前 Primary 与 Secondary 在 Runtime 中都使用 `UNICAST` role key；它们不是同一路径上的两个并行 Runtime role。Primary/Secondary 是服务调度角色，BROADCAST_INGRESS 才是独立的 Listener role。
- Owner/Lease/Instance 的身份比较和 Gate admission 可通过确定性 Java 测试验证；这不模拟真实 Android Service 回调线程的全部调度顺序。
- Secondary Worker stop 路径没有显式 bounded join。当前审计未发现其会越过关闭 Gate 复活 Owner、删除新 Instance 或在 Executor drain 前关闭 SQLite；但 Socket close/interrupt 后 Worker finally 仍是异步收尾。
- 真机仍需观察阻塞 UDP receive 的退出时延、正在处理数据报时的线程收尾、Network 绑定变化、端口重绑以及 OEM 行为。

### T5 验收证据

- 最终交叉用例：`serviceDestroyWinsQueuedSecondaryToPrimaryHandoff`。
- 测试异常处理修正：预先创建测试 Socket，将资源 attach/Runtime publish 保留在 Gate mutation 内；promotion 被拒绝后显式关闭测试 Socket。
- 最新进度文档 HEAD 对应 CI Run `46348339155` 全绿：Python 572 tests、Windows Socket Binding、Android change detection、APK Build（`testDebugUnitTest` 与 `assembleDebug`）、APK variant labeling 和 upload。
- 本批未修改生产代码；此前发现的 Outbox 恢复冷却截止查询缺陷已在 T4 独立修复并有生产 SQLite 回归，不属于 T5。



## T6：方向性广播发现与现场拓扑复现（第一批）

### 模型扩展

- 保留原有 broadcast_domain 规则作为默认广播可见性。
- 新增精确的方向性广播可达矩阵 allow_broadcast(source, source_path, target, target_path, allowed)；只覆盖指定的源/目标 Peer 与 Path Identity，不把单向发现错误折叠为双向发现。
- 方向性广播规则仍受两端路径 broadcast_enabled 和广播域相同约束；显式 ACL 不能跨越广播域伪造二层广播。
- 对某个拓扑建立方向性 ACL 时，应对需要隔离的方向显式写入 allowed=false；未配置的方向继续使用旧的同广播域默认行为，避免把“未声明”误当成“拒绝”。
- 单播可达性仍由独立的四元组 ACL 控制；广播发现成功不代表单播成功，反之亦然。

### 新增场景

- 同一广播域内 A→B 可发现、B→A 不可发现；恢复反向发现后，原 message_id 从 Outbox 补发并完成 ACK。
- Android 热点主机 ZTE 与 Note8/R4X 客户端：客户端可发现热点主机及彼此，热点主机无法发现客户端；各方向单播仍独立配置。
- R4X 从二级路由迁移到主路由后，跨广播域的四个方向均失败，ZTE 与 Note8 在原二级路由内仍双向通信。

### 证据边界

- 这些场景是基于已观察现象构造的确定性拓扑模型，不代表已在真实热点/双路由/VPN 上重新验收。
- VPN 影响、OEM 广播接收差异、热点客户端隔离和真实 Network/socket 绑定仍需独立场景建模或真机验证。
- 本批不修改 Android 生产代码；模型通过不代表生产发现方向缺陷已修复。


## T6 第二批：可复用现场拓扑与 VPN 方向性发现

- 新增可复用的热点主机拓扑构造器，明确 ZTE AP、Note8/R4X 客户端的路径类型和完整方向性广播矩阵。
- 新增 VPN 影响拓扑构造器：ZTE STA 路径标记为 wifi_sta_vpn_active；其他设备可发现 ZTE，但 ZTE 无法通过发现流程找到其他设备；客户端之间仍可互相发现。
- Path 增加 path_kind 元数据，保留原有五参数构造兼容；发现事件记录源/目标路径类型，便于对照现场接口角色。
- VPN 影响在本模型中是方向性发现策略注入，不模拟 VpnService、V2RayNG 路由表、应用分流、Network.bindSocket 或端口占用。

## T7：确定性逻辑资源成本计数

新增 metrics_snapshot()，输出模型逻辑操作计数：

| 指标 | 含义 |
|---|---|
| route_candidates_examined | 发送时检查的缓存路由候选数 |
| discovery_path_candidates_examined | 发现阶段检查的源路径数 |
| broadcast_candidate_checks / broadcast_probes | 广播候选可见性检查数 / 实际模型广播探测数 |
| unicast_checks | 单播 ACL 检查数 |
| route_reuse_hits | 已验证路由复用次数 |
| data_dispatches | 成功数据面 dispatch 次数 |
| ack_packets_queued / delivered / dropped | ACK 在途队列、实际到达和丢弃数量 |
| outbox_recovery_attempts | 显式恢复流程触发的补发尝试数 |

新增资源成本回归：

- 单路径首次发现后连续复用 100 次：不增加广播探测和发现路径扫描，缓存候选检查与成功 dispatch 各按发送次数增长。
- Outbox 离线等待 60 秒：逻辑时间推进本身不产生后台补发、广播探测或数据 dispatch。
- 四条源路径的发现成本：记录四次候选检查、一次有效广播探测和一次数据 dispatch。

**测量边界：**这些是确定性模型操作计数，不是 Android CPU、RSS、耗电、真实网络包或系统后台唤醒测量。测试进程的 CPU/tracemalloc 数据仍由统一报告入口单独记录，不与设备资源指标混用。


## T8：现场非对称拓扑与可靠消息恢复交叉回归

- 热点方向不对称 + ACK 丢失：Note8→ZTE 首次数据持久化成功但 ACK 丢失；同一 message_id 补发后接收端去重并 ACK。ZTE→Note8 初始发现失败时消息留在 Outbox；方向恢复后原 ID 补发成功。
- VPN 方向不对称 + 路径恢复：ZTE 发现过滤存在时消息保留在 Outbox；显式恢复该方向可见性后，同一 ID 补发并完成 ACK。
- 主副路由迁移 + Outbox：R4X 离开二级路由期间 Note8→R4X 消息保持待发；R4X 返回原共享广播域后按原 ID 恢复，接收端只持久化一次。
- 这些是模型层的拓扑/可靠性组合回归；不表示 VPN 软件、路由器、Android Network 或真实 UDP 已被模拟，也不替代真机验证。


## T9：长文本分片网络可靠性仿真与生产原语测试

### 仿真语义

- 将逻辑 message_id 与 fragment index 分离；每个接收端持久化部分片段，每个发送目标独立持久化 ACK bitmap。
- Fragment ACK 只确认分片缓存，不代表整条消息送达；只有全部片段到齐并完成重组后才形成 durable message 和最终消息 ACK。
- 支持数据片段丢失、分片 ACK 丢失、最终 ACK 丢失、乱序、重复、发送端/接收端运行时重建。
- 补发按第一个未确认片段定位 8 片窗口，只重发窗口内缺失片段；全部分片 ACK 已到但最终 ACK 丢失时，仅重发最后一片作为完成探测。
- 发送端分片 ACK bitmap 与接收端部分片段状态进入模拟持久层，Store/Node runtime 重建后仍可恢复。

### 新增场景

- 10 片消息丢失第 4 片；两端运行时重建后只补发该片并完成消息。
- 分片 ACK 和最终 ACK 同时丢失；补发缺失片后接收端幂等 ACK，消息只持久化一次。
- 所有分片 ACK 已到但最终 ACK 丢失；使用最后一片完成探测恢复最终 ACK。
- 乱序与重复片段不会重复持久化逻辑消息。

### 生产类直接测试

- 新增 LanP2pFragmentsTest，直接测试 UTF-8 分片/乱序重组、300/301 byte 边界、256 KiB 最大消息、缺片/重复/元数据不一致、Base64 错误、SHA-256 错误和非法 Unicode。
- Python 网络模型与 Android 分片原语测试互补：模型验证链路丢包/ACK/Outbox/重启时序；Java 测试验证真实生产分片编码与组装规则。
- 本批不修改 Android 生产实现；测试通过不等于真实 UDP 网络分片稳定性或真机验收通过。


## T10：Android 接收端分片 SQLite 持久化适配器验证

- 新增 LanChatStoreFragmentSessionTest，直接覆盖接收端部分分片写入、Store 关闭/重建、索引顺序恢复、重复片段幂等、冲突内容/元数据拒绝、会话上限和 TTL。
- 完整链路边界：所有片段齐备后先用生产 LanP2pFragments.assemble 重组，再提交 lan_inbox，最后删除临时分片 session；测试核对 Inbox 正文仍在且片段缓存已清理。
- 这补足 T9 Python 模型持久层与 Android SQLite 接收端实现之间的适配证据。
- 仍未覆盖 TrackingService 的真实 UDP Listener/Socket/Executor 全链路，也不代表厂商 ROM/OS 强杀/断电或真机网络验收。


## T11：多收件人消息的分片 ACK 与 Outbox 隔离

- 同一 message_id 发给 Peer B 和 Peer C 时，每个固定目标必须拥有独立的 fragment ACK bitmap 和 Outbox target 状态。
- 一个目标先完成 ACK，不得让另一个目标被错误标记为已送达或跳过补发。
- Sender runtime 重建后，两个目标的 ACK bitmap 和 pending target 均应恢复；只恢复被触发的目标，不改变其他目标的 bitmap。
- 该场景对齐生产 LanChatStore 的 per-target ACK ledger 与 broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable 测试。


### T11 补充边界：聚合 ACK 不得污染目标级恢复结果

- 当 Peer B 已完成 ACK、Peer C 仍待最终 ACK 时，message 级兼容聚合集合会同时包含 ACKed 和 pending 状态。
- recover_fragmented 的返回值必须查询 (target_peer_id, message_id) 的 acked_targets，不能只查询 message_id 聚合视图。
- 新增断言：B 已 ACK、C 最终 ACK 丢失时，C 的恢复结果必须为 0 且继续留在 Outbox；C 的最终 ACK 到达后才返回 1。


## T12：普通消息的多收件人 ACK/Outbox 隔离

- 将 T11 target-scoped 状态扩展到非分片普通消息：同一 message_id 发给 B/C，B 的 ACK 丢失而 C 已 ACK 时，B 必须继续待发。
- B 的恢复事件只能清理 B 的目标记录，不能覆盖或重置 C 的 ACK。
- 验证兼容 message 级聚合视图在部分完成期间允许同时存在 acked 与 outbox；真正的完成判断以目标级集合为准。


## T13：固定收件人快照与迟到设备隔离

- 消息首次发送前可显式调用 freeze_message_recipients(source, message_id, recipients) 固定目标集合。
- 未显式注册时，首次 send/send_fragmented 尝试隐式冻结为单一目标，保持旧单收件人调用兼容。
- 目标集合一旦冻结，不允许后续发现的设备加入同一个 message_id；被拒绝的目标不创建 Outbox、不 dispatch、不进入 ACK 状态。
- 固定收件人快照属于发送端持久状态，Sender runtime 重建后仍保持不变。
- 多收件人场景必须在首次发送前显式冻结完整集合；T11/T12 测试已调整为此契约。


## T13 验收记录：固定收件人快照与迟到设备隔离

- 测试入口：`python -m unittest tests.test_lan_p2p_three_node_simulator -v`。
- 新增显式冻结完整收件人集合与旧单目标 API 隐式冻结 singleton 两种路径；快照进入 Sender Node 模拟持久状态，运行时重建后保持不变。
- 对快照外迟到设备拒绝发送，且不创建其 Outbox target、dispatch 或 ACK 状态；多收件人场景必须在首次发送前冻结完整集合。
- PR Run [46424785348](https://github.com/shua00/rebackmyphone3/actions/runs/46424785348)，提交 `119b4756b20667a4d1687290c6e3fc4477c2adad`，8/8 Job 成功；Linux 56/56、Windows 56/56，完整 Python 验证与 Android Build/Artifact 上传成功。
- Artifact `app-diagnostic-and-slim-apks`：797,881 bytes。
- 边界：本批只修改 Python 仿真器、测试与文档，没有修改 Android 生产代码；模型运行时重建不等于真实 Android 进程强杀或设备重启。


## T14：有界首次发现窗口与固定目标快照

- 直接已知目标集合在消息创建时固定；后续发现的新 Peer 不会扩张该消息的目标集合。
- 初始目标为空时，仅首次实际广播启动后的有界 discovery window 接纳新验证 Peer；排队阶段 deadline=0 不加入，窗口到期后拒绝迟到 Peer。
- Python 模型新增 `begin_recipient_discovery_window()` 与 `admit_discovered_recipient()`；deadline 与 recipient snapshot 一起进入模拟持久状态，Sender runtime 重建后保持。
- Android `LanChatStorePersistenceTest` 新增窗口内 admission/Store 重建/过期拒绝，以及直接已知目标不扩张两项 SQLite 测试。
- PR Run [46432588638](https://github.com/shua00/rebackmyphone3/actions/runs/46432588638)，Push Run [46432572545](https://github.com/shua00/rebackmyphone3/actions/runs/46432572545)，均 8/8 Job 成功；Linux/Windows 57/57，Android 单测和 APK 构建成功。
- 本批没有修改 Android 生产逻辑；CI 与 Robolectric 测试不代表真实 Android 网络、OS 强杀或真机验收。


## T15：Peer 路由准入与发现窗口目标准入原子性

- Android SQLite 测试验证 `markPeerRouteRegistryAdmitted()` 的 Peer route flag 与开放发现窗口 target row 同事务提交。
- SQLite trigger 注入 target INSERT 失败后，route admission flag 与 target row 均回滚；移除 trigger 后重试，两者共同提交。
- ACK 路径审查确认：普通 ACK 的新 target 只能在打开且未过期的 discovery window 中创建；fragment ACK 的临时 target 仅接受首轮片段 0..7、限制最多 64 个；后续 fragment ACK 不创建目标。
- Push Run [46434952057](https://github.com/shua00/rebackmyphone3/actions/runs/46434952057) 与 PR Run [46434965796](https://github.com/shua00/rebackmyphone3/actions/runs/46434965796) 均 8/8 Job 成功；Android 单测与 APK 构建成功。
- 本批只增加测试，无 Android 生产代码修改；不代表真机网络或跨进程故障验证。


## T16 与 T1—T16 系统回归收敛（2026-11-30）

- T16 普通 ACK 有界发现窗口准入测试：`ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline()`。覆盖 deadline=0 拒绝、开放窗口内正向加入 target、重复 ACK 幂等、deadline 不延长、过期窗口拒绝迟到 Peer。
- 生产入口 `TrackingService.processAuthenticatedLanChatAck()` 在 Store 写入前验证 ingress context 与 ACK 来源；Store 层只允许开放且未过期的 discovery window 创建新 target。
- T1—T16 针对性系统回归：Linux/Windows 三节点均 57/57；完整 Python 606 项通过；Android 单测、APK 构建和 Windows Socket Binding 均成功。完整 Python 606 项含独立 Rescue2 测试，不等于 LAN P2P 测试数。
- CI：T16 Push Run `46437440435` 8/8；阶段文档提交 Run `46443766460` 8/8。最新 Artifact 797,823 bytes。
- 没有新增生产缺陷、模型缺陷或测试缺陷；没有修改生产代码，也没有新增 Python 场景。
- Secondary Worker stop 仍是 revoke → close socket → interrupt → compare-remove，Worker finally 异步收尾；当前自动化未证明 Gate/Owner/Instance/SQLite 生命周期违例。由于没有真实 Android/OEM 线程退出和 Socket 重绑证据，继续标记 INCONCLUSIVE，不擅自加 bounded join。
- 本轮回归不覆盖真实 Android 广播方向、热点/VPN/双路由、OS 强杀/断电、TrackingService UDP 分片端到端、设备 CPU/RSS/耗电/真实网络流量；真机验收继续暂停。
