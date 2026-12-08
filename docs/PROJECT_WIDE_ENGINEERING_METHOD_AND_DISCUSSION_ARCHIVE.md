# 项目级工程方法体系与讨论档案

> 建立日期：2026-12-01  
> 适用范围：整个 Device Finder 项目及其后续模块，不限于 LAN P2P  
> 文档性质：长期工程方法基线 + 讨论成果档案 + 渐进实施路线  
> 状态：第一版基础已建立；按实际项目风险逐步应用和修订  
> 测试仓库镜像说明：本文件镜像生产仓库同名工程方法档案；生产版本为方法权威，测试副本不构成独立生产授权。  
> 治理边界（2026-12-08）：当前 Stage 0 为 `IN_PROGRESS / NOT PASSED / NOT EXIT`；退出前生产运行时代码、测试、协议、数据库结构和依赖保持只读。Stage 0 退出后先完成 Framework Design Freeze，再进入 Implementation。本档案规定工程方法，不构成任何具体生产实施授权。
> 重要说明：本文件把可访问的讨论内容、已确认原则和工程化整理分层保存。历史聊天并非全部以逐字转录形式提供给本次仓库编辑，因此“讨论档案”中明确标为原话的内容才是逐字引用；其他部分是尽量完整保留观点、论据、决策和边界的结构化记录，不伪称为逐字聊天记录。今后重要讨论应在形成决策时同步追加原话摘录和决策记录。

---

## 1. 为什么建立这套长期工程方法

本项目的工程投入不应只换来一次功能交付或一次测试通过。开发过程中形成的分析、问题、假设、反例、修复、验证、经验和问答，应逐步转化为可检索、可复用、可持续改进的工程资产。

这套方法的目标不只是“多写测试”或“建设一个仿真器”，而是建立一套贯穿工程全生命周期的工作方式：

- 问题出现之前：识别风险、明确边界、定义不变量、设计观测与验证方法。
- 问题发生之中：保存现场、缩小范围、区分事实与假设、构造可复现证据、严格归因。
- 问题解决之后：验证修复、回归旧场景、评估副作用、更新风险知识、沉淀可复用资产。
- 新模块开始之前：查阅已有方法和相似缺陷，选择适合的抽象和测试层级，不从零重复踩坑。
- 系统演进过程中：依据实际证据渐进扩展方法，不为追求“通用平台”而提前过度设计。

**核心目标：让每次工程投入都能减少未来重复劳动、降低缺陷复发概率，并提升整个项目的可验证性和长期质量。**

## 2. 适用范围与不强制统一的边界

这套方法属于项目级工程资产，可用于：

- Android 核心服务、后台任务和生命周期管理；
- LAN P2P 网络发现、路径验证、消息投递与群聊；
- 文件传输、分片、校验、断点续传和恢复；
- Rescue2 / Server2、中继、命令队列和跨网络通信；
- 远程诊断、报告采集、批次回传和任务恢复；
- 设备发现、设备管理、在线/离线状态同步；
- 定位、网络感知、自适应路由和降级恢复；
- 未来新增的服务端、客户端或其他功能模块。

跨模块复用的是工程能力和验证方法，不是把不同业务强行塞进同一个业务模型。

可以复用的公共能力包括：逻辑时钟、事件记录、故障注入、状态快照、固定随机种子、确定性重放、最小反例缩减、风险台账、证据分级、资源测量模板和统一报告格式。

必须按模块独立定义的内容包括：业务实体、业务状态机、协议语义、成功条件、权限与信任边界、持久化语义和模块专属不变量。

LAN P2P 是首个试点，不是这套方法的唯一适用对象；Rescue2/RDS 试点形成的经验也可以迁移，但两条产品工作线和各自测试结论必须分开记录，不能混淆。

## 3. 十条长期工程原则

1. **建模行为边界，而不是模拟整台设备。** 只抽象系统在目标模块可观察、可控制、可验证的行为；不复制整个 Android 或真实网络栈。
2. **分离设备、网络域、路径和业务身份。** 终端数、网络域数、路径数和业务目标数分别计量，避免把不同概念混为一谈。
3. **通过对称性约简控制组合爆炸。** 普通、同构节点可批量抽象；异常节点、关键路径和特殊角色单独建模。压缩探索规模，不压缩真实业务身份和独立结果。
4. **以状态机、关键不变量和事件顺序为核心。** 不只验证最终结果，还验证过程中资源所有权、身份、隔离、预算和生命周期约束。
5. **失败尽可能缩减为最小反例。** 保存输入、固定种子、事件轨迹和状态快照；删除无关节点、路径、消息和事件，得到可复现的最小失败序列。
6. **正确性、资源复杂度和性能分别验证。** 不以功能正确推断资源合理，也不以模型耗时冒充真实设备性能。
7. **模型、生产代码、平台和真机证据分层。** 各层只证明自身覆盖范围，不能把低层模型通过外推成高层环境可靠。
8. **覆盖质量看风险维度、交互和状态转换，不只看测试数量。** 场景数和测试数不是质量本身。
9. **每个缺陷都要沉淀为知识资产。** 记录证据、最小反例、根因、修复位置、修复前失败、修复后通过、适用范围和剩余限制。
10. **渐进建设，始终衡量收益与成本。** 每项新能力说明它解决的风险、实现/维护成本、运行成本、复用价值和替代方案；不为复杂而复杂。

## 4. 三条不可突破的设计红线

### 红线一：仿真器不能自己证明自己正确

环境模型、生产行为验证和独立正确性判定必须有清晰边界。模型不能通过复制生产实现来伪装独立验证；Oracle 不能只是复述模型的预期；模型自身也必须有自检和校准证据。

### 红线二：测试数量不能替代测试质量

不得以大量低价值场景、重复组合或测试总数宣称覆盖充分。必须说明覆盖了哪些风险、状态转换、交互、生产代码边界和证据层级，以及哪些风险仍未覆盖。

### 红线三：不能为了模型复杂度牺牲工程效率

任何新抽象、新测试层、新工具或平台化工作，都必须说明具体收益、建设成本、长期维护成本和适用范围。若简单测试、生产类单元测试或少量真实环境验证更有效，就不应强行引入仿真。

## 5. 三种模型/验证职责必须分离

### 5.1 环境模型（Environment Model）

描述外部世界：设备、接口、网络域、路径、可达性、时延、丢包、资源可用性、系统事件和故障条件。

每个环境行为都应标注依据来源：
- 平台明确保证；
- 平台允许但不保证；
- OEM/设备差异；
- 测试主动注入的故障；
- 未知或待验证。

不能把“某个设备曾经这样表现”写成所有 Android 设备的普遍保证。

### 5.2 生产行为模型/生产代码验证（Production Behavior）

尽可能让真实生产类、真实持久化逻辑或可控依赖下的生产调用路径参与测试。参考模型可以帮助探索规则，但不能代替生产实现。

生产测试应优先采用单元测试、Robolectric、SQLite、可控依赖集成测试和必要的契约检查。静态源码断言适合补充架构边界检查，不应替代生产类行为测试。

### 5.3 独立正确性判定（Oracle Model）

独立表达系统必须保持的性质和结果，例如：
- 消息目标集合在发送时冻结；
- 每个目标有独立 ACK、去重、重试和恢复状态；
- 局部 Peer 故障不影响无关 Peer；
- 旧路径/旧资源事件不能污染新代际；
- 资源数量、线程数和重试次数不越过预算；
- 任务撤销后不再产生越权副作用。

Oracle 应尽可能从协议契约、产品要求和不变量推导，而不是从被测实现的当前行为反推。

## 6. 统一抽象层：先分清对象，再决定是否实现公共内核

不同模块不必拥有完全相同的业务模型，但在需要仿真/状态探索时，可采用以下抽象层作为思考模板：

1. **Actor / Device**：具有独立身份、角色和生命周期的参与者。
2. **Interface / Resource**：Actor 持有的接口或资源，例如 STA、AP、Socket、Worker、文件句柄、数据库连接或任务执行器。
3. **Domain**：资源所处的环境域，例如网络域、存储域、服务域或权限域。
4. **Path / Relationship**：Actor 之间或资源之间的关系，带身份、方向、状态、有效期和代际。
5. **Capability / Admission**：某条关系是否经过验证、授权或接纳；候选不等于已认证。
6. **Operation / Delivery**：具体业务操作及其目标集合、状态、结果、重试和幂等语义。
7. **Event / Time**：驱动状态变化的事件及其逻辑时间、顺序和来源。
8. **Oracle / Invariant**：独立判定正确性的约束和性质。

这是一组概念检查表，不要求每个模块都实现全部对象，也不要求所有模块使用同一套类结构。只有当多个模块确实出现相同的基础需求时，才抽取共享工具。

## 7. 控制复杂度：多设备、多路径和群聊

### 7.1 规模不要只用设备数衡量

至少分别记录：
- 设备/Actor 数 N；
- 网络域/资源域数 D；
- 路径/关系数 E；
- 业务目标数 R；
- 并发事件数及状态组合规模。

十几台设备并不意味着要完整仿真十几台 Android。可以用轻量 Peer Agent 表达每台设备的业务身份和必要状态；普通同构节点可分组探索，异常节点和关键链路独立保留。

### 7.2 对称性约简

先按行为角色分类：普通终端、发送方、接收方、离线节点、异常节点、桥接节点、热点提供者、受限路径节点等。

对称节点可以减少重复的探索排列，但每个真实业务目标仍需保留独立身份、独立投递结果和独立故障状态。不能因为它们属于同一类就把 ACK、消息状态或权限合并。

### 7.3 群聊消息模型

群聊不是“一条消息整体成功/失败”，而是“一条逻辑消息 + 多个独立目标投递状态”。

必须验证：
- 发送时冻结接收目标集合；发送后加入的成员不自动成为旧消息目标；
- 每个目标独立 ACK、重试、去重和离线恢复；
- 某一目标 ACK 不得清除其他目标的待投递状态；
- 重复 message_id 不得重复产生业务消息；
- 一个目标的局部故障不应阻断其他目标；
- 成员加入、退出、离线、重连与发送时序交互正确；
- 群聊成员关系、消息投递正确性和资源成本分别验证。

### 7.4 避免笛卡尔积爆炸

不要对所有维度做全组合。采用风险导向代表场景、两两/三维交互覆盖、边界组合和针对性事件顺序探索。只有共享资源、共享状态或存在因果依赖的事件，才需要深入探索危险排列。

## 8. 状态、事件、时间与探索技术

### 8.1 状态机

为关键对象明确状态、进入条件、退出条件、允许的转换和禁止的转换。状态机要能检查生命周期、身份和资源所有权，不只是记录“在线/离线”。

### 8.2 虚拟时间与确定性事件队列

优先使用逻辑时钟和确定性事件队列，避免为了模拟 60 秒、5 分钟或 7 天而真实等待。所有 due time、事件推进和时序断言应使用同一时间基准。

虚拟时间不能替代真实线程调度、系统 Socket 超时、Android 回调顺序和 OEM 行为测试；这些仍需生产集成或真实环境验证。

### 8.3 Property-based Testing

针对不变量生成大量受约束输入，而不是只手工编写固定例子。生成范围必须受模型假设约束，失败要能固定种子并重放。

### 8.4 事件顺序探索与偏序约简

事件顺序可能影响结果，但互不相关的事件无需枚举全部排列。只深入探索共享资源、共享状态或存在因果关系的事件顺序；对互不影响的事件使用 Partial Order Reduction 减少组合。

### 8.5 最小反例缩减

失败时自动或半自动删除无关设备、网络域、路径、消息和事件，直到得到仍能触发失败的最小序列。最小反例应保存为永久回归测试，并保留原始失败轨迹供追溯。

### 8.6 故障注入

按模块语义选择丢包、延迟、重复、乱序、超时、断连、IP/身份变化、资源关闭、旧回调、进程重启、状态损坏、权限撤销、持久化失败等故障。故障注入必须明确作用对象、作用时间和影响范围。

## 9. 关键测试策略

### 9.1 风险图谱

每个风险记录：
- 风险/触发条件；
- 受影响模块和对象；
- 可能后果及严重程度；
- 现有防护机制；
- 已有测试和证据等级；
- 未覆盖交互和剩余不确定性；
- 风险负责人/下一步验证（如项目采用责任人字段）。

测试计划从风险图谱出发，不以“还能加多少测试”为起点。

### 9.2 模型校准

模型行为必须有来源和可信度标签。真实日志、系统文档、生产代码观察、故障注入和推测必须分开标记。出现与真实环境不一致时，先判断是环境差异、模型缺陷、生产缺陷还是证据不足，不得强行让现实迎合模型。

### 9.3 反事实/变异测试

对高价值修复，除了验证修复后通过，还可在隔离测试分支中撤销或破坏关键保护，确认同一回归测试重新失败。优先用于身份认证、代际隔离、Listener/Lease、Outbox/ACK、重试预算、任务授权和群聊目标集合等核心不变量。

变异测试是验证测试灵敏度的工具，不是每个提交都必须运行的昂贵步骤。

### 9.4 故障隔离与传播测试

验证局部故障是否被限制在预期边界：
- 单个 Peer 故障不影响无关 Peer；
- 单条路径失败不影响其他有效路径；
- 一个目标 ACK 不清除其他目标；
- 一个 Listener/Socket 失败不破坏其他 Listener；
- 旧 Worker/旧回调不能污染新 Service 或新代际；
- 一个模块的资源清理不能越权影响另一个模块。

### 9.5 差分测试

把同一契约场景分别交给独立逻辑模型、生产代码测试、Linux/Windows Socket 集成、Android 平台测试等层级，对照共同不变量。平台内部实现可以不同，比较的是契约和可观察结果，不要求所有层的内部细节完全一致。

### 9.6 变形测试（Metamorphic Testing）

在没有简单标准答案时，检查输入变换前后的关系，例如：
- 加入无关 Peer 不应改变原有 Peer 的投递结果；
- 延迟单个 Peer 的 ACK 只应影响该 Peer；
- 增加无关接口不应导致所有现有路径重建；
- 重复同一幂等操作不应增加业务副作用；
- 不改变关键条件的无关事件不应改变最终业务结果。

### 9.7 测试选择优化

根据本次代码改动和风险图谱，先运行高相关测试和相邻边界测试，缩短反馈时间；但必须保留阶段全量回归、周期全量回归和发布前完整验收。快速测试不能替代最终全量测试。

## 10. 正确性、资源和性能分开计量

### 10.1 正确性指标

状态转换合法性、不变量违反数、目标投递结果、重复副作用、错误授权、旧事件污染、恢复成功率和证据完整度。

### 10.2 资源指标

按模块选取：
- 线程/Worker 数；
- Socket/Listener/句柄数；
- 空闲唤醒与调度次数；
- 网络报文数和字节数；
- Outbox 扫描与数据库查询次数；
- 重试、ACK、超时和无效探测次数；
- 内存/RSS、CPU 时间、磁盘和缓存占用；
- 电量和真实网络流量（仅在具备真实设备测量时报告）。

先建立基线，再设预算或回归门槛。不能凭直觉设定“合理值”，也不能把模型事件数当成真实设备流量。

### 10.3 性能指标

分别记录模型执行时间、生产代码运行时间、CI 排队时间、编译时间、真实设备时延和吞吐。墙钟时间、CPU 时间和排队时间必须分开。

### 10.4 收益成本评估

每项新能力记录：
- 要解决的具体风险；
- 预期减少的人工测试/诊断成本；
- 建设与维护成本；
- 每轮运行成本；
- 是否可跨模块复用；
- 更简单的替代方案；
- 采用、延后或不采用的理由。

## 11. 证据等级与结论用语

建议统一采用以下证据层级：

- **L1：纯逻辑/场景模型。** 证明模型在明确假设下满足规则，不证明生产实现。
- **L2：真实生产代码自动化测试。** 证明被测试的生产类/持久化/资源逻辑在测试条件下满足断言。
- **L3：主机平台集成测试。** 例如 Linux/Windows Socket，证明对应主机平台和测试拓扑下的可观察行为。
- **L4：Android 平台测试。** 证明 Android 平台测试环境中覆盖的行为，不自动涵盖所有 OEM。
- **L5：多型号/OEM 真机验证。** 证明实际设备、系统版本、网络拓扑和操作步骤覆盖范围内的行为。

报告必须写清测试对象、提交基线、设备/环境、场景和限制。L1 通过不能说“生产可靠”；L2 通过不能说“所有 Android 设备可靠”；单台真机通过也不能推断所有 OEM。

## 12. 缺陷诊断与知识沉淀闭环

缺陷分类统一使用：
- `PRODUCTION_DEFECT`：生产实现违反已确认规则，且有生产路径证据；
- `MODEL_DEFECT`：环境/行为模型的身份、时间、事件、状态或故障语义错误；
- `TEST_DEFECT`：测试前置条件、断言、构造、编译或测试 API 使用错误；
- `ENVIRONMENT_FAILURE`：CI、依赖服务、工具链、网络限流或运行环境问题；
- `INCONCLUSIVE`：证据不足，暂不能可靠归类。

固定诊断顺序：
1. 核对测试是否能编译，输入、前置状态和测试环境是否正确；
2. 核对模型假设、逻辑时间、事件顺序和故障注入语义；
3. 核对预期是否对应明确不变量；
4. 构造最小复现并保存现场；
5. 用独立生产类/持久化/资源边界证据确认生产行为；
6. 证据足够后再修复对应层；
7. 增加同层回归及跨层映射；
8. 先跑快速相关回归，再跑受影响旧场景，阶段结束执行全量回归；
9. 更新风险图谱和可靠性知识库。

每个缺陷知识单元至少包括：编号、发现时间、触发条件、脱敏证据、最小反例、违反的不变量、分类、根因、修复文件/提交、修复前失败测试、修复后通过测试、旧场景回归、CI/平台证据、剩余限制、可复用教训。

不能把模型问题误报成生产缺陷，也不能修改模型预期来掩盖生产缺陷。证据不足时保留 `INCONCLUSIVE`，不要为了关闭台账而猜测根因。

## 13. 渐进式实施路线

不做一次性大重构，不先建设庞大通用平台。建议按以下阶段逐步落地，每阶段都应有独立交付和退出条件。

### 阶段 0：建立知识底座（现在开始）

- 建立本方法文档和讨论档案；
- 在项目文档总索引登记；
- 明确方法适用范围、证据边界和三条红线；
- 建立讨论原话、整理结论、工程决策三类记录规则；
- 不修改生产代码，不启动真机验收。

### 阶段 1：统一最小模型与风险边界

- 先选一个当前正在推进的模块；
- 写清对象、身份、状态、事件、时间和不变量；
- 分离环境模型、生产行为验证和 Oracle；
- 建立风险图谱与证据等级；
- 先用已有场景验证模型没有丢失已有能力。

### 阶段 2：生产代码映射和缺陷闭环

- 对关键规则增加直接生产代码测试；
- 失败先归因，再修复；
- 每项修复必须有修复前失败和修复后通过证据；
- 重跑受影响旧场景和阶段全量回归；
- 将缺陷沉淀为永久知识单元。

### 阶段 3：探索能力按需加入

只有遇到实际风险或明确收益时，逐项加入：
- 固定种子与事件重放；
- 故障注入和状态快照；
- 最小反例缩减；
- 性质测试和事件顺序探索；
- 偏序约简；
- 变形、差分和变异测试。

不要为了“功能齐全”一次全部实现。

### 阶段 4：群体规模与资源验证

当模块确实涉及多设备/多目标时，加入轻量 Agent、对称性约简、群聊/多目标投递、局部故障隔离和资源预算；按风险代表场景扩展，不做全维度笛卡尔积。

### 阶段 5：跨模块复用验证

选择第二个真实模块做小规模试点，验证公共工具是否真的可复用。只抽取反复出现且语义稳定的基础能力；不把 LAN P2P 业务对象强行推广到其他模块。

### 阶段 6：持续维护与发布验收

形成按变更范围选测、周期全量、发布前完整回归、真实环境抽样验收的节奏。持续复查风险图谱、资源基线和证据等级。

## 14. 开发过程中的“问题前—问题中—问题后”工作法

### 问题前：预防

- 阅读模块契约、历史缺陷和相关决策；
- 列出本次改动影响的对象、状态、资源和路径；
- 检查风险图谱中已有高风险项；
- 预先定义不变量、日志/指标和回归策略；
- 明确哪些行为可仿真，哪些必须生产测试或真机验证。

### 问题中：诊断

- 保存原始日志、环境信息、版本/commit 和时间线；
- 区分观察事实、推断、假设和未知；
- 不先入为主认定生产代码有错；
- 复现并缩小问题范围；
- 通过独立证据确认属于生产、模型、测试、环境还是证据不足；
- 保留失败原貌，不覆盖原始证据。

### 问题后：固化

- 验证修复本身及相邻边界；
- 重跑受影响旧场景和全量回归；
- 对高价值修复考虑反事实/变异测试；
- 更新缺陷台账、风险图谱、模型校准记录和资源基线；
- 将重要问答、取舍和经验追加到讨论档案；
- 评估该经验能否迁移到其他模块。

## 15. 讨论档案：本轮方法论形成过程

本节保留本轮讨论的核心内容和决策演进。除明确标注“逐字原话”的摘录外，其余内容为忠实整理，不能当作聊天逐字转录。

### 15.1 用户明确提出的目标（逐字原话）

> “同意，我就想把这些讨论一字不落的保存下来，打个基础，现在就开始应用，渐进的应用，遇到问题前问题中问题后昌看这些讨论，远不限于**LAN P2P** 感觉太有价值了”

> “开发过程要能形成资产和长期价值，不只是完成一个项目。”

> “对，开发过程要能形成资产和长期价值，不只是完成一个项目，同意你的建议。”

### 15.2 讨论形成的关键方向（忠实整理）

**从单一仿真器转向项目级工程方法。**  
最初的讨论围绕 LAN P2P 仿真器如何更好地覆盖多设备、多网络域、多路径和群聊。进一步认识到，真正值得长期保存的是背后的工程方法：如何抽象、如何控制组合爆炸、如何校准模型、如何区分生产缺陷与模型/测试问题、如何建立独立 Oracle、如何衡量资源、如何保存失败和修复证据。

**从“测试结果”转向“完整证据链”。**  
一个测试通过数字不能说明覆盖质量。必须追踪风险、触发条件、不变量、生产代码参与程度、平台证据和未验证边界。模型通过、生产代码通过、主机 Socket 通过、Android 平台通过和多型号真机通过应分别报告。

**从“发现问题后修复”转向全生命周期方法。**  
在问题发生前就查阅风险图谱、历史缺陷和模块契约；问题发生中保存现场、分层归因和最小化复现；问题解决后进行相关回归、全量回归、资源评估和知识沉淀。

**从“十几台手机全组合”转向分层抽象。**  
用设备/Actor、接口/资源、网络域、路径/关系、Peer Route/Capability 和业务投递状态表达系统；通过普通节点分组、异常节点单独建模和偏序约简控制复杂度。群聊仍需保留每个目标的独立身份和投递结果。

**从“越通用越好”转向公共内核与独立业务模型。**  
统一的应该是逻辑时钟、事件轨迹、快照、故障注入、重放、反例缩减和报告等基础设施；LAN P2P、文件传输、Rescue2 和其他模块仍应保留各自业务状态机和契约。

### 15.3 八个升级方向（完整主题记录）

1. 风险图谱：把触发条件、模块、后果、防护、已有测试、证据等级和剩余不确定性关联起来。
2. 模型校准：为环境行为标注平台保证、平台允许但不保证、OEM 差异、故障注入或未知等来源。
3. 反事实测试：验证修复后测试通过，并在隔离环境撤销关键修复时让同一测试重新失败。
4. 故障隔离与传播：确认局部 Peer、路径、Listener、Worker 或 Service 故障不会影响无关对象。
5. 资源预算和性能回归：先测基线，再设预算；正确性与资源成本分开验收。
6. 差分测试：将同一契约场景交给逻辑模型、生产代码、Linux/Windows Socket 和 Android 平台，对照共同不变量。
7. 测试选择优化：按代码改动和风险先跑相关测试，但保留阶段、周期和发布前全量回归。
8. 可靠性知识库：每个缺陷保留证据、最小反例、根因、修复位置、修复前后测试、证据等级和剩余限制。

### 15.4 其他已讨论的高级方法（完整主题记录）

- 状态机测试与性质测试；
- 事件顺序探索和 Partial Order Reduction；
- 最小反例自动缩减；
- 固定随机种子、事件轨迹和确定性重放；
- 虚拟时间与确定性事件队列；
- 控制面与数据面分离；
- 故障注入与故障传播隔离；
- 变形测试 Metamorphic Testing；
- 变异测试 Mutation Testing；
- 资源复杂度和规模增长曲线；
- 多层证据等级 L1—L5；
- 模型来源校准和风险图谱；
- 可靠性知识库；
- 统一仿真内核 + 模块插件/独立业务模型；
- 按收益成本决定建设顺序，避免过度工程化。

### 15.5 三条设计红线（本轮达成的明确共识）

1. 不允许模拟器自己证明自己正确：环境、生产行为和 Oracle 分离。
2. 不允许测试数量代替测试质量：关注风险、关键不变量、生产代码参与程度和证据等级。
3. 不允许为了模型复杂度牺牲工程效率：每项能力都说明风险收益、开发成本、运行成本、复用价值和替代方案。

### 15.6 渐进实施顺序（本轮建议）

1. 统一模型、状态边界和不变量；
2. 用现有三机测试验证模型没有丢失已有能力；
3. 增加关键路径与多接口状态探索；
4. 增加多机群聊和局部故障；
5. 增加资源计量；
6. 按实际需要逐步加入反例缩减、变异测试、差分测试等高级能力。

风险图谱和证据等级从第一版设计就纳入；其余能力按风险和收益逐项建设，不要求一次性全部实现。

### 15.7 既有讨论中形成的可复用方法闭环

**建模 → 分阶段测试 → 模型校准 → 失败归因 → 生产缺陷确认 → 生产代码修复 → 相关回归 → 旧场景回归 → 全量测试 → 经验固化 → 跨模块复用。**

此闭环源于 LAN P2P 和 Rescue2/RDS 试点经验，但作为工程方法可推广；各模块必须保持各自缺陷台账和证据，不得把一条工作线的测试结论当成另一条工作线的证据。

## 16. 原始讨论保存规则：从现在起尽可能做到逐字

用户提出“讨论一字不落保存”。为避免继续产生不可逆的信息损失，今后按以下规则执行：

1. **原话层**：重要用户问题、原始观点、关键助手答复和明确决策，尽可能保留原文，不擅自润色或压缩；长讨论可按主题分卷。
2. **整理层**：在原话之后另写摘要、结构化结论、术语解释和行动项；不得覆盖原话。
3. **决策层**：每项决定记录日期、提出背景、选择、未选方案、理由、适用范围、状态（建议/已同意/已实施/已验证）和证据。
4. **来源层**：每段标明日期/会话主题/来源；无法恢复完整原始文本时明确标注“摘要/忠实整理”，不能冒充逐字稿。
5. **版本层**：只追加或修订整理层；历史原话不静默改写。若需纠错，保留原文并追加更正说明。
6. **索引层**：所有档案必须在 `docs/README.md` 登记，并注明用途、适用范围、状态和证据边界。
7. **跨模块层**：按主题检索和引用，不把不同模块的缺陷、日志、测试结论混为一谈。
8. **持续层**：每个阶段结束、重要决策形成、缺陷关闭或复盘完成时，追加一次记录，不等待项目结束后再补记。

**历史完整性说明：** 本次能访问到的是当前对话、项目上下文和先前讨论摘要，并非所有历史消息的完整原始逐字文本。因此不能声称已把过去全部讨论逐字恢复。本文件已保存当前可恢复的主要观点、原则、决策和明确原话；若以后能重新取得某段原始消息，再以原文补入对应档案位置。

## 17. 每次工程任务开始时的简短检查清单

- [ ] 是否查阅本方法文档及相关模块档案？
- [ ] 本次目标、非目标和边界是否明确？
- [ ] 关键对象、身份、状态、事件和不变量是否清楚？
- [ ] 环境模型、生产代码验证和 Oracle 是否分离？
- [ ] 风险图谱是否覆盖本次改动？
- [ ] 是否区分事实、推断、假设和未知？
- [ ] 测试是否覆盖关键状态转换与交互，而不只是正常路径？
- [ ] 是否有独立生产代码证据？
- [ ] 是否需要平台/真机证据，且是否得到授权？
- [ ] 是否考虑局部故障隔离和资源预算？
- [ ] 是否能保存失败轨迹并形成最小反例？
- [ ] 是否安排相关回归、旧场景回归和必要的全量回归？
- [ ] 是否记录耗时、资源、证据等级和剩余风险？
- [ ] 是否把本轮有价值的问答、决策和缺陷经验追加到档案？

## 18. 当前状态与下一步

- 本文件建立项目级方法底座；不表示所有能力已实现。
- 现有 LAN P2P 三节点模拟器、T1—T16 场景和既有 CI 结果仍按各自阶段文档记录，不因本文件建立而扩大其证据范围。
- Rescue2/RDS 试点继续按封存边界管理；本方法可复用，但不自动恢复其产品工作线。
- 当前不启动真机验收，不因方法文档建立而修改生产代码。
- 下一步从“方法底座”转入“最小实践”：选择当前正在推进的 LAN P2P 仿真工作，先用风险图谱、证据等级、模型校准和问题归因流程做一次小范围应用；确认收益后再推广到其他模块。
- 每次应用都记录：采用了哪些方法、解决了什么问题、成本是多少、发现哪些不足、哪些能力暂缓，以及是否值得跨模块复用。

---

**长期原则：先把讨论保存下来，再把方法用起来；先小范围验证，再逐步推广；让每次问题处理都为下一次工程工作留下更好的工具、证据和知识。**
---

## 19. 持续讨论原文与决策追加规则

本节采用追加式维护：已经保存的历史记录不因后续观点变化而覆盖。出现新证据或决策变化时，追加新记录并注明日期、适用范围和被替代的旧结论。

### 19.1 逐字记录原则

- 对当前对话中可访问的原始消息，按原顺序保存用户与助手的重要讨论原文，不改写、不润色、不删减；代码、命令、文件名、提交号和技术标识保持原样。
- 原文之后可以另附“工程化整理”“已确认决策”“尚未决策事项”和“实施状态”，但不得用整理稿替代原文。
- 对无法从当前可访问上下文恢复的历史聊天，不得声称已逐字保存；应明确标注为忠实整理或摘要，并保留其证据边界。
- 后续每次形成重要工程方法讨论时，在讨论结束或阶段决策形成时追加原文记录；若讨论跨多轮，按时间顺序连续追加，避免只保存最后结论。
- 讨论中的建议、用户同意的决定、已实施事项和验证通过的事实必须分别标识，不能把“同意方向”写成“已完成”。

### 19.2 本轮可访问原文（2026-12-01）

以下保留本轮可访问的关键消息原文。标点、大小写和原始表达按对话保留。

**用户：**

> 同意，我就想把这些讨论一字不落的保存下来，打个基础，现在就开始应用，渐进的应用，遇到问题前问题中问题后昌看这些讨论，远不限于**LAN P2P**  感觉太有价值了

**助手：**

> 同意。我们把这次讨论正式提升为项目级的长期工程方法，而不是只给 LAN P2P 模拟器增加几项功能。
>
> 我会按两个目标推进：
>
> 1. **完整保存讨论，形成长期知识资产。** 尽可能逐字保留原始问答、方案、原则、取舍和未决问题；不把原文压缩成摘要来代替。另建一份结构化索引，方便以后在问题出现前、排查过程中和修复后快速查阅。
> 2. **渐进应用，不搞大规模重构。** 先把最小核心方法落到现有模拟器和开发流程，再根据真实问题逐步引入风险图谱、模型校准、反例缩减、变异测试、差分测试等能力。每项都要有明确收益、成本和适用边界。
>
> 你补充的 CI 要求也很重要：**文档、索引、说明等纯文档修改，不应触发 Build APK 或其他 CI。** 我会把它作为仓库自动化规则来检查，而不只是口头约定。代码、测试、构建配置等可能影响软件行为的修改，仍按必要范围触发检查；不能为了省 CI 而漏掉该跑的验证。

**用户：**

> 好的继续，顺便调整下，提交文档等不必要的文件修改就不要触&#x53D1;**&#x20;CI&#x20;**&#x20; 了



**助手（分支与工作流核查后的说明）：**

> 我先核对了当前分支，发现有个好消息：仓库已经存在项目级工程方法档案入口，最新分支提交 d0bce192 也已经建立了相关索引，不需要另起炉灶。
>
> CI 方面也找到了一个具体问题：当前 push 已经按文件路径过滤，纯文档提交通常不会启动工作流；但 pull_request 触发器没有路径过滤，所以即使 PR 只改文档，也会运行 Python、模拟器等验证任务。这正是需要补上的地方。

**助手（进一步分析 GitHub PR 路径过滤语义后的说明）：**

> 还有一个容易忽略的 GitHub 细节：PR 的路径过滤看的是整个 PR 相对目标分支的变更，不只是刚推上去的那一个提交。因此，如果一个 PR 已经包含代码修改，后来只补一份文档，单靠 paths-ignore 仍可能再次触发 CI。
>
> 为了真正减少这种重复运行，我准备把策略调整得更准确：CI 以受路径过滤的分支 push 为主，不再因每次 PR synchronize 重复启动；PR 页面仍能看到对应提交的检查结果。手动 workflow_dispatch 仍保留。这样代码提交照常验证，纯文档提交不触发，文档与代码混合提交仍触发必要验证。

### 19.3 本轮已确认的工程决策

1. 项目级工程方法不局限于 LAN P2P，适用于 Device Finder 后续模块；复用测试基础设施和工程原则，但不强制统一各模块业务模型。
2. 讨论记录与工程化整理分开保存；可访问的原文按时间顺序逐字追加，无法恢复的历史内容明确标注为整理稿，不冒充逐字稿。
3. 工程方法渐进应用：先建立最小核心边界和证据规则，再按风险和实际收益增加高级测试能力；不启动一次性大重构。
4. 纯文档提交不应触发 CI；文档与源代码混合修改时，源代码对应的必要验证仍应运行。
5. 修改 CI 工作流本身属于自动化配置变更，应允许一次必要的工作流验证；后续纯文档变更不应触发该工作流。
6. 不以减少 CI 次数为由跳过代码、测试、构建配置和工作流变更所需的验证。

### 19.4 CI 路径过滤与触发策略

- push 触发器使用源代码、测试和构建输入路径白名单；纯 docs/** 文档提交、纯 Markdown 文档提交不会触发 Build APK 工作流。
- 本项目不再使用 pull_request 事件重复触发同一套 CI。代码提交推送到受监控分支时运行一次检查；对应提交的检查结果仍可在 PR 页面查看。
- 文档与源代码混合提交时，因源代码路径命中白名单，仍会触发必要验证。
- CI 工作流配置文件本身属于受监控路径，修改它会触发一次必要验证；手动 workflow_dispatch 仍可按需运行完整工作流。
- 此策略适用于本仓库当前以同仓库分支 push 为主的协作方式。若未来引入仅通过 PR 提交、不会向受监控分支 push 的外部贡献流程，应另行设计 PR 验证入口，不能假设当前 push 工作流会覆盖 fork PR。
- 以实际 Actions 触发记录验证策略效果；YAML 静态配置本身不是运行结果证据。

---

## 20. 第一次渐进应用记录（2026-12-01）

### 20.1 本轮实际采用的方法

1. 风险图谱先于测试扩张：依据 T1—T16 阶段复盘、生产追踪矩阵、缺陷台账和当前生产源码，建立 LAN P2P 第一版风险图谱；没有增加新的仿真场景或测试数量。
2. 证据分级：明确区分 L1 模型、L2 生产类自动化、L3 主机 Socket、L4 Android 平台和 L5 真机；当前没有把 CI 绿灯外推为 Android/OEM 网络可靠性。
3. 模型校准：把 2026-11-29 现场日志线索与模型假设分开；HELLO RX/ACK TX 未形成 ACK RX/route verified 证据时，登记为观测缺口，不直接判生产缺陷。
4. 独立源码审计：在当前分支抽查 TrackingService 与 LanChatStore，确认 Listener 失败计数重置顺序问题，并登记为待修复生产缺陷；另将 Peer 单行持久化与运行时多路径之间的差距登记为设计/持久化风险。
5. 成本控制：本轮只新增风险图谱与台账/索引记录，不改生产代码、不增加测试场景、不启动真机验收。

### 20.2 本轮发现与未做事项

- 新增风险图谱：LAN_P2P_SIMULATOR_RISK_GRAPH.md。
- 新增缺陷台账条目：LAN-POSTT16-PROD-003，源码证据绑定 TrackingService Blob 51a731754c57e2af81af8400b17fa549ebed1ea3。
- R-02 的 SQLite 证据绑定 LanChatStore Blob 1e042d78c55cda2ddd0a73a0bc86ac73c5dc7218；是否需要跨 Service 持久化多路径仍需产品契约决策。
- 未修改生产代码、测试代码、仿真器代码或构建配置。
- 未启动真机验收。
- 下一步建议先为 R-01 建立生产代码回归，再实施最小修复；但本轮没有擅自修改生产代码。

### 20.3 当前状态

本轮是项目级方法的第一次实际应用，交付的是风险与证据底座，不是生产缺陷修复完成声明。后续按 R-01、R-02、R-05 顺序逐项处理，并持续维护风险图谱、缺陷台账和原文讨论档案。

---

## 21. R-01 修复验证与 R-02 持久化职责边界澄清（2026-12-01）

### 21.1 R-01：生产缺陷修复与证据升级

- 修复提交：`724bda901c2e4586fa2dcf5b27413dd745c7148a`。
- 新增 `LanChatListenerRetryBackoff` 作为小型、可独立测试的退避状态组件；保留原策略的 5 秒首档、3 倍递增和 5 分钟封顶。
- TrackingService 只有在当前 Ingress Context/Lease 捕获成功后才清零连续失败计数；Socket 已发布但 Lease 捕获失败不再误判为 Listener 就绪。
- Bind、Lease 捕获和接收循环失败统一进入连续失败预算；主动停止、Service 销毁和网络代际交接不计作重试失败。
- Beacon 与 Outbox 恢复调度移到 Ingress Lease 验证成功之后。
- `LanChatListenerRetryBackoffTest` 覆盖首档、递增、上限及成功就绪重置。
- CI Run `46470964419`：8/8 Jobs success；Android 命令包含 `gradle testDebugUnitTest assembleDebug` 与 `gradle assembleRelease -PincludeDiagnostics=false`。
- 证据级别提升为 L2（生产类自动化测试/构建）；没有 L4 Android 平台网络或 L5 OEM 真机证据，真机验收仍暂停。

### 21.2 R-02：为什么不把已认证多路径直接写入 SQLite

本轮重新核对了 `LanPathIdentity`、`LanChatPathRegistry`、`LanChatStore`、`TrackingService` 及相关测试，结论是此前将单行 Peer 持久化直接视为多路径缺陷，判断过早。

- `LanChatPathRegistry` 的运行态结构是 Peer ID → Path Fingerprint → PeerRoute；同一 Peer 可同时拥有 STA/AP 两条独立认证路由。
- `PeerRoute` 绑定当前路径 Listener Generation；`RouteBinding` 捕获确切 Listener/Socket。
- `LanPathIdentity` 明确声明其身份仅在 Service 生命周期内有效，不可持久化或作为认证授权凭据。
- `lan_peers` 的单行记录主要承担 Peer 级最新 endpoint 提示和单监听兼容 fallback；`hasFreshVerifiedPeerRoute` 还要求匹配当前 path fingerprint、listener generation、service instance、endpoint 与有效租约。新 Service Instance 不可直接复用旧记录。
- `TrackingService` 收到匹配挑战 ACK 后，先写入持久化候选，再向当前 Path Registry 准入；准入成功后才标记 durable compatibility hint。运行态多路径 Registry 与持久化 Peer 级提示职责不同。
- 现有 `LanChatPathRegistryTest` 已覆盖同一 Peer STA/AP 双路径和并发准入；`LanChatStoreCachedRouteTest` 已覆盖 Registry admission 前拒绝、Service Instance/Generation/Path/Endpoint 精确匹配与租约过期拒绝。

**设计决策：当前不修改 SQLite schema，不增加 Peer×Path 持久化认证路由表。** 进程/Service 重建后旧 Path Identity、Listener、Socket、Generation 不再有效；必须重新发现、挑战并完成 Registry admission。若未来产品确实要求重启后快速尝试多个旧 endpoint，可以另行保存“未授权候选 endpoint”集合，但它只能触发重新挑战，不能成为可信路由。

本次把 R-02 从“高优先级疑似持久化缺陷”调整为“设计边界已澄清，当前不是已确认缺陷”。这是一次通过证据排除不必要重构的结果，也符合不为复杂度而复杂化的工程原则。

### 21.3 下一步

- 不扩张 R-02 的数据库结构。
- 下一项转向 R-05：评估 fragment ingress 到最终 ACK 的最小生产协调边界，先做测试覆盖差距审计，不立即重构 TrackingService。

---

## 22. R-05 分片接收链生产协调层覆盖审计（2026-12-01）

### 22.1 已确认的生产流程

本轮只读审计当前 `TrackingService.java`（Blob SHA `663789cf3691a68a03d8c5694a87cf12305eca8b`）与 `LanChatStore.java`，没有修改代码。

- UDP ingress 在 `handleLanRealtimePacket()` 解析 `chat.fragment`，做基本字段校验和 ingress context 检查后，将工作提交到既有 `lanChatIoExecutor`。
- `processAuthenticatedLanChatFragment()` 首先调用 `storeIncomingFragment()`；只有 stored/duplicate/complete 结果继续处理，rejected 不发送 fragment ACK。
- 分片持久化成功后尝试发送 fragment ACK；fragment ACK 只代表该片段已进入接收缓存，不代表完整消息已送达。
- 随后读取 SQLite 中的 session；数量不完整则等待后续片段。数量齐全时逐项校验 receiver scope、sender、message ID、fragment count、total bytes、创建时间和 SHA-256，再调用 `LanP2pFragments.assemble()`。
- 整体重组成功后调用 `persistIncomingLanChat()` 写入 durable Inbox。只有 Inbox commit 成功才清理 partial session 并尝试发送最终 `chat.ack`。
- fragment ACK 与最终 chat ACK 是两个不同的确认边界；最终 ACK 发送函数还会再次验证 Dispatch Context。

### 22.2 已有测试覆盖及其边界

| 测试资产 | 已覆盖内容 | 没有证明的内容 |
|---|---|---|
| `LanP2pFragmentsTest` | UTF-8 分片/乱序重组、长度边界、缺片/重复/不一致、摘要和编码错误 | TrackingService 如何调用算法、何时 ACK |
| `LanChatStoreFragmentSessionTest` | SQLite partial session、Store 关闭重开、读取和测试手动重组、重复片、冲突元数据、上限和 TTL | 生产接收协调方法是否按正确顺序串接 Store、Inbox 和 ACK |
| `LanChatStorePersistenceTest` | 发送端逐目标 fragment ACK bitmap、幂等和持久化约束 | 接收端 fragment ACK 与最终 ACK 的真实协调顺序 |
| Path Registry / Lease 测试 | 当前 Listener/Path/Generation 隔离 | fragment 接收流程跨各阶段失效时的完整行为 |

因此，准确结论不是“分片没有测试”，而是：分片算法、SQLite 存储、发送端 ACK ledger 均有分段证据；**生产接收协调层缺少直接集成测试**。不能把分段测试相加后宣称完整接收链已经验证。

### 22.3 本轮风险判断

没有发现足以确认的生产缺陷。需要重点保护的边界是：

1. Fragment cache commit 成功但 fragment ACK 发送失败，发送端重传时应幂等处理。
2. 最后一片持久化后、Inbox commit 前中断，重启后完成探测应能再次触发重组。
3. Inbox commit 失败时必须 withholding final chat.ack，并保留 partial cache。
4. Inbox commit 成功但 final ACK 丢失时，重复片/完成探测应再次确认 durable Inbox，不产生重复消息。
5. Ingress Path/Lease 在处理过程中失效时，不得从旧 Socket 发送 ACK；已持久化数据不能被错误删除。
6. 并发重复分片不能导致重复 Inbox 或 receive key 永久占用。

### 22.4 下一批最小实现方案

- 只抽取生产接收协调顺序，不抽取 DatagramSocket、Network、Executor 或 Path/Lease 所有权。
- TrackingService 继续负责 ingress、线程/队列、Dispatch Context 检查和真实 ACK 发送。
- 新增一个很薄的 package-private 协调 seam，让生产方法与 Robolectric 测试共同调用同一段“持久化片段—加载—重组—Inbox commit—清理—最终 ACK”协调逻辑。
- 测试使用真实 SQLite `LanChatStore`，ACK 和 Inbox 提交用可控回调注入；不引入新线程、定时轮询或 Python 场景。
- 先覆盖正常乱序、重复片、fragment ACK 失败、Inbox 失败、final ACK 丢失后探测、stale ingress 和 Store 重开恢复；若 seam 设计不能忠实保留现有生产顺序，则停止抽取，改用更窄的测试入口。

本轮交付是测试差距审计与实施边界，不是生产接收链修复或通过声明。

---

## 23. R-05 发现分片最终 ACK 丢失恢复缺陷并提交修复（2026-12-01）

### 23.1 从覆盖缺口继续追踪到真实生产缺陷

在逐段审计 fragment ingress、SQLite partial cache、重组、Inbox commit 和最终 ACK 后，发现一个确定的控制流缺陷：

1. 接收端已收齐分片，完成整体摘要校验并成功写入 durable Inbox。
2. 接收端随后删除 partial fragment session。
3. 如果 final `chat.ack` 丢失，发送端现有 selective-repeat 逻辑会发出最后一个 fragment completion probe，期待接收端重复 final ACK。
4. 修复前接收端未先检查 durable Inbox，而是把该片段当成新 session 的第一片；因为其他分片已清理，session 永远不完整，因此不会重发 final ACK。

这不是“测试还不够多”的抽象担忧，而是由生产代码两端既有逻辑组合出的确定失败序列。它解释了为什么必须把控制面、持久化状态和 ACK 语义放在同一条链上审查。

### 23.2 修复设计

- `LanChatStore.storeIncomingFragment()` 在创建新 partial session 前，检查同一 receiver/sender/message 的 Inbox。
- 只有创建时间、UTF-8 字节数和 SHA-256 与当前 fragment session 元数据完全一致，才返回 `delivered`；冲突摘要或创建时间必须拒绝。
- 新增 `LanP2pFragments.matchesBodyDigest()` 复用统一 UTF-8/SHA-256 规则。
- 新增 `LanChatFragmentReceiveCoordinator`，把生产代码与测试共享的接收协调顺序集中起来：fragment durable cache → fragment ACK → load/reassemble → Inbox commit → cache cleanup → final ACK。
- TrackingService 仍然拥有真实 Socket、Executor、Ingress Context/Lease、pending receive gate 和 ACK 发送；没有把网络资源生命周期抽象到新组件，也没有增加线程或定时轮询。
- 已提交修复：`18f05fc5377d6c485f9bf02f0cef424edc6f8322`。

### 23.3 回归保护

新增：
- `LanChatFragmentReceiveCoordinatorTest`：乱序完整接收；Inbox commit 失败时不发 final ACK且保留缓存；final ACK 丢失后 completion probe 重发 ACK、不重建 partial session、不重复写 Inbox；stale ingress 不持久化/ACK。
- `LanChatStoreDeliveredFragmentTest`：已提交 Inbox 的匹配摘要返回 delivered；相同 message ID 但正文摘要或创建时间冲突时拒绝。

初始记录时 CI 尚未完成；最终结果已在 23.5 节追加，状态以该节为准。

### 23.4 本轮方法收益

- 风险图谱引导审查进入完整状态链，而不是只看单个 Store API。
- 发送端 completion probe 与接收端 cache cleanup 被放在同一个因果序列里，暴露出单组件测试难以发现的问题。
- 采用很薄的生产协调 seam，使测试验证真实生产顺序，而不是复制一套模拟实现。
- 保留 TrackingService 的资源所有权，避免为可测试性进行大规模 Service 拆分。
- 未增加 Python 三节点场景；这类 SQLite/ACK 协调问题应由 Android 生产代码测试覆盖。



### 23.5 R-05 最终 CI 验证与证据升级（2026-12-01）

- 最终 CI Run：[46476367356](https://github.com/shua00/rebackmyphone3/actions/runs/46476367356)，8/8 Jobs success。
- 成功 Job：Android 变更检测；Rescue2 参考模型 Linux/Windows；三节点模拟器 Linux/Windows；Windows Socket Binding；Python validation；Android build。
- Android build 的 `Build APK`、`Label APK variants`、`Upload APK` 三个步骤均成功。
- 中间失败的归因必须保留：Run `46475190574` 的旧 Python 源码契约检查仍假设协调逻辑内联在 TrackingService，属于测试契约过时；Run `46475719416` 仅验证 Python 且 Android 被 path filter 跳过，不能作为 Android 通过证据；Run `46475971599` 的失败是 601 字节/两片测试 fixture 不满足每片 300 字节的分片规则，属于 TEST_DEFECT。fixture 修正为 600 字节/两片后，Run `46476367356` 全部必要检查成功。
- R-05 状态正式提升为 `FIXED_L2_CI_PASSED`。证据包括真实生产协调组件、SQLite/Robolectric 回归和 Android CI 构建/测试；不等于 Android 平台网络 L4 或 OEM 真机 L5 验收。
- 本轮方法收益：把生产缺陷、旧测试契约过时、测试 fixture 错误和“Android job 被跳过”四类不同事实分开归因；只有最终包含 Android build 的完整 Run 才用于关闭 R-05。
- 成本控制：没有为纯文档更新启动 CI；本节是追加式证据记录，不覆盖 23.1—23.4 的历史过程。


---

## 24. R-03 Peer Challenge 认证链可观测性最小改进（2026-12-01）

### 24.1 审计结论：先区分协议安全性与现场可观测性

R-03 的问题起点是 2026-11-29 双端现场日志中出现 HELLO RX / ACK TX，却没有足够证据把事件闭合到 ACK RX / route verified。该现象不能直接证明认证协议存在缺陷，也不能把单向发现成功解释为双向路由认证成功。

对生产路径复核后，确认已有安全不变量应继续保留：

- Peer Route 与当前 Path Identity、Socket、Listener Generation、Resource Lease 绑定。
- 挑战响应必须关联尚未完成的 nonce 与挑战 ingress。
- 定向挑战还要精确匹配预期 Peer ID 和 endpoint；广播挑战允许有效范围内的 Peer 响应。
- 只有经过持久化和 Registry admission 的路由才可成为可用路由。
- 未准入的持久化 Peer 只能作为下一轮挑战候选，不能直接作为授权路径。

因此本轮把 R-03 分类为可观测性/现场证据缺口，而不是新确认的生产认证漏洞。没有放宽认证条件，也没有改变 Registry admission 顺序。

### 24.2 最小实现

- 新增纯逻辑 `LanPeerChallengeAckPolicy`，由生产 `TrackingService` 的 ACK 处理路径直接调用；把现有拒绝条件分类为稳定的原因枚举，便于单元测试和日志归因。
- 对仍处于 pending 的挑战，拒绝日志按 nonce 限制为最多一条，包含短 challenge ID、reason、Peer/expected Peer、expected endpoint、Ingress Path 和 Generation。
- HELLO TX、挑战超时和最终 route verified 日志加入相同短 challenge ID，便于跨两端日志对齐。
- 超时日志表示挑战在窗口内没有被接受的响应；拒绝日志表示收到了响应但未满足当前准入条件。未知/过期 nonce 不逐包记录，避免异常网络下放大日志。
- route verified 日志仍然只在原有持久化和 Registry admission 成功之后产生；诊断日志不是授权条件，也不替代任何认证校验。

修改范围：
- `app/src/main/java/com/example/devicefinder/TrackingService.java`
- 新增 `app/src/main/java/com/example/devicefinder/LanPeerChallengeAckPolicy.java`
- 新增 `app/src/test/java/com/example/devicefinder/LanPeerChallengeAckPolicyTest.java`
- 更新 `tests/test_lan_chat_ingress_ownership_contract.py`

### 24.3 回归与 CI 证据

- Java 策略测试覆盖广播挑战接受、定向 Peer/endpoint 精确匹配、Peer 或 endpoint 不匹配、来源端口无效、空 Peer ID、本机 Peer ID、无 live ingress、nonce 不存在、challenge ingress 缺失/路径不匹配和 stale ingress。
- Python 源码契约测试保护 TrackingService 对策略的实际调用、拒绝诊断的生命周期清理、challenge ID 关联以及拒绝原因枚举。
- 完整 Android CI Run [46512374585](https://github.com/shua00/rebackmyphone3/actions/runs/46512374585)，提交 `ff096739e1f2c75ab5dc58dcdd02a4069d314269`：8/8 Jobs success。Android `Build APK`、`Label APK variants`、`Upload APK` 均成功，Java 策略测试随 Android 单元测试执行。
- 后续 Python CI Run [46512453217](https://github.com/shua00/rebackmyphone3/actions/runs/46512453217)，最新 HEAD `1df38df4da389c2e7357b4ea55eb82f27d0a0dfb)：Python validation success，验证随后补充的源码契约断言。该次只改 Python 测试，Android Job 按 path filter 跳过；Android 证据来自前一个完整 Run，不能把两个 Run 混写成同一个全量运行。
- 本轮证据达到 L2；尚无 L4 Android 平台网络测试或 L5 OEM 真机证据。

### 24.4 方法收益与剩余工作

本轮再次应用了几条可迁移的方法：

1. **先审计不变量，再改代码。** 先确认认证与路径身份约束已经存在，避免把现场日志缺口误诊为协议安全漏洞。
2. **把拒绝原因变成可测试的分类。** 对生产路径中的判定条件抽出纯逻辑策略，生产调用点不变成测试专用替身。
3. **可观测性必须有资源上界。** 每个 pending nonce 最多一条拒绝日志；未知 nonce 不逐包记录；挑战结束时清理诊断状态。
4. **跨运行验证按变更范围组合证据。** 完整 Android Run 验证 Java 生产代码与 Android 测试；后续 Python-only Run 只证明新加的 Python 契约检查，不冒充 Android 构建证据。
5. **保留证据边界。** L2 通过不代表真实热点、VPN 分流、STA/AP、多路由或 OEM Socket 行为已验证。

R-03 当前状态：`IMPLEMENTED_L2_CI_PASSED / FIELD_EVIDENCE_INCOMPLETE`，仍作为现场可观测性风险保留，不计作生产缺陷关闭。

后续在获得现场验收授权后，按 challenge ID 对齐两端 HELLO TX、ACK TX/RX、拒绝原因、超时和 route verified；若有失败，再依据具体 reason 审计 Path/Lease/Generation/Registry，不预先改动认证规则。本轮未启动真机验收。


---

## 25. R-04 连续失败恢复唤醒的有界退避与资源预算（2026-12-01）

### 25.1 从固定重试间隔识别资源放大风险

只读审计发现，`TrackingService.scheduleLanChatRetryAfterFailure()` 在恢复批次失败后使用固定 500ms 延迟。这个问题并非普通离线扫描：无 LAN 路径时原有调度器仍按事件驱动约束停止/不持续重试。风险发生在路径仍可用、但 SQLite 持久化读取、恢复批处理或执行队列持续异常的窗口中。

如果每次失败都安排 500ms 后再次唤醒，持续异常就会形成约 2Hz 的恢复循环，反复触碰 CPU、SQLite 和日志。已有单飞、事件合并、批次上限和 retry budget 能限制并发及单批工作量，却不能代替失败间隔的退避上界。

### 25.2 修复策略与并发正确性

生产修复提交：`fd4d0be54409260810ee802bc0564414c72cded2`。

- 连续失败延迟按 500ms、1s、2s、4s、8s、16s、32s 递增，之后封顶 60s。
- 使用 pending failure wake 标志合并重复安排，避免多个失败回调堆积多个唤醒。
- 每个恢复批次开始时捕获失败计数快照；批次成功后，只有计数仍等于该快照时才通过 CAS 清零。这样一个较早启动的成功批次不会覆盖它运行期间新发生的失败。
- Scheduler 无法安排任务时保留 Handler fallback；Service 销毁时清理 pending 标志与失败计数。
- Java RetryPolicy 测试覆盖所有档位、60s 上限和极大输入；Python 源码契约保护生产接线、唤醒合并、fallback、状态清理和“仅成功批次重置”。

### 25.3 证据和中间失败归因

- 最终完整 CI Run [46515546603](https://github.com/shua00/rebackmyphone3/actions/runs/46515546603)，HEAD `0c4da120dc774e931cdffa66ee67e118c5ae9f47`，8/8 Jobs success；Android Build APK、Label APK variants、Upload APK 均成功。
- 同一 Run 的 Python validation、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型和 Windows Socket Binding 均成功。
- Run [46515256125](https://github.com/shua00/rebackmyphone3/actions/runs/46515256125) 的失败是旧 Python 源码契约仍假设固定 delay 直接传给 Handler，属于测试契约过时；随后 Run [46515414902](https://github.com/shua00/rebackmyphone3/actions/runs/46515414902) 通过更新后的 Python 契约检查，但它是 Python-only，Android 按 path filter 跳过。只有最终 Run [46515546603](https://github.com/shua00/rebackmyphone3/actions/runs/46515546603) 用于确认 Java 生产代码和 Android 单测完整通过。
- 证据等级为 L2；CI 的主机/模型结果不能替代 Android 平台 L4 或 OEM 真机 L5 的资源测量。

### 25.4 可迁移的方法收益

1. **把重试频率当作资源预算的一部分。** 除了限制并发和单批条数，还要限制持续失败时的唤醒频率与最大频率。
2. **区分“无路径”与“有路径但恢复失败”。** 前者应等待网络事件；后者允许有界退避。不能把两种状态合并成统一周期轮询。
3. **并发状态重置必须有因果保护。** 不能因为一个批次成功，就清除它执行期间其他回调刚写入的失败证据；快照加 CAS 将重置条件限定到正确批次。
4. **失败归因要区分生产、测试契约与执行范围。** 旧源码契约失败、Python-only 通过、Android job 被 path filter 跳过，均不能冒充生产回归或完整 Android 验收。
5. **CI 资源证据和设备资源证据分层。** L2 证明实现与回归行为，不能推导真实手机 CPU、耗电、SQLite 负载或网络包量。

R-04 连续失败恢复唤醒子风险当前状态：`FAILURE_WAKE_BACKOFF_FIXED_L2`。更广泛的 Outbox 事件风暴、现场日志关联和真实设备资源基线仍未校准；真机验收继续暂停。


---

## 26. R-06 Secondary Listener Worker 生命周期只读审计（2026-12-01）

### 26.1 审计范围与现有保护

本轮只读检查了 `TrackingService` 的 secondary listener reservation、Thread start、Socket attach、Lease 注册、receive loop、finally、主动停止、路径切换和 Service Destroy；同时检查 `LanChatListenerRuntime`、`LanChatListenerInstance`、`LanPathResourceOwner` 与现有生命周期测试。未修改生产代码和测试代码。

确认的主要保护：

- reservation、Socket attach、Lease/Registry 注册和 Thread attach 均通过 Path Write Gate 与 Service/Path/Owner/Instance 状态协调。
- receive loop 每轮验证 Service Epoch、Path Generation、Owner、Lease、Socket 和 Runtime Instance；receive 返回后再检查一次，避免已退休路径继续处理数据报。
- stop 顺序为撤销 Owner/Lease → 关闭 Socket → interrupt Worker → compare-and-remove Instance。Socket close 和线程操作均在 Runtime monitor / Path Write Gate 外执行。
- Worker finally 再次撤销并关闭资源，按对象身份移除自己；旧 Worker 的迟到 finally 不能移除替代 Instance。
- retry 只在 Worker 非主动停止、Service 未销毁、路径仍有效且实例仍为当前实例时安排；使用有界退避。调度器拒绝任务被统一捕获。
- Service Destroy 先关闭 Service Gate 并撤销所有路径 Owner，再关闭主/次 ingress Socket，之后停止调度器和通信 Executor。

### 26.2 尚未闭合的生命周期证据

Runtime 的类注释明确把 Socket close 和 thread join 留给调用方。Secondary stop 当前执行 Socket close 与 interrupt，但不 bounded join；Service Destroy 对主 Listener 有 1 秒 bounded join，却没有逐个等待 Secondary Worker。

这构成的是**线程退出时延证据缺口**，不是已证实线程泄漏：

- 关闭阻塞中的 DatagramSocket 通常会使 receive 退出，但当前生产类测试没有直接验证真实 receive-loop 在线程关闭后的退出时延。
- 当前测试覆盖了 Lease/Instance 身份、Owner revoke、代际替换、primary↔secondary handoff、Service Destroy 与 queued promotion 交错；没有证明 Android/OEM Socket close 行为，也没有量化正在处理数据报时 Worker finally 的最大收尾时间。
- 未发现旧 Worker 可以在 Lease 已撤销后继续作为有效 ingress，或通过迟到 finally 删除新 Instance 的路径。

因此本轮不新增 `PRODUCTION_DEFECT`，不擅自添加 join，也不改变 Worker 生命周期实现。

### 26.3 最小补证建议

如果后续决定继续自动化补证，优先构造一个真实 Socket 的最小线程测试，而不是扩大模拟器拓扑：

1. Worker 在真实 `DatagramSocket.receive()` 阻塞。
2. 通过与生产一致的顺序 revoke Owner/Lease、close Socket、interrupt Worker。
3. 使用明确的 bounded wait 断言线程退出。
4. 在旧 Worker finally 延迟执行时安装替代 Instance，确认 compare-and-remove 不影响新实例。
5. 再单独覆盖 Worker 已接收数据报、正处于处理阶段时 Service Destroy 的状态边界。

若将来考虑 bounded join，必须先定义调用线程、是否持有 Gate/Runtime/rescueLock、端口释放顺序和最大等待预算；不能为了形式上出现 join 而引入锁内等待或拖慢 Service Destroy。

R-06 当前状态：`INCONCLUSIVE / LIFECYCLE_GUARDS_PRESENT / WORKER_TERMINATION_EVIDENCE_MISSING`。本轮没有生产代码修改，没有新增 CI，也没有启动真机验收。


---

## 27. R-08 多目标投递、收件人生命周期与 ACK/dispatch 竞态审计（2026-12-01）

### 27.1 目标级状态模型已经具备的能力

本轮只读核对了 `LanChatStore`、`TrackingService` 和 Android `LanChatStorePersistenceTest`，确认生产持久化层以 `(message_id, peer_id)` 为目标主键，每个 Peer 独立维护 ACK、attempt budget、endpoint 证据和 fragment ACK bitmap。

已有测试直接覆盖：
- 固定目标在 Store close/reopen 后不变；离线 Peer 即使没有可用 endpoint 也保留为目标。
- 一个目标的 8 次预算耗尽，不阻塞另一个目标继续 markAttempt 和 ACK。
- Peer-scoped recovery 只重置指定 Peer 的 exhausted unacked target，保留其他 Peer 和已 ACK target。
- Fragment ACK bitmap 以 Peer 为维度隔离，重复 ACK 幂等，重启后仍然存在。
- Inbox 以 receiver scope、sender Peer 和 message ID 唯一；相同内容并发提交只保留一条 durable row，复用 message ID 但 body 不同则拒绝。

这说明 T11—T16 不是只有 Python 模型中的目标隔离；Android SQLite/Robolectric 已覆盖多项生产 Store 不变量。它仍然不等于完整的多 Android 群聊端到端或真实设备证据。

### 27.2 严格固定快照与空目标发现窗口之间的契约边界

固定目标消息在 `enqueueWithRecipientSnapshot()` 的同一 SQLite 事务内写入 Outbox 和目标行；已有测试证明重启后新加入的 `lan_peers` 不会扩张该目标集合。

但当消息创建时没有任何已知 Peer，代码采用另一种状态机：
1. 消息保留 `discovery_pending`，deadline 尚未启动。
2. 第一次实际发送时打开 10 秒发现窗口。
3. 窗口内 `markPeerRouteRegistryAdmitted()` 通过 `addDiscoveryPeerToOpenMessages()` 将新验证 Peer 加入仍开放的消息。
4. 普通 authenticated `chat.ack` 可在窗口内创建 ACKed target；长消息首轮 fragment ACK 可创建 message-scoped target（最多 64 个）。
5. 窗口关闭后，迟到 Peer 不再加入，消息进入 `waiting_peers` 或按已有目标状态结算。

T14—T16 和 Android Store 测试明确验证这套动态发现机制。它能处理首次广播时尚未建立任何 Peer 清单的情形，但不满足对所有消息一概而论的严格“发送时冻结目标集合”：route admission 可以在广播之后把一个新出现、尚未证明收到该消息的 Peer 加入旧消息，后续 Outbox retry 可能再向它单播。

因此这不是一个可由代码审计单方面判定的缺陷，而是产品契约冲突：
- **严格冻结方案**：消息首次实际发送时固定空/非空集合；之后任何 Peer route admission 都不能扩张旧消息。未知 Peer 只接收后续新消息。
- **有界动态发现方案**：允许首次广播后的 10 秒将新验证成员纳入该条消息；这是现有实现与 T14—T16 测试表达的行为。

如果项目最终要求“后加入成员不成为旧消息目标”，必须明确它也适用于创建时空目标的消息，并修订生产准入路径及模型测试；不能只保留当前固定目标快照测试就宣称全局满足。

### 27.3 ACK 与 UDP dispatch 的窄竞态

发送线程先调用 `markAttempt()`，SQLite 事务提交 attempt reservation 后再调用 UDP send。ACK 处理运行在独立执行路径，可能在两者之间把该 target 置为 ACKed；发送线程在 `markAttempt()` 返回成功后只重新检查 Path/Route，没有再读取目标 ACK 状态。

该交错可能造成一个已经 ACK 的目标额外收到一个数据报。它不会让 Peer A 的 ACK 改写 Peer B 的 target；Inbox 的唯一键和幂等内容校验会抑制重复显示。当前没有针对这一窄交错的 TrackingService 生产编排级 barrier 测试，因此记录为有限冗余发送风险和测试缺口，而非已证实的消息可靠性缺陷。

补证应使用可控 barrier：暂停在 `markAttempt()` commit 之后、UDP send 之前；让 ACK 线程先提交，再恢复发送线程；明确期望的发送语义并测量额外 datagram。不要仅靠压力循环碰运气。

### 27.4 证据边界与下一步

- 已达到：L2 Android SQLite/Robolectric 对固定目标持久化、独立 ACK/重试/恢复、发现窗口和 Inbox 幂等的证据。
- 未达到：真实 Android 多设备群聊、显式成员离开/移除、跨网络分区、部分送达 UI 和 OEM 后台条件的 L4/L5 证据。
- 当前分类：`L2_STORE_INVARIANTS_PRESENT / DISCOVERY_POLICY_CONFLICT / BOUNDED_REDUNDANT_SEND_RACE_TEST_GAP / DEVICE_UNVERIFIED`。
- 下一步先确定空目标消息是否接受 10 秒动态发现；之后再决定生产修改或仅澄清文档。真机验收继续暂停。

---

## 28. R-08：将路由认证与消息收件人准入分离（2026-12-01）

### 28.1 发现问题的方式

多目标审计没有把“目标表里有 Peer”简单当成正确性，而是沿着 Peer Route Registry admission → SQLite `lan_peers` 更新 → Outbox target insert → retry dispatch 追踪了完整因果链。由此发现 `markPeerRouteRegistryAdmitted()` 同时调用 `addDiscoveryPeerToOpenMessages()`：一个只属于路由生命周期的事件，隐式改变了多条历史消息的收件人集合。

### 28.2 采用的最小边界修正

- 路由认证只回答“这个 Peer 的特定 endpoint/path/listener generation 是否已被当前 Registry 接纳”。
- 消息收件人准入必须有 message-scoped 证据，不能由普通 Peer route admission 代替。
- 删除 route admission 对所有开放 Outbox 的隐式 target fan-out；保留有界首次发现窗口，以及普通消息 ACK/首轮分片 ACK 的消息级接收证据。
- 不改变 TrackingService 的 Socket、Lease、Executor 和 Ingress Context 资源所有权；不为抽象测试而拆散核心 Service。

### 28.3 重要的未决边界

空目标消息的发现窗口仍允许通过该消息自己的 authenticated ACK/fragment ACK 创建 target。若未来产品契约要求连首次广播后的 retry 才收到消息的 Peer 也绝不能成为旧消息目标，则必须引入首个广播 flight 与后续 retry 的可验证区分；不能只删除 ACK admission，否则可能损害首次发现和丢包恢复。这个更强语义应先建立最小反例，再评估协议字段、兼容性、状态持久化和资源成本。

### 28.4 ACK 与发送之间的确定性竞态测试原则

`markAttempt()` 的 SQLite commit 与 `DatagramSocket.send()` 之间存在一个窄窗口。正确补证应使用可控 barrier 固定该窗口、让 ACK 线程先提交，再恢复发送线程；同时观察真实生产 dispatch coordinator 的 datagram 次数。纯 Store 线程压力测试或手工模拟 callback 不足以证明 TrackingService 的实际编排。若未来修复，需要先比较目标锁、发送串行化或发送前状态门的锁范围与接收线程延迟，不应直接把数据库事务跨越 UDP send。

### 28.5 证据纪律

本轮提交 `5baecd3c4367eb48bf0977cfaba063a06359bcb8` 与 `b730b1c5b41fee25202d0855330772d3a8b34f31` 已提交生产实现与 Android 回归，但 GitHub connector 当前未返回关联 workflow run 或 commit checks；因此记录为 CI 待验证，而非通过。真机验收继续暂停。

---

## 29. R-08 跨端收件人准入与并发竞态的确定性补证（2026-12-01）

### 29.1 跨端不变量必须一致

Android 的 Outbox recipient snapshot 与 Python lan_p2p_core/三服务恢复流程属于同一产品语义。若只修 Android markPeerRouteRegistryAdmitted()，但 Python 的 _resume_pending_v2_for_peer() 仍调用 add_discovery_targets_for_peer()，就会出现不同 endpoint 对“后加入成员是否成为旧消息收件人”作出不同回答。因此本轮将 route presence 与 message-scoped recipient evidence 的分离推广到 Rescue2、chat.py、server2。

### 29.2 兼容 shim 的渐进迁移

没有立即删除 Python helper，以免隐藏调用方产生 ImportError。先保留同名兼容入口，但使其只执行过期发现窗口结算、永不创建 target，并从三个生产服务的恢复路径移除调用与导入。这样旧调用即使残留也 fail-safe；后续可在全仓调用审计后单独删除 API。

### 29.3 ACK/dispatch 屏障测试

使用 CountDownLatch 将 sender 固定在 markAttempt() 已提交、UDP 尚未 dispatch 的窗口。测试线程提交一个 delayed ACK 后再释放 sender，观察短消息发送计数与 durable target 状态。该测试将“窄竞态”从推理转为可重复的 L2 并发时序证据。

测试有意记录当前可发生的冗余发送，而不是把它包装成修复成功。短消息本例为一个额外 datagram；长消息当前按 8-fragment flight 发送，需另行量化可能额外发送的分片数。任何后续修复都要比较 per-target gate、ACK 线程等待、UDP send 延迟、锁范围及 SQLite 事务边界，避免用全局锁损害其他 Peer 的并发投递。

### 29.4 CI 证据纪律

Run 46525181109 的 Python validation、Windows Socket Binding、Linux/Windows 三节点模拟器和 Linux/Windows Rescue2 reference model 均成功；APK build 按路径过滤跳过。新增 Android barrier 测试提交后必须取得 testDebugUnitTest、debug APK、slim release APK 的实际结果，才可升级其证据等级。真机验收仍需单独授权。


---

## 30. R-08：目标级 ACK/dispatch 协调的设计取舍与验证边界（2026-12-01）

### 30.1 不把竞态修复做成全局发送锁

本轮继续审查 `markAttempt()` 与 UDP send 之间的窄窗口。ACK executor 与发送线程独立运行，因此仅有 FIFO `lanChatTransmitLock` 并不能串行化 ACK 写入；把 SQLite transaction 跨越 UDP send 也会延长数据库锁持有时间。最终选择按 `(messageId, peerId)` 的公平目标锁，而不是全局 Socket 锁、全局 ACK 锁或整个消息窗口锁。

### 30.2 单数据报临界区

`LanChatTargetDispatchCoordinator` 让最终目标状态复核与一个数据报发送处于同一临界区。普通最终 ACK、fragment ACK bitmap 写入及首轮广播 fragment ACK 的临时目标 admission 也通过同一 key 串行化。每次分片发送后释放锁，让 ACK 能在 flight 中间进入；不把整个 8-fragment window 包在锁里。

最终 ACK 与 fragment ACK 语义必须分开：
- 最终 ACK 一旦提交，任何后续数据报（包括 completion probe）都不得发送。
- Fragment ACK 只表示某一片已经收到，只阻止同一片再次发送；其他未确认片仍可继续。
- 所有 fragment bit 均确认但最终 chat.ack 丢失时，允许发送 completion probe，以触发接收端重放最终 ACK；completion probe 仍受最终 ACK 门禁约束。

### 30.3 故障关闭与资源回收

Store 状态查询对缺失目标、无效位图或 SQLite 读取失败采取 fail-closed 行为，避免“无法确认状态”被当成“可安全发送”。目标锁 entry 只在有调用者等待/执行时存在，引用计数归零即回收；不保留历史 Peer 锁表，不需要周期清理任务。公平锁用于避免连续分片发送无限期插队 ACK。

### 30.4 生产路径与测试映射

生产 `TrackingService` 将固定目标普通单播、分片、完成探测、备用路径和 ACK-driven continuation 汇入同一 dispatch seam；Peer HELLO/Beacon、Peer ACK、接收侧 Chat ACK 回复不属于消息目标数据报，不使用该锁。原 Path Generation/Resource Lease Dispatch Gate 保留，目标门闩不替代网络资源生命周期授权。

新增协调器测试使用 CountDownLatch 固定“当前数据报在途、ACK 等待、数据报释放、ACK 提交、下一次 dispatch 被阻止”的顺序；另覆盖 fragment ACK 局部跳过、completion probe、final ACK 禁止 completion probe、状态读取 fail-closed 和不同 Peer 并发。Python 源码契约也从匹配旧的直接 Socket 调用调整为检查生产 coordinator seam。源码契约过时造成的中间失败被保留记录并修正，没有删除测试。

### 30.5 证据边界与后续改进

最终 CI Run `46536308733` 在 HEAD `635148617660b14318c3abf0befa7f4265c130db` 上 8/8 Jobs success；Android `testDebugUnitTest`、Debug APK、`assembleRelease -PincludeDiagnostics=false` 成功，诊断/精简 APK Artifact 上传成功。该证据说明生产 seam 和编译/自动化回归通过，不是实际 TrackingService UDP 网络注入，也不是多 OEM 真机证据。

已补充 `LanChatStore.isTargetAcked()` / `isTargetFragmentAcked()` 的 SQLite/Robolectric 直接测试：覆盖 pending→fragment ACK→final ACK、缺失 target、损坏 bitmap 和表读取失败。Run `46537380201` 8/8 Jobs success，Android 单测及 Debug/精简 Release APK 成功。下一步转向多目标长消息分片窗口中 ACK 交错的完整状态序列。不能为了覆盖而把整个 TrackingService 拆成过多层，也不能为测试给普通 LAN 快路径增加常驻线程、轮询或额外扫描。


---

## 31. R-08：Store fail-closed 状态查询的 SQLite/Robolectric 补证（2026-12-01）

- `LanChatStore.isTargetAcked()` 和 `isTargetFragmentAcked()` 不再只依赖 coordinator fake-state 测试；新增直接 SQLite/Robolectric 回归。
- `targetDispatchStateQueriesTrackFinalAndFragmentAcks` 覆盖 pending target、两片 bitmap、单片 ACK 后只跳过对应分片、最终 ACK 后所有后续数据报均被阻止。
- `targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows` 覆盖 target row 不存在、bitmap 长度/字符格式损坏、`lan_outbox_targets` 表不可读/不存在时 fail closed。
- CI Run `46537380201`，HEAD `c6ae8dc2a60fb7488ef1879c78f6d686d8c223c5`，8/8 Jobs success；Android `testDebugUnitTest`、Debug APK、`assembleRelease -PincludeDiagnostics=false` 和 Artifact 上传成功。Artifact 813,921 bytes，ID `15435535877`。
- 这补齐了 L2 Store 查询验证，但仍不是真实 UDP 网络注入。后续应验证多目标长消息 ACK 交错，并保留 L4/L5 真机证据缺口。


---

## 32. R-08：多目标长消息 ACK 交错的 SQLite/协调器联合测试（2026-12-01）

新增 `perTargetCoordinatorKeepsLongMessageFragmentAcksIsolatedAcrossPeers`，将真实 `LanChatStore` SQLite/Robolectric 与生产 `LanChatTargetDispatchCoordinator` 组合起来，而不是只用 fake state：

1. 同一 message ID 建立 Peer A、Peer B 两个固定目标，每个目标初始化 10 片 fragment bitmap。
2. A 的 fragment 0 数据报进入目标锁并被 barrier 暂停；A 的 fragment ACK 排队等待该数据报。
3. A 被暂停期间，B 的 fragment 0 仍能通过独立目标锁发送。
4. 放行 A 的数据报后，A 的 fragment ACK 持久化；再次发送 A fragment 0 被阻止，A fragment 1 仍可发送。
5. A 的 final ACK 提交后，A 的 completion probe 被阻止；B fragment 1 仍可发送。
6. 断言 A/B 的发送计数各自独立，且 A final ACK 只改变 A 的持久化 target。

Run `46538150170` 暴露测试末尾断言误把 messageId 与 peerId 的参数顺序写反；这是新增测试断言问题，修正后由 Run `46538201678` 在 HEAD `02f8f013a8d4c3b402e8b3ce087b88ba0a1437fb` 8/8 Jobs success。Android `testDebugUnitTest`、Debug APK、精简 Release APK 和上传均成功；Artifact 813,962 bytes，ID `15435293681`。

该联合测试补充了 L2 多目标/分片 ACK 交错证据，但不等价于实际 TrackingService UDP Socket 注入，也不穷举所有 8-fragment flight ACK 顺序。下一阶段可先扩展完整 flight 的确定性时序，再评估是否需要真实 Android 网络注入；不得直接以该测试替代真机验收。


---

## 33. R-08：八片 flight 内 ACK 到达与选择性重传的确定性验证（2026-12-01）

新增 `eightFragmentFlightInterleavesAcksAndSelectivelyResendsOnlyMissingParts`，使用真实 `LanChatStore` SQLite/Robolectric 和生产 `LanChatTargetDispatchCoordinator`：

- 初始化 10 片目标位图，发送首轮 flight 0..7。
- 在 flight 内确认 fragment 2 和 fragment 7。
- 重试 0..7 时，只有 0、1、3、4、5、6 可以 dispatch；2 和 7 被持久化 ACK bitmap 阻止。
- 随后确认 0..9 全部 fragment，final chat.ack 尚未到达时允许 completion probe。
- 提交最终 ACK 后，即使 completion probe 标记为特殊探测，也必须被 final target state 阻止。

CI Run `46538930829` 对 HEAD `6f54a4317756d304deba61912012fd8bbcc69bb7` 8/8 Jobs success；Android `testDebugUnitTest`、Debug APK、精简 Release APK 和 Artifact 上传成功。Artifact 813,853 bytes，ID `15435587092`。

这项回归覆盖了一个完整 8-fragment flight 的选择性重传和最终 ACK 探测语义，但仍是 Store/coordinator 层测试；没有模拟真实 UDP 丢包、乱序、Socket 关闭或 Android 多路径网络。后续如需扩大测试，应先选定能增加证据价值的具体丢包/乱序时序，不为数量而穷举无意义排列。


---

## 35. R-08：生产目标 dispatch seam 与真实 UDP loopback（2026-12-01）

本轮目标是让测试走生产使用的目标级 dispatch helper，并使用真实 UDP Socket 验证数据报是否真的抵达，而不是再增加只测 coordinator 回调次数的 mock。

1. 将目标级 final-ACK/fragment-ACK 检查与发送 callback 提取为 `LanChatTargetDatagramDispatcher`。它只委托既有 `LanChatTargetDispatchCoordinator`，不拥有 Store、Socket、Path Gate、Path Generation、重试或线程。
2. `TrackingService.dispatchLanChatTargetPacket()` 调用该 dispatcher；callback 仍执行原 `sendLanUdpPacket(LanChatDispatchContext, DatagramPacket, kind)`。ACK mutation helper 也改为使用 dispatcher 的 `runExclusive()`，确保发送和 ACK 使用同一个生产目标 gate。
3. 新增真实 loopback 集成测试：SQLite 持久目标 + 生产 dispatcher + 两个 DatagramSocket。A 的发送 callback 暂停时，A ACK 进入同一目标 gate 队列；B 使用独立目标 gate 成功发包；放行 A 后 ACK 更新持久状态；A 再次 dispatch 返回 false。loopback receiver 实际收到两条数据报（A 首包、B 首包），没有收到 A 的后续包。
4. 两次测试夹具失败均保留记录。第一次路由 endpoint 使用随机临时端口，第二次只修正 DB 清理名仍未修正端口；生产 Store 只允许 8888/8887/8889/8890，因此没有 target row 时 fail-closed 正确拒绝 callback。第三次将 route metadata 改为合法 8888，同时保留 receiver 的临时 loopback 端口，测试通过。这说明测试必须遵循生产协议约束，不能为了方便放宽生产校验。
5. CI Run `46543929483` 8/8 Jobs success；Android unit tests、Debug/精简 Release build、APK variant labeling/upload 成功；Artifact 814,591 bytes（ID `15438231484`）。

方法经验：真实 Socket 测试必须分离“协议路由元数据”和“测试接收端口”；生产输入校验失败时先审查 fixture 是否符合协议，不要为了测试放宽生产安全约束。证据等级为 L2：真实 loopback UDP + SQLite/Robolectric + 生产目标 dispatcher，但没有启动 TrackingService，也没有执行真实 Path Gate/DispatchContext 授权；不可描述为真实 LAN 或真机证据。R-08 保持 OPEN。


---

## 36. R-08：将真实 Path Context / Path Gate 纳入 loopback 数据报测试（2026-12-01）

在真实 UDP loopback + 目标 dispatcher 测试通过后，继续复用已有 `LanChatDispatchContextTest` 的装配方式，而不是新造 Path Gate 或重构 TrackingService。

- 测试构造 `LanPathLifecycle`、当前 `LanPathVersion`、`LanPathResourceOwner`、`LanChatListenerRuntime`、实际 UDP sender Socket Lease、`LanChatDispatchContext` 和 `LanDispatchGate`。
- 目标 dispatcher 的 sender callback 通过 `LanChatDispatchContext.dispatch()` 获取真实 Path Gate 授权，再调用真实 `DatagramSocket.send()`。A 的发送 callback 屏障、A ACK 排队、B 目标并发、A 后续发送抑制仍在同一测试中。
- CI Run `46544902240` 8/8 Jobs success；Android unit tests、Debug/精简 Release 构建、APK 变体标记和上传成功；Artifact 814,824 bytes，ID `15437912998`。
- 这比前一轮增加了真实 Path Lease/Path Gate 授权证据，但仍未调用 TrackingService 私有 `sendLanUdpPacket()` wrapper，也未启动 Service 实例。loopback 不是物理 LAN，不能覆盖真实网络切换、丢包/乱序、Socket close 或 OEM 行为。

工程方法：先寻找并复用已存在的成熟测试装配（本例为 `LanChatDispatchContextTest`），再决定是否提取新 seam；一个测试组合多层现有生产对象，比为测试创建平行抽象更可靠、维护成本更低。


---

## 37. R-08：将 Path Datagram Sender 作为共享生产 helper 测试（2026-12-01）

为避免集成测试复制生产 Path Gate 逻辑，继续提取最薄的发送 helper：

1. 新增 `LanChatPathDatagramSender`，负责校验上下文/socket、调用 `LanChatDispatchContext.dispatch(gate, lifecycle, action)`，并在授权回调中执行实际 `DatagramSocket.send()`；不创建或拥有 Socket/Lease/线程。
2. `TrackingService.sendLanUdpPacket()` 保留原有输入预检查、耗时测量和慢发送日志，实际路径授权与数据报发送委托给 `lanChatPathDatagramSender.send()`。目标级 ACK 门闩仍由 `LanChatTargetDatagramDispatcher` 负责。
3. loopback 测试改为调用同一个 `LanChatPathDatagramSender` helper，测试端不再手写 Path Context dispatch；真实 UDP receiver 验证数据报抵达，ACK/Peer 并发屏障仍保持。
4. 首次 CI Run `46545875291` 中 3 项 Python 源码契约失败，原因是静态测试仍在旧的 TrackingService 方法体中查找已移动到 helper 的 `context.dispatch()` / `socket.send()`，且 A 首包测试回调尚未改为调用共享 helper。已同步修正生产边界契约、测试回调和 source-contract assertions。
5. 最终 CI Run `46546196901` 8/8 Jobs success；Android 单测、Debug/精简 Release 构建和 APK 上传成功；Artifact 815,114 bytes，ID `15438663045`。

方法经验：提取生产 helper 后，静态源码契约必须验证职责边界与调用关系，而不是固守语句所在的文件/方法；集成测试应直接调用共享生产 helper，避免在测试中复制一份“看起来相同”的实现。当前仍未启动完整 TrackingService，也没有物理 LAN 或真实网络故障注入证据。


---

## 38. R-08：验证 Path Lease 撤销后真实 UDP 不再发出（2026-12-01）

在目标 ACK + Path Gate + UDP loopback 组合测试中增加 stale-context 故障交错：

- A/B 两个目标先通过真实 loopback DatagramSocket 成功发出数据报。
- 使用 `LanDispatchGate.withPathWrite(path.identity())` 执行 `owner.revoke()` 与 `runtime.remove(lease)`，模拟 Path Lease 的原子撤销/所有权交接。
- 对仍处于 pending 的 Peer B 再次调用同一 `LanChatTargetDatagramDispatcher` 与 `LanChatPathDatagramSender`。目标级状态检查允许进入 sender，但 sender 的 captured context 已 stale，故抛出 `SocketException`，receiver 未收到第三个数据报。
- CI Run `46546941058` 8/8 Jobs success；Artifact 815,155 bytes（ID `15439595433`）。

该用例明确区分两个独立授权维度：目标 ACK 状态与 Path Lease/Generation 状态。即使目标仍 pending，路径资源撤销也必须在 UDP send 前阻断副作用。证据是 loopback + 真实 Path Gate/Lease 的 L2 集成，不代表物理网络切换或真机验收。

## 2026-12-01 R-08 工程方法补充

本轮优先复用生产目标 dispatch、Path Sender、Lease 和 Lifecycle，只增加最薄测试装配；不为测试而重构整个 TrackingService。


---

## 39. R-08：TrackingService Secondary Listener 销毁边界的最小生命周期测试（2026-12-01）

本轮继续遵循“先复用生产入口、只提取最薄注入边界、不重构整个 TrackingService”的约束。

- 在 `TrackingServiceLifecycleTest` 增加 `destroyRevokesAndStopsSecondaryListenerWorker`。测试创建真实 `TrackingService`，装配 Secondary Listener 的 Path Version、Resource Owner、Runtime Lease 和 loopback DatagramSocket，再通过真实 `controller.destroy()` 触发服务销毁。
- 断言 Owner 被撤销、Socket 关闭、Runtime Instance/Lease 被移除、Worker 收到 interrupt 并退出；生产代码没有改动。
- CI Run `46552854642` 8/8 Jobs success；`:app:testDebugUnitTest`、Debug APK、精简 Release APK 均成功，Artifact ID `15442885277`。
- 证据边界必须准确：Worker 是受控替身，不是完整生产 Secondary receive loop；当前测试没有证明正在处理真实数据报时的所有异步退出行为。
- 只读审计发现 Secondary stop 会 revoke/close/interrupt/remove，但不 join Worker。Executor shutdown 后，已接受任务会被 Store drain 等待；已检查的 packet dispatch 分支对 late submission rejection 有显式处理。现阶段未证明存在 SQLite use-after-close，不应仅因没有 join 就贸然增加阻塞式 join 或改生产生命周期。
- 下一步优先用窄测试覆盖“真实 receive loop 已进入数据报处理时 Destroy”的交错；若不能低成本装配完整生产 loop，则保留为明确风险，不以测试替身冒充生产覆盖。


### 测试命名与证据强度保持一致（2026-12-01）

生命周期测试最初使用 `BeforeStoreDrain` 后缀，但它只断言 `destroy()` 返回前受控 Worker 已退出，并未直接观测 Worker 退出与 SQLite Store drain 的严格先后关系。因此将方法名收窄为 `destroyRevokesAndStopsSecondaryListenerWorker`。这是测试命名修正，不改变测试行为或生产代码。CI Run `46555653201` 8/8 Jobs success，Android 单测、Debug/精简 Release 构建与 Artifact 上传成功（ID `15443426810`）。


---

## 40. R-08：真实 Secondary receive loop 中的 Destroy/数据报处理交错（2026-12-01）

本轮继续执行“复用生产入口、只提取最薄注入边界、不重构整个 TrackingService”。

- `39803b09` 在 `TrackingService` 增加包内可覆盖的 `handleSecondaryLanRealtimePacket(...)` 窄入口，默认委托原 `handleLanRealtimePacket(...)`；生产 Secondary receive loop 通过它分发数据报。该 seam 不创建线程/Socket，不改变协议和默认行为。
- 新测试 `destroyStopsProductionSecondaryReceiveLoopDuringPacketProcessing` 调用真实 `startSecondaryLanChatListener()`，真实绑定 loopback UDP 8888，发送真实 UDP 数据报。测试 Service 子类只在包处理入口设置 CountDownLatch 屏障，使 Destroy 与正在处理的数据报确定性交错。
- Destroy 过程中验证 Owner revoke、Socket close、Runtime Lease/Instance remove、Worker interrupt。测试确认 Worker 在处理屏障仍被阻塞时可晚于 Service Destroy 返回；释放屏障后，回调委托原处理函数，生产 receive loop 正常退出。
- `02bfdea2` 同步更新两个 Python 静态契约测试，要求 receive loop 调用新 seam 且 seam 委托原 handler；并修正测试反射 helper，使其支持 TrackingService 测试子类继承字段。
- `aa336b22` 修正测试屏障：Worker 捕获 Destroy interrupt 时立即通知测试，随后仍等待显式 release，避免通知被错误延迟到 release 之后。
- CI 迭代过程也归档：Run `46557391324` 暴露旧静态契约未随 seam 更新；Run `46557579239` 暴露测试屏障通知时机错误；最终 Run `46557916573` 全部成功。最终 Android 单测、Debug/精简 Release、Python、Windows Socket、双平台模拟器及 Rescue2 参考模型均通过；Artifact ID `15444421479`。
- 证据边界：真实的是生产 receive loop、DatagramSocket、Service Destroy 编排；人为替身仅负责在 handler 入口暂停。发送的是无效帧，尚未验证有效 authenticated message 在 Destroy 后是否会读取 Store、提交已关闭 Executor、或误发 ACK。
- 下一步不是直接增加 join，而是构造有效认证数据报，验证 Destroy 后 handler 对 Store/Executor 的 fail-closed 行为及 Store drain 的覆盖范围。若测试需要过度改造 TrackingService，则记录限制，不强行重构。

---

## 41. 项目级变更交付原则：先隔离验证，后同步生产（2026-12-02）

### 41.1 强制默认顺序

除非存在经明确说明并获授权的环境限制，所有生产代码修复、重构和功能变更必须遵循以下顺序：

1. **冻结并记录生产基线**：记录仓库、目标分支、基线提交 SHA、涉及文件和当前 CI/现场状态。生产分支不得作为试错场。
2. **建立隔离实施位置**：优先使用测试仓库或独立验证分支；保留原始基线和历史失败证据，不覆盖旧验证结果。
3. **先验证问题与测试**：确认测试能在旧基线上复现目标缺陷，断言对应真实风险，不以放宽断言或删除失败用例换取通过。
4. **在隔离环境实施修复**：生产代码的候选改动先落在隔离环境；保持最小必要改动，并同步检查资源、并发、生命周期、安全边界和兼容性。
5. **运行专项与完整 CI**：专项回归必须通过，原有通过项不得退化；随后运行完整 CI。CI 尚未完成、结果缺失或仅部分通过时，不得标记为验证通过。
6. **独立审查验证质量**：检查测试是否真实触达生产行为、是否存在 mock/fixture 偏差、线程与资源是否清理、测试是否可能误报/漏报，以及证据等级的边界。
7. **冻结验证成果**：记录隔离分支、最终提交 SHA、关键文件 Blob SHA、专项结果、完整 CI Run/Jobs、审查结论和剩余风险。
8. **经授权后精确同步生产**：将隔离验证通过的精确文件/提交同步到指定生产分支；不得在同步时另行手工重写、顺带重构或混入无关变更。同步后核对关键文件 Blob SHA。
9. **生产复验与归档**：在生产目标分支重新运行完整 CI，核对代码一致性；按风险需要安排设备/环境验证，并更新进度、风险台账和文档索引。

### 41.2 不可混淆的状态

- **候选已提交**不等于专项验证通过。
- **生产 CI 通过**不等于专项回归通过，也不自动证明测试质量。
- **隔离分支专项测试通过**不等于完整 CI 通过。
- **完整 CI 通过**不等于真机/现场验收通过。
- **文件 Blob SHA 一致**证明文件内容一致，不代表运行行为已经通过验证。
- **生产分支已有候选提交**不构成跳过隔离验证或直接合并的理由。

### 41.3 例外与审计要求

如果修复必须依赖生产专属硬件、服务、密钥或无法复制的环境，必须在动手前说明：无法隔离的具体原因、风险、替代验证层级、回滚/止损方案，并取得用户明确授权。例外不是默认捷径，必须在任务记录中标明哪些验证被替代、哪些证据仍缺失。

每批工作开始前检查基线和隔离方案；实施中检查是否越界修改生产代码、测试是否保持有效；结束时检查 CI、审查、同步一致性、现场证据和文档归档。未完成的门槛必须明确标为 OPEN，不得用“基本完成”掩盖。

### 41.4 TrackingService WifiLock 本轮作为反例与纠正样本

本轮先在生产分支提交方案 A（生产候选 2120cefd171fde9a1e047b810c46d4a7de1d510f），随后才准备专项 W1–W9 验证，顺序倒置。生产 CI Run 46810868823 通过，只能证明该生产提交通过当时的常规 CI，不能替代 W1–W9 专项回归。

纠正措施：保留该生产提交作为候选证据，不追加未经专项验证的生产代码；在测试仓库从旧测试分支建立隔离验证分支 test/trackingservice-wifilock-solution-a-2120cef，将生产候选 TrackingService.java 精确同步到隔离分支。文件 Blob SHA 均为 64a331bb3860d9bb3133396ab9e87f6fe91f6eef。该句描述的是 2026-12-02 记录时的状态：隔离验证 PR 为 shua00/rebackmyphone3test#1，当时仍等待 CI/专项结果。后续验证状态、PR 状态和是否生产同步必须以当前测试证据登记册、PR 与生产治理总控为准，不沿用本历史段落中的“当前等待”措辞。

本节原则适用于整个项目，不限于 TrackingService 或 Android。