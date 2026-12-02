# TS-DB-07：SQLite 历史保留与清理策略审计

> 日期：2026-12-02
> 状态：IN_PROGRESS（只读调用链审计与候选策略；未批准实现）
> 代码审计基线：生产分支 feature/lan-p2p-v2-only，HEAD 684d65c66b02847b0368051bcda628becfb89419
> 文件基线：LanChatStore.java 976899b9ad71e3a817455814eb155b6748e64308；TrackingService.java 8be30a62c67033284ff141fd04ce508866f11101；ChatActivity.java 51c0e7c3cb589d7e552584fe867e08cb98f24d25
> Python 端基线：lan_p2p_core.py 4a88d97316b09e64662001592de1b902d457549c；chat.py a52f3fec6ee8e3d13955513bd99b5cc168c4c87c；server2.py 72b4709d5a78583af022e0e034a161dc44978d91；rescue2.py 80817b4dfb5b5e39d197c0d627440f62950abaab
> 测试隔离分支 test/ts-db-06-storage-pressure 的上述三个文件 Blob 与生产基线完全一致。

## 1. 目标与非目标

目标是确认 Outbox、Inbox、Peer 与 SQLite 文件空间的真实清理入口和产品语义，提出不会破坏消息投递、去重、历史展示和收件人快照的最小策略。

本阶段只读，不修改 Java、测试、数据库 Schema、协议或 UI；不新增自动清理任务、VACUUM、checkpoint 或后台线程。Robolectric 压力结果不能替代真机性能结论。

## 2. 源码调用链审计结果

### 2.1 Outbox：存在用户确认的手动终态清理，不存在自动终态清理

- lan_outbox 以 message_id 为主键，lan_outbox_targets 以 message_id + peer_id 为主键，并通过外键级联关联。
- Pending 容量限制只统计非 delivered/expired 的消息；Outbox 未完成消息 TTL 为 7 天，expireOutboxMessages() 将超时消息标记 expired，但不删除记录。
- clearTerminalOutboxRecords() 在单个 SQLite transaction 中删除 delivered/expired 对应的 targets 和父 Outbox 行；不会删除聊天历史或 Peer。
- 生产调用方已确认：ChatActivity.managePendingOutboxMessages() 的“清理已结束记录”按钮要求用户二次确认，然后在 deliveryStatusExecutor 中调用 clearTerminalOutboxRecords()。因此此前“没有生产调用方”的判断已纠正。
- 该调用是用户主动清理，不是定时/自动清理。当前代码中未发现自动调用 clearTerminalOutboxRecords()。
- cancelPendingMessage() 将用户取消的消息置为 state=expired、terminal_reason=cancelled，因此现有手动清理也会清除已取消记录。
- ChatActivity 的待处理管理列表读取最近 3 条；通用 loadRecentDeliverySummaries() 最多返回最近 20 条。Outbox 投递台账与 chat_history 是分离的。

结论：Outbox 终态历史可由用户主动清理，但用户不执行清理时仍会持续增长。不能把它描述为完全没有清理能力，也不能把手动入口误当成自动保留策略。

### 2.2 Inbox：SQLite 复合主键是可靠去重事实，不能按时间直接删行

- lan_inbox 主键为 receiver_scope + sender_peer_id + message_id；保存正文、created_at_ms、received_at_ms、displayed 等字段。
- storeIncoming() 在事务内插入；若主键已存在，只有正文完全相同才作为幂等重复接受，不同正文会拒绝。
- 接收链先提交 Inbox，再发送最终 ACK；UI 投影由 loadUndisplayedIncoming() 读取 displayed=0 的行。
- projectUndisplayedLanChatInbox() 在同一 SharedPreferences commit 中写 chat_history 和 stable ID 列表，再将 Inbox 行标记 displayed=1。进程在投影与标记之间崩溃时，稳定 ID 防止重复追加。
- stable ID 列表 PREF_LAN_CHAT_RECEIVED_IDS 最多保留 500 个；chat_history 最多保留 100 行。它们是 UI 投影辅助状态，不等同于无限期的去重墓碑。
- /clear、clear_chat 指令只清空 chat_history；没有同步删除 lan_inbox 或 stable ID 列表。
- 未发现 lan_inbox 的自动清理或删除调用。当前 Inbox 行同时承担正文历史、ACK 恢复和 message_id 去重责任。

结论：不能仅按 received_at_ms 删除旧 Inbox 行。删除后若迟到重复包到达，数据库将失去主键去重证据；500 条 SharedPreferences ID 也不能覆盖全部历史。

### 2.3 Peer：稳定身份与路由信息耦合，删除会改变消息收件人集合

- lan_peers 以 peer_id 为主键，行内同时保存稳定身份和 endpoint/network_scope/lease/status/verified route 等瞬时路由信息。
- loadKnownPeers() 无状态过滤，返回全部 Peer（包括离线 Peer）；TrackingService.initializeLanChatRecipientSnapshot() 用它们构造新消息的固定收件人快照。
- loadKnownPeers() 注释明确说明离线 Peer 仍是已知成员，路由必须在使用前重新发现/验证。
- upsertPeer()/发现路径更新现有 Peer 行；当前 LanChatStore 未发现删除 lan_peers 的方法或 DELETE 调用。

结论：不能因为 lease 过期或长期离线就删除 Peer 行，否则后续新消息的收件人快照会改变。稳定 Peer 身份必须与短期路由缓存区分；当前规模下优先保留身份行，不为清理而提前引入分表迁移。

### 2.4 SQLite 文件空间：未发现主动 VACUUM/checkpoint 清理代码

- LanChatStore 启用了 SQLite WAL。
- 在 LanChatStore、TrackingService、ChatActivity 中未发现显式 VACUUM、wal_checkpoint 或数据库历史清理调度代码。
- TS-DB-06 仅覆盖 Android LanChatStore Robolectric：Outbox 终态删除后 page_count 从 83 降至 26，但 DB 文件大小仍为 339,968 bytes；该测试不覆盖 Python SQLite 数据库。逻辑页回收不代表文件立即缩小。

结论：当前不应加入常驻 VACUUM 或主动 checkpoint。若未来确有文件缩容需求，先在设备上测量 DB/WAL 文件大小、freelist、checkpoint 时长、写入阻塞和电量影响，再单独设计。

### 2.5 Python LAN P2P endpoints：Outbox、接收去重与 Peer 同样没有长期清理

本轮将范围扩展核对 chat.py、rescue2.py、server2.py 与共享 lan_p2p_core.py，三个 Python 入口的对应文件均在同一生产代码基线上读取。

- Python lan_p2p_core.persist_outgoing_message() 创建的 lan_outbox schema 只有 message_id、sender_scope、sender_peer_id、body、created_at_ms、state、delivery_deadline_ms 等字段；没有 expires_at_ms 或 terminal_reason。代码中未发现 Outbox TTL 过期函数、DELETE FROM lan_outbox 或终态清理调用。ACK 可将状态改为 delivered，终态记录继续留存。
- Python 端未发现与 Android MAX_PENDING_MESSAGES=200 / MAX_PENDING_BODY_BYTES=8 MiB 等价的待发送行数或正文总量硬上限。MAX_OUTBOX_TARGET_ATTEMPTS=8 只是单目标重试预算，不是存储容量上限；耗尽预算的行仍留在 SQLite。
- load_pending_outgoing_for_peer() 排除 delivered/expired/waiting_peers，但本轮未找到把普通 Outbox 行置为 expired 的保留期限逻辑；pending/partial 行可在重试预算耗尽后继续留存。不能把 Android LanChatRetryPolicy 的 7 天 TTL 套用到 Python 发送端。
- chat.py、rescue2.py、server2.py 各自通过 _claim_chat_message() 将 received_chat_messages 的 receiver_scope + sender + message_key 作为复合主键，在发送 ACK 前持久化正文、ID、received_at 和 display_time；同 ID 不同正文会拒绝确认。
- 三个 Python 入口均未发现 received_chat_messages 的 TTL、删除调用或清理任务；历史 UI 查询只加载最近 100 条，不代表数据库只保留 100 条。
- Python lan_p2p_core.record_peer() 对 lan_peers 按 receiver_scope + peer_id upsert；list_known_peers() 只返回当前 active lease，而 list_known_peer_snapshot() 返回历史 Peer 身份（含过期/离线）供固定收件人快照使用。未发现 lan_peers 删除调用。
- Python 分片会话有 30 分钟 TTL 并在读写时惰性清理；这是有界的临时缓存，不应与长期 Outbox/Inbox/Peer 表混为一谈。
- server2.py 的 pending_commands 有独立 24 小时/按命令类型 TTL 清理；它是远程命令队列，不是 LAN P2P Outbox，也不等于 received_chat_messages 去重清理。

结论：DB-07 是 Android + Python 多端持久化治理问题。Android Outbox 有待发送容量上限和 7 天 TTL，但终态只有用户手动清理；Python Outbox 既无待发送容量/正文上限，也无 7 天 TTL/清理，重试预算耗尽的行仍可能留存；Android Inbox 与 Python received_chat_messages 都承担持久去重；Python Peer 快照同样保留历史身份。必须按每个存储端分别设计，不能假设共用同一保留期限。

## 3. 候选策略（未批准，不是实施决定）

| 数据 | 当前安全边界 | 候选策略 | 当前决定 |
|---|---|---|---|
| Outbox | Android Pending 上限 200 条/8 MiB、TTL 7 天；终态仅用户手动清理。Python Outbox 无行数/正文上限、无 TTL/清理 | 候选：Python 端与 Android 对齐 200 条/8 MiB/7 天；容量满时拒绝新发送或返回背压，绝不淘汰 Pending；终态保留期另行确定 | 暂不实施，先定义跨端策略和测试 |
| Inbox / received_chat_messages | Android lan_inbox 与 Python received_chat_messages 均以接收范围+发送者+message_id 持久去重并检查正文一致性；均未发现清理；Android UI ID 辅助列表仅 500 条 | 候选：将正文历史与紧凑去重墓碑分离；墓碑保留复合 ID、内容摘要和接收时间，直到所有发送端最大重放期限加安全余量之后 | 暂不删行；先统一发送端重试期限 |
| Peer | 所有已知 Peer（包括离线）进入新消息收件人快照 | 保留稳定 peer_id；仅在确有需要时单独清理/重建 route cache，不删除身份；分表属于后续 schema 变更 | 不自动删除 Peer |
| SQLite | WAL 已启用；逻辑空闲页不等于文件立即缩容 | 只做观测；需要时在空闲维护窗口比较 SQLite 自然 checkpoint 与手动维护的成本 | 不加 VACUUM/常驻 checkpoint |

## 4. 必须保持的不变量

1. 不删除任何未完成 Outbox 或尚未完成收件人 ACK 的目标记录。
2. 不破坏 Inbox 的 message_id 幂等去重、内容冲突检测、持久化 ACK 和重启恢复。
3. 不因 route lease 过期而丢失稳定 Peer 身份或改变用户预期的收件人快照。
4. 清理必须低优先级、分批、可中断，不阻塞 LAN 快速路径，不增加常驻线程、高频扫描或网络流量。
5. 保留期限由产品语义和协议重放上限决定；现有 Outbox 7 天 TTL 不自动适用于 Inbox/Peer。
6. 用户清空聊天展示历史不等于允许删除 Inbox 去重事实。

## 5. 下一步需要完成的决策/验证

1. 确认所有受支持发送端的最大重试/迟到重放期限，验证 7 天 Outbox TTL 是否为所有 v2 发送端共同上限；不能只凭 Android 单端实现推断所有客户端。
2. 明确 Inbox 正文历史保留期与去重墓碑保留期是否分离；评估内容摘要碰撞/消息 ID 复用的拒绝语义。
3. 明确 Outbox 终态投递记录的产品保留期；评估是否继续只提供手动清理，或未来增加低频自动清理。
4. 对 Peer 身份是否需要“忘记设备”产品入口单独决策；若需要，必须同时定义对新消息 recipient snapshot 的影响。
5. 在测试仓库隔离分支设计并验证候选清理机制：Android/Python 跨端迟到重复、同 ID 不同正文、500 条 ID 淘汰、Inbox close/reopen、Peer 离线后新消息收件人快照、Pending 容量背压、终态清理中断/重启、数据库增长与查询延迟；TS-DB-06 目前只覆盖 Android Robolectric。
6. 完成策略评审后，才提出具体隔离实现方案；任何生产实现仍需单独授权并遵循先隔离验证、后同步生产。

## 6. Python Outbox 容量/TTL 候选实现（仅测试仓库隔离验证）

- 隔离分支：`test/ts-db-07-python-outbox-bounds`；最终单提交候选代码/测试快照 HEAD：`7a8bf2e15e7bcd91daaad92d7c8755f2a30cd780`。
- 为便于独立审查，Python Outbox 实现与专项测试已整理为一个代码提交；PR #2 还包含后续治理文档同步，当前 Open/Draft、未合并。
- 候选常量：Pending 最多 200 条；正文 UTF-8 字节总量最多 8 MiB；每条消息 TTL 7 天。
- 容量检查与 Outbox 新记录写入处于同一个 `BEGIN IMMEDIATE` 事务，按所有非 delivered/expired 行计数并累计正文 UTF-8 字节；包含 waiting_peers 等仍未终结状态。容量不足或单条正文超限时拒绝新消息，不淘汰任何 Pending。
- 新增 `expires_at_ms`、`terminal_reason` 的向前兼容 Schema migration，并为 expiry 查询建立索引。旧库迁移时按既有 `created_at_ms` 回填到期时间；新消息从首次本地持久入队时刻开始 TTL（当前三个 Python 发送入口均在持久化前即时生成 created_at_ms，因此正常发送路径与 Android 的 7 天窗口对齐）。
- 到期只将未终结记录标记为 `expired` / `terminal_reason='ttl'`；保留 Outbox 正文和 recipient target 历史，不删除记录。过期检查惰性执行于入队、启动 Schema 初始化、重试选择/尝试、发现窗口、ACK 和分片 ACK bitmap 读取路径，不新增后台线程或定时扫描。
- 过期后禁止普通 ACK、分片 ACK、bitmap 恢复及后续分片重发复活消息；重复提交相同 message_id/内容仍幂等，不扩大原收件人快照。
- 新增 8 个专项测试：200 条边界与并发竞争、8 MiB UTF-8 字节边界、单条超限、终态容量回收、TTL 与历史保留、过期 ACK/分片 ACK 阻断、旧库迁移、满容量幂等重试。
- 最终 CI：Run [46855931048](https://github.com/shua00/rebackmyphone3test/actions/runs/46855931048)，验证提交 HEAD `7a8bf2e15e7bcd91daaad92d7c8755f2a30cd780`，8/8 Jobs 成功。Python 全套 619 tests，1 skipped，其余通过；Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 reference model 均通过；Android `testDebugUnitTest`、Debug APK、Release APK（`includeDiagnostics=false`）均成功。Artifact `app-diagnostic-and-slim-apks`：817,685 bytes，ID `15591168424`。
- 审查入口：[测试仓库 Draft PR #2](https://github.com/shua00/rebackmyphone3test/pull/2)，当前 Open/Draft、mergeable；尚未合并，独立审查待完成。
- 该实现仍是测试仓库候选；生产仓库 Python Outbox 仍未具备这些上限和 TTL，未同步任何生产代码。

## 8. 发送端重试与接收端迟到重放期限核对（只读）

### 8.1 发送端重试预算与最长发送窗口

- Android：`LanChatRetryPolicy.OUTBOX_MESSAGE_TTL_MS=7 天`，以 Outbox 的 `created_at_ms` 计算到期时间；TrackingService 同时安排最早到期任务，并在 retry scan 中再次执行过期结算。单个 retry epoch 最多 8 次自动发送；网络/Peer 恢复事件可在 60 秒 cooldown 后重新开启预算，因此“8 次”不是整个 7 天窗口内的总发送次数。7 天 TTL 才是当前 Android Outbox 的发送上限。
- Python：现有 `MAX_OUTBOX_TARGET_ATTEMPTS=8`、`OUTBOX_RETRY_RECOVERY_COOLDOWN_MS=60s`；`prepare_outgoing_peer_recovery()` 会在真实恢复事件后重置耗尽预算。隔离候选增加 7 天 Outbox TTL，因此候选在发送窗口上与 Android 对齐；生产 Python 代码尚未同步，旧生产发送端目前仍没有 TTL。
- 重试退避细节并不完全相同：Android 每次完成发送后的间隔为 250ms、250ms、10s、20s、40s、之后 60s；Python 当前查询使用 1.5s、4s、10s、20s、40s、之后 60s。两者上限和恢复 cooldown 一致，但前两次重试延迟不同。这影响短时送达延迟，不改变 7 天最大 Outbox 窗口；本批不擅自调整。
- server2 的 HTTP `chat_msg` fallback 在 `pending_commands` 中使用普通指令默认 24h TTL；它是与 LAN P2P Outbox 分离的 fallback 队列，期限短于 7 天，不可将其误当成接收去重保留期限。

### 8.2 接收端没有强制执行 7 天消息年龄上限

- Android `LanP2pProtocol` 对 `created_at_ms` 只做非负整数/范围校验；`LanChatStore.storeIncoming()` 不检查消息年龄，按 `receiver_scope + sender_peer_id + message_id` 持久去重。
- Python `_validate_packet_schema()` 同样只校验 `created_at_ms` 是整数；三个入口的 `_claim_chat_message()` 不检查年龄，按 `receiver_scope + sender + message_key` 持久去重。
- 当前接收端均没有“超过 7 天拒收”的协议规则；接收去重记录也没有 TTL。协议包没有独立的 `expires_at_ms` 字段。
- 因此，发送端 7 天 Outbox TTL 只能约束遵守当前 Outbox 实现的发送端；它不能单独证明接收端在 7 天后删除去重墓碑是安全的。旧生产 Python sender 尚无 TTL，老版本安装包、时钟偏差和外部/手工重放也尚无统一边界。

### 8.3 Inbox 候选方向与尚未决策事项

- 不按 7 天直接删除 Inbox 主键。优先评估正文历史与去重事实分离：正文可按产品保留期裁剪，紧凑墓碑保留 `receiver_scope/sender_peer_id/message_id` 和正文摘要。
- 墓碑最短保留期限暂不能定为 7 天；需先决定是否由接收端强制拒绝超过某个年龄的消息，以及对旧版 Android/Python sender 的兼容窗口、最大允许时钟偏差和安全余量。
- 若不引入接收端年龄门槛，也没有旧客户端退役期限，则当前唯一可证明安全的选择是继续保留去重墓碑，不按时间删除；可以另行裁剪正文，但必须保证同 ID 冲突检测语义仍成立。
- 本节是只读审计结论和候选方向；未修改协议、接收端或 Inbox Schema。

## 7. 当前结论

TS-DB-07 已完成 Android 与 Python 两端 Outbox、Inbox/received_chat_messages、Peer 快照和 SQLite 空间维护入口的第一轮只读审计；并完成 Python Outbox 容量/TTL 候选的隔离实现与自动化验证。Android Outbox 仍只有用户确认的手动终态清理；两端接收去重表和 Peer 历史仍没有安全清理策略。

状态仍为 IN_PROGRESS（跨端保留策略设计/隔离验证进行中）。本轮只验证 Python Outbox 容量/TTL，不代表 Inbox 墓碑、终态历史保留、Peer 身份策略或 SQLite 空间回收已完成；也不代表生产代码已修改。