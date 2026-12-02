# Rescue2 RDS 仿真试点生产缺陷与问题归因台账

状态：首轮 C01—C13 证据复核版；已确认的生产缺陷均有修复提交和自动化回归证据。远程诊断继续封存。
日期：2026-11-30
适用范围：Rescue2 RDS 本地仿真模型、Android Robolectric/SQLite 适配器及对应 CI；不包括 LAN P2P、真实 Transport 或真机验收。

## 1. 归因规则

| 分类 | 使用条件 | 是否计入生产缺陷 |
|---|---|---|
| `PRODUCTION_DEFECT` | 确定性生产适配器测试或源码核查证明实现违反已批准契约 | 是 |
| `TEST_DEFECT` | 测试夹具、选择器、屏障或断言本身错误 | 否 |
| `MODEL_DEFECT` | 参考模型错误表达已冻结契约或生产语义 | 否 |
| `ENVIRONMENT_FAILURE` | Runner、依赖仓库、网络或基础设施失败 | 否 |
| `EXPECTED_GAP` | 已知实现边界或尚未批准的目标语义 | 否 |
| `NOT_MODELED` | 本轮未建模、未验证的真实环境行为 | 否 |

关闭一项生产缺陷至少需要：场景与根因、生产修复提交、生产适配器回归测试、同 SHA CI 证据、剩余边界。仅有模型 fixture 或文档设计不构成生产修复。

## 2. 已确认生产缺陷（已修复）

| ID | 场景 | 根因与影响 | 修复提交 | 生产回归/CI | 当前状态与边界 |
|---|---|---|---|---|---|
| RDS-PD-01 / C02 | Replay 已消费但 Consent PENDING 注册失败 | Replay 与 Consent 分开写入；中间失败会使任务既无 PENDING 又无法重试 | SQLite IntakeStore/ConsentStore 单库事务实现提交 `ee8bbcc0a13461125fefba8374eb9245bd1329f4`；真实旧 Replay key 迁移兼容测试提交 `f014a2128f6178eb1a5d28d1fb3240f8d28b3930` | 事务故障注入、容量拒绝后重试、task/nonce 冲突、旧 SharedPreferences 与真实旧 key 迁移、畸形迁移回滚；Push `46398184542` / PR `46398192956` 成功 | **已关闭（代码级）**。不代表跨进程、真实设备升级、OS 强杀、断电或数据库损坏恢复 |
| RDS-PD-02 / C03 | 多 Store 实例 Replay/Consent 读改写竞争 | 实例级 synchronized 不共享锁；读—检查—写由多个操作组成，两个实例可能同时基于旧快照成功 | `2fe315057f97f05710b8186645412d2abb0cfd52`；测试加固 `3c26e39fa7e5b793b6a6829ace298ea3c0cd7f95` | 双 Store 实例共享底层存储并发屏障测试；Push/PR `46383626140`/`46383636857`，加固 Push/PR `46384086557`/`46384095754` 成功 | **已关闭（同进程）**。静态锁不提供跨 Android 进程原子性 |
| RDS-PD-03 / C04 | Probe 超时后忽略 interrupt，后续 Probe 重叠启动 | 调用方超时返回并不代表 worker 退出；旧实现每次创建新线程，可能积累/重叠 | `0a6c43b8888ea35ff931f54bc5f0efdffebfe2ce` | `nextProbeIsSkippedWhileTimedOutProbeWorkerIsStillRunning()` 验证旧 worker 未退出时新 Probe 返回 `SKIPPED / WORKER_BUSY`；Push/PR `46384503375`/`46384516314` 成功 | **已关闭（线程数量限制）**。无法强制终止永久忽略中断的 worker；槽位可能一直被占用 |
| RDS-PD-04 / C05 | 同一 APPROVED 任务被并发 Adapter 重复执行 | 检查 APPROVED 与开始 Probe 之间没有原子占用，两个调用均可能进入 Probe | `e3f2c2372988fdc7ab0746b838f11a47f0d01906`（生产原子 Claim 与并发测试）；测试屏障修正 `88a2ef0aa1376f2ed2543690cfe08c71708d2ce5` | 两个独立 ConsentStore 实例并发 Claim，只有一个进入 Probe；对应 Push/PR `46383046872`/`46383054598` 成功 | **已关闭（单进程）**。无持久化 ownerToken/lease、跨进程接管或崩溃恢复 |
| RDS-PD-05 / C09 | Replay ledger 容量边界超限 | 每个新任务需要写 task 与 nonce 两个 key；旧判断只检查当前数量是否已达 1024，未为两个新 key 预留空间，1023 时仍可能越界 | `be31e53e56d705dae1b6540fb369f90617ead273`（RDS-1 记录的 Android 适配器边界测试与 Replay 修复提交） | 1022/1023 边界验证双 entry admission；PR Run `46373703503` 的 Android unit tests、Debug/Release APK 构建与 Artifact 上传成功 | **已关闭（容量逻辑）**。Push 同 SHA 的 Maven Central 429 属环境失败，不覆盖 PR 成功证据 |

## 3. 非生产缺陷：测试与环境问题

| ID | 分类 | 发现/表现 | 处置 | 结论 |
|---|---|---|---|---|
| RDS-TD-01 / C05 | `TEST_DEFECT` | 首轮并发测试的签名域分隔符把 Java NUL 分隔符写成双反斜线文本，导致测试无法进入目标生产调用链 | `aefc9185eb1dde1fbf282ea726523b486f2fc8e3` 修正；后续真实并发测试揭示了 RDS-PD-04 | 测试夹具错误，不计生产缺陷 |
| RDS-TD-02 / C07 | `TEST_DEFECT` | 测试选择器误选 C10 fixture，导致场景断言错配 | 修正 fixture 选择器与 eventId；提交 `f4178320ec51a376347a410ec9f7dca59fbc84f8` 的回归通过 | 测试映射错误，不计生产缺陷 |
| RDS-EF-01 | `ENVIRONMENT_FAILURE` | Maven Central 对 `jsr305-3.0.2.pom` 返回 HTTP 429 | 同 SHA 的 PR Run `46373703503` Android unit tests、Debug/Release 构建成功 | 不应通过修改生产代码“修复”仓库限流 |
| RDS-EF-02 | `ENVIRONMENT_FAILURE` | `d7f1eb9` 的 PR Run `46401504092` 下载同一 Maven Central POM 返回 HTTP 429 | 仅重跑失败 Android Build Job `141789104104`，结果 success；其余任务未重跑 | 环境限流已通过重试消除，不计生产缺陷 |

## 4. 其余场景的归因结论

| 场景 | 归因 | 是否发现新的生产缺陷 | 说明 |
|---|---|---:|---|
| C01 | `EXPECTED_GAP` / 风险模型 | 否（由 C05 生产测试进一步证实并修复重复执行） | 确定性交错模型本身不是 Android 线程竞态复现 |
| C06 | `EXPECTED_GAP` | 否 | Python 模型覆盖发送成功后检查点失败、重投与 eventId 去重；不等同双端真实进程崩溃 |
| C07 | `TEST_DEFECT` 已纠正 + 自动化适配验证 | 否 | SQLite INSERT 故障回滚、同 eventId 重试去重；未模拟磁盘 I/O/断电 |
| C08 | 自动化边界验证 | 否 | 左闭右开有效期边界，未证明真实时钟可信性 |
| C09（非 Replay 容量项） | 自动化边界验证 | 否 | Consent/Outbox/Inbox/History 上限和淘汰策略已测；Replay 双 entry 超限单列 RDS-PD-05 |
| C10 | `EXPECTED_GAP` | 否 | 报告保存与 Consent 完成是两个持久化步骤；补偿/outbox/reconciliation 属未决设计，不擅自当作 bug 修改 |
| C11 | 自动化持久化适配验证 | 否 | Store/helper 重建后的去重，不是 OS 强杀、设备重启或断电 |
| C12 | 自动化时间边界验证 | 否 | SQLite Store 墙钟 cutoff 注入；不统一 Executor 单调时钟 |
| C13 | 自动化重试/去重验证 | 否 | 发送端 SQLite Outbox 重开 + 接收端 MemoryStore；接收端 SQLite 去重另测；不是双端 SQLite + 强杀端到端 |

## 5. 未关闭风险（明确不是本轮已修复缺陷）

1. 跨 Android 进程 Replay/Consent/Adapter 原子性与任务接管。
2. RUNNING 持久化 ownerToken/lease、进程崩溃后恢复策略。
3. 永久忽略中断的 Probe worker 无法被强制终止。
4. 报告保存成功但 Consent 完成失败时的补偿/协调策略仍属 OPEN_DECISION。
5. OS 强杀、强制停止、设备重启、断电、数据库损坏、磁盘满和真实升级中断。
6. 真实 Transport 身份认证、机密性、重放保护、限流、断线重连与端到端投递。
7. OEM ROM、Doze、后台限制、真实资源占用与真机授权体验。

这些风险不能因 C01—C13 自动化场景通过而自动关闭。

## 6. 试点封存与维护约束

- 本台账只记录当前可追溯证据，不把计划、设计稿或未接入代码称为修复。
- 远程 Transport 继续封存，不开放远程任务执行入口。
- 真机验收继续暂停，除非另行获得明确授权。
- 旧版 `pull_logs_multi()` 批量日志拉取完整保留，不得由 RDS 重构替换或修改。
- 后续若有新发现，必须先分类，再决定是否新增专项仿真；只有可复现且影响安全/数据完整性的生产缺陷才进入生产修复批次。
- 本台账不构成远程诊断启用授权。
