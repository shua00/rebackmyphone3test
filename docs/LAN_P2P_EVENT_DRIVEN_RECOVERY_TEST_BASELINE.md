# LAN P2P 事件驱动恢复：测试基线与观测设计

> 历史批次 A 只读审计基线：本文“尚未执行”的测试/三手机复测状态仅指本文件建立时的基线，不代表后续专题测试均未执行；当前状态以最新 LAN P2P 专题进度、Stage 0 治理总控和测试证据登记册为准。

状态：**批次 A 文档基线；只读代码审计产物，尚未执行本文件中的新增测试或三手机复测。**
分支：`feature/lan-p2p-v2-only`
文档基线 HEAD：`ec42c7943cc43091c05852568040c59572c4d16c`
本轮约束：不修改业务代码、不修改 Workflow、不触发 CI。

## 1. 目的与范围

本文件把当前 Outbox、peer endpoint challenge、事件调度和 Listener 生命周期的行为固定为可复核基线，为后续 B/C/D 批次提供回归门槛。

本轮只做代码/测试/文档审计。以下“当前行为”来自分支源码和已有自动化测试，不代表真实无线网络已经通过验收。三手机测试必须另行记录设备、网络、APK、服务端和日志证据。

本次专项只处理 LAN P2P：
- 批次 B：endpoint candidate 生命周期、失败冷却和旧 endpoint 处理；
- 批次 C：peer 级精准恢复与待处理工作集隔离；
- 批次 D：事件驱动发现调度、无伙伴静默等待及首次发现丢包后的再相遇策略。

公网 WebSocket/反向连接/心跳/中继不属于本轮实现范围。

## 2. 固定源码与测试基线

| 项目 | 当前基线 |
|---|---|
| 分支 HEAD | `ec42c7943cc43091c05852568040c59572c4d16c` |
| HEAD 内容 | 纯文档提交；本轮核对的 Android 业务源码 blob SHA 如下 |
| `TrackingService.java` | `09408343c1e61c33bc63766687e314df05e3de3f` |
| `LanChatStore.java` | `8c57014f1164694106eaac2180b13bd4c7abddf8` |
| `LanChatRetryPolicy.java` | `419b05d7b72d897b9a11b700570f78bcec2f632a` |
| `LanChatRetryPolicyTest.java` | `c1a2ae5697b34c8ede1b56ad7c865a7b20d59b57` |
| `LanChatStorePersistenceTest.java` | `0fdb87f9a81fd1e2cb64a25c28c822127b9a5f1f` |
| `LanChatPathRegistryTest.java` | `f38c4261974d1180f8a1410d7fe8ba8a5da5228d` |
| `LanChatListenerRuntimeTest.java` | `b2f3e61961bd440ba09276e72eed10671140e6dd` |
| `LanChatListenerInstanceTest.java` | `7c06cd633791ed4a96a4127f328b75af472dbf8a` |
| `TrackingServiceLifecycleTest.java` | `f6f8fe7a26233ab613f7770e078ebc8b8c1a87d8` |

以上 SHA 是本次审计读取到的文件内容标识；如果后续分支有新提交，必须重新取样，不得沿用旧基线。

## 3. 当前代码事实（已核对）

### 3.1 Outbox 与重试预算

- Android Outbox 容量策略为最多 200 条、正文总量 8 MiB；未完成消息 TTL 为 7 天，过期保留投递记录。
- 每个 target 的自动发送预算最多 8 次；耗尽后进入 `retry_paused`。全局/peer 恢复事件可以按持久化 60 秒冷却规则重开符合条件的预算。
- 已 ACK target 不应重新发送；固定收件人快照在创建时冻结。
- `LanChatRetryPolicy` 当前 scheduler wake 参数：首次 1.5 秒、第二次 4 秒、后续基准退避并封顶 60 秒；当存在未尝试路由目标时，唤醒延迟被限制在最多 5 秒。
- `scheduleLanChatRetryFromOutbox()` 对未尝试 target 的注释明确说明：没有 route 时不会消耗正文发送预算，但仍安排有界重新挑战，以免首次 peer.ack 丢失后永久滞留。
- 因此，“发送预算有限”不等于“无伙伴时完全静默”。scheduler wake 与正文发送 attempt 是两个不同概念。

### 3.2 发送调度和 peer 恢复作用域

- `retryPendingLanChatMessagesForPeer(peerId)` 会把 peer ID 放入 peer recovery event set。
- 批次开始时，peer recovery event 会按 peer ID 调用 `resumeExhaustedRetriesForPeerRecoveryEvent(peerId, now)`，数据库预算重开范围是 peer-scoped。
- 但随后实际发送批次仍调用全局 `store.loadPending(MAX_PENDING_MESSAGES)`，再逐条调用 `transmitLocalUdpMessage()`。这会扩大扫描/调度工作集；当前 `markAttempt` 和发送路径的目标校验可能阻止无关 peer 消耗预算，但这不等于工作集已按 peer 精准隔离。
- `loadPending(limit)` 当前 SQL 查询全局 pending 消息，且内部 limit 被夹在 1..50；调用方传入 200 不代表单次查询会返回 200 条。
- 每次 wake 的批次上限为 3 条 × 最多 3 批。超过本轮处理范围的剩余工作依赖后续调度，不允许用无延迟递归清空。

### 3.3 Endpoint challenge 与发现

- 发送准备阶段遍历固定目标快照；对没有 fresh route 且保存了合法 IPv4 endpoint 的目标，异步执行定向 peer challenge。
- `pendingPeerChallengeDispatches` 只去重正在排队/执行的 peer challenge；challenge 完成或失败后会移除 token。
- 本次核对未发现与 `peer_id + endpoint + network_scope` 绑定的持久化 challenge 失败冷却账本。因此，后续 Outbox wake 仍可能再次挑战同一个历史 endpoint。
- 发现广播受 `lastPeerDiscoveryAt` 和 `LAN_PEER_DISCOVERY_COOLDOWN_MS` 控制；真实网络/Listener 变化以及特定 ACK 收尾条件会清空发现冷却。
- 对固定目标，发现广播是辅助控制面；正文仍需当前可授权路径。空目标首次发现窗口是有界的，窗口结束后进入 `waiting_peers`，不自动把后来加入的设备补进旧消息目标集合。
- 30 秒 `PEER_DISCOVERY_REFRESH_MS` 常量当前只看到声明，尚未确认它形成实际周期任务；不得仅凭常量认定存在 30 秒扫描。

### 3.4 Listener 生命周期

- 主聊天 UDP Listener 当前仍调用 `setSoTimeout(3000)`；接收循环每次超时后继续循环。
- Listener 关闭路径会关闭 socket，代码注释将 socket close 作为唤醒阻塞 receive 的机制；因此 3 秒超时是待评估的周期唤醒点，但移除前仍需验证所有停止、重绑、异常和 OEM 行为。
- Listener runtime/instance 组件测试覆盖 path lease、socket/generation 所有权、替换、stale cleanup 和 stop race；这些测试不等于 TrackingService 的真实 socket 线程和无线网络行为已经验收。

### 3.5 历史即时递归问题

- 历史版本曾存在 ACK 收尾触发普通 route refresh 后，在 finally 里立即递归拉起 Outbox 的反馈环。
- 当前分支已将普通 route refresh 放回持久化 Outbox cadence；只有具体 global/peer recovery event 才允许立即接力。
- 本轮不得把历史旧根因重复写成当前已证实的即时递归故障。当前仍需验证的是无未尝试 route 时的周期 wake/challenge、旧 endpoint 冷却和全局工作集问题。

## 4. 已有自动化测试覆盖

| 测试文件 | 已覆盖重点 | 本次判断 |
|---|---|---|
| `LanChatRetryPolicyTest` | per-target backoff、真实恢复事件与普通 route refresh 区分、scheduler wake 与 attempt 区分、unattempted route wake cap、容量常量 | 策略函数覆盖较好；没有验证完整 scheduler 与无线 challenge 的组合 |
| `LanChatStorePersistenceTest` | 固定目标快照、重启恢复、ACK/Inbox 持久化、SQLite 写失败、重复 Inbox、过期/取消/容量、分片 ACK、终态清理 | 持久化层覆盖广；没有证明 TrackingService 的 peer event 只查询/发送对应 peer |
| `LanChatStoreCachedRouteTest` | endpoint/path/generation/instance 精确匹配和 lease 过期 | 路由缓存边界有覆盖；不覆盖历史 endpoint challenge 失败冷却 |
| `LanChatPathRegistryTest` | 多路径隔离、并发 admission、旧 generation、Listener replacement、过期 route、精确 ingress | Registry 组件覆盖广；不覆盖真实 Android 网络事件和 UDP 丢包 |
| `LanChatListenerRuntimeTest` / `LanChatListenerInstanceTest` | lease、socket/worker 所有权、停止、替换、stale receive loop | 组件生命周期覆盖；不证明主 Listener 3 秒 timeout 的必要性或功耗 |
| `TrackingServiceLifecycleTest` | Service destroy/recreate 的基本生命周期 | 只有少量生命周期测试；未覆盖 Outbox scheduler、peer challenge、NetworkCallback 的端到端调度 |
| Python 静态/协议测试 | TODO 已记录 Python 侧 Outbox/fragment ACK 等覆盖 | 需要另行逐项映射 Python 三服务测试；本文件不将其视为 Android 调度覆盖 |

### 目前明确的测试缺口

1. 没有找到直接驱动 `TrackingService` Outbox scheduler 的确定性测试（虚拟时钟/可控调度器/可注入网络发送器）。
2. 没有覆盖“无伙伴 + 固定历史 endpoint + Outbox pending”持续 10/30 分钟时的 challenge 次数、唤醒次数和队列增长。
3. 没有覆盖同一 endpoint challenge 失败后，下一次 Outbox wake 是否被持久化冷却阻止。
4. 没有覆盖 peer B 恢复时，实际 pending 查询与处理工作集只包含 B，不扫描/调度 C。
5. 没有覆盖 Listener 主 receive timeout 的唤醒频率与 socket.close 停止时延对比。
6. 没有覆盖双方首次 HELLO/ACK 同时丢失、之后无网络变化时如何重新相遇。
7. 没有覆盖真实 Android↔Android 三机网络拓扑中的广播接收、ACK 回程、切网/IP 变化和静置资源。
8. 没有覆盖 scheduler 队列/异步 executor 的 pending task 数量、重复 deadline 合并和取消情况。

## 5. 批次 A 的观测基线

### 5.1 每轮测试必须固定的环境信息

- APK build/version、源码 commit、协议版本。
- 三台设备型号、Android API、厂商 ROM、电量、屏幕状态、后台/Doze 状态。
- 每台设备当前 Wi-Fi SSID（只用于人工标记，不作为身份或可达证明）、IPv4、掩码、网关、接口、是否 VPN、STA/AP 角色。
- 路由器/热点型号、AP isolation/client isolation 状态、是否同一广播域。
- Python 服务是否运行、运行在哪个接口/地址、端口占用情况。
- 测试开始/结束墙钟时间和单调时钟时间；每次网络/服务操作精确时间点。

已有现场记录曾使用 Redmi 4X（API 25）、Redmi Note 8（API 35）、ZTE A2023BH（API 30）；再次测试前应确认设备和系统版本仍与本轮记录一致。

### 5.2 日志事件和指标

优先复用已有日志；若缺少字段，先记录为观测缺口，不在批次 A 修改业务代码。

| 指标/事件 | 必须记录的维度 |
|---|---|
| Outbox wake | wake reason、scheduled delay、实际触发时间、pending count、处理条数、批次号 |
| 恢复事件 | global/peer、peer_id、network/path fingerprint、listener generation、事件合并/丢弃/重放原因 |
| endpoint challenge | peer_id、endpoint、network scope、listener generation、nonce correlation ID、触发原因、TX/RX/timeout、冷却命中 |
| 广播发现 | 广播地址/端口、发送次数、触发事件、发现窗口 ID、peer.hello RX、peer.ack TX/RX |
| route admission | peer_id、endpoint、path fingerprint、listener generation、lease、admission 成功/失败原因 |
| 正文发送 | message_id、target peer、path、实际 UDP dispatch attempt、send 成功/失败、字节数 |
| ACK | message_id、peer_id、ingress path/generation、endpoint 匹配结果、持久化结果、最终目标状态 |
| Listener | start/stop、socket bind/close、generation、path、receive timeout 次数、packet RX、stop-to-exit latency |
| 资源 | CPU/唤醒、线程数、socket 数、scheduler delayed task 数、executor queue depth、UDP TX/RX、SQLite 查询数、日志速率 |

日志必须区分 HELLO/challenge 控制包与 chat.message/chat.fragment 正文数据；UDP send 成功不等于对端持久化 ACK。

### 5.3 数据库只读快照

每个关键测试点前后保存以下只读快照（不直接修改数据库）：

- `lan_peers`：peer_id、endpoint_ip/port、network_scope、status、last_seen_at、last_verified_at、lease_expires_at、verified_path_fingerprint、verified_listener_generation、verified_listener_instance_id、verified_route_admitted。
- `lan_outbox`：message_id、state、created_at_ms、delivery_deadline_ms、expires_at_ms、retry_attempt_count、last_retry_at_ms、last_event_retry_at_ms、terminal_reason。
- `lan_outbox_targets`：message_id、peer_id、status、attempt_count、last_attempt_at、last_ack_at、last_endpoint、last_sent_endpoint、last_attempt_endpoint、last_error、last_recovery_at_ms、fragment_count、fragment_ack_bitmap。
- `lan_inbox`：receiver_scope、sender_peer_id、message_id、received_at_ms、displayed；正文只在确有必要时核对，不进入一般诊断日志。
- `lan_chat_fragment_sessions` / `lan_chat_fragments`：会话数、分片数、过期时间、缓存总量和对应 message_id。

每次快照必须保留采集时间、设备身份和测试 case ID。不要将截图或 UI“在线”状态作为数据库状态的替代证据。

## 6. 三手机测试矩阵（T01–T20）

约定：A 为发送/观察端，B/C 为目标设备。先使用同一可互通 Wi-Fi LAN 验证，再单独测试热点 STA/AP 拓扑。每项都要记录操作步骤、日志、数据库前后快照和结论；无法可靠注入丢包时，标记“未验证”，不能写成通过。

| ID | 操作步骤 | 通过判据与证据 |
|---|---|---|
| T01 启动发现 | A/B/C 在同一 LAN，依次启动服务和 App，静置 2 分钟 | 记录每端 HELLO TX/RX、ACK TX/RX、route admission；三端身份稳定，只有当前 path/generation 建立 route |
| T02 稳定空闲 | 三端均在线且已互相验证，不发送业务，静置 10 分钟 | 无持续广播/定向 challenge；无 Outbox pending 时无 Outbox wake；线程/任务/socket 数不增长 |
| T03 单伙伴在线 | 保持 A/B，令 C App/服务停止；A 向固定 B/C 快照发送一条消息 | B 正常 ACK；C target 保持 pending；不因 C 离线影响 B；统计对 C 的挑战频率 |
| T04 离线设备主动恢复 | C 重新启动/接入同一 LAN，不重启 A/B | C 主动 HELLO 后按需验证；只恢复 C 对应目标；消息最终 ACK |
| T05 首次发现丢包 | 三端同时启动；通过可控网络丢包/防火墙短暂丢弃首轮 HELLO 或 ACK | 验证系统是否在无额外网络变化时重新相遇；记录是否依赖 Outbox 定时兜底及收敛时延 |
| T06 Wi-Fi 断开恢复 | B 断开 Wi-Fi 30 秒再连接原 LAN | 旧 path/generation 不再授权；B 重新验证后恢复；A/C 健康路径不受影响 |
| T07 同 LAN IP 变化 | 在路由器 DHCP 中为 B 更换租约，或用可控网络配置变更地址 | 新 endpoint 必须重新验证；旧 endpoint 不再授权正文发送；身份/固定目标不变 |
| T08 切换 LAN scope | B 从原 Wi-Fi 切换到另一 LAN，再切回 | 旧 scope route 失效；新 scope 重新发现；不将旧 endpoint 当成新路径 |
| T09 临时离线再上线 | B 离线 5 分钟，A 保留待投递消息，随后 B 回来 | 离线期挑战有界；上线由真实事件触发恢复；目标最终 ACK |
| T10 Listener 重建 | A 仅重启 LAN Listener/服务，不重启 B/C | 新 generation 生效；旧 generation 的 ACK/异步任务不得 admission 或清理新 Listener |
| T11 多目标独立 ACK | A 同时向 B/C 发短消息，分别观察收件箱与 ACK | B/C target 独立；一个 ACK 不得完成另一个目标；最终状态与数据库一致 |
| T12 部分在线 | B 离线、C 在线；A 向 B/C 固定快照发消息 | C 正常送达；B pending；B 的失败不消耗 C 的预算或阻塞 C |
| T13 Peer 精准恢复 | T12 后仅恢复 B | 恢复处理的查询/发送工作集只包含 B；C 已 ACK 不重扫、不挑战、不重新发送 |
| T14 ACK 丢失 | 使用可控丢包只丢弃 B 的 chat.ack，保留 B 已持久化 Inbox | A 有界重试同一 message_id；B 不重复显示但对重复消息重新 ACK；最终 A 收敛 |
| T15 长消息中断 | A→B 发送长消息，传输中关闭 B 网络，再恢复 | 分片 bitmap、缺片重传、完整性校验、最终 Inbox 和重启恢复正确；无重复业务消息 |
| T16 generation 切换竞态 | 正文发送/ACK 等待期间切换 A Listener generation | 旧 path binding 不得继续发送/接纳 ACK；账本保留并可由新路径恢复 |
| T17 稳定运行 | 三端同 LAN 静置 30 分钟，无业务 | 记录 HELLO/challenge/Outbox wake/Listener timeout/CPU/TX；无持续无效探测或任务增长 |
| T18 无伙伴静置 | A 单独连接 LAN，B/C 关闭或不在 LAN，静置 30 分钟 | 不持续挑战历史 endpoint；无无意义广播风暴；有待发消息时仅出现当前设计允许的有限恢复活动，完整记录其频率 |
| T19 离线目标待投递 | A 已固定 B/C 目标，B/C 均离线，保留 Outbox 30 分钟 | 消息不丢失；challenge/wake 次数有界且可解释；没有正文发送时 attempt_count 不增加 |
| T20 伙伴重新出现 | T19 后只恢复 B，C 仍离线 | B 由真实 HELLO/ACK 或网络事件恢复并完成投递；C 不受影响；测量事件到 verified route、首个正文 TX、最终 ACK 的延迟 |

### 三手机场景的额外说明

- 普通同一路由器 LAN 与 Android 热点 STA+AP 是两种独立拓扑，不能用前者通过替代后者。
- AP isolation/client isolation、VPN、多个 Network、热点 NAT 和 Windows 主机是否连接到热点，均须记录。
- 若无法注入丢包/ACK 丢失，应将 T05/T14 标记为未验证；不得用“自然运行没有遇到”替代故障注入。
- 每轮使用全新测试 message_id；重试/恢复必须复用该 ID。

## 7. 批次 B/C/D 的回归门槛

### 批次 B：endpoint 生命周期与失败冷却

必须先补测试再实现：
- 身份记录长期保留与 endpoint candidate 生命周期分离。
- 冷却键至少包含 peer_id、endpoint、network_scope；Listener/path generation 的变化必须有明确失效规则。
- 同 endpoint 失败进入持久化冷却；冷却中重复 Outbox wake 不得重复 challenge。
- 同一 peer 的新 endpoint 不被旧 endpoint 冷却阻挡。
- 新 HELLO、网络 scope 变化和 Listener generation 变化按规则重新评估。
- 旧 endpoint 不得授权 payload；仅当前验证路径可授权发送。
- SQLite 迁移、重启恢复、并发更新和 compare-and-set 不得覆盖更新的 endpoint 证据。

### 批次 C：peer 级精准恢复

必须先补测试再实现：
- 为 peer recovery 建立 peer-scoped pending query/workset，不再通过全局 pending list 作为实际处理入口。
- B 恢复只读取/调度 B 的目标；C 已 ACK、离线或无关消息不得被无意义扫描。
- global recovery 仍可处理全局范围，但不能被 peer event 冒充。
- 分页/批次上限、剩余工作后续唤醒、executor rejection、SQLite failure、事件在批次中到达等边界必须覆盖。
- 逐目标 attempt/ACK/fragment bitmap 语义完全保持。

### 批次 D：事件驱动发现调度

必须先补测试再实现：
- 明确启动、网络可用/变化、Listener 重绑、peer HELLO/ACK、新消息、endpoint failure 各自触发哪些发现动作。
- 无 LAN path 时不发 LAN 探测；无伙伴/无有效 endpoint 时不无限挑战历史 IP。
- 评估并决定首次 HELLO/ACK 丢失后的再相遇机制；只有 T05 证据支持后才决定是否保留极低频兜底。
- 普通单路径稳定场景不增加额外线程、socket、周期扫描或多路径枚举。
- 评估主 Listener 3 秒 receive timeout 能否移除；必须证明 socket close、网络切换、stop/restart 和异常路径均可靠唤醒/退出。
- 静置 10/30 分钟的主动 TX、wake、CPU、队列和日志指标必须优于或不劣于当前基线，且恢复时延仍满足产品目标。

## 8. 验收证据与状态

每个测试结果使用以下状态：
- `未开始`
- `代码已核查`
- `自动化通过`
- `CI通过`
- `实机通过`
- `阻塞/失败`
- `未验证（缺少丢包注入/设备条件/日志）`

一项测试必须同时保留：
1. 测试 case ID、开始/结束时间和环境；
2. APK/源码 commit；
3. 原始日志文件（不得只留 AI 摘要）；
4. 测试前后数据库只读快照；
5. 自动化/CI 证据（若执行）；
6. 观察结果、差异、根因证据和遗留风险。

**CI 通过不能替代真机；诊断探针通过不能替代 peer discovery；HELLO/ACK 握手成功不能替代 chat.message 持久化与最终 ACK；日志安静不能单独证明零功耗。**

## 9. 当前批次 A 结论

- 已确认：当前 Outbox 发送预算与持久化恢复冷却已存在；历史无界递归发送问题不是当前唯一重点。
- 已确认：无未尝试路径的 fixed target 仍有最多 5 秒 scheduler wake 策略；每次发送准备阶段可再次触发历史 endpoint challenge，而 challenge 去重目前只覆盖 in-flight。
- 已确认：peer recovery 的预算重开是 peer-scoped，但实际 Outbox pending 查询和发送批次仍是全局工作集。
- 已确认：主 Listener 仍每 3 秒 receive timeout 一次；socket close 是候选替代唤醒机制，需生命周期验证。
- 已确认：现有组件测试较丰富，但缺少 TrackingService 调度编排、无伙伴长时间静置、challenge 冷却、peer-scoped workset 和首次发现丢包收敛测试。
- 尚未执行：本文件 T01–T20 真机矩阵；本轮没有运行测试、CI 或修改业务代码。

下一步依照已确认顺序进入批次 B 方案细化；先定义 endpoint 状态、冷却键、迁移与故障注入测试，再另行确认是否授权实现。
