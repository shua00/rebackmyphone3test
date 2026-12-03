# TrackingService 核心基座实施进度与跨对话接续记录

> 建立日期：2026-12-01  
> 本文件是 TrackingService 专题的唯一进度接续入口。每批结束、CI 结果变化、审计基线变化或准备中断前更新。  
> 文档语言：中文；类名、方法名、协议字段、分支名、SHA、CI Run 保留原样。  
> 当前阶段：TS-DATA-02 隔离候选已完成 B级多视角反向审查、重试文件名修复及rename失败/回滚故障注入；最新隔离 CI Run 47047132814 通过；A级独立审查与设备验证仍待完成  
> 当前代码修改授权：TS-DATA-02 已获测试仓库隔离分支实现/回归授权；生产仓库代码未获同步授权。TS-DB-07 仍仅为隔离候选，Draft PR #2 等待独立审查。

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
- 下一步：不扩展历史清理设计；当前只完成 TS-DB-07 Python Outbox 候选的独立审查。其他历史数据保留问题继续登记在 TS-DB-05 风险台账。



## TS-DB-01～TS-DB-07：数据库生命周期、完整性与长期存储治理（2026-12-02）

本节将前序分段审计、隔离测试与当前结论统一登记。生产代码基线：分支 feature/lan-p2p-v2-only，HEAD 684d65c66b02847b0368051bcda628becfb89419；TrackingService Blob 8be30a62c67033284ff141fd04ce508866f11101。除 TS-DB-06 明确标注的隔离测试外，以下结论均不是设备级运行时证明。

| 专题 | 当前结论/证据 | 状态 | 下一步 |
|---|---|---|---|
| TS-DB-01 Store 关闭等待 | 已检查 sendReport()/flushPendingReports() 及 TrackingService 内 Store 直接引用；未发现 reportExecutor 报告路径直接访问 LanChatStore。不能仅因 reportExecutor 未纳入 Store drain 就认定 DB 并发关闭缺陷 | NO CONFIRMED DEFECT (static audit) | 动态验证 DB-LC-01：Listener 退出与 Store close 的边界 |
| TS-DB-02 销毁与延迟任务入队 | 已核对 onDestroy 顺序、Scheduler/执行器关闭、Discovery/Outbox/Fragment 等任务的拒绝处理；未确认延迟任务在销毁后重新入队的缺陷 | NO CONFIRMED DEFECT (static audit) | 对 Handler postDelayed 检查与提交之间窗口做故障注入 |
| TS-DB-03 Store 引用与关闭 | volatile 引用、执行器 drain、关闭线程清空引用后 close 的顺序已核对；新旧 Service helper 交叠仍需动态验证 | NO CONFIRMED DEFECT (static audit) | 验证 DB-LC-01：Listener join 超时后是否仍可能进行同步 DB 操作 |
| TS-DB-04 SQLite 事务原子性 | Outbox+recipient snapshot、ACK、Inbox persist-before-ACK、Fragment assemble/commit/ACK 的事务和幂等路径已静态核对 | NO CONFIRMED DEFECT (static audit) | 断电/强杀进程/磁盘写失败故障注入尚未执行 |
| TS-DB-05 长期存储增长 | Android Outbox 有待发送硬上限/7 天 TTL、终态仅手动清理；Python Outbox 原生产基线无待发送容量/TTL；Android Inbox 与 Python received_chat_messages 无清理；Peer 历史行参与收件人快照 | CONFIRMED (static audit) | Python Outbox 容量/TTL 由 TS-DB-07 隔离候选处理；Inbox/Peer/终态历史/SQLite 空间风险保留登记，是否另立专题以后按实际需求决定 |
| TS-DB-06 存储压力验证 | 测试仓库隔离分支 test/ts-db-06-storage-pressure；Run 46833148923，8/8 Jobs 成功；Android Robolectric 覆盖 Outbox 600、Inbox 800、Peer 300、Fragment 32 会话上限/TTL；未覆盖 Python DB | VERIFIED (isolated automated CI, Android only) | 生产/真机长期运行、设备性能与 Python DB 压力未验收；Robolectric 数字不可当作手机性能结论 |
| TS-DB-07 Python Outbox 容量/TTL | 测试仓库隔离候选 Run 46855931048，8/8 Jobs；Python 619 tests（1 skipped），Android unit tests 与 Debug/Release APK 成功；Draft PR #2 Open/Draft、未合并，独立审查尚未提交 | VERIFIED (isolated automated CI; independent review pending) | 完成 PR #2 独立审查；生产同步必须另行授权。Inbox/Peer/终态历史/SQLite 空间策略仅登记风险，不纳入本专题 |

### TS-DB-07 当前范围与红线

1. 本专题只治理 Python Outbox Pending 容量（200 条/8 MiB）与 7 天 TTL 候选；容量满时拒绝新消息，不驱逐已有 Pending。
2. TTL 到期将未完成消息标记 expired，保留 Outbox/recipient 历史；过期后普通 ACK、分片 ACK 和 bitmap 恢复不得复活消息。
3. Inbox 去重、Peer 身份、终态 Outbox 历史、SQLite 文件缩容仅保留风险登记，不在 DB-07 设计或实施清理。
4. 不设计接收端消息年龄拒收、旧版 sender 兼容窗口或 Inbox 墓碑期限；7 天 Outbox TTL 不得推导为 Inbox 可删除期限。
5. 不修改生产代码。生产同步须另行明确授权，且先完成隔离分支独立审查。

### 证据边界

- TS-DB-01～04 是当前代码快照上的静态调用链审计结论，不等于动态故障注入通过。
- TS-DB-06 是隔离测试仓库的 Robolectric/CI 证据，不等于生产分支测试或真机性能验收。
- TS-DB-05 是长期增长风险确认，不代表已经发生用户数据丢失。
- TS-DB-07 的 Python Outbox 容量/TTL 候选仅在测试仓库隔离分支通过自动化 CI，独立审查待完成；生产代码未修改。Inbox 去重、Peer 身份、终态历史和 SQLite 空间策略只登记风险，不属于 DB-07。
- 详细审计与候选策略：[TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md)。已纠正 Outbox 清理调用链：ChatActivity 存在用户确认的手动终态清理，不存在自动清理。


---

## TS-DATA-02：日志上传快照与并发清理隔离验证（2026-12-03）

- 状态：隔离候选已实现；最新完整 CI 通过；独立审查/真机验证待完成。
- 测试仓库：`shua00/rebackmyphone3test`
- 隔离分支：`test/ts-data-02-log-upload-snapshot`
- 隔离基线：`85b9472b8f121d8dd5d18b2df485c1998cf35add`
- 最终代码/测试验证提交：`27d242a5b2c0f29f651f38fbdf6c3b080c730b8a`
- 第二轮本地 HTTP 集成故障注入提交：`ec2cae48ff9d6b6d0566af6a0a0fcd5add983dc5`；Run `47026439909`，8/8 Jobs 成功。
- B级反向审查发现连续失败重试会不断嵌套快照 UUID 前缀，可能导致文件名超长、后续重命名失败；已修复为重试时复用已封存快照，只对本次新日志文件执行重命名。
- 新增连续 8 次失败重试文件名稳定性测试；修正提交 `90c3714c58f8cd325f49e7ea41f9218282e48378`；Run `47040001292` 8/8 Jobs成功。
- HTTP集成测试进一步改为通过真实 `FileLogger.log()` 追加日志，并等待 `fileExecutor` 队列屏障，实际执行文件写入与内置保留清理路径；测试提交 `0e285c540c241088ea50d3d2c385e2cf1e43b004`；Run `47040906634`，8/8 Jobs成功。
- 新增可注入 `RenameOperation` 的包内测试入口，生产默认调用仍委托 `File.renameTo()`；新增两项故障注入：后续文件封存失败且回滚成功、后续文件封存失败且回滚也失败并在下次快照创建中恢复收集。最终代码/测试提交 `27d242a5b2c0f29f651f38fbdf6c3b080c730b8a`；最终 Run `47047132814`，`completed / success`，8/8 Jobs成功；Artifact `app-diagnostic-and-slim-apks`，821,100 bytes，ID `15690837311`。
- 最终 Artifact：`app-diagnostic-and-slim-apks`，820,989 bytes，ID `15688865224`。
- Artifact：`app-diagnostic-and-slim-apks`，820,698 bytes，ID `15681527345`。
- 二次审查还发现上传连接仅在正常响应路径显式 disconnect；已将 `HttpURLConnection` 生命周期收敛到 `finally`，异常路径也统一断开连接并释放上传租约；最终 Run `47026439909` 已通过。
- 新增 `TrackingServiceUploadLogHttpTest`：本地可控 HTTP 服务端直连实际 `uploadLog()` 线程，覆盖 HTTP 200 成功清理、HTTP 503 失败保留；服务端延迟响应期间追加活动日志并触发超过 7 天快照的保留清理，验证上传快照不会提前消失、新活动日志不会被误删。
- 失败测试的一次断言将快照人为设为超过 7 天，上传结束后的正常 TTL 清理删除它；经复核属于测试前置条件不一致，已将过期快照测试限制在上传活动期间保护场景，HTTP 503 场景使用未过期快照并通过。
- 候选方案：FileLogger 单线程封存日志集合；上传线程读取不可变快照；成功且 clearAfter=true 只删除本次快照；失败/不清理保留快照；AtomicBoolean 上传租约拒绝重叠上传；活动上传期间普通 7 天清理跳过快照。
- 新增 Robolectric 测试四项：成功清理与新活动日志隔离、clearAfter=false 保留、上传租约互斥/释放后重试、活动上传期间过期快照不被保留清理删除。
- 关键二次审查发现：仅封存文件仍不足以防止 cleanOldLogs() 在上传期间删除旧快照；已补充租约期保护和回归测试。
- 变更文件：FileLogger.java、TrackingService.java、FileLoggerUploadSnapshotTest.java、隔离分支 build.yml；本专题报告见 [TS-DATA-02 隔离验证记录](TS_DATA_02_LOG_UPLOAD_SNAPSHOT.md)。
- 生产仓库代码、生产测试和生产 workflow 均未修改；未同步、未合并。测试仓库 main workflow 也未修改，因为隔离分支已触发并完成完整 CI。
- 证据边界：当前为 E3 隔离自动化证据，不等于真实 Android 文件系统、真实 HTTP 故障注入或 OEM 行为验证。
- 审查：B级多视角反向审查已完成；重试文件名增长问题已修复；rename失败/回滚成功及失败恢复路径均通过自动化CI。未再确认其他静态代码阻塞项。B级不等于A级独立审查，也不替代真机/OEM验证。
- 下一步：保持候选隔离、不合并、不生产同步；补充Android真机/OEM文件系统、真实网络断连/远端中断和长时间日志增长验证。由于本专题涉及日志数据保留/删除，高风险变更不能仅凭B级自动放行；生产同步仍需A级审查或用户明确例外决策，并另行授权。
