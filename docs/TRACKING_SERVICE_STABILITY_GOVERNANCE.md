# TrackingService 核心基座稳定性治理总纲

> 建立日期：2026-12-01  
> 适用范围：Android 端 TrackingService 及其协调的基础运行能力；适用于当前功能和未来扩展  
> 文档性质：专题治理总纲、长期架构约束与分阶段路线  
> 当前状态：治理总纲持续维护；TS-RES-01/02 已按各自授权完成指定生产修复；TS-DB-01～04 静态审计完成、TS-DB-06 Android 隔离 CI 通过、TS-DB-05 跨端增长风险确认；TS-DB-07 Python Outbox 候选隔离 CI 通过、独立审查待完成；Inbox/Peer/终态历史与 SQLite 空间策略仅登记风险，不纳入 DB-07；未授权生产代码同步  
> 当前代码基线：分支 `feature/lan-p2p-v2-only`，HEAD `684d65c66b02847b0368051bcda628becfb89419`  
> 当前目标文件：`app/src/main/java/com/example/devicefinder/TrackingService.java`，Blob SHA `8be30a62c67033284ff141fd04ce508866f11101`，11,161 行（按换行分割计数）

---

## 1. 定位：长期核心运行基座，而非单一业务功能

`TrackingService` 是 Android 端长期核心 Service 入口和组合根，负责协调应用级运行生命周期、系统事件接入、基础资源和功能模块的启动/停止。它不应被理解为只服务于“定位上报”或“LAN P2P”的业务类。

长期可能接入的能力包括但不限于：

- 定位、设备状态、网络状态与在线状态；
- LAN P2P 消息、文件传输和路径恢复；
- 健康相关数据采集与同步；
- 运动/活动识别、运动记录与相关后台任务；
- 后续新增的设备感知、用户授权功能和其他后台能力。

**未来功能扩展不设定业务种类上限，但每种新能力必须遵守统一的生命周期、权限、资源、数据和故障隔离契约。** 这不等于现在提前实现这些功能，也不等于把所有功能代码继续堆进 `TrackingService.java`。

目标结构是：TrackingService 保持唯一核心 Service 入口/组合根；具体功能由边界清晰、可单独测试的组件承担；组件不反向依赖 TrackingService，不争夺全局生命周期所有权。不要为了“可扩展”预先搭建没有实际使用者的通用插件平台。

## 2. 本专题的当前目标

以最小必要复杂度，分批完成：

1. 修复有证据支持的核心缺陷，优先保障生命周期、资源所有权、数据完整性和故障恢复。
2. 提升网络环境感知的准确性，尤其区分网络已连接、局域网可用、互联网可用和路径已验证。
3. 降低无效唤醒、空转、重复重试、无界排队和资源释放竞态。
4. 建立可复用的测试注入边界和生产路径回归，避免测试只覆盖与生产无关的模拟实现。
5. 为未来渐进拆分职责提供清晰契约，不以一次性重写作为目标。
6. 每批形成可追溯文档、测试、CI 和必要的真机证据，减少跨对话重复审计和决策丢失。

## 3. 不可破坏的系统不变量

### 3.1 生命周期与资源

- Service 创建、运行、销毁有明确的单向生命周期；销毁后不得注册新回调、发布新资源或启动不受控任务。
- 每个 Receiver、NetworkCallback、LocationListener、Socket、锁、计时任务、执行器和持久化句柄都有明确所有者、注册/释放路径和幂等规则。
- 资源释放只由其所有者或明确授权的生命周期协调者执行；旧任务不得误释放新任务持有的资源。
- 异步任务必须有取消、过期、完成或失败终止条件；延迟任务不得在 Service 销毁后复活已结束的工作。
- 关闭顺序必须覆盖所有可能访问对应资源的执行器；不能出现数据库已关闭而工作线程仍在写入的竞态。

### 3.2 网络与 LAN P2P

- Wi-Fi/LAN 可用性不依赖互联网可用性。无互联网、互联网故障或默认网络切换，不得自动等同于 LAN 不可用。
- Wi-Fi、移动数据、热点/AP、STA+AP、多网卡、VPN、VPN 分流、DHCP/IP 变化和网络故障必须作为不同维度观察，不得用一个“当前网络类型”字段替代全部事实。
- 网络已连接不等于互联网可用；互联网可用不等于 LAN Peer 可达；Socket 绑定成功不等于端到端路径已验证。
- 主/次 Listener 和不同网络路径应有明确隔离、独立生命周期和可解释的降级策略；某一路径失败不能无条件摧毁其他有效路径。
- 普通单路径快路径保持低成本；复杂拓扑能力按实际路径存在与需求触发，不让每个普通场景承担多余扫描、线程和广播成本。
- LAN P2P 的消息身份、逐目标 ACK、Outbox、重试和 R-08 WINDOW 收件人准入语义由 LAN P2P 专题文档定义；本专题不得另行发明或改变协议语义。

### 3.3 数据、权限与安全

- 持久化事实、内存缓存和瞬时运行态分开；进程重启后只恢复设计上可恢复的持久化工作，不复用过期的 Socket/Lease/nonce。
- 消息、命令、历史记录和日志应有明确边界，不能因换行、并发读改写、上传期间文件增长等情况造成静默截断或误删除。
- 敏感数据采集遵循平台权限、用户授权、用途限制和最小化原则；未来健康/运动等敏感数据必须独立评估授权、保留、访问控制和传输保护。
- APK 内静态密钥不能被当作可靠秘密；安全修复必须考虑 Server2/Rescue2 兼容与迁移，不能只改客户端常量。

### 3.4 复杂度、资源与兼容

- 新增线程、执行器、Handler、定时器、队列、缓存、状态字段、接口和依赖必须说明必要性、所有者、硬上限、失败策略和测试方法。
- 不因看到多个执行器就机械合并；先证明并发隔离是否有价值，再测量线程、队列、CPU、内存、唤醒和延迟。
- 不以减少代码行数、类数或 APK 大小为理由删除必要能力或降低正确性、安全性、可靠性和用户可感知性能。
- 不引入没有当前需求支撑的框架、服务、抽象层或第三方运行时依赖。
- 每个改动保留既有行为和协议兼容；不明确的兼容影响必须先调查再实施。

## 4. 与 LAN P2P 工作线的关系

TrackingService 是 LAN P2P 的 Android 运行宿主之一，但两个专题的职责不同：

- **TrackingService 专题**负责 Service 生命周期、系统网络/权限事件接入、基础资源所有权、执行器调度和通用后台可靠性。
- **LAN P2P 专题**负责 Path Identity/Generation、ResourceOwner/Lease、Discovery、Peer、消息投递、ACK、Outbox、收件人准入和传输协议语义。
- 共用边界必须由双方文档明确引用；不能在 TrackingService 专题复制一套 LAN P2P 状态机，也不能绕开 LAN P2P 的权威 Store/Gate。
- 修复 TrackingService 基础缺陷可以与 LAN P2P 推进并行，但每批必须明确是否触及 LAN P2P 生产路径，并执行对应回归。
- 不允许以“先把 TrackingService 全部重构完”为 LAN P2P 长期停摆的理由；也不允许以赶 LAN P2P 进度为由忽略已确认的核心生命周期/资源安全缺陷。
- 若某个基础缺陷直接影响 LAN P2P（例如 Listener 生命周期、网络路径判定、数据库关闭竞态），应优先采用最小修复并同步补充 LAN P2P 回归，不扩大为无关重构。

R-08 既定约束继续有效：WINDOW 单策略；发现窗口可配置；窗口时长在消息创建时确定并持久化绝对截止时间；配置变更只影响新消息；窗口关闭不停止已准入目标的 ACK、重试和恢复。详细契约以 LAN P2P 专题权威文档为准。

## 5. 与三份项目级工程方法文档的关系

本专题是三份项目级方法在 TrackingService 上的具体应用，不替代它们：

1. `PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md`：分析、建模、诊断、证据分级、测试、归因、复盘和知识资产。
2. `PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md`：代码/依赖/安装包体积、运行资源、构建与维护成本度量。
3. `PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md`：最小必要复杂度、复用与抽象判断、模块边界、状态所有权和渐进重构。

冲突处理：产品安全/隐私和协议契约优先于一般优化；模块专属权威设计优先于泛化建议；任何偏离必须记录理由、影响和批准状态。

## 6. 分阶段路线

| 阶段 | 目标 | 主要产出 | 当前状态 |
|---|---|---|---|
| T0 基线与审计归档 | 固定当前分支/文件快照，盘点职责、状态、线程、回调、资源和风险 | 基线记录、风险台账、所有权图 | 文档建立中；需按当前 HEAD 复核审计 |
| T1 生命周期与资源安全 | 处理销毁竞态、资源释放、异步任务和数据库关闭顺序 | 小批修复、针对性测试、生命周期契约 | 未开始代码修复 |
| T2 网络感知与 LAN 基础稳定性 | 处理网络状态混淆、无 LAN 路径行为、AP/STA 与 VPN 组合问题 | 网络场景矩阵、路径回归、必要的最小修复 | 未开始代码修复 |
| T3 数据完整性与后台调度 | 处理历史记录、日志快照、任务队列、HTTP 超时/并发、SQLite 长期存储边界 | TS-DB-01～04 静态审计、TS-DB-06 隔离压力验证已完成；TS-DB-05 增长风险确认；TS-DB-07 Python Outbox 候选隔离验证通过、待独立审查；未同步生产代码 |
| T4 安全与远程控制边界 | 盘点密钥、HTTP/TLS、重放、URL/命令输入与服务端兼容 | 安全缺陷清单、兼容迁移方案、回归 | 未开始代码修复 |
| T5 可测试边界与渐进模块化 | 在真实修改需要下提取薄边界，降低 TrackingService 内部耦合 | 可复用组件、生产路径测试、结构记录 | 未开始 |
| T6 持续扩展与维护 | 新能力按接入契约逐个加入，持续度量和复盘 | 功能专属设计、权限/资源/数据/测试契约 | 未来阶段 |

阶段顺序可依据经复核的风险调整，但不能跳过基线、风险说明和回归证据。发现高危安全或数据损坏风险时，可提前处理，但必须单独记录其对 LAN P2P 的影响。


### 6.1 数据库生命周期与长期存储专项路线（TS-DB-01～TS-DB-07）

| 专题 | 治理结论 | 归属阶段 | 当前状态/门槛 |
|---|---|---|---|
| TS-DB-01 Store 关闭等待 | reportExecutor 报告路径未发现直接 Store 访问；保留 Listener/Store 关闭边界动态核验 | T1/T3 | NO CONFIRMED DEFECT (static audit) |
| TS-DB-02 销毁与延迟任务 | 静态未确认销毁后重新入队缺陷；Handler 窗口需故障注入 | T1 | NO CONFIRMED DEFECT (static audit) |
| TS-DB-03 Store 引用与关闭 | 静态未确认引用发布/关闭缺陷；DB-LC-01 动态边界待测 | T1 | NO CONFIRMED DEFECT (static audit) |
| TS-DB-04 事务原子性 | 静态未确认事务缺陷；断电/强杀/磁盘失败待注入 | T1/T3 | NO CONFIRMED DEFECT (static audit) |
| TS-DB-05 长期存储增长 | Android Outbox 有待发送硬上限/7 天 TTL、终态仅手动清理；Python Outbox 无容量上限/TTL；两端接收去重表无清理；Peer 历史身份长期保留 | T3 | CONFIRMED (static audit) |
| TS-DB-06 存储压力验证 | Android Robolectric 隔离 CI 通过；Python DB 与设备级长期运行未验收 | T3 | VERIFIED (isolated automated CI, Android only) |
| TS-DB-07 Python Outbox 容量与 TTL | Python Outbox 200 条/8 MiB/7 天 TTL 候选在测试仓库隔离 CI Run 46855931048 通过（8/8 Jobs，Python 619 tests，1 skipped；Android unit tests 与 Debug/Release APK 成功） | T3 | VERIFIED (isolated automated CI; independent review pending) |

**专项执行顺序：** TS-DB-07 已收敛为 Python Outbox 容量与 TTL 候选治理。测试仓库隔离候选 CI 已通过，下一步仅完成 Draft PR #2 独立审查；如发现问题，只在隔离分支修复并重跑 CI。生产同步需另行取得明确授权。Inbox 去重/迟到重放、Peer 身份、终态 Outbox 历史和 SQLite 空间维护只登记为 TS-DB-05 相关风险，不作为本专题的后续设计或实现任务。

数据库治理继续保持以下不变量：Pending Outbox 不得因容量压力被驱逐；过期消息不能被迟到 ACK/分片 ACK 复活；接收端去重事实与 Peer 身份不得因本专题被清理；本专题不增加常驻线程、定时扫描或 SQLite 维护任务。

TS-DB-07 当前范围、候选实现和 CI 证据详见 [TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md)。

数据库治理必须保持以下不变量：Pending Outbox 不删除；Inbox 去重与 ACK 恢复不被破坏；Peer 身份不与短期 route lease 混为一谈；清理任务低优先级、分批、可中断，不阻塞 LAN 快速路径；保留期限由产品语义决定，不得把 Outbox 7 天 TTL 泛化到 Inbox/Peer。

TS-DB-07 当前只读审计与候选策略详见 [TS_DB_07_RETENTION_POLICY_DESIGN.md](TS_DB_07_RETENTION_POLICY_DESIGN.md)。

## 7. 每批任务的工程流程

### 开始前
- 重新读取分支 HEAD、目标文件、相关调用点和测试；记录准确 SHA。
- 先确认生产行为与缺陷触发条件，不以方法名或静态搜索结果代替调用链证据。
- 识别现有可复用能力和更小方案；至少比较“局部修复”“薄边界提取”“更大结构调整”的成本与风险。
- 写清本批目标、非目标、影响文件、风险、回滚方式、测试层级和复杂度预算。
- 明确是否影响 LAN P2P、服务端兼容、权限或持久化格式。

### 任务中
- 一批聚焦一个紧密相关的缺陷组；不顺手清理无关代码。
- 检查新增状态、线程、队列、定时器、接口和依赖是否增长；增长必须有量化或明确收益。
- 新旧实现必须明确替代关系，避免双轨逻辑长期共存。
- 对生命周期和并发改动优先加入确定性测试、故障注入和生产路径测试。

### 完成后
- 运行定向测试、历史回归、相关模块测试和完整 CI；CI 不通过不标记批次完成。
- 对需要平台证据的行为安排真机测试；模型/单元测试不能冒充真机证据。
- 记录提交、测试命令、测试数、跳过项、CI Run、失败/修复和未验证边界。
- 比较代码增删、依赖、APK、线程/队列、CPU/内存/唤醒等可获得指标；无法测量时明确写“未测量”。
- 更新风险台账、进度、所有权契约和 `docs/README.md`（若目录或职责变化）。

## 8. 文档状态与证据标签

- `PROPOSED`：提出的线索或建议，尚未确认。
- `NEEDS_REVALIDATION`：来自历史审计/旧快照，必须在当前 HEAD 重新核对。
- `CONFIRMED`：已在明确快照上由代码路径或可复现测试确认。
- `APPROVED`：方案获批准，尚不代表已实施。
- `IMPLEMENTED`：代码已合入指定提交，尚不代表验证通过。
- `VERIFIED`：指定层级的验证已通过；必须注明是单元、集成、CI 还是设备证据。
- `DEFERRED` / `REJECTED`：延期或否决，必须记录原因和重新评估条件。

风险台账、进度文档和设计契约不得混用这些状态。

## 9. 本专题当前停止条件与下一步

当前仅完成专题治理方案和文档体系建立。尚未批准任何具体生产代码修复。

下一步应先以当前 HEAD `a5b4e36be4a02fe3b1bd460252f423ba82a34566` 为基线，逐项复核风险台账中历史审计线索，特别是生命周期销毁竞态、LanChatStore 关闭顺序、网络回调注册、无有效 LAN 路径的 Listener 行为和日志/历史数据完整性。复核后提出第一批最小修复方案，说明与当前 LAN P2P 工作的交叉影响，等待单独批准再改代码。

---

## 关联文档

- [审计与风险台账](TRACKING_SERVICE_AUDIT_AND_RISK_LEDGER.md)
- [实施进度与跨对话接续](TRACKING_SERVICE_IMPLEMENTATION_PROGRESS.md)
- [状态与资源所有权/生命周期契约](TRACKING_SERVICE_OWNERSHIP_AND_LIFECYCLE.md)
- [项目级工程方法体系与讨论档案](PROJECT_WIDE_ENGINEERING_METHOD_AND_DISCUSSION_ARCHIVE.md)
- [软件体积、复杂度与资源效率持续优化规范](PROJECT_WIDE_SOFTWARE_FOOTPRINT_AND_COMPLEXITY_OPTIMIZATION.md)
- [最小必要复杂度、模块化与代码效率工程方法](PROJECT_WIDE_MINIMUM_COMPLEXITY_MODULARITY_AND_CODE_EFFICIENCY_ARCHIVE.md)
- [项目级低资源、事件驱动与可靠通信设计原则](PROJECT_WIDE_EVENT_DRIVEN_LOW_RESOURCE_DESIGN_PRINCIPLES.md)
- [LAN P2P V2 实施总路线与交接记录](LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md)
