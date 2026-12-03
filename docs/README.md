# 项目文档总索引

> 本文件是仓库 `docs/` 的总目录。用于快速了解文档用途、适用范围、证据性质和推荐阅读顺序。
>
> **维护规则：** 新增、重命名、移动或废弃项目文档时，同一提交必须更新本索引。文档状态发生变化时也应同步更新，避免索引与实际工程状态脱节。
>
> **重要边界：** 文档存在不代表其中计划已经实施；设计批准不代表代码完成；CI 通过不代表真机验收通过。请以各文档标注的状态、提交和证据为准。

## 1. 快速入口与推荐阅读顺序

| 顺序 | 文档 | 作用 | 何时阅读 |
|---:|---|---|---|
| 1 | [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) | 当前 LAN P2P V2 实施总路线、权威进度、阶段交接、决策与 CI 证据索引 | 接续开发、确认当前状态时优先阅读 |
| 2 | [LAN_P2P_TODO.md](LAN_P2P_TODO.md) | 后续任务、优先级、遗留问题与验收门槛 | 安排下一批开发任务 |
| 3 | [LAN_P2P_ACCEPTANCE_MATRIX.md](LAN_P2P_ACCEPTANCE_MATRIX.md) | 完整验收标准矩阵，约束最终验收不能遗漏或降级 | 修改功能、回归和验收前 |
| 4 | [LAN_P2P_RELIABLE_DELIVERY_DESIGN.md](LAN_P2P_RELIABLE_DELIVERY_DESIGN.md) | LAN P2P V2 可靠消息投递架构与协议实施基线 | 理解核心通信设计 |
| 5 | [LAN_P2P_ARCHITECTURE_DECISIONS.md](LAN_P2P_ARCHITECTURE_DECISIONS.md) | LAN P2P 方案对照、边界与关键架构决策 | 需要理解决策由来时 |
| 6 | [AUTOMATED_SIMULATION_TESTING_GUIDE.md](AUTOMATED_SIMULATION_TESTING_GUIDE.md) | 项目级仿真测试规范、三层验证体系和 CI 纪律 | 开发/维护自动化测试 |
| 7 | [AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md](AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md) | T1—T5 仿真试点复盘、重要问答、归因方法、资源统计和跨环境部署实践 | 复用仿真经验、建设工程资产 |
| 8 | [LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md](LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md) | T1—T5 后的真实设备验收步骤和证据要求 | **仅在明确授权启动真机验收后**使用 |

## 1.1 项目级工程方法与讨论档案

| 文档 | 作用与边界 |
|---|---|
| [PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md](PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md) | 项目级长期工程方法体系与讨论档案：保存工程原则、设计红线、风险图谱、模型校准、证据分级、缺陷闭环及跨对话讨论；新增 R-08 多目标收件人语义、目标级 ACK/dispatch 锁范围与失败关闭证据；R-06 专门追踪 Secondary Listener Worker 与 Service Destroy 生命周期。适用于整个项目，不限于 LAN P2P。 |
| [PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md](PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md) | 跨项目可迁移的软件体积、代码规模、结构复杂度、运行资源、构建成本与维护成本持续优化规范；定义质量红线、基线/预算、每批审计、专项审计和验证闭环。属于长期方法规范，不代表优化已实施。 |
| [PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md](PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md) | 跨项目最小必要复杂度、模块化、复用/抽象决策、状态与资源所有权、重构安全、任务前中后审查及工程资产持续改进方法；V1.0 方法基线，需经真实任务渐进验证。 |

## 1.2 TrackingService 核心基座专题

| 文档 | 作用与边界 |
|---|---|
| [TRACKING_SERVICE_STABILITY_GOVERNANCE.md](TRACKING_SERVICE_STABILITY_GOVERNANCE.md) | TrackingService 长期核心基座稳定性治理总纲：目标、不变量、阶段路线、未来功能扩展原则，以及与 LAN P2P 并行推进的边界。 |
| [TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md](TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md) | TrackingService 单文件审计风险台账：记录生命周期、资源及 TS-DB-01～07 数据库风险/审计/验证状态，区分静态结论、隔离 CI 与设备证据。 |
| [TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md](TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md) | TrackingService 专题唯一进度接续入口：含 TS-RES 生命周期专题及 TS-DB-01～07 数据库治理状态、隔离 CI 证据和下一步。 |
| [TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md](TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md) | TrackingService 及其内部组件的状态、线程、执行器、回调、Socket、锁、计时任务和持久化资源所有权契约；为未来功能模块提供安全接入边界。 |
| [TS_DB_06_STORAGE_PRESSURE_VALIDATION.md](TS_DB_06_STORAGE_PRESSURE_VALIDATION.md) | TS-DB-06 Android LanChatStore 长期运行/存储压力验证记录：Robolectric 规模指标与隔离 CI；不覆盖 Python DB，也不代表真机验收或生产清理策略已实施。 |
| [TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md) | TS-DB-07 Python Outbox 容量/TTL 专题：200 条/8 MiB/7 天 TTL 隔离候选与 CI 证据（Run 46855931048，8/8 Jobs）；当前等待 Draft PR #2 独立审查。Inbox 去重、Peer 身份、终态历史、SQLite 空间维护只登记风险，不属于本专题；生产代码未修改。 |
| [TS_DATA_02_LOG_UPLOAD_SNAPSHOT.md](TS_DATA_02_LOG_UPLOAD_SNAPSHOT.md) | TS-DATA-02 日志上传快照/并发清理隔离验证：封存快照、上传租约、保留清理保护、本地 HTTP 200/503 故障注入、连续失败重试文件名稳定性修复、真实 FileLogger.log() 并发写入/保留清理路径、rename失败及回滚成功/失败恢复注入，最终 CI Run 47047132814（8/8 Jobs）；B级反向审查已完成但不等于A级独立审查；已准备ZTE A2023BH/Redmi Note 8/Redmi 4X真机验证矩阵与D1–D6步骤，尚待执行；生产未同步。 |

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
| [LAN_P2P_AP_DUAL_LISTENER_DESIGN.md](LAN_P2P_AP_DUAL_LISTENER_DESIGN.md) | OEM AP/local-interface 候选路径下双 Listener 接入设计，明确单播与广播入口职责边界。 |
| [LAN_P2P_EVENT_DRIVEN_RECOVERY_TEST_BASELINE.md](LAN_P2P_EVENT_DRIVEN_RECOVERY_TEST_BASELINE.md) | 事件驱动恢复的测试基线与观测设计；阅读时注意文档内标注的审计快照和未执行事项。 |
| [LAN_P2P_V2_CONTINUITY_AUDIT.md](LAN_P2P_V2_CONTINUITY_AUDIT.md) | 特定提交范围内的 V2 接续一致性审计报告；属于有明确快照边界的历史审计证据，不等同于当前 HEAD 全量审计。 |
| [LAN_CHAT_MULTI_LISTENER_RUNTIME_AUDIT.md](LAN_CHAT_MULTI_LISTENER_RUNTIME_AUDIT.md) | 多 Listener 运行时审计，记录 Listener 接入、Ingress/ACK/业务分发等实现事实与审计边界。 |
| [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) | 当前实施状态、阶段结果、问题记录、提交/CI 证据及跨对话接续的首要入口。 |
| [LAN_P2P_TODO.md](LAN_P2P_TODO.md) | 未完成事项、后续优先级与验收门槛；任务状态应随实施更新。 |

## 4. 测试、仿真与验收

| 文档 | 作用与边界 |
|---|---|
| [AUTOMATED_SIMULATION_TESTING_GUIDE.md](AUTOMATED_SIMULATION_TESTING_GUIDE.md) | 仿真测试定位、模型质量、生产代码测试映射、三层验证、CI 纪律和推广原则。 |
| [AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md](AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md) | LAN P2P T1—T5 仿真试点复盘；沉淀模型/生产/真机边界、缺陷归因、资源测量、跨平台部署和复用经验。 |
| [LAN_P2P_THREE_NODE_SIMULATION.md](LAN_P2P_THREE_NODE_SIMULATION.md) | 三节点确定性仿真的场景模型、运行入口、覆盖范围和已知限制；对应仓库根目录仿真器及测试文件。 |
| [LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md](LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md) | LAN P2P Python 仿真、Android 生产类、Robolectric/SQLite 测试与真机验收之间的追踪矩阵及未覆盖边界。 |
| [LAN_P2P_SIMULATOR_RISK_GRAPH.md](LAN_P2P_SIMULATOR_RISK_GRAPH.md) | LAN P2P 当前风险图谱：触发条件、影响、已有防护、证据层级、缺口与下一步；分别登记 R-06 Secondary Listener 生命周期证据、R-08 多目标/ACK/dispatch 证据及 R-09 真实设备资源基线缺口；风险编号以风险图谱定义为准。 |
| [LAN_P2P_SIMULATOR_PHASE_REVIEW_2026-11-30.md](LAN_P2P_SIMULATOR_PHASE_REVIEW_2026-11-30.md) | T1—T16 阶段复盘：覆盖成果、缺陷修复证据、未决风险、CI 结果、资源边界与下一阶段建议。 |
| [LAN_P2P_ACCEPTANCE_MATRIX.md](LAN_P2P_ACCEPTANCE_MATRIX.md) | 项目完整验收矩阵，定义必须保留的验收项目和证据门槛。 |
| [LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md](LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md) | 真机验收计划，描述设备、网络拓扑、步骤、观测与记录要求；当前计划文档不代表真机测试已经执行。 |

### 4.1 可复用工程资产模板

| 文档 | 作用 |
|---|---|
| [engineering-assets/DEFECT_LEDGER_TEMPLATE.md](engineering-assets/DEFECT_LEDGER_TEMPLATE.md) | 缺陷分类、根因、修复、生产回归、CI/真机证据及关闭审查的统一台账模板。 |
| [engineering-assets/SIMULATION_RESOURCE_METRICS_TEMPLATE.md](engineering-assets/SIMULATION_RESOURCE_METRICS_TEMPLATE.md) | 仿真分阶段耗时、CI 排队、CPU/内存、测试吞吐和跨环境成本的统一采集模板。 |
| [LAN_P2P_SIMULATION_DEFECT_LEDGER.md](LAN_P2P_SIMULATION_DEFECT_LEDGER.md) | LAN P2P T1—T16 及后续源码审计缺陷台账；区分生产、模型、测试、环境问题和未决边界，记录 R-08 多目标/ACK/dispatch 修复及 SQLite/Robolectric 回归；R-06 生命周期证据单独关联，避免混用风险编号。 |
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
4. 当前实施状态以 [LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md) 为接续入口；具体设计仍以对应专题设计/契约为准。
5. 本索引按当前分支 `feature/lan-p2p-v2-only` 的 `docs/` 文件清单建立。后续目录结构变化必须同步维护。
