# Android IPMsg APK 逆向分析与 V2 借鉴结论

状态：核心通信结构与调用关系已完成静态分析；完整 DEX 控制流还原尚未完成。
分支：`feature/lan-p2p-v2-only`

## 1. 分析对象与方法

本次直接检查了工作目录中的两份 APK：

| 文件 | 大小 | DEX | 可见实现 |
|---|---:|---:|---|
| `IPMSG.apk` | 229,671 bytes | 86,348 bytes | `com.ipmsg` / `ipmsg`，Java IP Messenger 1.35 风格 |
| `IPMessenger Clone! 1.1.11.apk` | 119,864 bytes | 204,140 bytes | `jp.co.cyberbeing.ipclone`，core/service/UI 分层 |

使用 ZIP/资源清单、DEX 字符串池、类/方法/字段表及方法调用引用做静态分析，并读取了第一份 APK 的 `ipmsg/resources.properties`。这不是完整 JADX 源码反编译；不能据此声称所有分支、异常处理、重试数值及运行时行为都已还原。

## 2. IPMSG.apk：核心结构

主要类及职责：

- `ipmsg.IPMRecv`：独立接收线程，`run()` 调用 `DatagramSocket.receive()`，构造 `IPMPack/IPMComEvent`，向注册的 `IPMComListener` 分发。
- `ipmsg.IPMSend`：通过 `DatagramSocket.send()` 向 `IPMAddress` 指定的 IP/端口发包。
- `ipmsg.BroadcastSend`：独立广播线程，包含 `255.255.255.255` 和 sleep/重复发送逻辑。
- `ipmsg.NormalSend`：独立普通消息发送线程，带 `receiveReply()` 和监听器注册/移除。
- `ipmsg.IPMsg`：协议/成员核心，包含 `entry()`、`exit()`、`refreshList()`、`receive()`、`sendMsg()`、`sendReadMsg()`、`sendDeleteMsg()`。
- `ipmsg.IPMPack`：报文编码/解码，包含命令、用户、主机、序列号、正文和文件元数据。
- `ipmsg.IPMProxy`：另有 TCP `ServerSocket/Socket` accept、listen、keep-alive、重连线程。
- `ipmsg.RecvFile/SocketSendFile`：文件载荷使用 TCP Socket，与 UDP 消息控制路径分开。

APK 内的 `ipmsg/resources.properties` 明确写有 `ports=2425`、`receiveMax=50`、`version=Java Version, 1.35`、`proxyBroadcastAll=false`。

成员发现命令常量包括 `IPMSG_BR_ENTRY`、`IPMSG_ANSENTRY`、`IPMSG_BR_EXIT`、`IPMSG_BR_ISGETLIST`、`IPMSG_ANSLIST`。成员表使用 `Hashtable`；`makeKey()` 综合来源地址、用户和主机，`IPMPack.compare()` 比较用户、主机、序列号和命令。它不是只靠单一 IP 或显示名维护成员。

消息命令表包括 `IPMSG_SENDMSG`、`IPMSG_RECVMSG`、`IPMSG_READMSG`、`IPMSG_DELMSG`。有独立 `sendReadMsg()` 和普通发送线程 reply listener，说明接收确认、阅读通知、删除通知是不同语义。

`IPMPack.packed()/unpacked()` 使用冒号分隔字段、行分隔和 GBK 编码。这适合传统 IPMsg 兼容，但不应替换本项目 V2 的 JSON/HMAC 信封、稳定 peer ID 和 SQLite 逐目标投递账本。

## 3. IPMessenger Clone! 1.1.11.apk：核心结构

可见独立的：

- `service.IpMessengerService`：Android Service，维护成员列表，提供 Binder，并广播成员列表/接收事件。
- `service.ServiceController`、`core.Controller`：连接 UI/service 与通信核心。
- `core.IPMessenger`：UDP 收发核心，维护 `HashMap`，提供 `login/logout/broadcastMsg/sendMsg/readMsg/receiveMsg/addMember/removeMember`。
- `core.IPMessenger$ChildThread`：接收循环收到数据报后派生子线程处理。
- `service.IpMessengerReceiver`：通过 BroadcastReceiver 处理通知、振动和消息提醒。

`login()/logout()` 经 `makeTelegram()` 构造报文并广播；`broadcastMsg()` 使用 `255.255.255.255`；`sendMsg()` 负责消息发送；`readMsg()` 是独立阅读通知。收包线程把数据报交给 ChildThread，再更新成员映射并通知 service/UI。

这份实现进一步证明：成员发现控制面、消息数据面、service/UI 事件分发应分层，而不是让每条消息都重新广播，或让 UDP 接收线程直接操作 UI。

从可见核心路径看，成员主要由内存 HashMap/List 管理；没有看到与本项目 SQLite Outbox/Inbox 等价的逐设备持久化投递账本。不能据此断言 APK 任何位置都没有持久化，但其可见通信核心不提供等价的崩溃恢复/有界重试模型。每包创建 ChildThread 是旧式简单做法，不应照搬成无界线程池。

## 4. 借鉴到 V2 的内容

| IPMsg 的成熟做法 | V2 应采用的增强形式 |
|---|---|
| BR_ENTRY/ANSENTRY/BR_EXIT 成员机制 | 认证的 `peer.hello/peer.ack`、稳定 peer ID、endpoint lease |
| 已知成员直接单播 | 消息创建时固定目标快照，向已验证 endpoint UDP 单播 |
| 广播承担发现职责 | 首次发现、网络变化、路由失效时广播，不让每条消息都等待发现 |
| 接收循环与 UI 分离 | 接收线程做轻量入口，认证/Inbox/ACK 走独立有界 IO executor |
| RECVMSG 与 READMSG 分离 | `chat.ack(status=stored)` 与未来 `chat.read` 分离 |
| 文件 TCP、消息 UDP | 当前文本仍走 UDP，大载荷未来独立协商 TCP/HTTP |
| 成员身份不只显示名 | V2 使用稳定 peer ID + peer type/service identity，不以 IP 合并设备 |

## 5. 不照搬的内容

1. 不降级为无认证 GBK 冒号报文；保留 V2 HMAC。
2. 不以 IP 作为设备身份；IPMsg 的 user/host 组合也不等于本项目持久化设备身份。
3. 不用内存 HashMap 替代 SQLite Outbox/Inbox、逐设备 ACK、去重和重启恢复。
4. 不用无界 ChildThread 处理全部数据报；保留有界 IO executor 和背压。
5. 不把 RECVMSG 与 READMSG 合并成“已读”。
6. 不把文件传输、远程悬浮留言和对讲混入同一消息队列。
7. 不把旧 IPMProxy keep-alive 当作当前 LAN UDP 投递的前置条件；本轮不改保活。

## 6. 对当前 V2 的直接改进

- FIFO 发送线程只负责有序持久化和 UDP dispatch，不同步等待 ACK；ACK 由独立 IO executor 落账。
- ACK 计数按 peer 去重，重复 ACK 不能消耗其他 peer 的等待槽位。
- 短 ACK 观察窗口异步收尾；迟到 ACK 仍通过持久化目标 endpoint 验证。
- 异步收尾通过发送时的 peer route generation 快照比对；同一 endpoint 即使被重新验证也会获得新版本，旧 ACK grace 任务只能清理版本未变化的旧 route。
- 自动重试有限；耗尽后保留 SQLite 记录，只有真实网络/peer 恢复事件才重新开启有限预算。
- 实机仍需验证：重复包只显示一次、重复包重 ACK、部分 ACK 只补未 ACK 目标、网络切换后重新发现、分阶段发送延迟。

## 7. 结论与未完成项

两份 APK 的核心类结构、关键方法职责、主要调用关系、协议命令类别，以及第一份 APK 的端口配置已经提取，足以支持架构层面的借鉴决策。尚未完成的是所有关键方法的完整 DEX 指令级控制流还原、第二份 APK 的全部常量数值、全部超时/重试分支，以及设备抓包行为对照。

因此准确结论是：核心架构静态逆向已完成，细节级逆向未完；借鉴的是成员发现/应答、成员表、直接单播、收发与 UI 分层、接收确认与阅读通知分离、UDP 消息与 TCP 文件载荷分离，不是照搬旧协议。

## 8. 样本身份、来源与证据等级补充

用户提供的 `IPMessenger Clone! 1.1.11.apk` 样本信息：

- SHA-256：`94d43d0b381c74ec5b2e38c5ecf97df8f61f073cbab93b54eb8b9e555ce48f0f`
- MD5：`2c96ecd3b8f9dae457321421e6085007`
- 包名线索：`jp.co.cyberbeing.ipclone`

样本签名证书主题为通用 Android 测试证书，与应用商店资料列出的 CyberBeing 开发者证书不同；样本 MD5 也与公开 APK 目录所列值不同。这可能由导出或重新签名造成，不足以证明恶意行为，但不能仅凭文件名认定它是开发者原始签名发行包。

分析覆盖 ZIP/DEX 字符串、类/方法/字段符号、方法调用索引及签名证书；当时未取得可用 JADX/Apktool，未完成逐行 Java 方法体反编译。类名、命令常量、调用关系属于二进制静态证据；完整命令条件、线程时序、重试次数、异常分支和设备运行行为不能仅凭符号推断。

## 9. 公开协议与可读实现交叉参考

以下来源用于核对协议语义或参考可读实现，不是用户提供 APK 的源代码：

- IP Messenger 官方协议规范：[prot-eng.txt](https://github.com/shirouzu/ipmsg/blob/master/prot-eng.txt)
- 官方较新协议说明：[protocol.txt](https://github.com/shirouzu/ipmsg/blob/master/protocol.txt)
- [shirouzu/ipmsg](https://github.com/shirouzu/ipmsg)：官方 Windows 参考实现
- [zyqg/feiq-android](https://github.com/zyqg/feiq-android)：独立开源 Android 飞秋实现

传统成员发现流程包括 `BR_ENTRY`、`ANSENTRY`、`BR_EXIT`；官方 Windows 实现对成员响应加入随机延迟，以降低大量成员同时响应造成的突发。该机制可作为发现控制面的参考，但不是身份认证。本项目仍以 V2 challenge/response、稳定 peer ID 和已验证 endpoint 为准。

送达确认与阅读通知必须分离：`SENDMSG + SENDCHECKOPT` 请求接收确认，`RECVMSG` 确认原 packet number；`READMSG` / `ANSREADMSG` 属于阅读通知语义。V2 `chat.ack` 表示认证通过且接收端已持久化，不表示用户已读。

传统 IPMsg 使用 UDP 承载消息/控制报文、TCP 承载文件/目录内容。可借鉴控制面与大载荷传输分离，但不替换当前 V2 envelope、HMAC、1200 字节上限和 SQLite 逐目标账本。

### Feiq Android 实现的职责划分参考

公开的 `zyqg/feiq-android` 实现中可见：

- `FeiqEngine`：协议解析、peer 列表、收发状态与 UI Flow 分离。
- `UdpChannel`：统一 UDP 监听、广播和单播。
- `MessageRepository`：消息数据与界面通知分离。
- `FeiqService`：网络回调后重建 socket 并重新广播。
- 图片分块 ACK 使用同步快速发送路径；文件传输独立走 TCP。

不照搬其 JSON 文件聊天历史、主要以 IP 为键的 peer 列表，也不把事件流 ACK 当作 SQLite 逐设备 Outbox/Inbox。其价值是职责划分和协议兼容参考，不是本项目可靠投递的最终架构。

## 10. 历史实施记录（仅作为历史快照）

旧版参考研究文档曾记录以下 V2 实施事项。它们用于保留决策来历，**不代表当前 HEAD 的实现状态或当前验收结论**；需要判断现状时必须重新核对生产代码、测试和当前治理证据：

1. 移除发送路径固定 `Thread.sleep(500ms)` 的发现等待，让发现广播与消息发送并行推进。
2. 曾记录每轮最多 8 次自动发送，耗尽后进入 `retry_paused`，保留消息和未 ACK 目标。
3. 曾记录网络/监听/peer 验证恢复事件可重开有限预算，并采用每消息 60 秒冷却。
4. 曾记录恢复事件合并标记，以避免事件在重试批次执行中到达后丢失。
5. 曾记录部分 ACK 后保留已 ACK 目标状态，后续只补未 ACK 目标。
6. 曾记录 SQLite schema v4→v5 增量迁移。
7. 曾记录最终 ACK 可能晚于 250ms latch；ACK 落账线程再次检查目标并回收 SharedPreferences 兼容队列，以避免长期占用旧 50 条入队容量。

以上数字和机制都是原文历史记录；不能将 8 次、60 秒、250ms 或 schema 版本直接当作当前规范。当前产品/协议策略以治理总控和当前专题规范为准。

## 11. 历史审计清单（不替代当前验收）

旧文档还列出过以下审计主题：ACK 入口身份/来源/endpoint 校验；Inbox 先持久化再 ACK；重复消息不重复展示且重 ACK；部分 ACK、重试耗尽、恢复冷却与进程重启；结构化接收日志；FIFO 等待、UDP dispatch、ACK 和端到端延迟分解；双机、多机和网络切换实测。

旧版文档曾引用 Actions #285–#289 作为当时 Python 验证与 Android 编译证据。该记录属于历史 SHA/历史工作流快照，不能替代当前权威 HEAD 的 CI，也不能据此将上述审计主题标记为当前全部通过。当前进度与验收状态以 `GOVERNANCE_MASTER.md`、对应专题主文档和实时 CI 为准。
