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

这些是历史分支已验证的治理实现，不代表当前生产 Blob 已包含。本轮 R-REG-1 Candidate 尚未移植这批治理代码；后续必须在隔离 Candidate 单独回移并运行历史测试回归，重点验证 R-REG-3。

## 未关闭项

| ID | 状态 |
|---|---|
| R-REG-1 | 隔离 Candidate 修复并通过 Baseline/Candidate 对照 |
| R-REG-2 | 待验证注册 IPC 与 onDestroy 交错 |
| R-REG-3 | 待回移 Run #217 治理并验证两项注销独立失败 |
| R-REG-4 | TaskRemoved 生命周期观察项，不计为已确认缺陷 |

Robolectric 结果是 Android framework 模拟集成证据，不等同于真机系统服务压力测试。不得将本 Candidate 结果描述为生产修复或 Stage 0 Exit。
