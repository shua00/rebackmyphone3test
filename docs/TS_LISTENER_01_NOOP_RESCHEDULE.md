# TS-LISTENER-01：Listener 已运行时无效 8 秒重排

## 1. 状态与基线

- 状态：隔离候选自动化 CI 已通过；独立审查、生产同步授权及设备验证未完成。
- 隔离分支：`test/ts-listener-01-noop-reschedule-prod-baseline`
- 基线分支：`test/ts-db-07-python-outbox-bounds`
- 基线提交：`85b9472b8f121d8dd5d18b2df485c1998cf35add`
- 基线 `TrackingService.java` Blob：`8be30a62c67033284ff141fd04ce508866f11101`，与生产 `feature/lan-p2p-v2-only` 完全一致。
- 候选代码验证提交：`73e2cea0f99722588984a440197f0cd5c1cbe7a4`
- 后续 Python/Workflow 更新后的 CI 触发提交：`5812c70fa09e52124ce9e7ecfcf95280339b071d`
- CI：[Run 46883571471](https://github.com/shua00/rebackmyphone3test/actions/runs/46883571471)，第二次尝试（run_attempt=2）8/8 Jobs 全部成功；Python、Linux/Windows三节点模拟器、Linux/Windows Rescue2模型、Windows Socket Binding、Android单元测试、Debug APK和Slim Release APK（`includeDiagnostics=false`）均通过。Artifact `app-diagnostic-and-slim-apks`，817,056 bytes，ID `15673318203`。

## 2. 生产根因

生产基线 `triggerRescueListener()` 在 `isListeningForRescue=true` 时，以 AtomicBoolean 合并后安排 8 秒任务。任务执行时清除标志并再次调用 `triggerRescueListener()`；若 Listener 仍运行，便再次安排同样任务。该循环不检查 Listener Thread/Socket 健康，也不执行恢复动作。

真正的 Listener 失败恢复已在 `startRescueListener()` 的线程 `finally` 中处理：
- 网络代际变化时立即触发 Listener 重建；
- 真实 bind/receive 失败时按指数退避通过 Handler 安排重启。

因此，健康 Listener 情况下的 8 秒递归重排没有额外恢复价值，只会持续唤醒 scheduler。

## 3. 最小候选修改

- 删除 `rescueListenerRetryScheduled` 状态字段；
- `triggerRescueListener()` 检查到 Listener 已运行时直接返回；
- 保留 `startRescueListener()` 的网络代际切换重建和真实失败指数退避，不改变失败重试策略；
- 不增加健康轮询、线程、常驻任务或依赖。

## 4. 测试与 CI

- Python 源码契约测试新增断言：already-listening 分支不安排 `scheduleLanChatTask`、不递归调用 `triggerRescueListener()`、不再保留 retry flag；同时确认 Listener finally 仍保留真实失败指数退避。
- Python 全套校验、Windows/Linux 三节点模拟器、Windows Socket Binding、Windows/Linux Rescue2 reference model 已通过。
- 首次尝试失败发生在 `FileLoggerTest.fileLogRecordsUseRealLineBreaksAndEscapeEmbeddedEventBreaks`：Robolectric 下载 `org.robolectric:android-all-instrumented:14-robolectric-10818077-i6` 时出现 `java.net.SocketException: Connection reset`，失败栈位于 `MavenArtifactFetcher`，不是本专题业务断言。
- 对原失败 Build Job 单独重跑后，Run `46883571471` 的第二次尝试成功；没有为此次重跑修改业务代码或测试代码。该结果支持首次失败属于外部依赖下载瞬时中断，而非候选代码回归。
- Android `:app:testDebugUnitTest`、Debug APK、Slim Release APK均通过；完整Run最终8/8 Jobs成功。

## 5. 边界

- 只在测试仓库隔离分支修改；生产代码未修改。
- 尚未创建可合并 PR；CI 通过后再建立 Draft PR。
- 不将此修改扩展为 Listener 健康探测或多路径降级；那些是不同专题。


## 6. 最终验证结论（2026-12-03）

- Run `46883571471` 最终状态：completed / success，`run_attempt=2`，验证提交SHA `5812c70fa09e52124ce9e7ecfcf95280339b071d`。
- 首次尝试因Robolectric Maven依赖下载时TLS连接被重置而失败；仅重跑失败Job，第二次完整通过。重跑期间未修改候选业务代码。
- Artifact：`app-diagnostic-and-slim-apks`，817,056 bytes，ID `15673318203`。
- 结论：隔离候选的自动化CI验证通过；这只证明该候选在当前自动化环境下通过，不代表真机/OEM后台监听行为已验证，也不构成生产同步授权。
