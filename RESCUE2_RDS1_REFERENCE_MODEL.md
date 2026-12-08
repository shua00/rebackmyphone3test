# Rescue2 RDS-1 参考模型与仿真试点实施记录

状态：首轮场景建设已收敛；C01—C13 场景记录、Python 参考模型与 Android Robolectric/SQLite 适配器测试已形成；C02 代码级缺陷已修复并通过自动化 CI。当前停止无边界扩展，转入试点总结、缺陷台账核对与多轮回归；逐项归因见 [RDS 缺陷台账](docs/RESCUE2_RDS_DEFECT_LEDGER.md)  
日期：2026-11-30  
关联契约：[RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md](docs/RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md)  
关联决策建议：[RESCUE2_RDS0_OPEN_DECISIONS.md](docs/RESCUE2_RDS0_OPEN_DECISIONS.md)

## 1. 本轮实现

- 参考模型：`tools/rescue2_diagnostic_simulator.py`
- JSONL fixtures：`tests/fixtures/rescue2_rds/rds1_initial.jsonl`
- 单元测试：`tests/test_rescue2_diagnostic_simulator.py`
- CI：`.github/workflows/build.yml` 新增独立 Linux/Windows 矩阵 Job。

首轮覆盖两个确定性 vertical slice：
1. 批次 Outbox：发送成功、markDelivered 前崩溃、重启后重发；接收端按 eventId 去重。预期两次 transport send、一个唯一 inbox event、最终 outbox 无 pending。
2. Consent：任务注册、批准、在 expiresAt 边界读取；EXPIRED 是查询推导状态，持久化记录仍是原状态。

Fixture validator 检查版本、字段集合、scenarioId、seed、逻辑时钟起点、事件序号连续性、atMs 单调性和事件类型；未知事件拒绝，不静默忽略。

## 2. 当前模型边界

本轮模型是单进程、单 Store 实例的确定性参考模型，不是完整 Android 状态机模拟器。它没有模拟：
- 管理员签名、密钥信任、设备身份和网络 Transport；
- SharedPreferences/SQLite 的真实并发和故障语义；
- 多实例/多进程读改写竞态；
- Adapter 原子 claim、lease 或目标状态（这些仍待决策）；
- Probe worker 真实线程调度、interrupt 忽略、系统资源；
- Android 真实历史数据库与应用生命周期。

模型的 PROCESS_CRASH/PROCESS_RESTART 只验证已建模持久化状态和外部发送记录在模拟重启后保留；不是进程/磁盘故障注入的生产适配器测试。

## 3. 归因规则

- 当前模型已覆盖的已定义行为与生产组件不一致：先复核 fixture 和映射，再判断模型/测试/生产归因。
- 推荐目标语义与当前实现不同：标记 `EXPECTED_GAP`，不得自动登记为 `PRODUCTION_DEFECT`。
- 当前模型未覆盖的状态或组件：标记 `NOT_MODELED`，不做通过/失败推断。
- 本轮固定 seed 字段已纳入 fixture schema；首批场景为确定性事件序列，暂未使用随机调度器。

## 4. 测试与 CI 证据

- 本地执行结果：尚未在当前提交记录中建立；以 Linux/Windows 独立 CI Job 的实际 Run 结果为准。
- 新增 Job 名称：`Validate Rescue2 diagnostic reference model (ubuntu-latest/windows-latest)`。
- CI 执行 `py_compile` 和统一报告入口 `tools/run_unittest_report.py`，只运行 RDS-1 专项测试集合。
- CI 成功只证明参考模型/fixture 测试在对应 Runner 上通过，不证明 Android 生产组件、远程诊断 Transport、DPAPI 或真机行为。

## 5. 试点阶段收敛与当前工作顺序

原始首轮计划中的 Replay/Consent、Store 并发、Probe worker、取消/完成、历史保存等场景，已在后续章节与 C01—C13 记录中逐步实现或映射到 Android Robolectric/SQLite 适配器测试。该计划保留为历史记录，不再作为当前待办。

当前工作顺序：
1. 完成 C01—C13 场景与生产缺陷台账的逐项证据核对，区分 `PRODUCTION_DEFECT`、`TEST_DEFECT`、`MODEL_DEFECT`、`ENVIRONMENT_FAILURE`、`EXPECTED_GAP` 与 `NOT_MODELED`。
2. 对本轮发现且决定修复的生产缺陷做集中修复审查，执行完整 Android/Python/跨平台回归；不为追求覆盖数字而继续扩建模型。
3. 形成试点总结、复用指南和未验证风险清单。
4. 完成后继续封存远程诊断；恢复 Transport 或真机验收必须另行取得明确授权。

远程 Transport 未接通；未恢复远程诊断开发；真机验收未启动；旧版 `pull_logs_multi()` 未修改。


## 6. 首轮 CI 结果与导入路径修正

- 初始完整 Python 回归 Run `46362525182`（Push）与 `46362531160`（PR）失败；专项 RDS-1 Linux/Windows Job 均成功，但完整 `unittest discover -s tests` 无法从仓库根目录导入位于 `tools/` 的模型模块。
- 根因：测试依赖专项报告入口把 `tools/` 加入 `sys.path` 的运行环境；完整项目发现入口没有该隐含条件。归类为 `TEST_DEFECT`，不是生产代码缺陷。
- 修正提交：`04f228ebfcd449652fed3c1f3172603f34a8a2f2`，测试显式将仓库内 `tools/` 目录加入模块搜索路径。
- 修正后的 Push Run [46362661365](https://github.com/shua00/rebackmyphone3/actions/runs/46362661365) 已 `completed/success`：完整 Python 回归、RDS-1 Linux/Windows 专项 Job、LAN 三节点 Linux/Windows Job、Windows Socket Binding 全部成功；Android Build 因本次 Push 不涉及 Android 文件而按 path gate 跳过。
- 同一 SHA 的 PR Run [46362669789](https://github.com/shua00/rebackmyphone3/actions/runs/46362669789) 在本记录更新时仍在执行 Android Build；因此 PR 完整 Workflow 尚未最终验收。
- 以上只证明 Python 模型/测试和当前 CI 门禁通过；不证明 Android 诊断组件、远程 Transport、DPAPI 或真机行为通过。


### 同一修正提交的 PR 完整 CI 最终验收

- PR Run [46362669789](https://github.com/shua00/rebackmyphone3/actions/runs/46362669789)，head SHA `04f228ebfcd449652fed3c1f3172603f34a8a2f2`，最终 `completed/success`。
- Linux 完整 Python 回归 `577 tests`，`OK (skipped=1)`；新增 RDS-1 专项 Linux/Windows Job 均成功。
- LAN 三节点仿真 Linux/Windows、Windows Socket Binding、Android Build Job 均成功；Android Build 执行 `testDebugUnitTest assembleDebug` 与 `assembleRelease -PincludeDiagnostics=false`，APK 变体标记和 Artifact 上传成功。
- Push Run [46362661365](https://github.com/shua00/rebackmyphone3/actions/runs/46362661365) 同样 `completed/success`；其 Android Build 按 Push path gate 跳过。两种触发路径的结果需分别理解。
- 该 CI 证明代码编译、自动化测试和 APK 构建成功；不代表 Android 真机验收、DPAPI 实测、Probe 真实运行或远程 Transport 端到端通过。


## 7. RDS-C02 Replay/Consent 失败窗口场景

- 新增事件：`REPLAY_CONSUME`、`CONSENT_REGISTER`，模型分别记录 taskId/nonce ledger 与 PENDING consent row。
- 新增 fixture：`RDS-C02-replay-consumed-consent-register-fails`。模拟 Replay 消费成功、Consent 持久化失败、进程重启、同一任务重投。
- 预期可观察结果：Consent task row 不存在；Replay task/nonce key 仍存在；重投结果为 `REPLAY_REJECTED`。这忠实表达当前两个持久化 Store 分离时的失败窗口，不是对推荐单库事务目标的模拟。
- 新增测试验证上述状态组合。当前仍是单进程抽象模型；不模拟 SharedPreferences 的真实跨实例竞态，也不证明 Android 实际存储故障已发生。
- 最新场景代码提交：`5b742e87f0d29089dd03a6a6f000aa14ba63fa69`；fixture 提交：`977008d7b5a173db92b7fd86c86d2d524849b9ee`；测试提交：`b27874056a127fdbcdb2b3afd04bdf5243ce0009`。
- Push Run [46363034974](https://github.com/shua00/rebackmyphone3/actions/runs/46363034974) 已 `completed/success`：Linux 完整 Python 回归 578 tests、1 skipped；RDS-1 专项 Linux/Windows Job、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功。Push Android Build 按 path gate 跳过。
- 同一 SHA 的 PR Run [46363040863](https://github.com/shua00/rebackmyphone3/actions/runs/46363040863) 在本节记录时其 Android Build 仍在执行；待完成后补记最终状态。


### RDS-C02 的 PR 完整 CI 最终验收

- PR Run [46363040863](https://github.com/shua00/rebackmyphone3/actions/runs/46363040863) 对应 `b27874056a127fdbcdb2b3afd04bdf5243ce0009`，最终 `completed/success`。
- Linux 完整 Python 回归、RDS-1 专项 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功；Android Build 的 debug unit tests、debug APK、slim release build、APK artifact 上传均成功。
- 该结果关闭了前一节记录的 PR Build pending 状态；不构成真机或远程诊断验收。

## 8. RDS-C01 并发执行检查交错场景

- 新增事件：`ADAPTER_CHECK_APPROVED`、`PROBE_START`、`PROBE_FINISH`、`HISTORY_SAVE`、`TASK_MARK_COMPLETED`。
- 新增 fixture：`RDS-C01-two-adapters-pass-approved-check-before-completion`。通过确定性事件交错表达两个 Adapter 都先通过 APPROVED 检查，然后分别启动 Probe，之后才竞争报告保存/完成状态。
- 该场景的目标是验证当前代码结构允许“两个调用都越过状态检查后再执行”的 interleaving；它不是 JVM 真线程/屏障测试，不能单独作为实际并发竞态已在 Android 运行时复现的证据。
- 预期模型输出：Probe starts=2；History save attempts=2；同 runId、同内容时唯一历史记录=1；Consent 完成转换仅一个成功，第二个失败。
- 当前代码提交：`e290ab0214764b85cacec1bed61e708cab75afa6`；fixture 提交：`1eaafc8b77ec332c78c92c6fdd6c760e65379bcd`；测试提交：`e7b1f9453303cce5136e5e1984b115072c518e01`。
- 该场景的 Push/PR CI 正在运行，完成后补记结果；在此之前不宣称 C01 测试通过。


### RDS-C01 Push CI 结果

- C01 代码/fixture/测试提交 `e7b1f9453303cce5136e5e1984b115072c518e01` 对应 Push Run [46363336470](https://github.com/shua00/rebackmyphone3/actions/runs/46363336470)，最终 `completed/success`。
- Linux 完整 Python 回归 579 tests，1 skipped；RDS-1 专项 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功。
- Push Android Build 按 path gate 跳过；同提交 PR Run [46363343021](https://github.com/shua00/rebackmyphone3/actions/runs/46363343021) 的 Android Build 在本记录时仍在执行。
- 579 项通过仅表示模型和现有 Python 自动化回归成功；C01 是确定性交错抽象，不等同于真实 Android 多线程竞态测试。

## 9. RDS-C04 Probe 超时/取消后忽略中断

### 9.1 生产实现核查

以 C04 修复前源码快照 `5af02871acd04a77ebc041c812ea43396f95355b` 作为风险发现基线；当前实现以本节后续修复记录为准：

- 修复前，`DiagnosticExecutor.runOne()` 为每个 Probe 创建独立 `FutureTask` 和 daemon `Thread`，超时/取消后调用 `task.cancel(true)` 即返回，没有等待 worker 退出；忽略中断的 worker 可与后续 Probe 重叠。
- 修复后增加进程级单 worker 槽位（Semaphore）。只有实际 worker 退出后才释放槽位；若槽位仍被占用，后续 Probe 不创建新线程，返回 `SKIPPED / WORKER_BUSY`。
- 这不是强制终止机制，也不是线程池队列：一个永久忽略中断的 worker 会占住唯一槽位，直到进程退出或该 worker 自行结束；此期间后续 Probe fail-closed 跳过。

### 9.2 C04 参考模型场景

- 新增事件：`PROBE_WORKER_START`、`PROBE_CALL_RETURN`、`PROBE_WORKER_INTERRUPT`、`PROBE_WORKER_EXIT`、`EXECUTOR_RETURN`。
- Fixture：`RDS-C04-timeout-worker-ignores-interrupt`。
- 场景模拟两个 Probe worker 启动、调用方分别收到 TIMEOUT/CANCELLED、中断被忽略；第一个 worker 退出后仍有一个活动 worker，第二个随后独立退出。
- 模型快照分别记录调用方返回时仍存活的 daemon worker 数，以及最终 worker 数。预期第一次 executor 返回时仍有 2 个活动 worker，之后依次降为 1 和 0。
- **该 fixture 是修复前的历史风险模型**，用于保留“超时 worker 与后续 worker 重叠”的旧行为；引入单 worker 槽位后，它不再描述当前生产实现。
- 本模型把“调用方返回”和“worker 退出”建模为独立事件；不模拟 JVM 调度、真实 Thread interrupt 标志或 Android 资源占用。

### 9.3 归因与后续验证

- C04 原始测试与参考模型确认了修复前的生产风险：Probe 忽略 interrupt 时，调用方已返回 TIMEOUT，但 worker 仍存活，下一 Probe 会重叠启动。
- 修复后 Java 回归测试 `nextProbeIsSkippedWhileTimedOutProbeWorkerIsStillRunning()` 验证：第一 Probe 超时后仍活动，第二 Probe 必须是 `SKIPPED`、failureCode=`WORKER_BUSY`，且第二 Probe 的 execute 不得进入。
- 生产修复提交 `0a6c43b8888ea35ff931f54bc5f0efdffebfe2ce`：进程级最多一个 Probe worker；worker 实际退出后释放槽位。它限制线程累积，不代表可强制杀死忽略中断的 Probe。

### RDS-C04 CI 最终验收补记

- 原始 worker 生命周期测试提交 `88c863df686bfd528cfcc79bec0d0025f699b19e` 的 Push Run [46367118728](https://github.com/shua00/rebackmyphone3/actions/runs/46367118728) 与 PR Run [46367123753](https://github.com/shua00/rebackmyphone3/actions/runs/46367123753) 均成功。
- 单 worker 槽位修复提交 `0a6c43b8888ea35ff931f54bc5f0efdffebfe2ce` 的 Push Run [46384503375](https://github.com/shua00/rebackmyphone3/actions/runs/46384503375) 与 PR Run [46384516314](https://github.com/shua00/rebackmyphone3/actions/runs/46384516314) 均最终 `completed/success`，Android Build 与所有 Python/跨平台专项均成功。
- 因此 C04 Python 模型、Linux/Windows 专项、Java/Robolectric 屏障测试和 Android Build 均有 CI 成功证据；仍不等于真实 Android 设备运行时或长期负载验收。

## 10. RDS-C03 ReplayStore / ConsentStore 跨实例读改写交错

### 10.1 生产实现核查

- 初始实现中，`DiagnosticTaskReplayStore.acceptOnce()` 与 `DiagnosticTaskConsentStore.registerPending()` 虽声明为 `synchronized`，但锁对象是各自 Store 实例；不同实例不共享 monitor。
- 两个 Store 构造函数从 Application Context 获取同名 SharedPreferences，因此独立实例共享同一底层偏好文件。
- ReplayStore 的 `getAll()`、逐项检查、容量判断与最终 `Editor.commit()` 是多个独立操作；ConsentStore 的 `getString()`/`getAll()` 检查与最终 `Editor.commit()` 同样不是跨实例原子 compare-and-set。
- SharedPreferences 单次 Editor commit 的持久化不等于前置读、检查、后置写构成一个原子事务。
- 修复后，ReplayStore 与 ConsentStore 分别增加静态进程级锁，将各自完整的读—检查—写流程串行化；ConsentStore 的注册、批准、取消、Claim 和终态转换共享同一个进程锁。

### 10.2 C03 确定性交错模型

- 新增事件：`REPLAY_INSTANCE_READ`、`REPLAY_INSTANCE_COMMIT`、`CONSENT_INSTANCE_READ`、`CONSENT_INSTANCE_COMMIT`。
- Fixture：`RDS-C03-two-store-instances-stale-read-then-commit`。
- Replay A/B 两实例先后读取共享存储，均观察到 taskId/nonce 未出现；随后分别提交，模型记录两个实例调用均返回 ACCEPTED。
- Consent A/B 两实例均观察到 task row 不存在；随后分别提交 PENDING，模型记录两个实例调用均返回 ACCEPTED，最终共享存储只有一条 task row。
- 该模型突出“两个调用都可能报告成功”与“最终存储只有一个同键记录”的区别。它不是实际 SharedPreferences 线程竞态复现，不证明真实运行中每次都会发生。

### 10.3 归因与后续验证

- C03 的旧 JSONL fixture 保留为“修复前 stale-read 行为”基线，表达两个实例可能都报告 ACCEPTED；它不再代表当前生产实现。
- Android/Robolectric 适配器测试现使用两个独立 Store 实例、共享 SharedPreferences 和有界读屏障：无共享锁时两个调用会取得相同旧快照；有进程锁时第一个事务提交后第二个才读取，最终必须恰有一个调用成功。
- Replay 测试断言仅一组 task/nonce ledger entry；Consent 测试断言仅一个 PENDING 注册。屏障等待有超时，避免正确的全局锁把测试永久阻塞。
- 当前生产修复明确支持范围为同一 Android 进程内多个 Store 实例；不声称跨进程原子性。若未来组件运行在独立 Android 进程，必须改用 SQLite 条件更新/事务或其他跨进程原子机制。
- 生产修复提交 `2fe315057f97f05710b8186645412d2abb0cfd52`，测试加固提交 `3c26e39fa7e5b793b6a6829ace298ea3c0cd7f95`。
### RDS-C03 CI 结果

- 模型提交 `732681db4870a8400617a138f2bc4cae95195177` 的 Push Run [46368384133](https://github.com/shua00/rebackmyphone3/actions/runs/46368384133) 与 PR Run [46368392141](https://github.com/shua00/rebackmyphone3/actions/runs/46368392141) 均成功。
- Fixture 提交 `8b7ae5b3e8a4d56fa7dad9825a1d2635ff9ad42b` 的 Push Run [46368426272](https://github.com/shua00/rebackmyphone3/actions/runs/46368426272) 与 PR Run [46368434246](https://github.com/shua00/rebackmyphone3/actions/runs/46368434246) 均成功。
- 测试提交 `e2dcec6cc592c583c5cfa87b7fca9779d7bdc1f2` 的 Push Run [46368458652](https://github.com/shua00/rebackmyphone3/actions/runs/46368458652) 与 PR Run [46368465904](https://github.com/shua00/rebackmyphone3/actions/runs/46368465904) 均成功，PR Build 成功。
- 以上旧模型 CI 证明了修复前 stale-read 轨迹可被重复表达；修复后的 Robolectric 适配器测试另有完整 CI 证据：提交 `2fe315057f97` 的 Push Run [46383626140](https://github.com/shua00/rebackmyphone3/actions/runs/46383626140) 与 PR Run [46383636857](https://github.com/shua00/rebackmyphone3/actions/runs/46383636857) 均成功；测试加固提交 `3c26e39fa7e5` 的 Push Run [46384086557](https://github.com/shua00/rebackmyphone3/actions/runs/46384086557) 与 PR Run [46384095754](https://github.com/shua00/rebackmyphone3/actions/runs/46384095754) 均成功，包含 Android Build。
- 证据边界：CI 证明同进程多 Store 实例的适配器回归测试通过，不证明跨 Android 进程 SharedPreferences 事务或真机厂商实现行为。

## 11. RDS-C05 取消与完成的跨实例提交顺序

- 新增事件：`CONSENT_TRANSITION_READ`、`CONSENT_TRANSITION_COMMIT`，把状态检查与状态写入分成两个可交错事件。
- Fixture：`RDS-C05-cancel-complete-commit-order-wins`。两个任务分别模拟 CANCELLED 先提交/COMPLETED 后提交，以及 COMPLETED 先提交/CANCELLED 后提交。
- 两个独立实例都先读取 APPROVED，因此该模型允许两个操作都根据旧快照返回 ACCEPTED；最终状态由最后一次持久化提交覆盖决定。
- 测试断言任务 A 最终 COMPLETED、任务 B 最终 CANCELLED，并验证两个顺序中两次调用都可能报告成功。
- **该模型是修复前无共享锁读改写行为的历史基线**，不是当前同进程生产实现。当前 ConsentStore 的批准、取消、Claim、完成和失败转换由同一个进程级锁线性化；先取得锁并成功提交的转换获胜。
- C05 Android/Robolectric 适配器已验证同一 APPROVED 任务只有一个并发 Adapter 调用进入 Probe；状态转换仍不提供跨 Android 进程原子性。
## 12. RDS-C07 接收端 Inbox 持久化失败与重复投递

### 12.1 生产实现核查

- `DiagnosticBatchCoordinator.receive()` 先校验 batch、participant 与时间边界，再调用 `Store.acceptIncoming()`；只有该调用正常返回后，才返回 ACCEPTED 或 DUPLICATE。存储异常不会被吞掉，调用方会观察到失败。
- `DiagnosticBatchLocalStore.acceptIncoming()` 通过 SQLite 事务插入 inbox row；成功后才 `setTransactionSuccessful()`，并在 finally 中 `endTransaction()`。
- 新 inbox row 的 eventId 是主键；重复 eventId 通过 `CONFLICT_IGNORE` 返回 false，对应 DUPLICATE。接收端数据由 `received()` 查询暴露，因此正常路径是先持久化、再供聚合读取。
- 现有 Coordinator 测试覆盖成功接收后重复投递返回 DUPLICATE；原有 LocalStore 测试覆盖重复事件幂等，但此前没有直接注入 inbox INSERT 失败的回滚测试。

### 12.2 C10 模型与生产适配器测试

- 新增事件 `RECEIVE_EVENT`，明确区分接收尝试、inbox 持久化失败、首次成功持久化与已持久化 eventId 的重复投递。
- Fixture：`RDS-C07-inbox-persistence-failure-retry-deduplicates`。同一 eventId 的三次接收依次为：存储失败（无 inbox row、不可暴露）、重试成功（持久化并接受）、再次投递（识别重复）；唯一 inbox 记录数最终为 1。
- 新增 Python 测试断言失败、成功、重复三种结果和最终唯一记录数。
- 新增 Robolectric/SQLite 适配器测试 `inboxInsertFailureRollsBackAndRetryIsDeduplicated()`：用 SQLite BEFORE INSERT trigger 注入 `RAISE(ABORT)`，断言异常向上传递、失败事务没有 inbox row；移除 trigger 后同一 envelope 重试成功，再次提交返回 false，最终只查询到一条 inbox row。该测试所在提交 `032192ef487b5cc14acaaf94b3bd61003f2d3138` 的 Push Run [46369984937](https://github.com/shua00/rebackmyphone3/actions/runs/46369984937) 与 PR Run [46369991278](https://github.com/shua00/rebackmyphone3/actions/runs/46369991278) 均最终 `completed/success`，Android Build 与 Python/跨平台专项均成功。

### 12.3 证据边界与后续风险

- C10 直接验证 SQLite 插入失败时的事务回滚与重试去重；不覆盖磁盘设备故障、SQLite commit 返回不确定、进程在 commit 临界点被杀或真实网络 Transport。
- 若数据库事务已经提交但调用方在收到成功结果前崩溃，重投应由 eventId 主键识别为 DUPLICATE；这是 SQLite 持久化与接收去重设计的预期恢复路径，仍需独立 crash-window 适配器测试时再补。
- 当前 Transport 仍是接口注入点，没有真实网络实现；C10 不代表远程诊断回传链路已接通。
- 本轮未修改 Android 生产代码、旧版 `pull_logs_multi()` 或远程诊断封存状态；未启动真机验收。
## 13. RDS-C10 报告保存成功、markCompleted 失败

### 13.1 生产实现核查

- `DiagnosticTaskRunAdapter.execute()` 的顺序为：检查信任与 APPROVED → 执行 Probe → `DiagnosticRunRecorder.executeAndRecord()` 持久化报告 → `consentStore.markCompleted()`。
- `DiagnosticRunHistoryStore.save()` 使用独立 SQLite 事务保存报告；Consent 状态由独立 SharedPreferences 管理，两者不是同一事务。
- 若 `markCompleted()` 返回 false，Adapter 抛出 `IllegalStateException("Diagnostic report saved but consent state could not be completed")`；已保存的历史报告不会自动回滚。

### 13.2 C10 模型与 Robolectric 验证

- Fixture：`RDS-C10-report-saved-mark-completed-fails`。任务先 APPROVED，Probe 执行期间状态被取消；Probe 仍完成并保存报告，随后 markCompleted 因当前状态已是 CANCELLED 而失败。
- Python 模型测试断言历史记录数为 1、最终 Consent 状态为 CANCELLED、完成转换结果为 `COMPLETION_REJECTED`。
- 为测试注入自定义只读 Probe，新增包内测试 seam `executeWithProbes()`；公开生产入口仍固定使用 `DiagnosticProbeCatalog.localReadOnlyTests(context)`，没有改变正常生产 Probe 目录或执行顺序。
- Robolectric 测试 `reportRemainsSavedWhenMarkCompletedFailsAfterConsentChangesDuringProbe()` 在 Probe 内确定性取消 Consent，随后断言 Adapter 抛出“report saved”异常、HistoryStore 中报告仍存在、Consent 最终为 CANCELLED。

### 13.3 证据边界

- 该测试证明当前两个持久化步骤不是原子事务，并验证报告保存后状态提交失败的可观察结果；它不模拟 SharedPreferences 磁盘写失败或进程恰在两步之间崩溃。
- 是否需要 outbox/reconciliation 状态或可恢复完成提交属于 OPEN_DECISION；本轮没有擅自改变状态机、自动补偿或删除已保存报告。
### C07 / C10 首轮 CI 证据

- 修正 C07 fixture 选择器与 eventId 后，提交 `f4178320ec51a376347a410ec9f7dca59fbc84f8` 的 Push Run [46371180145](https://github.com/shua00/rebackmyphone3/actions/runs/46371180145) `completed/success`：完整 Python 回归、RDS-1 Linux/Windows 专项、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功。Android Build 按 Push path gate 跳过。
- 同 SHA PR Run [46371189478](https://github.com/shua00/rebackmyphone3/actions/runs/46371189478) 的 Python/跨平台任务均成功，Android Build 在本记录时仍 `in_progress`，待最终验收。
- 此前因 C07 测试误选了 C10 fixture 而失败的 Run 属测试选择器/fixture 编号映射错误；已修正，不是生产代码缺陷。
### C10 自动化验证结果

- 包含 C07/C10 Python 模型、C10 Robolectric Adapter 测试、C07 SQLite/Robolectric 测试的代码提交 `f4178320ec51a376347a410ec9f7dca59fbc84f8`：Push Run [46371180145](https://github.com/shua00/rebackmyphone3/actions/runs/46371180145) 与 PR Run [46371189478](https://github.com/shua00/rebackmyphone3/actions/runs/46371189478) 均最终 `completed/success`。
- PR Run 包含 Android Build，故新增包内 Probe 注入 seam、Adapter C10 测试、SQLite C07 测试均经过 `testDebugUnitTest` 编译/执行门禁；Push Run 的 Android Build 按 path gate 跳过。
- 文档更新提交 `f648022ceea0976cace0d7efeedcea220fb20d87` 的 PR Run [46371356765](https://github.com/shua00/rebackmyphone3/actions/runs/46371356765) 在本记录时仍在执行；代码测试提交的 PR 已成功，不受后续纯文档 Run 状态影响。

## 14. RDS-C08 任务有效期边界（左闭右开）

- RDS-0 契约要求验证 `now=createdAt`、`expiresAt-1`、`expiresAt`，并确认左闭右开语义。
- Python 参考模型新增 `TASK_VERIFY` 事件，按 `createdAtMs <= now < expiresAtMs` 给出验证结果；fixture 同时覆盖 createdAt 前一毫秒、createdAt、expiresAt 前一毫秒、expiresAt。
- 新增 fixture：`RDS-C08-task-expiry-left-closed-right-open`。预期顺序为 REJECTED、ACCEPTED、ACCEPTED、REJECTED。
- Android Robolectric `DiagnosticTaskVerifierTest` 使用真实签名/信任验证路径补充 createdAt、expiresAt-1、createdAt-1、expiresAt 四个边界断言；没有修改生产验证逻辑。
- 证据边界：Python fixture 是参考模型；Robolectric 测试验证 Android verifier 的有效期判定，不代表真实设备时钟漂移、签名密钥保护或远程任务链路通过。
- 本轮未修改远程诊断封存状态、旧版 `pull_logs_multi()` 或真机验收状态。

## 15. RDS-C09 容量边界与满载策略（Android 适配器补测）

- Replay ledger 的容量单位是有效 key entry，不是 task 数；每个新任务同时写入 task key 和 nonce key，因此 admission 必须保证 activeEntries + 2 <= 1024。源码复核发现原判断只检查 activeEntries >= 1024，在 1023 个现存条目时仍会写入两个条目，导致超过上限。该项按 PRODUCTION_DEFECT 处理：将容量判断改为预留两个槽位，并用 1022/1023 边界验证 1024 正好可满、超出则 fail-closed。
- Consent：64 个 PENDING/APPROVED 活跃任务上限；256 个未过期保留任务记录上限。达到上限后拒绝新注册，不淘汰终态记录。Robolectric 测试直接预置 SharedPreferences 状态，分别验证第 65 个活动任务和第 257 条保留记录被拒绝。
- Outbox：128 条未投递报告达到上限后拒绝新报告；未投递记录不因普通保留清理或容量压力被淘汰。既有 pendingOutboundIsNeverEvictedAndFullQueueFailsExplicitly() 已验证拒绝与数量保持。
- Inbox：512 条上限；第 513 条插入时按 created_at_ms ASC, sequence_no ASC 淘汰最旧 inbox 行。新增 SQLite/Robolectric 测试验证数量仍为 512 且最小时间戳前移一条。
- History：100 条上限；第 101 条保存后保留最新 100 条，淘汰最旧记录。新增 SQLite/Robolectric 测试验证首尾保留边界。
- Python 参考模型新增 CAPACITY_SEED 预置事件，并通过七条共享 JSONL C09 fixture 覆盖 Replay 两侧边界、Consent 两种满载拒绝、Outbox 满载拒绝、Inbox 最旧淘汰、History 最旧淘汰；Android Robolectric/SQLite 适配器测试分别验证真实 Store 行为。
- 证据边界：这些测试使用 Robolectric/SQLite/SharedPreferences，不代表厂商 ROM、真实进程崩溃或多进程并发行为；不改变远程诊断封存状态，不触发真机验收。

### C09 Python 参考模型与跨平台 CI 最终验收

- `tools/rescue2_diagnostic_simulator.py` 新增 `CAPACITY_SEED`，用于在确定性场景中预置指定存储容量；模型同时显式执行 Replay 双 entry admission、Consent 活跃/保留容量、Outbox 满载拒绝、Inbox 最旧淘汰和 History 最新 100 条保留策略。
- 新增七条 JSONL fixtures：`RDS-C09-replay-exact-fit`、`RDS-C09-replay-overflow`、`RDS-C09-consent-active-full`、`RDS-C09-consent-retained-full`、`RDS-C09-outbox-full`、`RDS-C09-inbox-full-evicts-oldest`、`RDS-C09-history-full-keeps-newest`。Python 测试逐项断言拒绝/接受结果、最终计数及被淘汰/保留对象。
- 模型提交 `47c010fd736ad1bbe44e38fdf8617a65242ebd46` 的 Push Run `46374661132` 与 PR Run `46374667475` 均 `completed/success`；完整 Python 回归、RDS-1 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功，PR Build APK 与 Artifact 上传也成功。
- Android 适配器边界测试和 Replay 修复在前一提交 `be31e53e56d705dae1b6540fb369f90617ead273` 的 PR Run `46373703503` 已通过 `testDebugUnitTest`、Debug/Release APK 构建和 Artifact 上传。相同 SHA 的 Push Run `46373696133` 因 Maven Central HTTP 429 失败，归类 `ENVIRONMENT_FAILURE`；不能覆盖同 SHA PR 成功证据。
- 因此 C09 的参考模型/JSONL 与 Android Robolectric/SQLite 适配器两层验证均已有成功 CI 证据。此结论只针对仿真与自动化测试，不代表真机验收、真实网络或远程诊断链路通过。
## 16. RDS-C11 进程重启后的 Replay / Inbox 持久化去重

- Replay fixture `RDS-C11-replay-persists-across-restart`：同一 taskId/nonce 首次消费成功；模拟进程崩溃与重启后再次消费必须返回 REPLAY_REJECTED，task 与 nonce 两条 ledger entry 均仍存在。
- Inbox fixture `RDS-C11-inbox-deduplicates-after-restart`：同一 eventId 首次持久化返回 RECEIVE_ACCEPTED_DURABLE；进程重启后再次接收返回 RECEIVE_DUPLICATE，最终仍只有一条 inbox row。
- Android Replay 适配器由现有 `persistsTaskAndNonceReplayProtectionAndPrunesExpiredEntries()` 覆盖：新建 Store 实例后，同 taskId 与同 nonce 均拒绝；Inbox 新增 SQLite/Robolectric 测试，关闭并重新创建 `DiagnosticBatchLocalStore` 后验证同 eventId 仍被拒绝且原 row 可读。
- 证据边界：Store 实例重建/Robolectric 模拟持久化对象重建，不等同于真实 Android 进程被系统杀死、设备重启、厂商存储损坏或多进程并发。

## 15. RDS-C12 SQLite 清理时钟边界

- 生产适配器核查确认：`DiagnosticBatchLocalStore` 使用 `created_at_ms < now - 14 days` 清理 Inbox 与已投递 Outbox；未投递 Outbox 不参与过期清理。`DiagnosticRunHistoryStore` 使用 `started_at_ms < now - 30 days` 清理历史。
- 两个 Store 原先在清理路径直接调用 `System.currentTimeMillis()`，无法由测试固定时间；现增加包内 `TimeSource` 注入构造器，公开默认构造器仍使用系统墙钟，产品默认行为不变。
- 新增 Robolectric/SQLite 确定性边界测试：cutoff-1 应删除，cutoff 精确相等应保留，cutoff+1 应保留；Batch 同时验证已投递 Outbox 过期删除、未投递 Outbox 不删除。History 使用 `started_at_ms` 作为保留判定字段。
- 证据边界：注入时钟只控制 Store 的墙钟读取，不代表 `DiagnosticExecutor` 的 `System.nanoTime()` 单调耗时或外部系统时钟已被统一；真实系统时钟跳变仍按当前墙钟语义处理。待 CI 验证。


## 17. RDS-C05 Android 适配器并发 Claim 回归修复（2026-11-30）

- C05 原始并发测试提交 `0f1c29ddee07d0ab234298e597a742b0c0c2a0c9` 首轮 CI 失败，根因是测试夹具签名域分隔符写错（Java NUL 分隔符误写为双反斜线文本），归类为 `TEST_DEFECT`，不是生产代码失败。
- 修正提交 `aefc9185eb1dde1fbf282ea726523b486f2fc8e3` 的 Push Run `46380451487`、PR Run `46380460745` 均成功，确认测试可进入目标调用链。
- 修正后的 C05 测试在同一个已批准任务上启动两个并发 Adapter 调用；两者均先通过 APPROVED 检查并尝试进入 Probe，观察到两个 Probe 实际执行。由此确认原生产实现存在“检查 APPROVED 与开始 Probe 之间没有原子占用”的重复执行风险，归类为 `PRODUCTION_DEFECT`。
- 修复提交 `e3f2c2372988fdc7ab0746b838f11a47f0d01906` 引入 `APPROVED -> RUNNING` 原子 Claim、完成/失败终态及取消兼容；随后提交 `3970930642802edfc189bd1c63ed733a6bb86306` 移除注册路径上的测试屏障死锁风险，并加入 SQLite Outbox 重开测试；提交 `88a2ef0aa1376f2ed2543690cfe08c71708d2ce5` 修正单赢家测试屏障计数。
- 当前回归测试使用两个独立的 `DiagnosticTaskConsentStore` 实例并发争抢同一任务，预期只有一个调用进入 Probe，另一调用收到 `SecurityException`，最终状态为 COMPLETED。它验证的是单 Android 进程内跨 Store 实例 Claim；不证明跨 Android 进程原子性。
- 设计边界：当前实现以静态进程锁协调 SharedPreferences 状态转换。若未来组件运行在独立 Android 进程，必须改用 SQLite 条件更新/事务或其他跨进程原子机制；不得把进程内锁描述成跨进程锁。
- 最终 CI：包含 C05 单赢家并发测试的提交 `38e32d740df9729b286bf8cfd5b1500b7e3eaddb` 的 Push Run [46383046872](https://github.com/shua00/rebackmyphone3/actions/runs/46383046872) 与 PR Run [46383054598](https://github.com/shua00/rebackmyphone3/actions/runs/46383054598) 均 `completed/success`，Android Build 成功。
- 未启动真机验收；远程诊断仍封存；旧版 `pull_logs_multi()` 未修改。

## 18. RDS-C13 Outbox 投递检查点失败与 SQLite 重开恢复（2026-11-30）

- 首轮测试提交 `3fa2b140a7b1319251903796f67cb99284288c58` 使用 MemoryStore 故障注入：接收端已接受 eventId 后，发送端 markDelivered 检查点失败；重建 Coordinator 后重投，接收端返回 DUPLICATE，最终发送端标记 Delivered。Push Run `46380520647`、PR Run `46380531802` 均成功。
- 该首轮测试只证明 Coordinator 在共享内存 Store 状态下的 at-least-once 重试/去重语义，不是持久化或真实进程崩溃恢复。
- 后续新增的 SQLite 适配器测试 `sqliteSenderOutboxSurvivesReopenAndRetriesSameEventId()`：发送端将事件写入真实 SQLite Outbox；接收端在该测试中使用 MemoryStore。注入发送端 markDelivered 检查点异常，关闭并重开 SQLite Outbox，再重试同一 eventId；断言重投保留 eventId、接收端 MemoryStore 返回 DUPLICATE、发送端 Outbox 最终清空。
- 接收端 SQLite Inbox 的持久化去重由独立测试 `inboxEventIdRemainsDeduplicatedAfterStoreRecreation()` 覆盖。当前没有一项测试把“发送端 SQLite 重开 + 接收端 SQLite 重开 + 进程强杀”组合成端到端崩溃恢复。
- SQLite Outbox 重开测试只模拟数据库对象/协调器重建，保留真实 SQLite 已提交状态；仍不等同于 OS 强杀进程、设备重启、断电或存储介质故障。
- 该测试方法名/边界澄清与 C03 屏障测试加固同在提交 `3c26e39fa7e5b793b6a6829ace298ea3c0cd7f95`；Push Run [46384086557](https://github.com/shua00/rebackmyphone3/actions/runs/46384086557) 与 PR Run [46384095754](https://github.com/shua00/rebackmyphone3/actions/runs/46384095754) 均成功，含 Android Build。远程 Transport 仍未实现，远程诊断继续封存。
