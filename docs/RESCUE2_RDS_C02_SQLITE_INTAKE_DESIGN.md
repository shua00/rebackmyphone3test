# Rescue2 RDS-C02：SQLite 原子任务接收设计

状态：代码实现与自动化验收完成；生产调用链静态审计未发现旧两步接收入口；真实设备升级/OS 故障/跨进程验证仍未完成（不属于本轮自动化退出范围）  
日期：2026-11-30  
适用基线：`cec5fe301bd041c88f050d1af247809657660850`  
关联文档：[RDS-0 开放决策](RESCUE2_RDS0_OPEN_DECISIONS.md)、[RDS-1 仿真契约](RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md)、[RDS-1 参考模型](RESCUE2_RDS1_REFERENCE_MODEL.md)

## 1. 问题与证据

当前接收链路分成两个独立持久化步骤：

1. `DiagnosticTaskVerifier.verifyAndConsume()` 调用 `DiagnosticTaskReplayStore.acceptOnce()`，将 taskId 与 nonce 写入 Replay SharedPreferences；
2. 调用方再执行 `DiagnosticTaskConsentStore.registerPending()`，将 PENDING 写入另一个 SharedPreferences。

C02 确定性测试 `replayIsConsumedWhenConsentRegistrationFailsAtCapacity()` 已复现：Replay 提交成功后，Consent 因 64 个活动任务满载而拒绝注册；重试随后被 Replay 拒绝，任务无法进入 PENDING。

进程级锁（C03）只序列化并发读改写，不能把两个独立文件的提交合并成一个事务。因此不得将“再加一把锁”作为 C02 修复。

## 2. 目标与非目标

目标：
- Replay task key、Replay nonce key、初始 PENDING consent row 必须在同一个 SQLite 事务中提交或回滚；
- taskId 与 nonce 使用数据库唯一约束，容量检查和插入在同一事务内完成；
- 事务失败后允许同一签名任务安全重试；
- 保留已有 Replay/Consent 数据，不因迁移而静默丢弃；
- 同一应用进程的多个 Store 实例通过 SQLite 事务/唯一约束协调。

非目标：
- 不实现远程 Transport，不恢复远程诊断功能；
- 不提供多 Android 进程并发写入保证；
- 不解决 C01/C05 lease 与进程崩溃接管；
- 不把 Robolectric/Store 重建测试描述为 OS 强杀或设备重启测试。

## 3. 推荐事务边界

验签、规范 JSON、目标设备、有效期和管理员信任检查先完成；随后重新确认信任状态，并进入单库事务：

```text
BEGIN IMMEDIATE / SQLite write transaction
  prune expired replay rows and expired consent rows
  reject if task key already exists
  reject if nonce key already exists
  check active consent capacity (PENDING/APPROVED/RUNNING)
  check retained consent capacity
  INSERT replay(task_key, expires_at)
  INSERT replay(nonce_key, expires_at)
  INSERT consent(fingerprint, task_id, PENDING, expires_at)
COMMIT
```

任何步骤失败均 rollback。容量拒绝、唯一键冲突、SQL 异常和注入故障不得留下部分 Replay 或 PENDING 记录。

推荐表结构（字段名可在实现时微调，但约束语义不可弱化）：

- `task_replay(replay_key TEXT PRIMARY KEY, expires_at_ms INTEGER NOT NULL)`
- `task_consent(admin_fingerprint TEXT NOT NULL, task_id TEXT NOT NULL, state TEXT NOT NULL, expires_at_ms INTEGER NOT NULL, PRIMARY KEY(admin_fingerprint, task_id))`

Replay key 继续使用现有 SHA-256 摘要格式（task 与 nonce 分别带前缀），避免在数据库中保存原始 nonce。Consent 唯一键对应当前 SharedPreferences key 的 fingerprint + taskId 语义。

## 4. 容量、过期与状态语义

- Replay 上限继续按 ledger entry 计数；每个新任务必须同时预留 task 与 nonce 两个槽位。
- Consent 活动上限仍为 64，活动状态为 PENDING、APPROVED、RUNNING；保留记录上限仍为 256。
- 过期判断继续使用 `expires_at_ms <= now`；清理与接收必须在同一事务内执行。
- 不得因容量满载而静默淘汰未过期的活动 Consent 或未过期 Replay。
- 终态记录按现有保留策略处理；不能因 schema 迁移无条件清空。

## 5. 旧 SharedPreferences 数据迁移

迁移必须幂等、可重复执行且失败关闭：

1. 在 SQLite schema 中记录迁移版本/完成标记；
2. 读取旧 Replay SharedPreferences 的 `task.*`、`nonce.*` 条目，验证值类型后导入；
3. 读取旧 Consent SharedPreferences 的 `task.*` 条目，解析状态与 expiry 后导入；
4. 导入使用唯一键和确定性冲突策略；遇到畸形/冲突数据必须记录可诊断结果并停止将其伪装为迁移成功；
5. 所有导入与迁移完成标记在 SQLite 事务中提交；
6. 在新数据库确认可读且迁移标记成功前，绝不清空旧 SharedPreferences；
7. 迁移完成后旧值可暂时保留为回滚备份；删除旧数据必须是独立、可审计的后续决策。

必须覆盖首次安装（旧库为空）、部分旧数据、重复启动迁移、迁移中断重试、过期记录和容量已超限的旧数据。

## 6. 管理员信任撤销的线性化策略

验签与信任读取可能和管理员撤销并发。推荐定义为：

- Intake 的信任检查是“接受任务”的授权快照；在写入事务前再次确认 fingerprint 仍受信任。
- 若撤销已在最终检查前生效，接收必须拒绝且不写入任何表。
- 若任务接收已完成最终信任检查并提交，而撤销紧随其后，任务可以留下 PENDING 记录，但不得因此自动执行；设备审批仍是必要条件。
- Adapter 在 Probe 前必须再次检查当前信任状态。撤销后即使任务仍在 PENDING/APPROVED，也不得启动 Probe。
- 这定义了“撤销阻止后续执行”的安全边界，不宣称验签与撤销在跨进程或跨设备上形成全局原子事务。

若后续要求“撤销提交与 Intake 提交严格全序”，则需把信任状态也迁入同一事务数据库；本批不扩大迁移范围。

## 7. 故障注入与回归验收

至少加入以下可确定性测试：

| 场景 | 故障点/竞争 | 必须断言 |
|---|---|---|
| C02 原容量失败 | 活动 Consent 已达 64 | Replay task/nonce 均不存在；无 PENDING；释放容量后同任务重试成功 |
| Replay task insert 失败 | task key 写入前/写入时注入失败 | task、nonce、Consent 均不存在 |
| Replay nonce insert 失败 | task key 已暂时插入后注入失败 | 整个事务回滚，三类记录均不存在 |
| Consent insert 失败 | 两个 Replay key 已暂时插入后注入失败 | 整个事务回滚，三类记录均不存在 |
| 重复 taskId | 两个不同 nonce 的相同 taskId 并发接收 | 最多一个事务成功，失败方不留下 nonce |
| 重复 nonce | 两个不同 taskId 的相同 nonce 并发接收 | 最多一个事务成功，失败方不留下 task key |
| 并发容量边界 | 多个不同任务竞争最后一个/两个活动槽 | 不超过 64 个活动 Consent，成功任务的 Replay 与 PENDING 一一对应 |
| 重试 | 事务回滚后相同 envelope 再次接收 | 可成功提交一次；提交后再次接收被拒绝 |
| 进程/Store 重建 | commit 前与 commit 后分别重建数据库 helper | commit 前无记录；commit 后 Replay 与 PENDING 同时存在 |
| 信任撤销 | 最终信任检查前撤销；提交后撤销 | 前者无写入；后者不能通过 Adapter 的执行前信任检查 |

故障注入应位于包内测试 seam，不进入公开产品 API，不记录 nonce 或签名原文。

## 8. 实施拆分与退出门槛

建议按两个小提交实施，减少单次改动风险：

A. 新建单库 intake/consent 存储与幂等迁移；增加独立单元测试，先验证事务回滚与旧数据迁移。  
B. 将 Verifier 的正式接收入口与 ConsentStore 状态读写切换到新存储；保留旧 API 的兼容策略必须明确，不能允许生产调用绕过原子 intake。

退出门槛：
- C02 所有故障注入、容量、重复键、迁移与重试测试通过；
- C03/C05 同进程跨实例并发测试继续通过；
- C09 容量行为、C11 持久化去重、C12 时钟边界、C13 Outbox/Inbox 测试无回归；
- Android `testDebugUnitTest`、Debug/Release APK 和 PR 全量 CI 成功；
- 文档明确标注 Store 重建与真实 OS 强杀的证据差异。

当前实施快照（2026-11-30）：
- 已新增 SQLite Intake Store：Replay task/nonce 与初始 PENDING 在单事务提交；含三处故障注入点、容量限制和 SharedPreferences 迁移。
- 已新增 `verifyAndRegisterPending()`，并有签名任务原子接收/重放拒绝测试。
- 已完成本批代码迁移：`DiagnosticTaskConsentStore` 现在是 `DiagnosticTaskIntakeStore` 的 SQLite 状态门面；approve/reject/cancel/claim/markCompleted/markFailed/isApproved/getState/pendingTaskIds 均委托 SQLite 条件更新/查询。
- `registerPending()` 已降为 `@Deprecated` 只读兼容检查：仅当原子 Intake 已创建 PENDING 时返回 true，不再创建或写入状态；不得作为正式接收入口。
- `DiagnosticTaskRunAdapter` 的生产路径继续使用 ConsentStore facade；Claim 后、Probe 前的第二次管理员信任检查新增可控时序 seam 和撤销后不启动 Probe 的测试。
- ConsentStore 与 Adapter 测试接收路径已改为 `verifyAndRegisterPending()`；容量测试调整为验证容量拒绝时 Replay 与 PENDING 一并不提交，释放容量后同一签名任务可重试。跨实例测试改为 SQLite 多 helper 对同一 PENDING 状态竞争 APPROVED 转换。
- 仍需确认：全仓正式调用点不存在 `verifyAndConsume()` + `registerPending()` 组合；迁移异常/重复迁移、旧数据兼容、SQLite 多实例并发和 Android `testDebugUnitTest` 尚待 CI 实证。旧 API 在 Verifier 中仍保留 `@Deprecated`，供历史兼容测试，不得接入生产接收路径。
- 因此 C02 仍为进行中，不得标记关闭。

远程诊断保持封存，真机验收保持暂停。


## 2026-11-30：C02 正式接收链路静态审计与迁移失败回归补强

- 在提交 `ee8bbcc0a13461125fefba8374eb9245bd1329f4` 的生产 Java 文件中审查 `MainActivity`、`Rescue2AdminTrustActivity`、`TrackingService` 与 diagnostics 包：未发现生产代码调用 `verifyAndConsume()`、创建 `DiagnosticTaskReplayStore` 或调用 `registerPending()`。旧 API 仍以 deprecated 形式存在，必须继续保持非生产入口；测试专门验证旧 `verifyAndConsume()` 的兼容行为不等于生产接收路径。
- `DiagnosticTaskConsentStore` 已无 SharedPreferences 状态读写；所有状态查询和转换委托 `DiagnosticTaskIntakeStore`。初始 PENDING 只能由 `verifyAndRegisterPending()` 事务创建。
- 新增补强测试：不同 taskId 复用同一 nonce 时拒绝第二个任务且不产生第二条 Consent；旧偏好迁移遇到非法状态时失败关闭，修复源数据后可重新迁移，验证失败迁移没有提交数据或 marker。
- 清理 ConsentStore/Adapter 测试中对 deprecated `registerPending()` 的调用，直接断言原子 Verifier 已建立 PENDING，避免继续传播旧的两步接收心智模型。
- 尚未证明：跨 Android 进程并发、OS 强杀/断电、真实远程 Transport 接入；这些不在本轮仿真承诺内。C02 仍待 CI 验证后再决定是否关闭。


## 2026-11-30：旧 ReplayStore 真实 key 格式迁移验证

新增 Android/Robolectric 测试先调用旧 DiagnosticTaskReplayStore.acceptOnce() 生成历史 SHA-256 task/nonce key，再创建 DiagnosticTaskIntakeStore 触发迁移。测试要求两个 Replay key 均导入、旧 Consent 状态保留，且相同任务在迁移后仍被拒绝重放。该测试验证旧 Store 实际 key 生成格式与 SQLite 迁移兼容，不替代真实升级设备验收。


## 2026-11-30：C02 旧格式迁移与信任撤销时序验证结果

- 提交 `f014a2128f6178eb1a5d28d1fb3240f8d28b3930` 新增的兼容测试，先通过旧 `DiagnosticTaskReplayStore.acceptOnce()` 实际生成 task/nonce SHA-256 key，再由 SQLite IntakeStore 迁移；断言两条 Replay 均导入、旧 Consent APPROVED 状态保留、同一任务迁移后仍被拒绝。Push Run `46398184542` 与 PR Run `46398192956` 均 completed/success，Android `testDebugUnitTest` 和 Debug/Release Build 均通过。
- `DiagnosticTaskRunAdapterTest.trustRevokedAfterClaimPreventsProbeExecution` 已覆盖 Claim 后、Probe 前撤销的受控时序：首次信任检查通过、第二次检查拒绝，Probe 执行次数为 0，Consent 标记 FAILED。该测试随当前通过的 Android CI 一并获得执行证据。
- C02 关键自动化验收项已具备代码与 CI 证据，但是否正式关闭仍需完成一次最终生产调用链/迁移边界审查；不将此结论扩展为跨进程、OS 强杀、设备升级真机或真实 Transport 验证。


## 2026-11-30：C02 代码级退出审查结论

- **代码级结论：C02 原子接收缺陷已修复，仿真/自动化退出门槛完成。** `verifyAndRegisterPending()` 在单个 SQLite 事务中完成 Replay task、Replay nonce 与初始 PENDING；ConsentStore 是 SQLite facade；状态转换使用条件更新；Adapter 在 APPROVED→RUNNING Claim 后、Probe 前再次检查管理员信任。
- 正式调用链审计记录（`ee8bbcc0a13461125fefba8374eb9245bd1329f4`）未发现生产代码调用 `verifyAndConsume()`、创建 `DiagnosticTaskReplayStore` 或调用 `registerPending()`；这些旧 API 保留为 deprecated 兼容/历史测试用途。后续 C02 提交改动集中在 diagnostics 实现、测试与文档，没有重新引入旧两步生产入口。
- 迁移验证覆盖旧 SharedPreferences 实际 Replay key 生成格式、旧 Consent 状态导入、重复任务拒绝、畸形迁移失败关闭和修复后重试。提交 `f014a212` 的 Push Run `46398184542`、PR Run `46398192956` 均通过，含 Android 单测与 Debug/Release 构建。
- SQLite schema 当前为 v1；`onUpgrade()` 尚无后续 schema migration。未来若改变表结构，必须增加向前兼容的增量迁移与升级测试；不得删除旧数据或复用 v1 标记规避迁移。
- 本结论只关闭 C02 的代码级原子接收缺陷和本轮自动化验收，不表示跨 Android 进程并发、OS 强杀/断电、真实设备升级、厂商 SQLite 行为、磁盘损坏恢复或远程 Transport 已验证。后续启用前检查清单仍是强制门槛。
- 远程 Transport 继续封存，真机验收继续暂停；旧版 `pull_logs_multi()` 完整保留。
