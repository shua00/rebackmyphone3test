# TrackingService 核心基座实施进度与跨对话接续记录

> 建立日期：2026-12-01  
> 本文件是 TrackingService 专题的唯一进度接续入口。每批结束、CI 结果变化、审计基线变化或准备中断前更新。  
> 文档语言：中文；类名、方法名、协议字段、分支名、SHA、CI Run 保留原样。  
> 当前阶段：T0 基线与文档治理  
> 当前生产代码修改授权：无；仅已批准建立专题文档体系。

---

## 1. 当前实时基线

| 项目 | 当前值 |
|---|---|
| 仓库 | `shua00/rebackmyphone3` |
| 分支 | `feature/lan-p2p-v2-only` |
| 建档时 HEAD | `a5b4e36be4a02fe3b1bd460252f423ba82a34566` |
| HEAD 提交说明 | `Record R-03 full CI success` |
| TrackingService 路径 | `app/src/main/java/com/example/devicefinder/TrackingService.java` |
| TrackingService Blob SHA | `3cd9def09d8f63c1e46cc0df13dba9814e1c67ea` |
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


## 7. TS-NET-01：NetworkCallback 注册/销毁竞态（2026-12-09 接续）

### 固定基线与边界

- 生产精确源码 Baseline：提交 `12e434c02fcf96adfa0488145aae4847e2999bde`，`TrackingService.java` Blob `8be30a62c67033284ff141fd04ce508866f11101`。
- 测试 Candidate 已包含 R-REG-1～R-REG-3 的隔离候选改动；Run #353 总状态为 completed/success。
- 生产运行时代码仍冻结；Candidate 结果不代表生产分支已修复。
- TS-NET-01 Stage 0：`IN_PROGRESS / NOT PASSED / NOT EXIT`。

### R-REG 结果

| 项目 | 当前状态 | 证据/说明 |
|---|---|---|
| R-REG-1 启动注册与 selfHeal 双注册 | Candidate 已修复并通过隔离对照 | Run #337 Baseline 复现；Run #338 Candidate 通过 |
| R-REG-2 注册 IPC 与 onDestroy 交错 | Candidate 已修复并通过隔离对照 | Run #348 Baseline 复现；Run #349 Candidate 通过 |
| R-REG-3 两项 callback 注销异常隔离 | Candidate 已修复并通过 | Run #350 Baseline、Run #351 修复前 Candidate 复现；Run #353 Candidate 总状态通过 |
| R-REG-4 TaskRemoved 生命周期 | `FIELD_OBSERVATION_STOPPED / PARTIAL_EVIDENCE` | Note8 两次观察：进程/前台 Service/两个 callback 登记项持续存在；ZTE 观察为厂商 Force Stop。onDestroy、callback 主动注销、Alarm/Job 因果及后台消息接收仍未证实。详见真机观察文档。 |

### R-REG-4 真机观察与收敛

- 观察协议文档已建立；本轮已补录 2026-12-09 两次 Note8 观察及一次 ZTE 厂商行为观察。
- Note8 两次观察均显示：最近任务划除后，原 PID、前台 TrackingService 和两个 NetworkCallback 系统登记项在后续观察窗口内仍存在。
- Note8 第 1 次 Logcat 明确记录 `TASK_REMOVED`；两次观察均未取得足以判定完整销毁路径的连续日志。
- Note8 第 2 次观察中 JobScheduler 有两次实际执行记录；AlarmManager 触发/取消/重排因果链不完整。
- 用户补充：最近任务卡片划除后消失，点击桌面图标后重新出现。划除期间后台对讲消息未测试；当前中兴与 Note8 前台互发也失败，故该项受 P2P 故障阻塞。
- ZTE 第 1 次观察属于厂商 `bgc_recent` Force Stop + Binder death + signal 9 路径，不计作 Note8 同类重复。
- 用户决定不再做 Note8 第三次重复；本轮现场观察停止，状态为 `FIELD_OBSERVATION_STOPPED / PARTIAL_EVIDENCE`，不宣称 R-REG-4 通过或关闭。
- 观察细节、时间戳、证据边界和后续方向见 [R-REG-4 真机观察记录](TS_LC_01_04_TASK_REMOVED_OBSERVATION.md)。

### 下一步：回到 Candidate 自动化治理

1. 先审查 Candidate 当前测试树与 Run #217 历史注销治理资产，形成最小回移/复用方案；不得直接复制旧分支代码或改变生产基线。
2. 在 Candidate 中验证 `onTaskRemoved()` 应用侧路径、`onDestroy()` 注销路径、进程死亡/Binder death 的不同语义；测试必须观察注册器中的真实资源集合，不只检查 Service 字段。
3. 对 callback 注销成功、单项异常隔离、句柄保留/重试等路径做 Baseline/Candidate 对照，并保留 R-REG-1～R-REG-3 回归。
4. 对 Alarm/Job 只验证应用侧 schedule 请求、参数和取消策略；系统真实触发仍不由 Robolectric 代替。
5. 先在测试仓库完成代码审查、测试和 CI；Stage 0 / Framework Design Freeze 完成并经用户明确授权前，不向生产分支移植运行时代码。

### R-REG-3 / Run #217 历史治理回核（2026-12-09，只读）

当前测试分支 HEAD：`025e6d6d0cc74849999f885959810241ec99e463`。

| 对象 | 当前 Candidate | Run #217 历史版本 |
|---|---|---|
| `TrackingService.java` Blob | `8f0dfcc6184a86cfce91af17f8bee8d177d90df4` | `c2a77b1e991d16fe794e7424f643f922c7956adb` |
| 注销失败处理 | `onDestroy()` 对两个 callback 分别 try/catch；失败时保留对应 Service 字段句柄 | `cleanupNetworkCallbacks()` 返回清理结果；失败句柄转交进程级 `NetworkCallbackCleanupOwner` |
| 失败后的后续清理 | 当前源码未见进程级 owner 或有界重试 | 静态 owner 使用主 Looper Handler，退避序列 1s/5s/30s/120s/600s；预算耗尽后保留待清理句柄，后续新 Service 注册前再同步重试 |
| Callback 对 Service 的引用 | 当前注册路径创建匿名内部 Callback | 静态 Callback 仅持有 `WeakReference<TrackingService>` |
| 新注册前防重复 | 当前注册路径尝试注销旧句柄，但注销异常被忽略，随后仍清空字段并继续注册 | 先清理 Service 自身和进程级遗留句柄；清理状态不确定时 fail closed，阻止创建新 pair |
| 历史测试文件 | 当前树未包含下列两份历史测试 | `TrackingServiceNetworkCallbackLifecycleTest.java`、`TrackingServiceNetworkCallbackRegistrationRollbackTest.java` |

**当前 Candidate 的静态风险点（仅针对测试 Candidate，不代表生产已发生）：**

1. `registerNetworkCallback()` 的旧句柄预清理路径在 unregister 抛异常时仍将字段置空，可能丢失仍登记在系统侧的 callback 句柄。
2. 成对注册失败的 catch 路径尝试回滚后，无论 unregister 是否成功都会将两个字段置空；缺少可继续清理的句柄所有权。
3. `onDestroy()` 虽已隔离两项注销异常，但失败句柄仍留在即将销毁的 Service 字段中；当前 Candidate 未见转交进程级 owner 或后续重试。
4. 当前匿名 Callback 会捕获外部 Service；若系统侧注销失败且 Callback 仍被持有，缺少历史版本的 WeakReference 隔离。
5. 当前 `TrackingServiceNetworkCallbackRegistrationRaceTest` 有 R-REG-1、R-REG-2 和两项 R-REG-3 注销异常测试；当前 `TrackingServiceLifecycleTest` 未见 `onTaskRemoved()` 的 Alarm/Job 应用侧调度断言。

上述结论来自当前 Candidate 与 Run #217 精确源码快照的只读对照。尚未执行新测试，也未修改运行时代码。

### 下一批 Candidate 工作包：Run #217 机制的最小复用与回归

1. 先把历史测试场景映射到当前 `NetworkCallbackRegistrar` seam，明确哪些测试可原样复用、哪些需要适配，避免旧测试绕过当前注册器。
2. 在 Candidate 中补齐失败句柄保留、进程级 owner、有界重试、静态 WeakReference Callback、清理未确定时阻止新注册的完整所有权链。
3. 建立 Baseline/Candidate 对照，至少覆盖部分注册失败后的回滚失败、后续重试、onDestroy 失败后转交 owner、新 Service 注册前清理旧 callback、API 23/24/25 路径。
4. 增加 `onTaskRemoved()` 对 Alarm/Job 调度请求及参数的应用侧测试；不将 Robolectric 结果描述为 Android 系统真实触发或服务复活证据。
5. 保留并回归 R-REG-1～R-REG-3 现有测试；完成 Candidate 全量 Android 测试和 CI 后，再讨论 Stage 0 Exit。生产分支继续冻结。


### Candidate 实施批次：Run #217 callback cleanup 机制恢复（2026-12-09）

**当前测试分支 HEAD：** `29a7dbd77134081b52491d5faaf2e0ac1e947c69`。

**已提交的 Candidate 改动：**

- 运行时代码提交：`928bb5ad383c873b1d42e7277808e15feef1c639`；`TrackingService.java` Blob：`c079079de65019ff2a448cefeb91e1ab55b5bd71`。
- 新增进程级 `NetworkCallbackCleanupOwner`：复用主 Looper Handler，按 1s/5s/30s/120s/600s 有界退避；预算耗尽仍保留待清理项，后续 Service 注册前同步重试。
- Callback 改为 static 类并只通过 `WeakReference<TrackingService>` 访问 Service。
- 注册前先清理进程级遗留句柄；清理不确定时 fail closed，不发布新 callback pair。
- 当前 Service 的部分注册回滚仅清除已确认注销的句柄；`onDestroy()` 注销失败时把未确认句柄移交进程级 owner。
- 保留 R-REG-1/R-REG-2 的注册锁与销毁屏障，并保留 R-REG-3 两项注销异常独立处理。

**新增/调整测试：**

- `TrackingServiceNetworkCallbackRegistrationRaceTest`：覆盖部分注册失败 + 回滚失败后的句柄保留、后续重试、销毁后转交 owner、新 Service 注册前清理遗留 callback，以及 static/WeakReference/退避 Handler 契约。
- 新增 `TrackingServiceTaskRemovedTest.java` Blob：`545c40859d34b557e98484088f5f01945f2f8567`，验证 `onTaskRemoved()` 应用侧请求安排延迟 Alarm、Job 及 10 分钟防抖；不声称系统真实触发或 Service 真实复活。
- 为静态 Callback 提取更新 Python 源码契约测试，使其检查 Callback 类本体，不再假设实现必须是 `registerNetworkCallback()` 内的匿名类。

**CI 记录：**

| Run | 结果 | 判读 |
|---|---|---|
| #357 / `48298722401` | failure | Python 静态源码契约仍定位匿名 Callback，Android build skipped。 |
| #358 / `48299201310` | failure | 静态契约适配尚有 3 处定位/旧变量名问题，Android build skipped。 |
| #359 / `48299462137` | success | Python/Windows/仿真通过；因提交只修改测试文件，Android build skipped。 |
| #360 / `48299743639` | success | Python/Windows/仿真通过；Android build skipped。 |
| #361 / `48299989640` | `in_progress`（最后核查时） | Python、Windows Socket、双平台仿真及 Rescue2 检查通过；Android `testDebugUnitTest assembleDebug assembleRelease -PincludeDiagnostics=false` 正在执行，尚未取得最终结论。 |

**当前判定：** Candidate 运行时代码已提交，但尚未达到 VERIFIED。Run #361 Android build 未完成前，不宣称 Java/Robolectric 测试通过；生产仓库与生产分支未修改。