# TrackingService 单文件审计与风险台账

> 建立日期：2026-12-01  
> 审计范围：仅 `app/src/main/java/com/example/devicefinder/TrackingService.java`  
> 基线分支：`feature/lan-p2p-v2-only`  
> 当前复核基线 HEAD：`684d65c66b02847b0368051bcda628becfb89419`（生产分支）  
> 当前 TrackingService Blob：`8be30a62c67033284ff141fd04ce508866f11101`  
> 文件规模：11,161 行（按换行分割计数）  
> 状态说明：本表将前序静态审计结论作为待复核线索登记；由于部分结论来自先前分段读取，实施前必须在上述准确快照上重新定位代码、调用链和相关测试。此台账不是对当前运行时行为的完整证明。

---

## 1. 证据与状态约定

### 1.1 证据等级

- **E0 线索**：搜索命中、命名推断、旧日志或未经复核的讨论。
- **E1 静态定位**：在固定文件 SHA 上找到代码位置，但调用关系/触发条件未完整确认。
- **E2 调用链确认**：已检查入口、调用链、状态条件和相关退出路径。
- **E3 自动化复现**：有针对性测试或故障注入稳定复现。
- **E4 设备/真实环境验证**：在注明的 Android 版本、设备、网络和构建中复现或验证。

证据等级不自动代表严重程度。风险等级与证据等级分别记录。

### 1.2 状态

`NEEDS_REVALIDATION` 表示从前序审计继承、需要当前 HEAD 重新定位；`CONFIRMED` 表示已完成当前快照上的证据闭环；`APPROVED` 表示修复方案获批准；`IMPLEMENTED` 表示代码已提交；`VERIFIED` 表示指定验证层通过。

## 2. 风险台账

| ID | 风险主题 | 初始风险 | 当前证据 | 状态 | 建议处理顺序 |
|---|---|---|---|---|---|
| TS-LC-01 | NetworkCallback/Receiver/LocationListener 注册与 Service 销毁竞态 | 高 | E2：候选代码用 ServiceRegistrationGate 串行化默认网络/Wi-Fi NetworkCallback、电池 Receiver、持续定位及单次定位入口；成对 NetworkCallback 失败回滚保留。E3：Run 46980004316 验证 NetworkCallback 成对注册/销毁注销；Run 46982332551 验证 Battery Receiver 正常注册/销毁注销及销毁后四个入口拒绝重注册；Run 46987199352（#66）8/8 Jobs 成功，故障注入验证第二个 Wi-Fi Callback 注册失败时首个 Callback 回滚、字段清空并可重试；Battery Receiver 注册失败时字段清空且可重试。测试为 Robolectric API 异常注入，真实设备/OEM系统服务异常及注册-destroy真实并发仍待验证；Run 46990351406（#67）在将 onDestroy() 的 registrationGate.close() 前移至 super.onDestroy() 之前后，8/8 Jobs 成功，Android单元测试及Debug/Slim Release构建通过；新增真实 TrackingService 注册入口与 destroy 双线程集成测试后，Run 46991777341（#73）非 Android 7 Jobs 通过，但 Android 测试在“销毁应等待注册门闩释放”断言处失败（测试线程/生命周期调度原因待查），故该并发覆盖尚未通过 | PARTIALLY VERIFIED (isolated candidate; rollback/retry and teardown-order CI passed; Service-level registration-destroy concurrency test currently failing and under diagnosis; independent review/device validation pending) | T1 |
| TS-LC-02 | 临时 LocationListener 未纳入统一销毁清理 | 中 | E2：单次 Listener/timeout Handler/Runnable 由 Service 持有，成功/超时/销毁路径清理；多入口重复触发由在途请求合并保护。E3：Run 46978812786 验证重复触发不覆盖资源引用、destroy 后字段清空；Run 46985323618（#65）8/8 Jobs成功，非空 GPS Location 的 success-first 更新 lastLocation并清理资源、拒绝旧 timeout；timeout-first 后拒绝旧 LocationListener。Run 46987199352（#66）8/8 Jobs成功，TS-LC-01 注册故障注入回归同样完整通过。定位回调顺序测试是同线程确定性注入，不是并发/真机调度测试。report worker 的 acquireFreshLocation() 临时 Listener 等待上限3秒并在finally移除，属于有界worker-owned资源 | VERIFIED (isolated deterministic callback-order regression; concurrent/device validation pending) | T1 |
| TS-DB-01 | Store 关闭等待是否遗漏 reportExecutor 数据库写入 | 低（仅保留动态边界核验） | E2：检查 sendReport()/flushPendingReports() 及 TrackingService 内 Store 直接引用，未发现 reportExecutor 报告路径访问 LanChatStore | NO CONFIRMED DEFECT (static audit)；DB-LC-01 监听线程退出/Store 关闭边界仍待动态验证 | T1/T3 |
| TS-DB-02 | Service 销毁与延迟任务重新入队/执行器关闭竞态 | 低（动态边界待验证） | E2：核对销毁顺序、Scheduler/执行器关闭、各类任务拒绝处理及 Fragment ACK 提交拒绝后的状态清理 | NO CONFIRMED DEFECT (static audit)；Handler postDelayed 检查与提交之间窗口待动态验证 | T1 |
| TS-DB-03 | Store 引用发布/清空、旧新 Service helper 交叠及 Listener 退出边界 | 中（边界待验证） | E2：lanChatStore 为 volatile；LAN DB 执行器/Scheduler drain 后清空引用并 close；reportExecutor 无直接 Store 引用 | NO CONFIRMED DEFECT (static audit)；DB-LC-01 listener thread join 超时后是否仍处于同步 DB 操作待动态验证 | T1 |
| TS-DB-04 | Outbox/ACK/Inbox/Fragment SQLite 事务原子性与崩溃恢复 | 中（故障注入未做） | E2：检查 enqueue/recipient snapshot、ACK、Inbox persist-before-ACK、fragment assemble/commit/ACK 事务及幂等路径 | NO CONFIRMED DEFECT (static audit)；断电、强杀进程、磁盘写失败未验证 | T1/T3 |
| TS-DB-05 | Android/Python Outbox、接收去重表与 Peer 历史长期增长 | 高 | E2：生产 Android Outbox 有待发送硬上限/7d TTL、终态仅手动清理；生产 Python Outbox 无行数/正文上限、无 TTL/清理；两端接收去重表无清理；Peer 历史行参与收件人快照。Python 候选已在隔离分支验证但未同步生产 | CONFIRMED (static audit)；生产跨端长期存储增长风险仍存在 | T3 |
| TS-DB-06 | Android LanChatStore 长期运行/存储压力验证 | 中 | E3：隔离分支 Run 46833148923 completed/success，8/8 Jobs；Android Robolectric 覆盖 Outbox 600、Inbox 800、Peer 300、Fragment 32 上限/TTL；不覆盖 Python DB | VERIFIED (isolated automated CI, Android only)；生产同步、真机与 Python 压力验证未执行 | T3 |
| TS-DB-07 | Python Outbox 容量与 TTL 边界 | 中 | E3：测试仓库隔离候选 Run 46855931048 completed/success，8/8 Jobs；Python 619 tests（1 skipped），覆盖 200 条/8 MiB/7d TTL、旧库迁移、并发容量、过期 ACK/分片 ACK 阻断；Android unit tests、Debug/Release APK 成功 | VERIFIED (isolated automated CI; independent review pending) | 完成 Draft PR #2 独立审查；生产同步需另行授权。Inbox/Peer/终态历史仅保留风险登记，不纳入 DB-07 |
| TS-RES-01 | WifiLock 延迟释放任务可能释放后续任务持有的锁 | 中 | E1；需确认引用计数、获取/释放路径 | NEEDS_REVALIDATION | T1 |
| TS-RES-02 | Listener 已运行分支可能形成周期性自触发/重试 | 中 | E1；需确认 Handler 取消、健康检查和触发源 | NEEDS_REVALIDATION | T1/T2 |
| TS-NET-01 | 无可用 LAN 路径 sentinel 与 Lease 捕获/发布逻辑可能冲突 | 高 | E1；历史审计定位到 stale Lease 异常路径 | NEEDS_REVALIDATION | T2 |
| TS-NET-02 | 主/次 Listener 能接收但发现广播/消息首发仍依赖主路径 | 高 | E1；需核对完整 Discovery、ACK、Fan-out 和当前多路径契约 | NEEDS_REVALIDATION | T2 |
| TS-NET-03 | 热点/AP-only 广播 ingress 的实现边界和 OEM 行为未充分验证 | 中 | E1；单文件范围不能证明外部绑定实现 | NEEDS_REVALIDATION | T2 |
| TS-NET-04 | VPN/移动数据/无互联网 Wi-Fi/故障 Wi-Fi 等网络状态的诊断分类可能不完整 | 中 | E1；需检查快照生成和所有消费方 | NEEDS_REVALIDATION | T2 |
| TS-DATA-01 | 历史记录按换行裁剪可能破坏多行长消息边界 | 中 | E1 | NEEDS_REVALIDATION | T3 |
| TS-DATA-02 | 上传日志后删除原文件可能误删上传期间新增内容 | 高 | E1；需复核并发写入与删除实现 | NEEDS_REVALIDATION | T3 |
| TS-DATA-03 | SharedPreferences 读改写并发可能覆盖消息历史 | 中 | E1 | NEEDS_REVALIDATION | T3 |
| TS-EXEC-01 | maintenanceExecutor 中慢速配对任务可能阻塞路径维护 | 中 | E1；需测量任务时长、队列和拒绝策略 | NEEDS_REVALIDATION | T3 |
| TS-EXEC-02 | reportExecutor 线程数/裸线程/HTTP 超时和并发边界需量化 | 中 | E1；线程池总数不能直接等同运行时线程数 | NEEDS_REVALIDATION | T3 |
| TS-EXEC-03 | recentExecutions 的 200 上限可能只清理过期项而无硬容量上限 | 低/中 | E1 | NEEDS_REVALIDATION | T3 |
| TS-SEC-01 | 客户端静态密钥/默认 HTTP 与远程服务兼容迁移风险 | 高 | E1；服务端实现不在本次单文件审计范围 | NEEDS_REVALIDATION | T4 |
| TS-SEC-02 | UDP 控制命令缺少足够的重放防护/去重可能不一致 | 高 | E1；须按每条命令检查认证、nonce、时间窗和幂等语义 | NEEDS_REVALIDATION | T4 |
| TS-SEC-03 | URL 校验可能过宽，目标主机/协议约束不足 | 中 | E1 | NEEDS_REVALIDATION | T4 |
| TS-LOC-01 | coarse 精度模式下部分单次定位路径可能仍尝试更高精度 Provider | 中 | E1；不能据此推断必然获得 GPS 数据 | NEEDS_REVALIDATION | T1/T4 |
| TS-REPORT-01 | reportInFlight 并发门禁可能使覆盖 URL 的报告被跳过且无补偿调度 | 中 | E1 | NEEDS_REVALIDATION | T3 |
| TS-REPORT-02 | 单次报告 fallback 路径与批量路径的响应命令处理可能不一致 | 中 | E1 | NEEDS_REVALIDATION | T3 |
| TS-UI-01 | 浮动历史窗口、告警声音恢复和延迟 Handler 任务未统一纳入销毁清理 | 中 | E1 | NEEDS_REVALIDATION | T1 |

## 3. 审计边界与明确不作出的结论

1. 本专题首轮审计只覆盖 TrackingService 单文件；Manifest、其他 Java 类、Server2/Rescue2、数据库 Schema、系统 OEM 行为和真实网络均不在其直接证明范围内。
2. 不能仅凭 12 个 Executor 字段或 18 个核心线程配置就认定运行时存在 18 个常驻线程；必须区分对象创建、线程启动、任务活跃、空闲线程存活和系统实际资源。
3. 不预设应把所有执行器合并为少数线程池。ACK、发现、消息分片、持久化和报告任务可能需要隔离；应依据队列阻塞、拒绝、延迟和资源数据判断。
4. 不能把网络无 VALIDATED/无互联网判定为 LAN 不可用。
5. 不能把主 Listener 失败直接等同所有 AP/STA 路径失败；也不能在没有路径验证证据时宣称备用 Listener 已能独立承担全部发现和首发。
6. APK 内固定密钥不构成可靠秘密，但直接更换密钥可能破坏服务端兼容；安全修复必须设计迁移。
7. 静态代码存在某个分支，不等于该分支在真实设备必然发生；需要说明触发条件和测试层级。
8. 历史审计中的方法名、行号和判断不得直接沿用到不同 SHA；每次复核重新定位。

## 4. 推荐优先级与关闭条件

### P0：生命周期/数据安全类
优先复核 TS-LC-01、TS-RES-01、TS-NET-01、TS-DATA-02；数据库线已完成 TS-DB-07 Python Outbox 候选隔离验证，当前等待独立审查；DB-LC-01（Listener 退出与 Store 关闭边界）仍单独保留动态验证。Inbox/Peer/终态历史清理不由 DB-07 自动承接。

### P1：LAN 路径正确性
复核 TS-NET-02、TS-NET-03、TS-NET-04。修复必须覆盖 Wi-Fi 有/无互联网、Wi-Fi 故障、移动数据、热点/AP、STA+AP、VPN 开/关、DHCP/IP 变化和多设备场景，并明确哪些可自动化模拟、哪些必须真机验证。

### P2：后台任务、数据和安全
复核其余 TS-DATA、TS-EXEC、TS-SEC、TS-REPORT 项。安全项若确认存在可利用的未授权控制或重放风险，应提升优先级。

每项关闭必须具备：
- 当前基线上的源码定位和完整调用链；
- 明确触发条件、影响和根因；
- 最小修复方案与未选方案比较；
- 针对性测试和相关旧场景回归；
- 完整 CI 证据；
- 需要平台行为证明时的真机证据；
- 复杂度/资源/兼容性影响记录。

## 5. 不属于本轮单文件结论的项目

以下内容应另开专题或扩大审计范围，不得混入 TrackingService 单文件风险结论：Manifest exported/permission 配置、其他类中的 SQL 拼接/日志脱敏、FileLogger 轮转实现、Android OEM 热点广播行为、服务端密钥轮换能力、完整健康/运动数据架构、第三方 SDK 合规性。

---

## 关联文档

- [治理总纲](TRACKING_SERVICE_STABILITY_GOVERNANCE.md)
- [实施进度](TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md)
- [状态与资源所有权/生命周期契约](TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md)
- [LAN P2P 实施总路线](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md)
