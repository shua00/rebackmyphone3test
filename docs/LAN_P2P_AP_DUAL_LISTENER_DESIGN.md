# LAN P2P AP 双 Listener 接入设计

> 设计范围：本文专指未被 ConnectivityManager 表示的 AP/local-interface 候选路径中的 `BROADCAST_INGRESS` 与 `UNICAST` 分工；不等同于 STA/Secondary Unicast Listener 已接入状态。本文是设计边界，不是当前运行时状态报告或实施授权；实际接入状态以生产专题进度与治理总控为准。

## 1. 目的

在不破坏现有 STA/Android Network 路径、单路径快速发送和资源生命周期约束的前提下，为未被 ConnectivityManager 表示的 OEM AP/local-interface candidate 评估独立的：

- `UNICAST`：精确本地地址绑定，负责已验证 Peer 的单播发送及对应接收。
- `BROADCAST_INGRESS`：仅接收受限的广播发现/入口协议，不作为 payload、ACK 或挑战回复的发送出口。

本设计先固化安全边界与验收条件，不代表 AP 第二个 Socket 已经实现或启用。

## 2. 当前生产行为审计

### 2.1 已有绑定方式

`LanSocketBinding.bindDatagramBroadcastListenerSocket()` 当前有两种不同语义：

1. `ANDROID_NETWORK`：先调用 `Network.bindSocket(socket)`，再 wildcard bind。Network 是内核级路径隔离边界。
2. `LOCAL_INTERFACE_CANDIDATE`：没有 Android Network handle，当前仍 exact bind 到 `path.localAddress`，不开放 wildcard。

`TrackingService` 的 primary listener 和现有 secondary listener 都使用该广播能力绑定方法，但都注册为默认 `UNICAST`。这符合它们当前同时承担发现发送、单播发送和接收处理的实际职责；不能只因它们能接收广播就把它们标成 ingress-only。

### 2.2 现有 secondary listener

- 按完整 `LanChatListenerPathPlan` 逐条创建 secondary listener。
- 使用路径精确绑定及 `isDatagramFromLanPath()` 的 IPv4 子网来源过滤。
- 通过自身 Lease/DispatchContext 发出 `peer.hello`，并接收认证后的 P2P 报文。
- 目前属于双向路径 Listener，不是单纯广播入口。

### 2.3 角色化基础层现状

- Runtime、Registry、Instance、DispatchContext 已按 `LanChatListenerKey(pathFingerprint, role)` 隔离。
- 旧单 Listener API 默认 UNICAST。
- `BROADCAST_INGRESS` 的 DispatchContext 可用于识别精确 ingress，但 `dispatch()` 已拒绝该角色直接发送。
- Registry 的 Peer Route/RouteBinding 仍明确绑定 UNICAST Listener。
- 路径退休和 Service Destroy 的 Instance 清理已按角色索引，不允许 stale role lease 删除同路径另一角色。

## 3. AP wildcard ingress 的核心风险

未被 Android Network 表示的 AP candidate 无法调用 `Network.bindSocket()`。仅对 wildcard Socket 做源 IPv4 子网过滤存在不可消除的歧义：

- 若 AP 与 STA 子网不同，来源地址可用于初步过滤。
- 若 AP 与 STA 子网相同或重叠，仅看源 IP/CIDR 无法证明报文来自哪个物理接口/广播域。
- 普通 Java DatagramSocket 未提供本设计可依赖的跨 Android 版本、跨 OEM ingress-interface 元数据保证。
- 因此不能把同一源子网上的报文凭 IP 强行归属到 AP path。

**安全原则：路径归属不明确时 fail-closed。** 不得为了提高广播发现率而把 STA/AP 的流量混在一个 wildcard ingress 中。

## 4. 拟议接入策略

### 4.1 UNICAST Socket

- AP candidate 继续 exact bind 到该路径的 local IPv4 address。
- 不改变已有 Network-backed listener 的 Network binding 语义。
- 继续通过 PathVersion、ResourceOwner、ListenerKey、Lease 和 DispatchGate 授权。
- 只有 UNICAST Lease/RouteBinding 可以作为发送出口。

### 4.2 BROADCAST_INGRESS Socket

只有在路径审计能证明来源可唯一归属时才允许创建。生产策略入口为 `LanChatBroadcastIngressPolicy.canOpenWildcardIngress()`，并由 `LanTransferIpv4Subnet.overlaps()` 检查 CIDR 重叠：

1. candidate 的 local address、prefix、interface 和 broadcast 必须来自同一份完整路径快照。
2. 与所有其他活动路径比较子网范围；相同或重叠子网默认禁止 wildcard ingress。
3. wildcard bind 必须有独立、明确的 Socket factory/bind API，不能复用现有 AP exact-bind 方法并误称为 wildcard。
4. 入口只接收明确 allowlist 中的发现/控制协议类型；不接收任意聊天 payload，不将未经路径归属的包升级成已验证 Peer Route。
5. 入口来源地址必须通过 path/subnet 校验；若仍不能区分接口来源，禁止启用该入口。
6. 不允许从该角色直接发送。需要回复时，必须在同一路径上重新解析当前 UNICAST Lease/RouteBinding，并经 DispatchGate 授权。
7. 与 UNICAST 使用独立 Socket、Lease、Instance 和 ListenerKey；不得共用同一 DatagramSocket。

### 4.3 失败降级

- AP/STA 子网重叠、路径快照不完整、broadcast address 缺失、wildcard bind 不可用或来源无法唯一归属时，不创建 BROADCAST_INGRESS。
- 保留已验证的 UNICAST exact-bind 路径；不清除其他健康路径，不伪造广播发现成功。
- 不允许自动退化为全接口 wildcard listener。

## 5. 生命周期与并发要求

- 同一路径不同角色独立注册/替换/compare-and-remove。
- 替换 BROADCAST_INGRESS 不得清除 UNICAST Peer Route。
- 旧 ingress worker 的 finally/close 不得移除新 ingress Lease，也不得关闭 UNICAST Socket。
- 逻辑路径退休必须撤销该路径所有角色；Service Destroy 必须停止所有角色 worker 并释放所有 Socket。
- 任何 socket close、thread interrupt/join 都在 Runtime/Registry 锁外进行。
- Runtime 的 Socket identity ingress 查询保持 O(1)。
- Listener 总数与 UNICAST 发送路径数量分开统计；仅 UNICAST 数量影响发送快路径和 legacy endpoint fallback。

## 6. S3 验收测试矩阵

### 模型/契约测试

- 唯一 AP 子网可创建双角色；重叠/相同子网拒绝 wildcard ingress。
- 相同 PathVersion 下两个角色独立 Lease/Instance。
- stale ingress close 不影响新 ingress 或 UNICAST。
- ingress 只能接受允许的发现入口报文。
- ingress Context 不可直接 dispatch；发送必须重新取得 UNICAST 授权。
- 路径退休与 Service Destroy 后两角色无残留。
- ingress-only 角色不增加 UNICAST 路径数，不关闭单路径 O(1) 快路径。

### 生产 Java 测试

必须直接验证真实 `LanSocketBinding`、`LanChatListenerRuntime`、`LanChatPathRegistry`、`LanChatDispatchContext` 和 Service 接线。Python 模型通过不能替代生产 Java 行为测试。

### 真机验收

至少覆盖：
- AP/STA 子网不同；
- AP/STA 子网相同或重叠（必须 fail-closed）；
- ZTE 热点 + Note8/R4X；
- Android Network-backed STA + unrepresented AP candidate；
- 关闭/重启/切网期间 stale listener 竞态；
- 首次发现慢、二次已验证路径复用快。

记录必须区分“发现入口收到广播”“单播挑战验证成功”“消息已持久化”“发送端收到 ACK”，不能把它们合并成一个成功状态。

## 7. 实施顺序

1. 完成 AP candidate 子网唯一性和完整路径快照审计。
2. 为 wildcard ingress 的允许/拒绝条件建立纯逻辑场景模型和生产 Java 测试。
3. 独立实现 bind API 与角色化 receive-loop，先不接入通用聊天处理器。
4. 先验证 allowlist、来源过滤和无发送能力，再接入发现握手。
5. 最后才进行三机真机验收。

在第 1、2 步通过前，不创建或启用 AP wildcard ingress Socket。


## 8. 独立绑定与入口过滤 API

- `LanSocketBinding.bindDatagramApBroadcastIngressSocket()` 是独立的 AP wildcard ingress binder；它必须先通过 `LanChatBroadcastIngressPolicy.canOpenWildcardIngress()`，再绑定 wildcard address。
- 接收循环必须对每个 Datagram 使用 `LanChatBroadcastIngressPolicy.acceptsSource()`，并且只允许 `allowsFrameType("peer.hello")` 指定的发现入口类型。
- 此 API 不适用于 Android Network-backed 路径，也不替代接收循环的过滤。调用者不得把它接入通用聊天/ACK处理器。
- 当前尚未从 TrackingService 调用该 API；本次仅建立有守卫的基础 API 与单元测试，真实接入必须单独完成并验证响应经 UNICAST Lease 发出。
