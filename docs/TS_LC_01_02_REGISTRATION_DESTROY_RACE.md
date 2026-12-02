# TS-LC-01 / TS-LC-02：生产等价基线上的注册/销毁竞态隔离验证

## 1. 状态与基线

- 状态：生产等价基线上的隔离候选已实现，完整 CI 通过；等待独立审查。
- 测试仓库：`shua00/rebackmyphone3test`
- 隔离分支：`test/ts-lc-01-02-registration-destroy-race-prod-baseline`
- 基线分支：`test/ts-db-07-python-outbox-bounds`
- 基线提交：`85b9472b8f121d8dd5d18b2df485c1998cf35add`
- 基线 `TrackingService.java` Blob：`8be30a62c67033284ff141fd04ce508866f11101`，与生产仓库 `feature/lan-p2p-v2-only` 当前源码 Blob 完全一致。
- 候选验证提交：`d311be6745e7e2a7d4c260def6e462568caa6010`
- 最终 CI：[Run 46881280116](https://github.com/shua00/rebackmyphone3test/actions/runs/46881280116)
- 生产仓库代码未修改；没有生产同步。

**基线选择纠正：** 先前临时分支 `test/ts-lc-01-02-registration-destroy-race` 误基于 `feature/lan-p2p-v2-only2`（commit `481dc2c`），其 `TrackingService.java` Blob 与生产不同，特别是 `onDestroy()` 和 `triggerRescueListener()` 存在差异。该候选 PR #3 已关闭且未合并，其 CI 结果不作为生产等价验证证据。本分支改以 `test/ts-db-07-python-outbox-bounds` 的生产等价源码为基线，重新实施并验证。

## 2. 修复内容

### TS-LC-01：系统回调注册与 Service 销毁竞态

新增 Service 实例级 `registrationLock`，将以下注册操作与销毁状态发布串行化：

- 电池动态 BroadcastReceiver 注册；
- 默认网络及 Wi-Fi NetworkCallback 成对注册；
- 常规 LocationListener（TrackingService.this）注册；
- 单次定位 LocationListener 注册。

生产基线的 `onDestroy()` 先通过 `lanDispatchGate.closeService()` 关闭 Service dispatch gate。本候选在该 gate 的 teardown publication 内取得 `registrationLock`，发布 `serviceDestroyed=true` 并清理单次定位所有权，再继续撤销 LAN Path Resource Owners。这样保留生产原有 Service Gate/Path Owner 关闭顺序，同时与系统回调注册串行化。

后续销毁清理阶段在同一锁内注销 Battery Receiver 和两个 NetworkCallback，并撤销字段引用。电池 Receiver 增加重复注册保护。销毁先取得锁时，后续注册入口直接退出；注册先取得锁时，销毁等待注册临界区结束并随后统一注销。

### TS-LC-02：单次定位监听与 60 秒超时回调

原单次定位 Listener、Handler 和 timeout Runnable 是局部变量，Service 无法统一清理。本候选将它们登记为 Service 实例字段，并由统一清理方法回收：

- 单次定位成功：原子地认领一次完成，移除 Listener 和超时回调，再按服务状态决定是否发送报告；
- 60 秒超时：原子地认领一次完成，移除 Listener 和超时回调，再按服务状态决定是否发送报告；
- Service 销毁：在 `lanDispatchGate.closeService()` 的 teardown publication 内、持有生命周期锁时取消单次定位 Listener 和 timeout Runnable；
- 重复触发单次定位：先清理上一轮请求，再建立新请求。

没有新增常驻线程、定时轮询或第三方依赖。

## 3. 自动化测试

新增/调整的测试覆盖：

1. 销毁等待注册临界区：后台测试线程持有与生产注册入口相同的生命周期锁；主线程触发 Service destroy；验证销毁必须等临界区退出后才能返回。
2. 销毁清理单次定位资源：验证单次定位 Listener、timeout Handler/Runnable、Battery Receiver 和两个 NetworkCallback 引用均被撤销。
3. 销毁后注册入口拒绝注册：调用电池、网络、常规定位和单次定位注册入口，验证不会重新创建资源。
4. 保留原生产基线的 Listener worker、LAN dispatch gate、SQLite drain、实例重建等既有生命周期测试。
5. Python 源码契约测试检查四类注册方法的生命周期锁保护、销毁状态检查和单次定位所有权。

证据边界：并发测试验证了锁的串行化行为和 Service 资源引用清理；不是 Android Framework 内部注册 API 的真实故障注入。真实网络/定位回调与 OEM 行为仍需设备验证。

## 4. 最终 CI 证据

最终 Run：46881280116，最终验证提交：`d311be6745e7e2a7d4c260def6e462568caa6010`。

8/8 Jobs 全部成功：

- Python 全套校验；
- Windows/Linux 三节点模拟器；
- Windows Socket Binding；
- Windows/Linux Rescue2 reference model；
- Android `testDebugUnitTest`；
- Debug APK `assembleDebug`；
- Slim Release APK `assembleRelease -PincludeDiagnostics=false`；
- Artifact 上传。

Artifact：`app-diagnostic-and-slim-apks`，大小 818,969 bytes，Artifact ID `15601129439`。

## 5. 未完成事项与生产边界

- 独立代码审查尚未完成；不能把作者自检视为独立审查。
- 尚未在 Android 真机执行注册/销毁交错故障注入。
- 尚未覆盖不同 Android/OEM 的定位提供方和网络回调行为。
- 候选代码尚未同步生产；生产代码仍保持原状。
- 旧错误基线 PR #3 已关闭且未合并；其 CI 不作为本候选证据。

下一步：保留本生产等价隔离候选，等待独立审查；审查通过并获得单独生产同步授权后，才可精确同步候选代码并运行生产 CI。随后安排真机验证。TS-LISTENER-01、TS-DATA-02、TS-NET-02 仍为独立专题。
