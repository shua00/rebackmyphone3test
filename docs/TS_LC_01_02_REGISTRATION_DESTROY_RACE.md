# TS-LC-01-02：TrackingService NetworkCallback 注册/销毁竞态验证

## 本轮范围

本文件记录隔离测试仓库中的 R-REG-1 双注册验证。生产仓库 Android 运行时代码保持冻结。

## 固定基线

- 生产分支：`feature/lan-p2p-v2-only`
- 生产 HEAD（本轮对齐时）：`c016d7d86c9368e07130c2deaff8f0d1fabf0bb8`
- 生产 `TrackingService.java` Blob：`8be30a62c67033284ff141fd04ce508866f11101`
- 测试仓库精确源码对齐提交：`19c401b2e49378221213e5860663cb27ffb8a3cc`
- 对齐验收：Run #332，HEAD `12e434c02fcf96adfa0488145aae4847e2999bde`，通过 `testDebugUnitTest assembleDebug` 和精简版 Release 构建。

## R-REG-1 Baseline 复现

- Baseline 分支：`test/android-r-reg-01-baseline`
- Baseline HEAD：`e59685da71af4ec753f17677bcb38e51a6ae3c55`
- CI：Run #337，预期失败。
- Android 单元测试：476 项，只有新增的 R-REG-1 测试失败。
- 失败断言：默认网络 callback 注册次数必须恰好为 1；实际不满足。
- 测试先阻塞 startupThread 的第一笔默认网络 callback 注册，再让独立线程进入真实 `selfHeal()` 调用路径。两条生产路径均进入 `registerNetworkCallback()` 后释放屏障。
- 测试观察注册器中的系统侧 callback 集合，不仅检查 Service 字段。

## R-REG-1 Candidate 修复

- Candidate 分支：`test/android-r-reg-01-candidate`
- Candidate HEAD：`fe639dd870ef716516a67f7ce3bf0811c5609e34`
- Candidate `TrackingService.java` Blob：`8abacfaf60af955341c3016c3e1c99c6a68a0ad7`
- 修复内容：
  - 新增 `networkCallbackRegistrationLock`。
  - 注册检查、旧 callback 清理、成对注册过程在同一把锁内执行。
  - `serviceDestroyed` 在销毁入口通过同一把锁发布；销毁等待正在进行的注册完成，destroyed 状态发布后拒绝新注册。
- Baseline 与 Candidate 使用相同的注册器接缝、CountDownLatch 屏障和断言。
- CI：Run #338，成功。日志确认 `testDebugUnitTest`、`assembleDebug`、`assembleRelease -PincludeDiagnostics=false` 均成功；Python、Windows socket binding、三节点模拟器与 Rescue2 模拟器检查均通过。

## Run #217 历史治理成果

已确认 Run #217（run ID `47765609856`，提交 `c6c53cc13010e27e335033066efacaad1701b057`）通过。其 TrackingService Blob `c2a77b1e991d16fe794e7424f643f922c7956adb` 包含：

- 注销失败时保留 callback 句柄；
- 进程级有界 Handler 清理重试；
- 静态 callback 使用 WeakReference；
- API 23/24/25 注册失败回滚、注销失败及重试测试。

这些是历史分支已验证的治理实现，不代表当前生产 Blob 已包含。当前 R-REG-3 Candidate 已有独立的注销异常隔离实现并通过 Run #353；Run #217 的句柄保留/有界重试/弱引用及 API 23/24/25 历史测试仍需在当前 Candidate 上逐项核对，避免重复实现或遗漏回归。

## 当前接续计划

1. 读取当前 Candidate 的实际源码和测试树，确认 R-REG-1～R-REG-3 的测试与实现，不以本文件旧描述替代远端现状。
2. 对 Run #217 历史实现做逐项差分，判断哪些机制已存在、哪些缺失、哪些与当前 Candidate 设计冲突。
3. 形成最小回归方案后，在测试仓库执行 Baseline/Candidate 和完整 Android 测试；不直接把历史分支整体合并。
4. R-REG-4 的真机观察结果以 [TaskRemoved 观察记录](TS_LC_01_04_TASK_REMOVED_OBSERVATION.md) 为准。

## 未关闭项

| ID | 状态 |
|---|---|
| R-REG-1 | 隔离 Candidate 修复并通过 Baseline/Candidate 对照（Run #337/#338） |
| R-REG-2 | 隔离 Candidate 修复并通过 Baseline/Candidate 对照（Run #348/#349） |
| R-REG-3 | Candidate 注销异常隔离已通过（Run #350/#351/#353）；Run #217 历史句柄保留/重试治理仍需在当前 Candidate 单独复核回归 |
| R-REG-4 | 真机观察阶段停止，`FIELD_OBSERVATION_STOPPED / PARTIAL_EVIDENCE`；不属于已确认缺陷，也未完整关闭 |

Robolectric 结果是 Android framework 模拟集成证据，不等同于真机系统服务压力测试。不得将本 Candidate 结果描述为生产修复或 Stage 0 Exit。


## 当前 Candidate 对 Run #217 的只读差分（2026-12-09）

- 当前分支 HEAD：`025e6d6d0cc74849999f885959810241ec99e463`。
- 当前 Candidate `TrackingService.java` Blob：`8f0dfcc6184a86cfce91af17f8bee8d177d90df4`。
- Run #217 历史 `TrackingService.java` Blob：`c2a77b1e991d16fe794e7424f643f922c7956adb`。

当前 Candidate 已有 R-REG-1 注册互斥、R-REG-2 注册 IPC 与销毁屏障、R-REG-3 两项 onDestroy 注销异常隔离；但与 Run #217 相比，当前源码未包含进程级 `NetworkCallbackCleanupOwner`、有界退避重试、静态 WeakReference Callback，以及新 Service 注册前清理遗留 callback 的 fail-closed 路径。

另外，当前 Candidate 的注册旧句柄清理和成对注册失败回滚路径，在 unregister 抛异常时仍会清空字段；这与 Run #217 的“只清除已确认注销的句柄”语义不同。当前测试树也未包含 Run #217 的 `TrackingServiceNetworkCallbackLifecycleTest` 与 `TrackingServiceNetworkCallbackRegistrationRollbackTest`。

这是一项**测试 Candidate 的静态差分结果**，不是生产分支缺陷结论。下一批应先复用当前 `NetworkCallbackRegistrar` seam 建立可观察系统侧 callback 集合的对照测试，再按最小差异恢复历史治理机制；不得整体 cherry-pick 历史提交，也不得改变生产 Baseline。


## Candidate 实施批次状态（2026-12-09）

在上述只读差分之后，已在测试分支提交 Candidate 实施：

- 运行时代码提交：`928bb5ad383c873b1d42e7277808e15feef1c639`；源码 Blob `c079079de65019ff2a448cefeb91e1ab55b5bd71`。
- 恢复进程级清理 owner、有界退避、静态 WeakReference Callback、失败句柄移交和新注册前 fail-closed 清理。
- 当前 Candidate 注册回滚和 onDestroy 路径均复用 `NetworkCallbackRegistrar`，测试断言观察 registrar 的系统侧 callback 集合。
- 新增回滚失败后重试、新 Service 清理进程级遗留 callback 的并发/生命周期测试；新增 `TrackingServiceTaskRemovedTest` 验证 Alarm/Job 应用侧调度请求与防抖。
- 静态 Python 契约测试已改为定位新的静态 Callback 类，避免依赖旧匿名类布局。

CI：Run #361（ID `48299989640`）最后核查时 Python、Windows Socket、三节点仿真（Windows/Linux）和 Rescue2 仿真（Windows/Linux）均通过；Android build 仍在运行。Candidate 尚未标记 VERIFIED，需等待 Android 单元测试、Debug APK 和 slim Release 构建的最终结果。

生产仓库/生产分支未修改。