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

## 8. 当前状态

- R-REG-4：`OBSERVATION_PENDING`。
- 当前没有真机执行证据；本文件建立执行协议，不代表真机测试已运行。
- 不因本观察项阻塞已独立通过的 R-REG-1～R-REG-3 Candidate 证据归档，但 R-REG-4 仍未关闭。
- TS-NET-01 Stage 0 仍为 `IN_PROGRESS / NOT PASSED / NOT EXIT`。
- 不进入 Stage 1，不移植生产运行时代码，不修改生产分支。
