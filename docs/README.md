# 项目文档总索引

> 本文件是仓库 `docs/` 的总目录。用于快速了解文档用途、适用范围、证据性质和推荐阅读顺序。
>
> **仓库定位与权威边界：** 本仓库是隔离测试/候选验证仓库，不是生产当前状态的权威来源。本索引只描述当前测试分支中的文档和候选证据；全项目当前状态、生产分支、生产风险和生产授权以生产仓库 `shua00/rebackmyphone3` 的 `feature/lan-p2p-v2-only/docs/GOVERNANCE_MASTER.md` 为准。测试 CI 通过不代表生产代码已修复、已同步或已验收。
> **跨仓库分支目录：** 两个仓库的分支关系、PR、历史候选和归档分类快照见[生产仓库 REPOSITORY_BRANCH_REGISTER.md](https://github.com/shua00/rebackmyphone3/blob/feature/lan-p2p-v2-only/docs/REPOSITORY_BRANCH_REGISTER.md)；该登记册只作盘点，不代表已删除或合并任何分支。
>
> **隔离证据记录要求：** 专题报告应明确生产 Baseline commit/Blob、测试仓库分支与 Candidate code SHA、精确 CI Run/attempt、成功/失败/skipped 的 Job 边界，以及 loopback/Robolectric/真机等证据层级。文档 HEAD 与被测代码 SHA 不同时必须分别记录。
>
> **维护规则：** 新增、重命名、移动或废弃项目文档时，同一提交必须更新本索引。文档状态发生变化时也应同步更新，避免索引与实际工程状态脱节。
>
> **重要边界：** 文档存在不代表其中计划已经实施；设计批准不代表代码完成；CI 通过不代表真机验收通过。请以各文档标注的状态、提交和证据为准。

## 1. 快速入口与推荐阅读顺序

| 顺序 | 文档 | 作用 | 何时阅读 |
|---:|---|---|---|
| 0.5 | [双仓库文档总目录（生产仓库）](https://github.com/shua00/rebackmyphone3/blob/feature/lan-p2p-v2-only/docs/DOCUMENT_CATALOG_P4-18.md) | 跨仓库文档名称、用途、仓库范围和权威边界总目录；生产治理状态仍以 GOVERNANCE_MASTER 为准 | 查找专题文档或确认应使用生产版/测试版时阅读 |
| 0.6 | [P4-17 文档差异清单（生产仓库）](https://github.com/shua00/rebackmyphone3/blob/feature/lan-p2p-v2-only/docs/DOCUMENT_INVENTORY_P4-17_REFRESH_2026-12-08.md) | 指定工作分支文档文件树与差异快照；不替代本仓库 TEST_EVIDENCE_REGISTER | 核对两仓库文档差异时阅读 |
| 1 | [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) | 本测试分支所记录的 LAN P2P V2 技术进展、候选验证与 CI 证据；不作为生产当前状态权威来源 | 接续本测试分支的专题验证时阅读；生产状态先查生产治理总控 |
| 2 | [LAN_P2P_TODO.md](LAN_P2P_TODO.md) | 测试仓库中的长期技术/验收 backlog 副本，不是生产当前执行顺序或授权；生产优先级以治理总控为准 | 规划隔离候选任务时参考，执行前核对生产治理门槛 |
| 3 | [LAN_P2P_ACCEPTANCE_MATRIX.md](LAN_P2P_ACCEPTANCE_MATRIX.md) | 完整验收标准矩阵，约束最终验收不能遗漏或降级 | 修改功能、回归和验收前 |
| 4 | [LAN_P2P_RELIABLE_DELIVERY_DESIGN.md](LAN_P2P_RELIABLE_DELIVERY_DESIGN.md) | LAN P2P V2 可靠消息投递架构与协议实施基线 | 理解核心通信设计 |
| 5 | [LAN_P2P_ARCHITECTURE_DECISIONS.md](LAN_P2P_ARCHITECTURE_DECISIONS.md) | LAN P2P 方案对照、边界与关键架构决策 | 需要理解决策由来时 |
| 6 | [AUTOMATED_SIMULATION_TESTING_GUIDE.md](AUTOMATED_SIMULATION_TESTING_GUIDE.md) | 项目级仿真测试规范、三层验证体系和 CI 纪律 | 开发/维护自动化测试 |
| 7 | [AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md](AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md) | T1—T5 仿真试点复盘、重要问答、归因方法、资源统计和跨环境部署实践 | 复用仿真经验、建设工程资产 |
| 8 | [LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md](LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md) | T1—T5 后的真实设备验收步骤和证据要求 | **仅在明确授权启动真机验收后**使用 |
| 9 | [TEST_EVIDENCE_REGISTER.md](TEST_EVIDENCE_REGISTER.md) | 跨专题隔离验证证据登记册：区分生产 Baseline、Candidate 被测代码 SHA、当前分支 HEAD、精确 Actions Run、后续文档提交与证据边界 | 核对隔离 CI、候选分支和专题证据时优先使用 |

## 1.1 项目级工程方法与讨论档案

| 文档 | 作用与边界 |
|---|---|
| [PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md](PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md) | 生产仓库工程方法档案的镜像；包含第 41 节“先隔离验证、后同步生产”的强制交付原则。生产版本为方法权威，当前 Stage 0 门槛仍以生产治理总控为准。 |
| [PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md](PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md) | 跨项目可迁移的软件体积、代码规模、结构复杂度、运行资源、构建成本与维护成本持续优化规范；定义质量红线、基线/预算、每批审计、专项审计和验证闭环。属于长期方法规范，不代表优化已实施。 |
| [PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md](PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md) | 跨项目最小必要复杂度、模块化、复用/抽象决策、状态与资源所有权、重构安全、任务前中后审查及工程资产持续改进方法；V1.0 方法基线，需经真实任务渐进验证。 |

## 1.2 TrackingService 核心基座专题

| 文档 | 作用与边界 |
|---|---|
| [TRACKING_SERVICE_STABILITY_GOVERNANCE.md](TRACKING_SERVICE_STABILITY_GOVERNANCE.md) | 生产同名 TrackingService 治理总纲的历史参考副本；阶段表、P0状态和历史 HEAD 均按日期理解，当前阶段与授权以生产 GOVERNANCE_MASTER 为准。 |
| [TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md](TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md) | TS-NET-01 Python 三服务隔离进程退出与 Listener/Ingress P0 审计；P0-1～P0-5 Harness 仍以 SHA 07aadce / Run 47982911095 为证据；P4-15 shutdown 服务级候选 SHA 0cc3a89 / Run 48027387023（7 Jobs success、Android Build skipped、Python 659 tests / 1 skipped），覆盖双 SIGTERM、活动 HTTP、真实 Recovery Worker、Server2 bind/SQLite lock 与 Dispatcher Socket 关闭；Listener rebind 与 Armbian systemd 仍未验收，不代表生产修复或 Stage 0 Exit。 |
| [TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md](TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md) | TrackingService 单文件历史审计快照；生产源文件 Blob 经 2026-12-08 复核仍与历史基线一致，但本测试仓库副本不包含后续全部专题更新。当前生产风险以生产仓库台账为准。 |
| [TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md](TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md) | 2026-12-01/02 的 TrackingService 历史专题进度记录；部分候选状态已由后续隔离验证更新。当前生产状态以生产治理总控为准，隔离 Run/SHA 以本仓库 TEST_EVIDENCE_REGISTER 为准。 |
| [TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md](TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md) | TrackingService 及其内部组件的状态、线程、执行器、回调、Socket、锁、计时任务和持久化资源所有权契约；为未来功能模块提供安全接入边界。 |
| [TS_DB_06_STORAGE_PRESSURE_VALIDATION.md](TS_DB_06_STORAGE_PRESSURE_VALIDATION.md) | TS-DB-06 Android LanChatStore 长期运行/存储压力验证记录：Robolectric 规模指标与隔离 CI；不覆盖 Python DB，也不代表真机验收或生产清理策略已实施。 |
| [TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md) | 早期跨端历史保留策略讨论与 Python Outbox 隔离候选记录；生产同名文档是 DB-07 当前范围/状态权威版本，本测试副本不覆盖生产范围，也不授予生产清理实现授权。 |

## 2. 项目级架构与跨模块规范

| 文档 | 作用与边界 |
|---|---|
| [PROJECT_WIDE_EVENT_DRIVEN_LOW_RESOURCE_DESIGN_PRINCIPLES.md](PROJECT_WIDE_EVENT_DRIVEN_LOW_RESOURCE_DESIGN_PRINCIPLES.md) | 项目级低资源、事件驱动、可靠通信设计原则；适用于 Android、Python 服务、LAN P2P、Rescue2/Server2 及后续模块。属于架构原则，不是实现完成声明。 |
| [UNIFIED_NETWORK_AWARENESS_AND_ADAPTIVE_ROUTING.md](UNIFIED_NETWORK_AWARENESS_AND_ADAPTIVE_ROUTING.md) | 统一网络感知、自适应路由、路径验证与失效恢复的项目级架构目标；按阶段实施。 |
| [FILE_TRANSFER_MODES_AND_REMOTE_POLICY.md](FILE_TRANSFER_MODES_AND_REMOTE_POLICY.md) | 文件传输双模式、远程策略、授权和恢复边界的项目级产品/架构契约；覆盖 Android、Rescue2、Server2。 |

## 3. LAN P2P V2 架构与实现设计

| 文档 | 作用与边界 |
|---|---|
| [LAN_P2P_RELIABLE_DELIVERY_DESIGN.md](LAN_P2P_RELIABLE_DELIVERY_DESIGN.md) | LAN P2P V2 可靠消息投递设计基线，描述目标、非目标、协议与可靠性机制。 |
| [LAN_P2P_ARCHITECTURE_DECISIONS.md](LAN_P2P_ARCHITECTURE_DECISIONS.md) | 记录 LAN P2P 技术方案对比、选择理由和边界，便于理解架构决策。 |
| [LAN_P2P_V2_PERFORMANCE_AND_ADAPTER_POLICY.md](LAN_P2P_V2_PERFORMANCE_AND_ADAPTER_POLICY.md) | 多网络路径、STA/AP 适配和性能成本约束；强调复杂拓扑能力不能损害普通单路径场景。 |
| [LAN_P2P_AP_DUAL_LISTENER_DESIGN.md](LAN_P2P_AP_DUAL_LISTENER_DESIGN.md) | AP/local-interface 候选路径的 BROADCAST_INGRESS 与 UNICAST 设计边界；不等同于当前 Secondary Unicast Listener 状态或实施授权。 |
| [LAN_P2P_EVENT_DRIVEN_RECOVERY_TEST_BASELINE.md](LAN_P2P_EVENT_DRIVEN_RECOVERY_TEST_BASELINE.md) | 事件驱动恢复的测试基线与观测设计；阅读时注意文档内标注的审计快照和未执行事项。 |
| [LAN_P2P_V2_CONTINUITY_AUDIT.md](LAN_P2P_V2_CONTINUITY_AUDIT.md) | 特定提交范围内的 V2 接续一致性审计报告；属于有明确快照边界的历史审计证据，不等同于当前 HEAD 全量审计。 |
| [LAN_CHAT_MULTI_LISTENER_RUNTIME_AUDIT.md](LAN_CHAT_MULTI_LISTENER_RUNTIME_AUDIT.md) | 2026-11-27 多 Listener 运行时历史审计快照；后续状态以本分支较新的专题记录和生产治理总控为准，不将当时“尚未接入”描述外推为当前状态。 |
| [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) | 本测试分支的专题技术记录、隔离测试结果和历史决策；跨仓库当前状态以生产 GOVERNANCE_MASTER 为准。 |
| [LAN_P2P_TODO.md](LAN_P2P_TODO.md) | 未完成事项、后续优先级与验收门槛；任务状态应随实施更新。 |

## 4. 测试、仿真与验收

| 文档 | 作用与边界 |
|---|---|
| [AUTOMATED_SIMULATION_TESTING_GUIDE.md](AUTOMATED_SIMULATION_TESTING_GUIDE.md) | 仿真测试定位、模型质量、生产代码测试映射、三层验证、CI 纪律和推广原则。 |
| [AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md](AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md) | 2026-11-30 LAN P2P T1—T5 仿真试点复盘与长期工程实践规范；不代表当前项目阶段或生产授权。 |
| [LAN_P2P_THREE_NODE_SIMULATION.md](LAN_P2P_THREE_NODE_SIMULATION.md) | T1—T16 三节点确定性模型与历史场景记录；不等于当前 TS-NET-01 全量验收或 Stage 0 Exit。 |
| [LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md](LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md) | 2026-12-01 T1—T16 仿真/生产/Android 自动化/真机证据追踪快照；不覆盖后续全部 Stage 0 审计线。 |
| [LAN_P2P_SIMULATOR_RISK_GRAPH.md](LAN_P2P_SIMULATOR_RISK_GRAPH.md) | T1—T16 / R-03 / R-06 / R-08 历史风险图谱快照；当前全局风险和 Stage 0 状态以生产治理总控及当前专题风险台账为准。 |
| [LAN_P2P_SIMULATOR_PHASE_REVIEW_2026-11-30.md](LAN_P2P_SIMULATOR_PHASE_REVIEW_2026-11-30.md) | T1—T16 阶段复盘：覆盖成果、缺陷修复证据、未决风险、CI 结果、资源边界与下一阶段建议。 |
| [LAN_P2P_ACCEPTANCE_MATRIX.md](LAN_P2P_ACCEPTANCE_MATRIX.md) | 项目完整验收矩阵，定义必须保留的验收项目和证据门槛。 |
| [LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md](LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md) | 真机验收计划，描述设备、网络拓扑、步骤、观测与记录要求；当前计划文档不代表真机测试已经执行。 |

### 4.1 可复用工程资产模板

| 文档 | 作用 |
|---|---|
| [engineering-assets/DEFECT_LEDGER_TEMPLATE.md](engineering-assets/DEFECT_LEDGER_TEMPLATE.md) | 缺陷分类、根因、修复、生产回归、CI/真机证据及关闭审查的统一台账模板。 |
| [engineering-assets/SIMULATION_RESOURCE_METRICS_TEMPLATE.md](engineering-assets/SIMULATION_RESOURCE_METRICS_TEMPLATE.md) | 仿真分阶段耗时、CI 排队、CPU/内存、测试吞吐和跨环境成本的统一采集模板。 |
| [LAN_P2P_SIMULATION_DEFECT_LEDGER.md](LAN_P2P_SIMULATION_DEFECT_LEDGER.md) | T1—T16 历史缺陷与证据台账；区分生产、模型、测试、环境问题，不替代当前 Stage 0 六条审计线风险登记。 |
| [LAN_P2P_CI_RESOURCE_BASELINE_2026-11-30.md](LAN_P2P_CI_RESOURCE_BASELINE_2026-11-30.md) | T1—T16 LAN P2P 仿真 CI 耗时、跨平台测试数、Artifact 大小与资源指标可得性记录；明确设备级 CPU/内存/电量和真实流量仍不可得。 |
| [LAN_P2P_SIMULATOR_CROSS_PLATFORM_RUN_GUIDE.md](LAN_P2P_SIMULATOR_CROSS_PLATFORM_RUN_GUIDE.md) | 三节点仿真器在 Windows、Linux/macOS 与 Docker 的统一运行命令、依赖边界和已验证/未验证环境矩阵；运行指南不等于所有平台均已实测。 |

## 5. 参考研究与逆向分析

| 文档 | 作用与证据边界 |
|---|---|
| [IPMSG_ANDROID_APK_REVERSE_ENGINEERING.md](IPMSG_ANDROID_APK_REVERSE_ENGINEERING.md) | Android IPMsg APK 静态逆向分析及对 V2 的借鉴结论；应区分静态分析事实与尚未完成的动态验证。 |
| [IPMSG_ANDROID_REFERENCE_ANALYSIS_ZH.md](IPMSG_ANDROID_REFERENCE_ANALYSIS_ZH.md) | IPMsg/Android 局域网通信机制参考研究及 V2 适配结论，说明借鉴范围和不照搬的边界。 |
| [IPMSG_CLONE_1.1.11_REFERENCE_ANALYSIS.md](IPMSG_CLONE_1.1.11_REFERENCE_ANALYSIS.md) | IPMessenger Clone 1.1.11 APK 静态参考分析；不是运行时抓包或真机行为验证报告。 |

## 6. 运行日志、诊断与历史成果

| 文档 | 作用与边界 |
|---|---|
| [GENERAL_RUNTIME_LOG_REVIEW_TODO.md](GENERAL_RUNTIME_LOG_REVIEW_TODO.md) | 非 P2P 运行日志观察、分析和后续 TODO；登记问题不代表已经实施或验证修复，日志对应旧构建时不得直接推断当前版本。 |
| [RESCUE2_DIAGNOSTICS_ARCHIVE.md](RESCUE2_DIAGNOSTICS_ARCHIVE.md) | Rescue2 诊断阶段成果封存记录，保留历史结论、快照和后续 TODO；封存不代表功能完成或代码已从主线移除。 |
| [RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md](RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md) | Rescue2 诊断任务生命周期与批次回传的只读仿真可行性审查；明确适合建模的状态、未接通的远程 Transport、风险线索及分阶段试点边界，不代表恢复远程诊断开发。 |
| [RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md](RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md) | Rescue2 RDS 仿真契约：记录任务/同意/Probe/报告批次语义、JSONL 事件轨迹、故障场景和不变量；历史实现状态已在后续章节更新，不能将其视为远程诊断产品规格。 |
| [RESCUE2_RDS0_OPEN_DECISIONS.md](RESCUE2_RDS0_OPEN_DECISIONS.md) | Rescue2 RDS-0 架构决策与实施状态记录：保留原始建议，并逐项记录已实施方案、CI 证据和未解决的跨进程/恢复边界；不是远程诊断启用授权。 |
| [RESCUE2_RDS_C02_SQLITE_INTAKE_DESIGN.md](RESCUE2_RDS_C02_SQLITE_INTAKE_DESIGN.md) | C02 Replay + Consent 单库事务、旧 SharedPreferences 迁移、信任撤销边界与故障注入验收矩阵；代码级缺陷修复与自动化验收已完成，真实设备/跨进程/Transport 边界仍未验证。 |
| [RESCUE2_RDS_ENABLEMENT_CHECKLIST.md](RESCUE2_RDS_ENABLEMENT_CHECKLIST.md) | 远程诊断未来启用前的自动化证据、真机/真实网络验证、安全审查、配置/权限/回滚门槛；清单不是启用授权，远程 Transport 当前继续封存。 |
| [RESCUE2_RDS_DEFECT_LEDGER.md](RESCUE2_RDS_DEFECT_LEDGER.md) | RDS C01—C13 生产缺陷、测试问题、环境失败与预期边界的逐项归因台账，含根因、修复提交、回归证据和未关闭风险。 |
| [RESCUE2_RDS_SIMULATION_PILOT_SUMMARY.md](RESCUE2_RDS_SIMULATION_PILOT_SUMMARY.md) | RDS 仿真试点范围、C01—C13 覆盖与生产缺陷归因、集中修复成果、CI 证据、未验证风险和停止条件的总总结；严格区分模型、Android 自动化与真机证据。 |
| [RESCUE2_RDS1_REFERENCE_MODEL.md](RESCUE2_RDS1_REFERENCE_MODEL.md) | Rescue2 RDS-1 仿真试点实施与收尾记录：汇总 C01—C13 场景、Python 参考模型、JSONL fixtures、Robolectric/SQLite 适配器测试、CI 证据和未验证边界；本轮停止扩展，进入缺陷集中修复与回归总结。 |
| [main-activity-flow.md](main-activity-flow.md) | MainActivity 首装引导流程、状态字段和防死循环机制说明，帮助理解对应 Android 页面流程。 |

## 6.1 产品构想与跨轮工程知识资产

| 文档 | 作用与边界 |
|---|---|
| [PRODUCT_IDEAS_AND_REQUIREMENTS_BACKLOG.md](PRODUCT_IDEAS_AND_REQUIREMENTS_BACKLOG.md) | 长期产品构想与需求候选池：保存零散想法、使用场景、远程任务、自动升级、网络感知、通信、多媒体、定位、设备兼容性等方向；每条记录标注状态，未核实实现情况不视为已完成，也不自动构成开发授权。 |
| [CROSS_CONVERSATION_ENGINEERING_EXPERIENCE_ARCHIVE.md](CROSS_CONVERSATION_ENGINEERING_EXPERIENCE_ARCHIVE.md) | 跨轮对话工程经验与专业建议归档：沉淀主动工程辅助、诊断/自动化测试、版本管理、开源项目参考、厂商查找设备思路及 TR-069/1069 讨论；严格区分原对话观点、外部事实、推断和待核验事项。 |

## 6.2 根目录历史副本说明

- 仓库根目录的 `RESCUE2_RDS1_REFERENCE_MODEL.md` 与本目录的 [RESCUE2_RDS1_REFERENCE_MODEL.md](RESCUE2_RDS1_REFERENCE_MODEL.md) 已逐行对齐，当前 Blob SHA 相同。
- `docs/` 版本是项目文档索引中的规范入口；根目录版本暂作为历史兼容副本保留，不单独维护。后续修改只更新 `docs/` 规范版本，并同步根目录副本的策略需在单独归档批次决定。
- 本轮未删除、移动或重命名根目录副本。

## 7. 文档类型与使用规则

- **规范/契约**：约束后续实现与验收，例如项目级架构原则、可靠投递设计、文件传输策略、仿真测试指南。
- **实施进度/任务**：描述当前进展和下一步，例如实施进度文档与 TODO。发生状态变化时应及时更新。
- **审计/复盘**：只对注明的提交快照、时间范围和证据负责；不能自动代表当前代码状态。
- **计划**：描述拟执行步骤，不代表已经执行；真机验收计划尤其如此。
- **参考研究/归档**：保留外部参考分析或阶段成果，使用时应遵守文档自身的证据边界。
- **模板/工程资产**：提供可复用记录格式；模板存在不代表历史数据已经补齐。

## 8. 维护要求

1. 新增文档必须登记：相对路径、用途、适用模块、文档类型、当前状态/证据边界。
2. 修改文档标题、路径或职责时，必须同步更新本索引中的名称和描述。
3. 若两份文档出现冲突，优先检查各自的日期、适用范围、基线 commit 和规范层级；不要只按文件新旧判断。
4. 本测试分支的隔离验证状态可从 [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) 接续；生产当前状态、生产风险和授权必须返回生产仓库 GOVERNANCE_MASTER 核实。具体技术设计仍以对应专题设计/契约为准。
5. 本索引按当前分支 `feature/lan-p2p-v2-only` 的 `docs/` 文件清单建立。后续目录结构变化必须同步维护。
