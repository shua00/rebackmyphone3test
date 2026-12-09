# R-REG-4：TaskRemoved 生命周期观察验收

## 1. 目的与边界

R-REG-4 是 **Android 系统生命周期观察项**，不是已确认缺陷，也不是本轮修复任务。目标是在真实 Android 设备上观察：用户从最近任务列表划掉应用后，Service 是否继续存活、系统是否触发 Service 销毁、NetworkCallback 是否仍有效，以及 Alarm/Job 后续是否触发重建和重复注册。

本验收不预设 Android 必须销毁 Service，也不预设系统必须注销 NetworkCallback。不同 Android 版本、厂商省电策略和设备状态可能产生不同结果。

生产仓库运行时代码保持冻结。本文件仅属于测试仓库验收资料。

## 2. 固定源码身份

| 项目 | 固定值 |
|---|---|
| 生产仓库 | `shua00/rebackmyphone3` |
| 生产源码对齐分支 | `test/android-r-reg-prod-baseline-20261209` |
| 生产精确源码 Baseline 提交 | `12e434c02fcf96adfa0488145aae4847e2999bde` |
| 生产 `TrackingService.java` Blob | `8be30a62c67033284ff141fd04ce508866f11101` |
| 观察用 Candidate 起点 | `cb019b3a6c897af756997fe2ce3e5a80a17f811a` |
| Candidate CI | Run #353，结论 `completed / success`（以已核实的总状态为准） |

Candidate 相对生产 Baseline 含 R-REG-1～R-REG-3 的隔离测试/候选改动；因此真机观察结果必须标注实际安装 APK 对应的提交与源码 Blob，不能把 Candidate 结果描述成生产已修复。

## 3. 已核实的代码事实

### 生产 Baseline

- 当前生产精确源码的 `onTaskRemoved()` 不直接注销 default NetworkCallback 或 Wi-Fi NetworkCallback。
- 两个 callback 的常规注销路径位于 `onDestroy()`。
- 因此，单凭划掉最近任务列表，不能推断 `onDestroy()` 已执行，也不能推断 callback 已注销。

### Candidate

- Candidate 的 `onTaskRemoved()` 调用父类实现并记录日志。
- 它安排 AlarmManager 延迟拉起，并安排 JobScheduler 备用拉起。
- 它不调用 `stopSelf()`，也不在该方法中直接注销两个 NetworkCallback。
- 两个 callback 的注销仍位于 `onDestroy()`。
- Candidate 的注册器 seam 适合自动化测试应用侧注册/注销调用，但不能代表 Android 真机系统服务实际调度 Alarm、Job 或重建 Service。

## 4. 自动化与真机证据边界

| 观察点 | Robolectric/单元测试 | 真机 |
|---|---|---|
| `onTaskRemoved()` 的应用代码路径 | 可验证 | 可验证 |
| 应用是否请求安排 Alarm/Job | 可验证请求与参数 | 可验证实际系统登记及触发 |
| 应用是否调用 `stopSelf()` | 可验证 | 可从日志/生命周期侧交叉核对 |
| `onDestroy()` 是否由系统实际调用 | 只能验证模拟环境行为 | 必须真机观察 |
| 系统实际保留/注销 callback 的行为 | 不能据模拟结果下结论 | 需要结合应用日志、网络行为和系统状态观察 |
| 厂商策略下的延迟重建 | 不能证明 | 必须真机观察 |
| 重建后是否重复注册/残留旧 Service | 可测应用逻辑的一部分 | 需要真机生命周期序列证据 |

不得将 Robolectric 的 Shadow 状态等同于真实 Android ConnectivityService、AlarmManager 或 JobScheduler 的最终状态。

## 5. 真机执行步骤

### 5.1 测试准备

1. 记录设备型号、Android 版本/API Level、厂商 ROM 版本、电池优化设置和网络类型。
2. 记录安装 APK 对应的 Git 提交、`TrackingService.java` Blob、构建变体及 APK SHA-256。
3. 确认应用已启动，TrackingService 已进入正常运行状态，设备网络保持稳定。
4. 清空并开始保存 logcat；不要只保留过滤后的片段。

建议在电脑端执行：

```bash
adb logcat -c
adb logcat -v threadtime > r-reg-04-logcat.txt
```

另开终端记录设备/API 信息：

```bash
adb shell getprop ro.product.manufacturer
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
```

### 5.2 划掉最近任务

1. 通过系统最近任务界面划掉应用卡片；不要使用 `am force-stop` 替代，因为强制停止不是同一种生命周期操作。
2. 记录操作时间（含时区）。
3. 操作后立即采集一次状态，再分别于约 10 秒、60 秒及 5 分钟采集状态。
4. 在观察窗口内保持网络状态不变；不要同时切换 Wi-Fi、热点或 VPN。
5. 每次试验结束后，手动重新打开应用，确认是否恢复、是否出现重复 callback 注册或旧实例残留。
6. 至少重复 3 次；若观察到差异，保留每次完整日志，不要只记录“成功/失败”。

### 5.3 系统状态采集

每个观察时间点执行并保存输出：

```bash
adb shell dumpsys activity services
adb shell dumpsys connectivity
adb shell dumpsys alarm
adb shell dumpsys jobscheduler
```

可按应用包名在本地对输出做二次筛选，但必须同时保留未筛选原始输出。不同 Android 版本的 dumpsys 字段和可见性可能不同；如果某个服务输出不包含目标信息，应记录“系统接口未提供可判读证据”，不能据此判定对象不存在。

### 5.4 结束采集

```bash
adb logcat -d -v threadtime > r-reg-04-logcat-final.txt
adb shell dumpsys activity services > r-reg-04-activity-services.txt
adb shell dumpsys connectivity > r-reg-04-connectivity.txt
adb shell dumpsys alarm > r-reg-04-alarm.txt
adb shell dumpsys jobscheduler > r-reg-04-jobscheduler.txt
```

## 6. 结果记录表

每台设备、每次试验单独填写：

| 字段 | 记录 |
|---|---|
| 设备型号 / Android / API | 待填写 |
| ROM / 厂商省电设置 | 待填写 |
| APK 对应提交 / Blob / SHA-256 | 待填写 |
| 最近任务划除时间 | 待填写 |
| `onTaskRemoved()` 是否有日志 | 是 / 否 / 无法判断 |
| `onDestroy()` 是否有日志 | 是 / 否 / 无法判断 |
| Service 观察状态 | 存活 / 已销毁 / 无法判断 |
| default callback 观察 | 仍有效 / 已失效 / 无法判断 |
| Wi-Fi callback 观察 | 仍有效 / 已失效 / 无法判断 |
| Alarm 登记/触发证据 | 待填写 |
| Job 登记/触发证据 | 待填写 |
| 是否发生系统重建 | 是 / 否 / 无法判断 |
| 重建后是否重复注册 | 是 / 否 / 无法判断 |
| 是否发现旧实例/资源残留 | 是 / 否 / 无法判断 |
| 日志与 dumpsys 附件 | 文件名/路径 |

“callback 仍有效”必须有实际网络回调行为或其他可靠证据支撑；仅凭 dumpsys connectivity 中存在某个网络，不能直接证明本应用的 callback 仍注册。

## 7. 判定规则

- **观察完成**：设备、APK 身份、划除操作、多个观察时间点及原始日志/dumpsys 均有记录。
- **未观察到销毁**：观察窗口内未见 `onDestroy()` 或可靠销毁证据。此结果不自动等于缺陷。
- **观察到销毁**：有明确 `onDestroy()` 证据；继续核对两个 callback 的注销结果和资源清理。
- **观察到重建**：有明确的新 Service 启动/实例证据；继续核对注册次数、旧实例及 callback 残留。
- **疑似缺陷**：出现可重复的重复注册、旧 callback 残留、Service/资源泄漏或恢复失败，并且日志与系统状态能够相互印证。疑似缺陷必须另立可复现条目，不在本观察文档中直接宣告修复。
- **证据不足**：系统输出不可见或日志缺失时，结论必须标为无法判断，不得用推测填补。

## 8. 本轮真机观察结果（2026-12-09）

### 8.1 Note8 第 1 次观察

设备：Redmi Note 8，Android 15 / API 35。ADB Serial：`192.168.1.32:39179`。本轮 PID：`10719`。

已捕获的 Logcat 事件：

- `17:44:56.113`：Launcher 记录 `LAUNCHER_TASK_DISMISS_SWIPE_UP`。
- `17:44:56.128`：应用同 PID 记录 `DF_LIFECYCLE event=TASK_REMOVED`。
- `17:44:58.151`：系统 JobService 调度记录。
- `17:44:58.156`：同 PID 收到 `ACTION_JOB_WAKE_UP`。
- `17:45:01.138`：同 PID 再次记录无 Action 的 `SERVICE_START`。

约 5 分钟后的状态快照：

- PID `10719` 仍存活。
- TrackingService 仍为前台服务：`isForeground=true`、`foregroundId=1001`、`startRequested=true`。
- 两个 NetworkCallback（当时系统登记 ID 为 214/215）仍出现在 ConnectivityService。
- 未捕获 `onDestroy()` 的明确日志；由于 Logcat 采集不完整，不能将日志缺席解释为回调未执行。

阶段观察标签：`NOTE8_RECENTS_TASK_REMOVED_PROCESS_ALIVE_CALLBACKS_RETAINED`。

### 8.2 Note8 第 2 次观察

设备：Redmi Note 8，Android 15 / API 35。ADB Serial：`192.168.1.83:38647`。PID：`3671`，UID：`10624`。

基线时间：`2026-12-09 19:27:11.67`。基线时 TrackingService 正在运行并处于前台，默认网络 Callback 为 `REQUEST id=101`，Wi-Fi Callback 为 `LISTEN id=102`。

注意：文件名中的 10s、60s、300s 是人工操作阶段标签，不代表精确计时。用户已说明观察间隔为大约时间；以下均以文件内部时间戳为准，不推算精确划除时刻。

| 快照 | 文件内部时间 | 关键状态 |
|---|---|---|
| 基线 | 19:27:11.67 | PID 3671；TrackingService 前台；Callback 101/102 已登记 |
| “10s”文件 | 19:32:35.03 | PID 3671；Service 仍前台；Callback 101/102 仍登记；`lastStartId=7` |
| “60s”文件 | 19:35:28.22 | PID 3671；Service 仍前台；Callback 101/102 仍登记；`lastStartId=9` |
| “300s”文件 | 19:41:07.35 | PID 3671；Service 仍前台；Callback 101/102 仍登记；`lastStartId=10` |

在约 5 分钟快照中，ConnectivityService 仍明确列出：

- `uid/pid:10624/3671 ... REQUEST id=101`
- `uid/pid:10624/3671 ... LISTEN id=102`

这说明快照时刻系统仍保留归属原 PID 的两个 callback 登记项；仅凭登记项不能证明业务回调实际可用，也不能证明期间从未注销后重注册。

JobScheduler 在本轮观察期间出现两次 KeepAliveJobService 执行记录：

- 约 19:34:14：Job `10087` 启动，随后记录 `onStartJob returned false`。
- 约 19:35:29：Job `10086` 启动，随后记录 `onStartJob returned false`。

这些记录证明观察窗口内确有 Job 执行，但不能证明是最近任务划除直接触发，也不能证明它们导致 `lastStartId` 增长。不能把历史 Job 登记或历史执行当成本轮新调度。

AlarmManager 中 `ACTION_ALARM_TRIGGER` 有一次 wakeup/alarm 统计，且存在下一次预定时间 `2026-12-09 20:02:47.136`；同时存在取消历史。现有快照不能完整还原本轮 Alarm 的触发、取消和重排因果链。

本轮 dumpsys 快照不是完整 Logcat。没有在快照文件中找到 `TASK_REMOVED`、`onDestroy` 或 `binderDied`，不能据此判定这些事件未发生。

阶段观察标签：`NOTE8_RUN2_300S_PROCESS_ALIVE_TRACKING_SERVICE_ALIVE_CALLBACKS_RETAINED`。

### 8.3 最近任务卡片行为（用户现场补充）

用户补充观察：Note8 从最近任务界面划掉 Device Finder 后，应用卡片从最近任务列表消失；在未重新打开应用前，卡片不会显示；点击桌面 Device Finder 图标后，最近任务卡片重新出现。

这是 Launcher/任务栈可见状态，不等同于进程或 Service 状态。该现象与两次观察中 PID/TrackingService 仍存活并不矛盾。

划除期间的后台 LAN P2P 对讲消息收发没有测试。当前中兴与 Note8 在前台状态下互发消息也收不到，因此通信路径本身存在未排除故障，不能用本轮通信结果判断后台 Service 是否可收消息。

### 8.4 ZTE 第 1 次观察

设备：ZTE A2023BH，Android 11。观察到 Launcher 最近任务移除后，厂商 `bgc_recent` 执行 Force Stop；随后 ConnectivityService 记录两个 callback 的 `binderDied`，Zygote 对进程发送 signal 9。

未观察到明确的 `onTaskRemoved()`、`onDestroy()`、Alarm 触发或 5 分钟内 Service 恢复证据。该轮归类为：

`ZTE_RECENTS_FORCE_STOP / OBSERVED`

这是厂商强制结束路径，不等同于 Note8 的任务卡片移除但进程继续存活路径，不能合并成同一生命周期结果。

## 9. 证据结论与未决项

### 已观察

1. Note8 两次观察中，最近任务划除后应用进程均在后续观察窗口内存活。
2. 两次观察均看到 TrackingService 继续运行并保持前台状态。
3. 两次观察均看到两个 NetworkCallback 的系统登记项仍存在；第 2 次可明确关联原 PID/UID。
4. Note8 第 1 次 Logcat 明确记录 `TASK_REMOVED`；但 Logcat 不完整，不能据此补足完整销毁路径。
5. Note8 第 2 次观察窗口内确有两次 Job 执行记录；Alarm 证据不足以还原完整因果。
6. 用户观察到最近任务卡片划除后消失，点击桌面图标后重新出现。

### 未证实 / 不可判定

- `onDestroy()` 是否执行。
- 两个 callback 是否曾被应用主动 unregister，或是否经历注销后重注册。
- callback 的业务回调是否实际可用。
- Alarm/Job 是否由本次任务划除安排、触发并承担 Service 恢复。
- 划除期间后台对讲消息能否接收；该测试因当前前台 P2P 双向通信故障而阻塞。
- Note8 卡片消失期间是否有后台业务功能受影响。

### 观察阶段处置

- 本轮已完成两次 Note8 独立观察和一次 ZTE 厂商行为观察。
- 用户决定不再进行 Note8 第三次重复观察；本轮现场观察阶段据此停止，不为满足次数而重复相同操作。
- 这不满足原执行协议中“至少三次有效重复”的严格重复性门槛，因此 R-REG-4 不标记为完整通过或关闭。
- 当前状态调整为：`FIELD_OBSERVATION_STOPPED / PARTIAL_EVIDENCE`。
- 不将 ZTE Force Stop 观察计作 Note8 同类有效重复。
- 生产代码保持冻结；不因本观察结果推断存在需要立即修复的生产缺陷。

### 后续验证方向

1. 在测试仓库 Candidate 中补齐可重复的应用侧生命周期回调与资源注销测试，明确区分 `onTaskRemoved()`、`onDestroy()`、进程死亡和 Binder death。
2. 用真实注册器接缝/可观察资源集合验证 callback 的注册、注销和异常路径；不得只断言 Service 字段。
3. 对 Alarm/Job 只验证应用是否发出正确调度请求及参数；真实系统是否触发仍属于真机证据。
4. 中兴与 Note8 的 LAN P2P 双向通信故障单独立项，不与 R-REG-4 混合归因。
5. TS-NET-01 Stage 0 保持 `IN_PROGRESS / NOT PASSED / NOT EXIT`；不得进入 Stage 1 或向生产分支移植运行时代码。
