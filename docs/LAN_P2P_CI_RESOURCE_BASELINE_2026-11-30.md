# LAN P2P 2026-11-30 首批 CI 耗时与资源观测基线

> 建立日期：2026-11-30  
> 分支：`feature/lan-p2p-v2-only`  
> 性质：首批历史 CI 观测样本，不是严格性能基准或仿真器单体性能报告。样本工作负载并不完全相同，不能据此推导优化幅度。

## 1. 数据来源与采集口径

数据来自 GitHub Actions Workflow Run 元数据、Job 摘要和 Artifact 元数据。墙钟耗时按 `updated_at - run_started_at` 计算；由于本批 Run 的 `created_at` 与 `run_started_at` 在 API 返回精度下相同，只能记录“未观察到可分辨的排队时间”，不能断言实际排队绝对为零。

GitHub Actions Job 摘要接口当前返回 Job 名称、Job ID、状态和结论，但本次可用结果没有提供各 Job 的开始/结束时间、Runner 型号或硬件规格。因此不拆算单 Job 时长，不推算 CPU/内存资源。

## 2. 已观测 Run

| Run ID | Commit SHA | 工作负载说明 | Run 墙钟耗时 | 结论 | Artifact |
|---|---|---|---:|---|---:|
| [46348339155](https://github.com/shua00/rebackmyphone3/actions/runs/46348339155) | `40dc350d5656e8eea1ca49ef420aac2fe8d82cf2` | T5 交叉补测修正后完整 CI；Python 572 tests、Windows Socket Binding、Android 单测/构建、变体标记和上传 | 2分18秒 | success | 792,156 bytes |
| [46348911113](https://github.com/shua00/rebackmyphone3/actions/runs/46348911113) | `de0aaa1f0501cba3cf2a31b1de8e57f14a1aff58` | T1—T5 自动化阶段总结对应完整 CI；Python 572 tests 及 Android/Windows 验证 | 2分14秒 | success | 792,460 bytes |
| [46357163351](https://github.com/shua00/rebackmyphone3/actions/runs/46357163351) | `ceaae8745cb6ad96026494cb25db64e2d4b98e0a` | 项目文档总索引提交对应 CI；完整工作流成功并上传 APK Artifact | 2分47秒 | success | 792,332 bytes |

### 观测汇总

- 样本数：3 个成功 Run。
- Run 墙钟耗时：134—167 秒；样本中位数为 138 秒。
- 三个 Artifact 均为 `app-diagnostic-and-slim-apks`，大小约 0.756 MiB（以字节数为准）。
- 三个 Run 均包含四个主要 Job：`detect-android-changes`、`validate-windows-socket-binding`、`validate-python`、`build`；每个样本四个 Job 均成功。
- 以上是完整 CI 工作流墙钟时间，不等于 Python 仿真执行时间、Gradle/Robolectric 执行时间，也不能把并行 Job 时间相加。

## 3. 资源指标可得性

| 指标 | 当前值/状态 | 说明 |
|---|---|---|
| Run 总墙钟时间 | 可得 | 由 Run 时间戳计算 |
| 排队时间 | 不可精确测量 | API 返回时间精度不足；创建与开始时间相同不代表严格零排队 |
| Job 独立墙钟时间 | 不可得 | 当前 Job 摘要未提供 start/completion 时间 |
| Runner 型号/CPU/vCPU | 不可得 | 当前可用 Job 摘要未暴露硬件规格 |
| 内存总量/峰值 RSS | 不可得 | 未采集 Runner 进程资源遥测 |
| CPU 利用率/累计 CPU 时间 | 不可得 | 未采集 |
| 磁盘读写量 | 不可得 | 未采集 |
| Artifact 大小 | 可得 | GitHub Artifact 元数据提供字节数 |
| 网络流量 | 不可得 | 未采集 |
| Python 仿真单独耗时 | 不可得 | 现有 Run 元数据没有分阶段计时 |
| Gradle/Robolectric 单独耗时 | 不可得 | 当前 Job 摘要未提供阶段耗时 |

## 4. 当前能得出的结论

1. 在这三个历史样本中，完整 CI 工作流成功运行时间约为 2分14秒至2分47秒。
2. 样本间工作负载并不完全一致；尤其文档更新 Run 与 T1—T5 阶段验收 Run 不能作为同一测试集合的严格性能对比。
3. Artifact 大小在三个样本中接近，但这只反映上传制品体积，不代表内存、CPU 或测试执行成本。
4. 当前没有足够证据给出仿真器自身耗时、CPU/内存峰值、每分钟测试数或 CI 排队成本；这些字段必须保持“不可得”。

## 5. 下一轮采集改进

- 在 Python 仿真入口用单调时钟记录模型自检、场景执行、报告生成的分阶段耗时，并随测试报告输出。
- 在 CI 中为关键步骤输出明确开始/结束时间；如需 Runner CPU/内存峰值，应显式加入资源采样步骤，记录采样间隔和测量工具。
- 分开记录 Python 仿真、Windows Socket Binding、Android Gradle/Robolectric、APK 打包和 Artifact 上传耗时。
- 固定相同 commit、测试集合、依赖和环境，重复运行至少数次后再计算中位数与波动。
- 当前 Run `46357987697` 与 `46357999014` 在本基线建立时仍处于进行中，不纳入成功样本；待最终完成后再补录状态和耗时。

## 6. 证据边界

- 本文件只记录可由 GitHub Actions 元数据核实的事实。
- 本文件不是对本地 Windows/Linux、Docker、独立云主机性能的推断。
- 不以 CI 总耗时代表手机网络性能或真机用户体验。
- 不以历史 572 项 Python 测试通过数推断生产缺陷数。


## 7. T6/T7 第二批：三节点专项仿真与逻辑资源成本样本（2026-11-30）

- Run [46415969819](https://github.com/shua00/rebackmyphone3/actions/runs/46415969819)，commit `a1434af46b103367cfbec2a44e830905b7550010)，完整 Workflow `completed/success`，8/8 Job 成功。
- 三节点专项：Linux Python 3.13.18，45/45 通过；默认报告 discovery 0.016786s、execution 0.008637s、total 0.025437s、process CPU 0.013797s。启用 tracemalloc 后 45/45 通过，total 0.045175s，Python traced heap peak 658,634 bytes。
- 三节点专项：Windows Python 3.13.17，45/45 通过；默认报告 discovery 0.020876s、execution 0.007142s、total 0.028030s、process CPU 0.015625s。启用 tracemalloc 后 45/45 通过，total 0.077538s，Python traced heap peak 685,453 bytes。
- Artifact `app-diagnostic-and-slim-apks`：797,822 bytes。
- 该组样本使用同一提交、同一 45 项专项测试；Linux/Windows Runner、Python 补丁版本不同。tracemalloc 样本开销高于默认样本，不能与默认执行时间直接比较。
- **证据边界：** process CPU 与 tracemalloc 仅是 GitHub Runner 上 Python 测试进程的测量；不是 Android App CPU/RSS/耗电，也不是实际 LAN 网络流量。模型资源计数另见三节点仿真说明。


## 8. T9：52 项三节点分片可靠性专项样本（2026-11-30）

- Run [46418875565](https://github.com/shua00/rebackmyphone3/actions/runs/46418875565)，commit `f2c49bd0240fd3a12cb49fac03b000637c1b6255)，completed/success，8/8 Job 成功；Android unit tests、assembleDebug 和 Artifact upload 均成功。
- Linux Python 3.13.18：52/52；默认 total 0.029778s、execution 0.012611s、process CPU 0.018526s；tracemalloc total 0.066501s、peak 778,373 bytes。
- Windows Python 3.13.17：52/52；默认 total 0.027420s、execution 0.010361s、process CPU 0.015625s；tracemalloc total 0.081494s、peak 805,147 bytes。
- Artifact `app-diagnostic-and-slim-apks`：797,770 bytes。
- 本样本的 Python CPU/heap 指标只代表 GitHub Runner 测试进程；Android 的真实 CPU/RSS/耗电和网络包成本仍不可得。


## 9. T10 接收端 SQLite 分片持久化适配回归（2026-11-30）

- 初始提交 `3acdd3d70773d3cb0396559d7a4f6a094afea8d3` 的 Run `46420173782` Android Build 因测试构造器误用失败；归类 TEST_DEFECT（LAN-TST-006），不属于生产缺陷。
- 修正提交 `a64f93024e79825b87129ae6d951cfa16c6dbe63` 的 Push Run `46420427947` 和 PR Run `46420438178` 均 completed/success；8/8 Job 成功。
- Android `testDebugUnitTest`、`assembleDebug`、APK 变体标记和 Artifact 上传均成功；Artifact `app-diagnostic-and-slim-apks`：797,816 bytes。
- 本次新增 SQLite fragment-session 测试覆盖 Store close/reopen、索引顺序、重复/冲突、32 会话上限、TTL 和 Inbox commit 后临时缓存清理。
- 测试使用 Robolectric/SQLite；不等于真实 OS 强杀、设备断电、TrackingService UDP 端到端或真机网络验收。


## 10. T11 多收件人分片目标状态回归样本（2026-11-30）

- Run [46423138448](https://github.com/shua00/rebackmyphone3/actions/runs/46423138448)，commit `9665e4e24fd28e3dc86c7eba37c3a48701614568`，completed/success，8/8 Job 成功；Artifact `app-diagnostic-and-slim-apks` 为 797,815 bytes。
- Linux Python 3.13.18：53/53；默认 total 0.022198s、execution 0.015296s、process CPU 0.021178s；tracemalloc total 0.093461s、peak 826,425 bytes。
- Windows Python 3.13.17：53/53；默认 total 0.038144s、execution 0.018164s、process CPU 0.015625s；tracemalloc total 0.112834s、peak 853,199 bytes。
- 上述 CPU/heap 为 GitHub Runner 测试进程指标；非 Android 设备资源测量。


## 11. T12 普通消息多收件人隔离回归样本（2026-11-30）

- Run [46423810631](https://github.com/shua00/rebackmyphone3/actions/runs/46423810631)，commit `dae331e099b5805be11094bc73c2ffb9b6b16602`，completed/success，8/8 Job 成功；Artifact `app-diagnostic-and-slim-apks` 为 797,559 bytes。
- Linux Python 3.13.18：54/54；默认 total 0.018860s、execution 0.006669s、process CPU 0.010014s；tracemalloc total 0.036859s、peak 830,055 bytes。
- Windows Python 3.13.17：54/54；默认 total 0.038144s、execution 0.018164s、process CPU 0.015625s；tracemalloc total 0.112834s、peak 853,199 bytes。
- 以上指标是 GitHub Runner Python 测试进程数据，不是 Android 设备资源数据。


## 12. T13 固定收件人快照回归样本（2026-11-30）

- PR Run [46424785348](https://github.com/shua00/rebackmyphone3/actions/runs/46424785348)，提交 `119b4756b20667a4d1687290c6e3fc4477c2adad`，completed/success，8/8 Job 成功；Artifact `app-diagnostic-and-slim-apks` 为 797,881 bytes（SHA-256 `0874cee06853159c15d1e54877533f025487ff870aec462ca11efe45329c4b40`）。
- Linux Python 3.13.18：56/56；discovery 0.023047s、execution 0.044337s、total 0.067404s、process CPU 0.061789s、tracemalloc peak 855,551 bytes。
- Windows Python 3.13.17：56/56；discovery 0.046988s、execution 0.044414s、total 0.100321s、process CPU 0.062500s、tracemalloc peak 882,229 bytes。
- 两个平台均 0 failed、0 skipped；数据来自 GitHub Runner Python 测试进程，不是 Android 设备 CPU/RSS/耗电，也不是实际网络字节或广播次数。
- Run 总墙钟时间、Job 独立时长和排队时间仍按本文件第 1—3 节的采集限制解释；不得由专项测试时间推断整条 CI 耗时。


## 13. T14 有界首次发现窗口回归样本（2026-11-30）

- Push Run [46432572545](https://github.com/shua00/rebackmyphone3/actions/runs/46432572545) 与 PR Run [46432588638](https://github.com/shua00/rebackmyphone3/actions/runs/46432588638) 均 completed/success，8/8 Job 成功；Android `testDebugUnitTest`、`assembleDebug`、APK 标记和 Artifact 上传成功。
- PR Artifact `app-diagnostic-and-slim-apks`：797,827 bytes，SHA-256 `447bae2240ddb2086797f8421ebca92138b42065051e3108b34d4f631fc4faae`；Push Artifact 797,798 bytes，SHA-256 `4c67a3c46c7c7b901399bd346d3eb137417d6219c114886734d3bc1beb358cbb`。
- Linux Python 3.13.18：57/57；discovery 0.004371s、execution 0.008500s、total 0.012881s、process CPU 0.011930s；memory profiling 未启用。
- Windows Python 3.13.17：57/57；discovery 0.023279s、execution 0.020301s、total 0.043599s、process CPU 0.046875s；memory profiling 未启用。
- 两个平台均 0 failed、0 skipped；这些是 GitHub Runner Python 测试进程指标，不是 Android 设备 CPU/RSS/耗电，也不是实际网络字节或广播次数。

## 14. T15 路由准入事务回滚回归样本（2026-11-30）

- Push Run [46434952057](https://github.com/shua00/rebackmyphone3/actions/runs/46434952057) 与 PR Run [46434965796](https://github.com/shua00/rebackmyphone3/actions/runs/46434965796) 均 completed/success，8/8 Job 成功；Linux/Windows 三节点 57/57，Android `testDebugUnitTest` 与 `assembleDebug` 成功。
- PR Artifact `app-diagnostic-and-slim-apks`：797,580 bytes，SHA-256 `736543574cede5fc3b6a2cfc8252f1856a309536bd5331306c34cbd412cbd3be`；Push Artifact 797,584 bytes，SHA-256 `8018b03d5165048c556d94c560b9ff0a8bd1c7b1fc2a694320228f7df153d880`。
- 本批 Python 三节点专项未增加场景，仍为 57/57；T15 新增的是 Android SQLite/Robolectric 事务故障注入测试，不把它混算成 Python 专项测试数量。
- CPU/内存指标没有新增设备级测量；APK/CI 成功不代表 Android 真机网络验收。


## 15. T16 与 T1—T16 系统回归样本（2026-11-30）

- T16 测试提交 `0bd146ef0f676effe059c1874840952ef06d462d` 对应 Push Run [46437440435](https://github.com/shua00/rebackmyphone3/actions/runs/46437440435)，8/8 Jobs 成功；Linux/Windows 三节点专项均 57/57，Android `testDebugUnitTest`、`assembleDebug`、APK 标记及上传成功。
- 阶段文档提交 `3b557fcd04ae29377c2b832a1ee09c4cbcec6d95` 对应 Run [46443766460](https://github.com/shua00/rebackmyphone3/actions/runs/46443766460)，8/8 Jobs 成功；完整 Python 验证 606 项通过，Android Build 与 Artifact 上传成功。
- 最新 Artifact `app-diagnostic-and-slim-apks`：797,823 bytes。
- 606 项完整 Python 测试包含 LAN P2P、Rescue2 等独立测试集合；不得把 606 项全部计为 LAN P2P 三节点专项。LAN P2P 专项固定为 57 项。
- T16 没有新增 Python 三节点场景；仅补充普通消息 ACK 有界发现窗口的 Android SQLite/Robolectric 测试。
- 本次没有新增 Runner CPU/内存采样，也没有 Android 设备级 CPU、RSS、电量或网络字节遥测；这些指标继续标记为不可得。
