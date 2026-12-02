> **已废弃 / Superseded（2026-12-02）**：本报告对应的隔离分支基于 `feature/lan-p2p-v2-only2`，其 `TrackingService.java` 与生产基线不一致。PR #3 已关闭且未合并；本分支 CI 结果不作为生产等价验证证据。正确的生产等价候选见 [PR #4](https://github.com/shua00/rebackmyphone3test/pull/4)，基于 `test/ts-db-07-python-outbox-bounds`，起始源码 Blob 与生产一致。以下内容仅保留历史记录。

# TS-LC-01 / TS-LC-02：系统回调与定位监听注册/销毁竞态隔离验证

## 1. 状态与边界

- 状态：测试仓库隔离候选已实现，最终 CI 全通过；等待代码审查。
- 隔离仓库：`shua00/rebackmyphone3test`
- 隔离分支：`test/ts-lc-01-02-registration-destroy-race`
- 基线分支：`feature/lan-p2p-v2-only2`
- 基线提交：`481dc2cf6f9ee31afacbb7760adaeca91b30b939`
- 最终验证提交：`707d790b9accf0b584260e83193e8cd4055d11c4`
- 最终 CI：[Run 46878452390](https://github.com/shua00/rebackmyphone3test/actions/runs/46878452390)
- 生产仓库未修改；没有生产同步授权，也没有进行生产代码同步。

本专题只处理 TrackingService 的系统回调、常规定位监听、单次定位监听及其超时回调的生命周期边界。不扩展到其他 Listener、日志上传、LAN 多路径首发或 Store 清理专题。

## 2. 修复内容

### TS-LC-01：系统回调注册与 Service 销毁竞态

新增 Service 实例级 `registrationLock`，将以下注册操作与销毁状态发布串行化：

- 电池动态 BroadcastReceiver 注册；
- 默认网络及 Wi-Fi NetworkCallback 成对注册；
- 常规 LocationListener（TrackingService.this）注册；
- 单次定位 LocationListener 注册。

`onDestroy()` 在同一把锁内发布 `serviceDestroyed=true`。因此：
- 若注册先取得锁，销毁必须等注册临界区结束，随后执行统一注销；
- 若销毁先取得锁并发布销毁状态，后续注册入口会直接退出；
- 电池 Receiver 增加重复注册保护；
- 销毁时在锁内注销 Receiver/NetworkCallback 并清空引用，避免保留已撤销对象。

### TS-LC-02：单次定位监听与 60 秒超时回调所有权

原单次定位 Listener、Handler 和 timeout Runnable 均为局部变量，Service 无法统一清理。本候选将它们登记为 Service 实例字段，并由统一清理方法回收：

- 单次定位成功：原子地认领一次完成，移除 Listener 和超时回调，再按服务状态决定是否发送报告；
- 60 秒超时：原子地认领一次完成，移除 Listener 和超时回调，再按服务状态决定是否发送报告；
- Service 销毁：在生命周期锁内取消单次定位 Listener 和 timeout Runnable；
- 重复触发单次定位：先清理上一轮请求，再建立新请求，避免遗留旧监听器。

没有新增常驻线程、定时轮询或第三方依赖。

## 3. 自动化测试

在 `TrackingServiceLifecycleTest` 中增加：

1. 销毁等待注册临界区：后台测试线程持有与生产注册入口相同的生命周期锁；主线程触发 `onDestroy()`；验证销毁只有在注册临界区退出后才能返回。
2. 销毁清理单次定位资源：验证单次定位 Listener、timeout Handler/Runnable、Battery Receiver 和两个 NetworkCallback 引用均被撤销。
3. 销毁后注册入口拒绝注册：依次调用电池、网络、常规定位和单次定位注册入口，验证不会重新创建资源。
4. 保留既有 Service 销毁、工作线程中断、实例重建测试。

同时更新 Python 源码契约测试，使其检查新的生命周期锁保护及回调注销结构，而不是继续要求旧的逐条注销代码形态。

**证据边界：** 并发测试验证了锁的串行化行为和 Service 资源引用清理；它不是 Android Framework 内部注册 API 的真实故障注入。NetworkCallback/LocationManager 在真实系统上的交错行为仍需设备验证。

## 4. 最终 CI 证据

最终 Run：46878452390，最终 HEAD：`707d790b9accf0b584260e83193e8cd4055d11c4`。

| Job / 验证 | 结果 |
|---|---|
| Python 全套校验 | 通过 |
| Android `testDebugUnitTest` | 通过 |
| Debug APK `assembleDebug` | 通过 |
| Slim Release `assembleRelease -PincludeDiagnostics=false` | 通过 |
| Artifact 上传 | 通过 |

Artifact：`app-diagnostic-and-slim-apks`，大小 631,232 bytes，Artifact ID `15601671934`。

此前一次并发测试尝试因 Robolectric Controller 的跨线程调用方式不适用而失败；将测试调整为主线程触发 Service 销毁、后台线程持有注册临界区后，最终 CI 通过。早期 Python 源码契约测试也已按新注销结构更新。最终验证以 Run 46878452390 为准。

## 5. 尚未完成与下一步

- 尚未由独立审查人审查；不得把作者自检视为独立审查。
- 尚未在 Android 真机执行注册/销毁交错故障注入。
- 尚未覆盖不同 Android/OEM 的定位提供方和网络回调行为。
- 尚未同步生产仓库；生产代码仍保持原状。

下一步：保留该隔离候选，补齐审查结论；审查通过并获得单独生产同步授权后，才可精确同步候选代码并运行生产 CI。随后安排真机验证。TS-LISTENER-01、TS-DATA-02、TS-NET-02 仍是独立专题，不纳入本批。
