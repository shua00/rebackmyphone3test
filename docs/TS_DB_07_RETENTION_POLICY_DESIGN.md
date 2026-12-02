# TS-DB-07：SQLite 历史保留与清理策略审计

> 日期：2026-12-02
> 状态：IN_PROGRESS（Python Outbox 候选已通过隔离 CI；待独立审查）
> 代码审计基线：生产分支 feature/lan-p2p-v2-only，HEAD 684d65c66b02847b0368051bcda628becfb89419
> 文件基线：LanChatStore.java 976899b9ad71e3a817455814eb155b6748e64308；TrackingService.java 8be30a62c67033284ff141fd04ce508866f11101；ChatActivity.java 51c0e7c3cb589d7e552584fe867e08cb98f24d25
> Python 端基线：lan_p2p_core.py 4a88d97316b09e64662001592de1b902d457549c；chat.py a52f3fec6ee8e3d13955513bd99b5cc168c4c87c；server2.py 72b4709d5a78583af022e0e034a161dc44978d91；rescue2.py 80817b4dfb5b5e39d197c0d627440f62950abaab
> 测试隔离分支 test/ts-db-06-storage-pressure 的上述三个文件 Blob 与生产基线完全一致。

## 1. 目标与非目标

本专题范围已收敛为：**在测试仓库隔离分支验证 Python LAN P2P Outbox 的容量与过期边界**，目标与 Android 现有策略对齐（Pending 最多 200 条、正文总量 8 MiB、TTL 7 天），并验证容量并发、旧库迁移、过期 ACK/分片 ACK 不复活及历史保留。

Inbox/received_chat_messages、Peer 身份、Outbox 终态历史、SQLite 文件缩容等内容仅作为 TS-DB-05 已识别风险的背景登记；本专题不设计或实施这些数据的清理策略，不修改接收端消息年龄协议，不增加 VACUUM、checkpoint、自动清理任务或后台线程。

生产代码不在本专题授权范围内。候选实现仅在测试仓库隔离分支；CI 通过不等于生产同步或真机验收。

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

结论：上述多端表结构和清理现状属于 DB-05 风险背景。DB-07 仅处理 Python Outbox 待发送容量与 TTL 候选，不扩展为 Android/Python 全表清理或跨端保留期限设计。

## 3. 候选策略（未批准，不是实施决定）

| 数据 | 当前安全边界 | 候选策略 | 当前决定 |
|---|---|---|---|
| Outbox | Python 生产基线无待发送容量/正文上限和 TTL；Android 已有 200 条/8 MiB/7 天策略 | 测试仓库隔离候选与 Android 对齐；容量不足拒绝新消息，不驱逐 Pending；过期只标记终态并保留历史 | 候选已实现并通过隔离 CI；待独立审查 |
| Inbox / received_chat_messages | 持久去重事实；接收端当前未强制消息年龄上限 | 不在 DB-07 设计或实施清理；仅保留现状和风险记录 | 不属于本专题；不删行 |
| Peer | 历史身份参与新消息收件人快照 | 本专题不设计或实施 Peer 清理 | 不属于本专题；保留现状 |
| SQLite 空间维护 | WAL 已启用；逻辑空闲页不等于文件立即缩容 | 本专题不增加 VACUUM、checkpoint 或自动维护任务 | 不属于本专题 |

## 4. 必须保持的不变量

1. 不删除任何未完成 Outbox 或尚未完成收件人 ACK 的目标记录。
2. 不破坏 Inbox 的 message_id 幂等去重、内容冲突检测、持久化 ACK 和重启恢复。
3. 不因 route lease 过期而丢失稳定 Peer 身份或改变用户预期的收件人快照。
4. 清理必须低优先级、分批、可中断，不阻塞 LAN 快速路径，不增加常驻线程、高频扫描或网络流量。
5. 保留期限由产品语义和协议重放上限决定；现有 Outbox 7 天 TTL 不自动适用于 Inbox/Peer。
6. 用户清空聊天展示历史不等于允许删除 Inbox 去重事实。

## 5. 本专题下一步与停止边界

1. 对测试仓库 Draft PR #2 的 Python Outbox 候选代码进行独立审查，重点检查事务边界、容量计算、TTL 惰性结算、旧库迁移、幂等重试和迟到 ACK/分片 ACK。
2. 若独立审查发现问题，只在测试仓库隔离分支修复，并重跑受影响测试及完整 CI；若无问题，记录审查结论。
3. PR 保持未合并状态，直至独立审查完成。生产同步必须另行取得用户明确授权，继续遵循“先隔离验证、后同步生产”。
4. Inbox 去重、Peer 身份、终态 Outbox 历史和 SQLite 空间维护继续留在 TS-DB-05 风险台账；不作为 DB-07 阻塞项，不在本专题新增实现。

**DB-07 完成标准：** Python Outbox 候选通过隔离 CI（已完成）、独立审查结论闭环、文档/PR 状态一致。生产同步与真机验收不属于本专题自动完成条件。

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

## 8. 相关接收端风险核对（只读背景，不属于 DB-07 实施范围）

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

### 8.3 非本专题范围：Inbox 迟到重放与去重保留风险

只读审计已确认 Android/Python 接收端当前均未强制执行 created_at 最大年龄拒收；旧生产 Python sender 也尚无本候选的 Outbox TTL。因此，不能把发送端 7 天 TTL 推导为 Inbox 去重记录可在 7 天后删除。

该事实仅作为风险边界记录：**DB-07 不决定接收端最大消息年龄、旧版 sender 兼容窗口、时钟偏差余量或 Inbox 墓碑保留期限，也不实施 Inbox 删除。** 如未来产品需求确实要求清理 Inbox，应另立有明确目标和验收标准的专题，不由本次 Outbox 治理自动触发。

## 7. 当前结论

TS-DB-07 已完成 Android 与 Python 两端 Outbox、Inbox/received_chat_messages、Peer 快照和 SQLite 空间维护入口的第一轮只读审计；并完成 Python Outbox 容量/TTL 候选的隔离实现与自动化验证。Android Outbox 仍只有用户确认的手动终态清理；两端接收去重表和 Peer 历史仍没有安全清理策略。

状态仍为 IN_PROGRESS（跨端保留策略设计/隔离验证进行中）。本轮只验证 Python Outbox 容量/TTL，不代表 Inbox 墓碑、终态历史保留、Peer 身份策略或 SQLite 空间回收已完成；也不代表生产代码已修改。