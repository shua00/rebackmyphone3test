# TrackingService 核心基座实施进度与跨对话接续记录

> 建立日期：2026-12-01  
> 本文件是 TrackingService 专题的唯一进度接续入口。每批结束、CI 结果变化、审计基线变化或准备中断前更新。  
> 文档语言：中文；类名、方法名、协议字段、分支名、SHA、CI Run 保留原样。  
> 当前阶段：TS-DB-07 Python Outbox 容量/TTL 候选已在测试隔离分支 CI 验证；Inbox 墓碑、终态保留、Peer 身份和 SQLite 空间策略仍待决策  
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
- 下一步：基于业务保留需求提出最小必要的历史保留/分批清理策略，先评估去重、ACK 恢复、UI 历史和资源成本，再另行申请生产修改授权。



## TS-DB-01～TS-DB-07：数据库生命周期、完整性与长期存储治理（2026-12-02）

本节将前序分段审计、隔离测试与当前结论统一登记。生产代码基线：分支 feature/lan-p2p-v2-only，HEAD 684d65c66b02847b0368051bcda628becfb89419；TrackingService Blob 8be30a62c67033284ff141fd04ce508866f11101。除 TS-DB-06 明确标注的隔离测试外，以下结论均不是设备级运行时证明。

| 专题 | 当前结论/证据 | 状态 | 下一步 |
|---|---|---|---|
| TS-DB-01 Store 关闭等待 | 已检查 sendReport()/flushPendingReports() 及 TrackingService 内 Store 直接引用；未发现 reportExecutor 报告路径直接访问 LanChatStore。不能仅因 reportExecutor 未纳入 Store drain 就认定 DB 并发关闭缺陷 | NO CONFIRMED DEFECT (static audit) | 动态验证 DB-LC-01：Listener 退出与 Store close 的边界 |
| TS-DB-02 销毁与延迟任务入队 | 已核对 onDestroy 顺序、Scheduler/执行器关闭、Discovery/Outbox/Fragment 等任务的拒绝处理；未确认延迟任务在销毁后重新入队的缺陷 | NO CONFIRMED DEFECT (static audit) | 对 Handler postDelayed 检查与提交之间窗口做故障注入 |
| TS-DB-03 Store 引用与关闭 | volatile 引用、执行器 drain、关闭线程清空引用后 close 的顺序已核对；新旧 Service helper 交叠仍需动态验证 | NO CONFIRMED DEFECT (static audit) | 验证 DB-LC-01：Listener join 超时后是否仍可能进行同步 DB 操作 |
| TS-DB-04 SQLite 事务原子性 | Outbox+recipient snapshot、ACK、Inbox persist-before-ACK、Fragment assemble/commit/ACK 的事务和幂等路径已静态核对 | NO CONFIRMED DEFECT (static audit) | 断电/强杀进程/磁盘写失败故障注入尚未执行 |
| TS-DB-05 长期存储增长 | Android Outbox 有待发送硬上限/7 天 TTL、终态仅手动清理；Python Outbox 无待发送行数/正文上限、无 TTL/清理；Android Inbox 与 Python received_chat_messages 无清理；Peer 历史行参与收件人快照 | CONFIRMED (static audit) | 由 TS-DB-07 完成跨端容量、保留期限、去重墓碑与 Peer 身份策略设计 |
| TS-DB-06 存储压力验证 | 测试仓库隔离分支 test/ts-db-06-storage-pressure；Run 46833148923，8/8 Jobs 成功；Android Robolectric 覆盖 Outbox 600、Inbox 800、Peer 300、Fragment 32 会话上限/TTL；未覆盖 Python DB | VERIFIED (isolated automated CI, Android only) | 生产/真机长期运行、设备性能与 Python DB 压力未验收；Robolectric 数字不可当作手机性能结论 |
| TS-DB-07 清理策略设计 | Python Outbox 200 条/8 MiB/7 天 TTL 候选最终 CI Run 46855931048 通过（8/8 Jobs）；Python 619 tests（1 skipped），Android testDebugUnitTest 与 Debug/Release APK 成功；Draft PR #2 待独立审查、未合并。Android/Python 均 8 次/epoch、恢复 cooldown 60s，但早期退避不同；接收端未执行 created_at 年龄校验，因此 7 天不能直接作为 Inbox 墓碑删除期 | IN_PROGRESS (Python Outbox candidate verified; replay/tombstone policy pending) | 决定接收端最大消息年龄、旧版 sender 兼容窗口、时钟偏差安全余量和墓碑保留期限；未决前不删除 Inbox 去重记录 |

### TS-DB-07 当前设计红线

1. 不清理 Pending Outbox；现有 ChatActivity 手动清理仅删除 delivered/expired 投递台账，不删除 chat_history。自动终态保留期限仍未确定。
2. Inbox 不得仅按 received_at_ms 删除，否则迟到重复消息可能失去 message_id 去重依据；Inbox 复合主键是持久去重事实，SharedPreferences stable-ID 列表最多 500 个且 chat_history 最多 100 行，不能替代长期去重墓碑。
3. 不按 route lease 过期直接删除 Peer；Android loadKnownPeers() 与 Python list_known_peer_snapshot() 均保留历史 Peer 身份供新消息收件人快照使用，删除行会改变消息收件人语义。
4. SQLite freelist/page_count 下降不等于 DB 文件立即缩小；不得未经测量就增加 VACUUM、checkpoint 或后台清理任务。
5. 任何清理均须低优先级、分批、可中断，不阻塞 LAN 快速路径，不增加常驻线程/高频扫描/网络流量。
6. 现有 Outbox 7 天 TTL 只适用于当前 Outbox 未完成消息策略，不得直接套用到 Inbox 或 Peer。

### 证据边界

- TS-DB-01～04 是当前代码快照上的静态调用链审计结论，不等于动态故障注入通过。
- TS-DB-06 是隔离测试仓库的 Robolectric/CI 证据，不等于生产分支测试或真机性能验收。
- TS-DB-05 是长期增长风险确认，不代表已经发生用户数据丢失。
- TS-DB-07 的 Python Outbox 容量/TTL 仅为测试仓库隔离候选并已通过自动化 CI；不代表生产代码已修改，也不代表 Inbox 墓碑、终态保留、Peer 身份或 SQLite 空间策略已定稿。
- 详细审计与候选策略：[TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md)。已纠正 Outbox 清理调用链：ChatActivity 存在用户确认的手动终态清理，不存在自动清理。
