# LAN P2P v2 实施总路线与交接记录

> 本文件是测试仓库当前隔离分支中的 LAN P2P 专题技术记录与历史验证线索，不是生产或全项目权威进度入口。生产全局状态、优先级和授权以生产仓库 `docs/GOVERNANCE_MASTER.md` 为准；本测试仓库仅记录隔离候选、测试过程和验证证据。
> 文档身份：`shua00/rebackmyphone3test` / `test/ts-net-01-p0-ingress-lease-20261205`。本文保留从生产仓库历史技术记录演进而来的内容；历史生产提交/CI 只证明当时精确快照，不代表当前测试分支或生产 HEAD。
> 本文件记录计划与证据，不得把“设计完成”或“代码编译通过”写成“真机验收完成”。
> 文档说明文字统一使用中文；代码符号、类名、方法名、协议字段、分支名、提交号和 CI 标识保留原样，避免翻译后失去可检索性。

## 0. 历史生产代码基线快照（2026-11-29；非当前状态）
- 历史基线来源仓库：`shua00/rebackmyphone3`
- 历史基线来源分支：`feature/lan-p2p-v2-only`
- 最近一次已通过完整 CI 的历史代码基线：以本节历史交接记录为准；这些 SHA/Run 仅作历史追溯，不代表当前生产或测试分支 HEAD。
- 历史代码提交说明：`Gate transfer TCP listener replacement lifecycle`
- 当前测试分支 HEAD 以 GitHub 实时分支记录为准；本节仅记录 2026-11-29 的历史技术快照。
- A4-1b PR CI：Run `46226240982`，最终结论 `success`。Android Build APK、Python 验证、Windows Socket Binding、Android 变更检测全部成功。
- 最新 A4-4b1 Push CI：Run `46231233019`，最终结论 `success`；PR CI：Run `46231236330`，最终结论 `success`。两组均包含并通过 Android Build、Python 验证、Windows Socket Binding 和 Android 变更检测。
- A4-1b Push CI：Run `46226236659`。Python 与 Windows Socket Binding 验证通过；由于该次 Push 提交仅调整 Python 契约测试，Android 构建按既有变更检测规则跳过。Android 构建成功的依据是同一最终 HEAD 对应的 PR Run `46226240982`。
- A4-1a CI：Push Run `46225698407`、PR Run `46225701567` 均成功，所有任务通过。
- **历史交接快照（2026-11-29；已过期，不代表当前状态）：** 当时生产代码 HEAD `227888588bf206a8f55b737f2e4d049abdce380b`，实现提交 `2be7ce81169fffc16250b12686e12bde9cfd3c25`，静态契约测试更新提交 `227888588bf206a8f55b737f2e4d049abdce380b`。Push CI Run `46261939715` 与 PR CI Run `46261943465` 均 `completed/success`。PR 构建通过 Python 531 项测试（1 项跳过）、Windows Socket Binding、Android `testDebugUnitTest`、Debug APK、Release APK、APK 标记与上传。Chat 的 Android Network 广播接收、Path Snapshot 绑定一致性、广播目标快照化和 FileLogger 真实换行修复已通过自动化 CI；AP-only 未表示 Network 的广播 ingress 仍保留精确绑定以维护隔离，不能据此宣称 AP 定向广播接收已完成。双 Android Chat 发现/双向消息真机验收仍待完成。
- 本文件后续章节保留各阶段技术设计、测试过程和历史证据；遇到当前状态、候选 SHA 或生产授权问题，必须回到生产治理总控与测试证据登记册核验。
- 当前工作区以远端分支 HEAD 为准；每个实施批次开始前仍须重新读取分支 HEAD、目标源码、测试和 CI，不能只依赖本文记录。
- 不修改 CI workflow，不手动触发 CI。正常提交到分支后由现有流程自动触发 CI 是允许的。

## 1. 产品范围与不可回退约束


1. 低资源常驻、事件驱动感知；没有有效事件、伙伴或路径时，不做无意义轮询、扫描、重试、广播或后台唤醒。
2. 当前范围是 IPv4 单跳 LAN、Android/PC 互通、经过认证的伙伴与路径验证、逐接收方可靠投递、有界恢复和网络变化处理。暂不提前引入 Mesh/多跳泛洪、BLE/Wi-Fi Aware、互联网中继或整体替换 QUIC/TLS。
3. 保留现有消息 ID、Outbox 收件人快照、逐目标投递预算与退避、去重/幂等、ACK 来源验证、文件任务身份和命令确认语义。
4. Path Identity 是稳定的逻辑路径身份，不随动态 IP、Prefix、Broadcast 或 Route 改变；Path Snapshot 描述当前动态网络配置。
5. Path Generation 属于单条逻辑路径的一次生命周期。只有完整、有效的 Path Plan 明确证明某个 Identity 消失时，才退休其代际。同一 Identity 下的 Snapshot 变化、Listener 重启/异常、Socket 重新绑定和资源替换均不得推进 Path Generation。
6. Service Epoch 标识一次 Android Service 实例生命周期，复用 `TrackingService.serviceInstanceId`；不得再造重复 UUID。进程会话身份不能替代 Service Epoch。
7. `LanPathResourceOwner` 是具体资源实例的生命周期令牌，与 Path Generation 不同。同一路径、同一个 PathVersion 下的不同 Listener/Socket 资源可以拥有不同 Owner。
8. Chat 与 Transfer 共用 Path Identity / Path Generation 权威，但各自保留独立 Listener、资源 Owner、凭据、账本和重试语义。
9. `TrackingService` 长期保留为项目唯一的 Android 核心 Service 入口和组合根；其内部职责必须逐步结构性拆分。不得新增与它争夺全局生命周期或协调权的并列总控 Service。新基础组件不得反向依赖 `TrackingService`。
10. 未经单独论证和批准，不增加第三方运行时依赖。普通单路径快路径保持 O(1) 或等价常数级开销。

长期设计原则：`docs/PROJECT_WIDE_EVENT_DRIVEN_LOW_RESOURCE_DESIGN_PRINCIPLES.md`。
协议和可靠投递约束：`docs/LAN_P2P_ARCHITECTURE_DECISIONS.md`、`docs/LAN_P2P_RELIABLE_DELIVERY_DESIGN.md` 及项目冻结的验收矩阵。

## 2. B0-A 范围与阶段状态

B0-A 建立独立路径生命周期和原子发送授权。只有生产发送、路径退休、Service 销毁均接入 Dispatch Gate，且回归与 CI 检查通过后，B0-A 才算完成。

| 阶段 | 工作范围 | 当前状态 |
|---|---|---|
| A1 | Path Identity 与动态 Snapshot 分离；路径集合按 Identity 管理 | 已完成 |
| A2 | 每个 Identity 独立 Path Generation，并保留 Service Epoch | 已完成 |
| A3 | 独立 `LanPathLifecycle`；建立 Chat/Transfer 路径权威和资源 Owner 基础 | 已完成 |
| A4-0 | `LanDispatchGate` 基础实现和确定性并发测试 | 已完成 |
| A4-1a | Chat Listener Instance、Runtime Lease、Registry Listener 共享稳定 ResourceOwner | 已完成；Push/PR CI 均通过 |
| A4-1b | 在 TrackingService 中接入主/次 Chat Listener 的 Owner 创建、注册、替换和撤销 | 已完成；最终 HEAD 的 PR CI 全部通过 |
| A4-2 | 完整路径计划的多路径写事务、Service Write 销毁门禁和锁序验证 | 已完成；多路径事务、生产 Path Plan、Service 销毁、硬上限均通过 Push/PR CI |
| A4-3 | Socket → Lease 索引、不可变 Ingress/Dispatch Context、Fragment 代际复核、Chat UDP 与 Discovery Beacon Gate | 已完成代码实施与 CI；真机验收待完成 |
| A4-4 | 路径退休和资源撤销接入 Gate；明确 Snapshot-only 资源替换语义 | A4-4a、A4-4b 代码实施与 CI 已完成；真机验收待完成 |
| A4-4a | 主/次 Chat Listener 安装、重启、异常退出、停止和 Service 销毁的 Owner/Lease 撤销接入 Gate | 已完成；Push/PR CI 全部通过 |
| A4-4b | Transfer TCP/Pairing/Discovery 资源替换、停止、Snapshot-only 更新及已接纳 TCP 会话 Owner 复核 | 已完成代码实施与 CI；真机验收待完成 |
| A4-5 | 对 A4-3/A4-4 做全量 Ingress、RouteBinding、ACK、Fragment、兼容 API 与发送绕过审计 | 静态审计与 A4-5d 综合交叉回归完成；最新 HEAD CI 通过；真机验收待完成 |
| A5 | TrackingService 最小接线复核、兼容边界清理、自动化与双 Android 真机 B0-A 总验收 | 首轮接线复核及 path-less 主 Listener 恢复升级修复、回归测试和 CI 已完成；双 Android 真机验收待完成 |

### A4-0 已有证据

- `LanDispatchGate.java` 已实现 Service Read/Write、每路径 Read/Write 和令牌校验（Service Epoch、PathVersion、ResourceOwner）。
- `LanDispatchGateTest.java` 已覆盖关键门禁行为。此前相关修正：
  - `69e1f5b`：修正 Service 关闭后的 Dispatch 测试预期。
  - `817fbfa`：禁止 Service 关闭后的 Path Mutation。
  - `4cbbe63e8ba9e892d44c4ff5a4a29bb8a61760f8`：通过双线程真实并发验证 Service Gate 互斥，并覆盖关闭后的 Path Mutation。
- CI Run `46222182540` 通过。
- 后续文档提交 `23ba1fc7e5c51729cd67040cc6f733009e33907b`、`2f5c061bbc494749e816f2b5d1e7d18e351aa408` 明确了 TrackingService 核心入口和 Service Epoch 规则。

## 3. A4 生产接线审查结论与必须遵守的边界

### 3.1 Chat 资源 Owner 的对象关系

当前已完成 Instance、Runtime Lease 和 Registry Listener 的共享 Owner 接线。正确关系为：

```
LanChatListenerInstance
  └── 一个稳定的 LanPathResourceOwner
       ├── LanChatListenerRuntime.Lease（同一对象引用）
       └── LanChatPathRegistry.Listener（同一对象引用）
```

- Owner 只在具体 Chat Listener 资源实例创建时创建一次。
- 同一 Owner 引用从 Instance 传入 Runtime 注册，再传入 Registry 注册。
- 即使 PathVersion 不变，只要具体 Listener/Socket 资源被替换，也必须先撤销旧 Owner，再创建新 Owner。
- 旧资源的 remove/stop 操作必须比较 Owner 对象身份，不得误删或撤销新资源。
- 禁止在发送时临时创建 Owner。
- Transfer 的资源 Owner 保持独立。
- Listener 退出、重启或资源替换只撤销该 Listener 的 Owner，不自动推进 Path Generation。

### 3.2 Gate 必须同时保护发送侧和状态变更侧

只包装 `sendLanUdpPacket()` 不够。完整 Path Plan 发布、Owner 撤销也必须与 Dispatch 串行化。

- 完整多路径计划更新需要一个事务式 API，例如 `withPathWrites(identities, mutation)`。
- 对 Identity 去重，并按 `LanPathIdentity.stableKey()` 排序后取得 Path Write，避免不同调用者采用不同锁序。
- 固定锁序：外层协调锁 `lanPathReconcileLock`（如需）→ Service Gate → 按 Identity 稳定排序的 Path Gate → 主 Listener 状态锁 `rescueLock`（仅用于主 Listener 发布/摘除）→ Listener Runtime → Path Registry。Gate 回调不得反向获取 `lanPathReconcileLock`。
- 所有相关 Path Write 持有期间，一次性发布完整生命周期状态并撤销受影响 Owner。
- 逆序释放 Path Write；Socket close、线程 interrupt/join、Listener stop 和资源重建全部在 Gate 锁外执行。
- Service 销毁必须取得 Service Write，在门内关闭 Gate 并发布失效状态，然后在锁外进行阻塞清理。
- Gate 临界区不得执行 SQLite、JSON 编码、重试等待、文件操作、ACK 等待、Socket close、线程 join 或 worker shutdown。
- 不得用 `rescueLock` 包住 UDP Dispatch。path-less legacy 发布可在没有 Path Gate 的情况下使用 `rescueLock`，但持有 `rescueLock` 时绝不能再获取 Path Gate。
- Transfer 映射锁 `lanTransferListenerLock` 必须位于 Path Gate 之后；禁止先持有该锁再获取 Path Gate。A4-4b 必须先重构资源替换流程以遵守此顺序。
- Socket close、ServerSocket close、线程 interrupt/join、Executor shutdown 和资源启动/bind 均在 Gate 与资源映射锁之外执行。
- 仅 Snapshot 变化时保留 Path Generation；只撤销确实需要替换的具体资源 Owner，不得机械地撤销所有资源。
- `LanPathLifecycle` 对单个 Service Epoch 跟踪的 Path Identity 数量有上限，因此 Gate 锁表也受同一上限约束；不增加周期清理定时器。

### 3.3 生产发送覆盖范围

`TrackingService.sendLanUdpPacket()` 是 Chat UDP 的统一发送边界，服务于 HELLO/Beacon/ACK、消息单播/广播分片、补发/完成探测以及 Peer ACK、Chat ACK 等路径。此前该入口主要检查 Socket 状态后直接发送，尚未接入生产 Gate 授权。

A4 完成前必须枚举所有直接 UDP send 调用，并证明每个 Chat 生产发送满足以下之一：

- 通过 Service Gate 和准确的 Path Gate，并使用匹配的稳定 Owner/PathVersion；或
- 明确属于 Chat v2 Dispatch 范围之外，并记录排除理由。

不得只迁移 HELLO/Beacon 后就宣称完成。发送侧和路径撤销侧尚未同时接入时，必须避免形成“部分发送受 Gate 保护、生命周期撤销不受保护”的半成品状态。

## 4. 当前下一步执行顺序

1. 每轮开始重新读取分支 HEAD、提交历史、目标源码/测试和 CI；若 HEAD 与本文不同，先核对差异并调整计划。
2. A4-1a：已完成 Instance/Runtime Lease/Registry Listener 共享 Owner 及单元测试；不得重复实施。
3. A4-1b：已完成主/次 Chat Listener 的 Owner 创建、注册、替换和撤销接线；不得重复实施。
4. A4-2：实现按稳定顺序取得多路径写锁的 API；完整 Plan 发布和受影响 Owner 撤销必须原子完成；接入 Service Write 销毁门禁并添加并发测试。
5. A4-3/A4-4：只有发送侧和状态变更侧都具备 Gate 保护后，才迁移全部生产 UDP 发送和路径失效流程。
6. A4-5/A5：审查 Ingress 绑定、ACK Endpoint 证据、分片/补发路径、兼容重载，并执行回归和 CI。
7. 每个有意义阶段结束后，更新本文，记录准确提交 SHA、修改文件、测试、CI Run ID、剩余风险和下一项任务。CI 通过不等于真机验收通过。

## 5. 已完成阶段的证据记录

### 5.1 A1：Path Identity 与 Snapshot 分离

- `ce55e7c`：分离路径身份与动态快照。
- `4db2b48`：路径集合按逻辑 Identity 作为 Key。
- `9f2ea230422dacb2cfc5f0aa32e3a6d52b5ca979`：完善 Snapshot Fingerprint 和测试。
- 新增 `LanPathIdentity.java`、`LanNetworkPath.identity()`、`LanNetworkPath.snapshotFingerprint()`、`LanTransferPathSet.containsIdentity()`。
- 保留 `diagnosticFingerprint()` 作为兼容入口。路径集合按 Identity 去重，同一集合内相同 Identity 的冲突快照拒绝接纳；测试覆盖身份/快照变化、冲突快照和枚举顺序稳定性。

### 5.2 A2/A3：路径代际与独立 Path Lifecycle

- `98f880c3861beb4c1d286fb5a6cf39c0b9bc6043`：修正 Transfer 资源撤销逻辑在 retired PathVersion 循环中的作用域。
- CI Run `46220736412` 通过。
- 已抽出独立 `LanPathLifecycle`；Transfer 开始接入 Path Identity、PathVersion 和独立资源 Owner。
- TCP、Pairing、Discovery 使用独立资源 Owner，按 Identity 管理。
- PeerDirectory 仍按 Snapshot Fingerprint 管理候选 Endpoint。
- 已移除 15 秒无条件路径刷新。当前事件入口包括启动、Wi-Fi 网络变化、热点/共享网络广播和用户刷新。
- 同地址 Snapshot 变化时，TCP/Pairing 尽量保留原 Socket；Discovery 更新 Snapshot，不重绑通配 UDP 接收端口。
- 完整 Path Plan 确认路径消失时，统一撤销对应 Chat/Transfer 资源 Owner；路径重现取得新代际。
- Chat 与 Transfer 共用同一 Path Generation 权威。
- `LanPathResourceOwner` 是具体资源生命周期令牌；`LanPathVersion` 是 Chat/Transfer 共用的逻辑路径代际，两者不能混为一谈。
- 真机仍需验证热点广播在不同 OEM 上的可靠性，以及同地址资源交接行为。

### 5.3 A4-0：Dispatch Gate 基础能力

- 提交：`69e1f5b`、`817fbfa`、`4cbbe63e8ba9e892d44c4ff5a4a29bb8a61760f8`。
- CI Run `46222182540` 通过。
- 当前仅代表 Gate 基础类和确定性并发测试完成，不代表生产发送或路径退休已受 Gate 保护。

### 5.4 A4-1a：Chat Listener 共享 Owner

- 初始实现提交：`89e7d23f62c33e2f0db496f052a89ad5c0f52aeb`。
- 修正测试及架构约束提交：`4f5fae147feed0ea0d8ef93a94d512025d4f106b`。
- 交接文档提交：`e5f9c6f184a2ec3bc5054cbde887925a56005557`。
- 初次 CI 的唯一失败是测试错误地预期 Runtime 拒绝已撤销 Owner；实际生产构造函数在更早的边界正确抛出异常。修正测试以验证构造阶段拒绝，没有放宽生产 fail-closed 检查。
- Push Run `46225698407` 和 PR Run `46225701567` 全部任务通过。
- 该阶段通过 CI 验证，不代表真机验收完成。

### 5.5 A4-1b：TrackingService 生产 Owner 接线

本阶段涉及的主要提交：

- `33ebcb9cbb2400872b521d3986ab76403dba174f`：首次接入主/次 Chat Listener 的共享 Owner。
- `1659efab0cad63c9ebb9e16987159e605987e7d2`：修正 Owner 撤销接线中的重复局部变量声明，并同步阶段记录。
- `dc35b0b04d99eff4ec51f6666395be73e745451c`：调整 Python 源码契约测试，使其验证新的 Owner 生命周期语义。
- `ea700b783142e1c7bd18366f75373e146eddab46`：修正 Owner-aware 注册调用的测试断言。

实现边界与结果：

- 主、次 Chat Listener 均为每个具体资源实例创建生命周期绑定的 `LanPathResourceOwner`。
- 同一 Owner 引用传递给 Listener Instance 和 Runtime Lease，并由 Registry Listener 持有；不再只依赖 Socket 或 PathVersion 推断资源身份。
- Listener 停止时先撤销自己的 Owner，再清理 Lease/Registry/Socket；失败或提前退出路径也撤销新建但未能安装的 Owner。
- Secondary Listener 的当前性和移除操作比较精确 Owner 身份，避免旧线程清理新 Listener。
- 没有 PathVersion 的旧兼容回退路径继续使用兼容构造方式，不伪造 PathVersion 或 Owner。
- Path Generation 仍只由完整有效 Path Plan 的路径消失事实推进；单纯 Listener 重启/资源替换只改变 Owner。

CI 结果：

- 首轮自动 CI 发现旧 Python 源码契约断言仍要求旧式单行销毁判断和不带 Owner 的注册调用。测试按新生命周期语义更新，没有为通过 CI 而回退生产接线。
- 最终 Push Run `46226236659`：Python、Windows Socket Binding 验证通过；Android 构建因该次提交仅变更测试而按变更检测规则跳过。
- 最终 PR Run `46226240982`：Android Build APK、Python 验证、Windows Socket Binding、Android 变更检测全部成功。
- A4-1b 已完成 CI 验证；尚未完成真机验收。

## 6. TrackingService 核心拓扑决策

长期原则已写入 `docs/PROJECT_WIDE_EVENT_DRIVEN_LOW_RESOURCE_DESIGN_PRINCIPLES.md` 第 11 节，核心决定如下：

- 保留且只保留一个 Android 核心 Service 入口：`TrackingService`。
- `TrackingService` 是稳定的生命周期入口和组合根，负责系统生命周期、平台回调、Service Epoch 创建、组件装配和跨模块协调；不等于继续保留单体业务实现。
- 网络环境适配、Path Lifecycle、Dispatch Gate、Peer 路由、Chat、Transfer、定位、设备监测和远程命令可以拆成独立领域/基础组件，各自持有权威状态、资源和测试边界。
- 不默认新增并列常驻总控 Service 或额外进程；只有 Android 平台明确要求独立前台服务类型/用户可见生命周期，或有经过论证的故障/安全隔离需求时，才考虑专用 Service，而且不得让它成为第二个全局总控。
- CPU 并行由系统调度和有界 Executor 完成，不按 CPU 核心数量拆 Service，不为每个组件创建常驻线程池。
- `TrackingService` 将来必须结构性重构，采用渐进式组件拆分，避免一次性大爆炸重写。新组件不得反向依赖它。

## 7. 延后事项与验收边界

- B0-A 是路径授权和生命周期基础设施，不是 LAN P2P 可靠性工作的终点。
- B0-A 完成后，先做独立的只读兼容性与完整迁移审查，再决定下一代实施范围；不得默默扩大 B0-A 范围。
- 后续网络环境适配器应接入稳定的 Path Identity/Snapshot 和生命周期接口，避免每增加一种网络类型就进行大规模架构调整。
- TrackingService 内部结构性重构仍是确定任务，但应渐进执行；唯一核心 Service 入口保持不变。
- 真机验收与 CI 分开。至少保留普通双 Android LAN 双向通信基线（#1035 参考）、三设备测试、Android/PC 互通、网络切换/断开/恢复、进程重启、热点/AP 转换和空闲资源检查。
- 项目验收矩阵中的既有用户要求和约束仍然有效；新增要求只能追加，不得删除或弱化原有标准。

## 8. 每次恢复工作的操作规程

每次继续实施时，必须按以下顺序执行：

1. 阅读本文和长期设计原则文档。
2. 重新核实真实分支 HEAD、提交历史和 CI；本文是交接索引，不能替代实时核验。
3. 在修改前重新读取目标 HEAD 上的所有相关源码、测试和调用点。
4. 明确本轮阶段、修改范围、禁止扩大的边界；已完成阶段不得重复实施。
5. 不修改 workflow，不手动触发 CI。
6. 每个有意义阶段完成后，在同一逻辑交付中更新本文，记录提交、测试、CI、风险和下一接续点。
7. 对话中断后，以仓库最新提交版本的本文为准，不依赖对话中的临时假设。

## 9. 历史接续点（已由后续 A4-3/A4-4 进度覆盖）

- 当前基线 HEAD：`ea700b783142e1c7bd18366f75373e146eddab46`。
- A4-1a、A4-1b 均已完成代码接线和 CI 验证。
- 下一项工作是 A4-2：先只读审查当前 `LanDispatchGate`、`LanPathLifecycle`、`refreshLanChatListenerPathPlan()`、Service 销毁流程及全部相关锁的持有范围；然后设计并测试多路径写事务和 Service Write 销毁门禁。
- A4-2 设计必须证明：多路径 Identity 去重、稳定排序、统一锁序、完整计划一次发布、Owner 撤销在锁内、物理资源清理在锁外、不同路径普通发送互不阻塞、Service 销毁阻止新发送和新 Listener 创建。
- 在完成 A4-2 并验证状态变更侧之前，不得开始迁移 `sendLanUdpPacket()` 或零散 UDP 发送调用。
- 当前没有真机验收结论；不能将 CI 通过表述为双手机通信或热点切换验收通过。


### A4-2a：多路径写 Gate 原语（实施中）

- 已确认当前 `LanDispatchGate` 只有单路径 `withPathWrite()`；完整路径计划更新可能同时影响多个 Path Identity，不能通过不排序的循环逐个取得写锁。
- 新增 `withPathWrites(identities, mutation)`：先取得 Service Read，再对 Identity 去重并按 `stableKey()` 排序取得全部 Path Write；退出时逆序释放。
- 返回值明确区分 Service 已关闭（`false`，mutation 未执行）和成功执行（`true`）；原 `withPathWrite()` 保留为兼容包装。
- 临界区契约只允许内存状态发布/撤销；Socket、线程、文件和持久化清理必须在调用返回后执行。
- 新增测试覆盖多路径互斥、未受影响路径继续 Dispatch、重复 Identity 去重、相反输入顺序不会死锁，以及 Service 关闭后拒绝多路径 Mutation。
- A4-2a 的实现和并发测试已通过 CI；随后 A4-2b 已将生产 Path Plan 和 `onDestroy()` 接入 Gate。


### A4-2a CI 结果

- 实现提交：`07f2d1fbb22be5ad9a7faae4a4ffc0d1bb6a1cdd`。
- 并发测试补齐提交：`20056d5778115cb7f49de3af7160b38392aa1666`。
- Push Run `46227649452` 和 PR Run `46227653369` 均成功；Android Build APK、Python、Windows Socket Binding 和 Android 变更检测全部通过。
- A4-2a 只完成 Gate 原语，不代表 TrackingService 生产路径计划和 Service 销毁已接入。

### A4-2b：生产路径计划与 Service 销毁接线（实施中）

- `TrackingService` 使用同一 `serviceInstanceId` 创建唯一 `LanDispatchGate`，不另建 Service Epoch。
- 完整计划发布时，对旧计划与新计划的 Identity 并集取得有序 Path Write；在同一临界区内调用 `reconcileCompletePlan()`、撤销退休路径的 Chat/Transfer Owner，并发布对应 `lanChatListenerPathPlan`。
- Gate 临界区只做内存状态发布、Owner 撤销和 Chat Lease 的内存移除；Transfer Socket/Listener/Discovery/Pairing Host 的物理关闭在 Gate 释放后执行。
- `onDestroy()` 通过 Service Write Gate 发布 `serviceDestroyed` 并撤销已登记的路径资源 Owner，随后才执行既有阻塞清理。
- 不完整快照不是路径消失证据；异常分支保留最后一个完整 `LanPathLifecycle` 计划，不推进 Path Generation。
- 当前仍需 CI 验证；Snapshot-only 资源替换、其他资源创建入口的 Gate 接线和所有生产 UDP send 尚未完成，分别留在 A4-4/A4-3。


### A4-2b 首轮 CI 反馈（2026-11-29）

- 首轮自动 CI（Push Run `46227970321`、PR Run `46227974614`）在 Python 源码契约测试阶段失败；Android 构建因此被跳过，不能据此判断 Android 编译结果。
- 失败原因是测试仍引用旧方法名 `revokeRetiredLanPathOwners`、旧局部变量 `plan` 和旧的直接生命周期更新文本。生产代码已拆分为 Gate 内 Owner 撤销与 Gate 外资源清理，并使用 `nextPlan`/事务结果。
- 这些断言需要更新为验证新的锁边界和先撤销后清理的语义；不得为了满足旧源码文本断言而恢复旧实现。


### A4-2b CI 结果与复核（2026-11-29）

- 首轮自动 CI 在 Python 源码契约测试阶段失败（Push Run `46227970321`、PR Run `46227974614`）；失败原因是测试仍引用旧方法名/旧局部变量，并非 Android 编译失败。Android 构建因 Python 验证失败而跳过。
- 更新契约断言后，PR Run `46228157812` 全部成功：Python、Windows Socket Binding、Android `testDebugUnitTest`、Debug APK 和 Release APK 均通过。
- `testDebugUnitTest` 已实际执行；新增 Gate JUnit 测试已编译并随该任务通过。
- 本次 CI 只证明自动化测试与构建通过，不代表真机网络切换、双机互通或热点广播验收完成。
- 复核发现 Gate 的路径锁表还应显式执行与 `LanPathGenerationRegistry.MAX_TRACKED_PATHS` 相同的硬上限，避免异常输入在 Lifecycle 容量校验前创建过多锁；本次补充硬上限及单次线性扫描，完成后再跑 CI。

## 10. 下一阶段只读审查范围

A4-2 完成后，不直接零散迁移发送调用。先对 A4-3/A4-4 做一次只读端到端审查：

- 枚举 `sendLanUdpPacket()` 的所有调用点及绕过它的直接 `DatagramSocket.send()`。
- 确认每个发送点能取得准确的 PathVersion、稳定 Owner 和 Socket/Lease 身份；不得在发送时临时创建 Owner。
- 检查 RouteBinding、ACK 来源验证、分片补发/完成探测、Peer HELLO/ACK 等异步任务捕获的路径上下文。
- 检查 Listener 替换、同 Identity Snapshot-only 资源替换、完整计划退休和 Service 销毁的所有撤销入口。
- 形成“发送读门禁与状态变更写门禁”的完整迁移矩阵，再按完整闭环实施，避免部分 UDP 发送先接 Gate、资源撤销仍在 Gate 外的半保护状态。


- 锁表硬上限修正的首轮 CI（Push Run `46228515604`、PR Run `46228519343`）在 Android Java 编译阶段失败：线性清理扫描重构漏声明 `discoveryToClose` 列表。Python 与 Windows 验证通过；本轮编译失败已定位，补回声明后必须重新验证。


### A4-2 最终 CI 结果与错误修复记录（2026-11-29）

- A4-2a 多路径 Gate 原语与并发测试：Push Run `46227649452`、PR Run `46227653369` 均通过。
- A4-2b 生产接线首轮 Python 契约测试失败：Push Run `46227970321`、PR Run `46227974614`。失败是旧测试仍依赖旧方法名和旧局部变量；更新测试以检查 Gate 内撤销、Gate 外清理后，PR Run `46228157812` 全部通过。
- 随后的 Gate 锁表硬上限/线性清理优化曾在 Java 编译阶段失败：Push Run `46228515604`、PR Run `46228519343`。原因是清理重构漏声明 `discoveryToClose`；已在 `686262b256f21a877e6e004505b43123d23562a0` 修复。
- 最终 Push Run `46228714358`、PR Run `46228718674` 均成功。任务包括 Python、Windows Socket Binding、Android `testDebugUnitTest`、Debug APK 和 Release APK。
- 最终 Android 日志确认执行了 `gradle testDebugUnitTest assembleDebug`，且 `testDebugUnitTest`、Debug/Release 构建均成功。
- `LanDispatchGate` 的 Path Lock 表现在显式限制为 `LanPathGenerationRegistry.MAX_TRACKED_PATHS`；批量创建锁时先整体检查容量，避免超限输入造成部分锁表增长。正常已存在路径的 Dispatch 仍先走 ConcurrentHashMap 快速查找，不经过首次创建监视器。
- 退休路径 Owner 撤销和资源摘除扫描改为以退休 PathVersion 集合做单次线性扫描；Transfer 资源的 Socket/Listener/Discovery/Pairing Host 关闭仍在 Gate 和资源映射锁之外执行。

## 10. A4-3/A4-4 只读端到端审查结论

### 10.1 发送入口覆盖情况

- 在 `TrackingService` 内，所有 Chat/Peer/ACK/Fragment UDP 发送都经过统一的 `sendLanUdpPacket()`；当前共 13 个调用点。
- 唯一的 `DatagramSocket.send(packet)` 位于 `sendLanUdpPacket()` 内，没有发现 TrackingService 中绕过该入口的 Chat UDP 发送。
- 当前 `sendLanUdpPacket()` 只检查 Socket 非空/未关闭，然后直接发送；尚未检查 Service Gate、PathVersion、ResourceOwner 或准确 Runtime Lease。
- 发送类型覆盖：Secondary Peer HELLO、Peer HELLO/Beacon、Chat 广播和广播分片、已验证路由单播、单监听器缓存路由单播、单播分片/完成探测、Peer ACK、Fragment ACK 窗口、Chat ACK 和 Fragment ACK。

### 10.2 当前可用的路径授权上下文

- Secondary HELLO 调用点同时持有 Listener Instance、Runtime Lease 和 Path Snapshot，可直接使用该资源的准确 Owner。
- 主 Listener 的发现、广播、Beacon 和定向 Challenge 调用点持有 Socket 与 Socket Generation；当前异步任务通过 Socket/Generation 复核当前性。
- 固定接收方单播可使用 `LanChatPathRegistry.RouteBinding`；它绑定具体 Registry Listener、Socket、PathVersion 和 Owner。缓存 Endpoint 兼容路径只允许单 Listener 且有持久化验证路由。
- Peer ACK 与 Fragment Window 任务会捕获 Ingress Path、Socket 和 Generation。
- `PendingLanChatAckTarget` 保存 Path Fingerprint、Socket 和 Generation，但没有直接保存 Owner/Lease。
- `processAuthenticatedLanChatFragment()` 的异步入口目前只传 Socket，没有传 Ingress Path/Generation/Owner；任务排队后若 Listener 被替换，仍可能继续持久化分片并尝试发送 Fragment ACK/最终 ACK。这是必须修复的异步上下文缺口，不能只依赖 Socket 关闭。

### 10.3 A4-3 发送门禁的必要设计

- 不得在每次发送时遍历全部 Listener/Lease 快照寻找 Socket 对应路径；普通单路径快路径必须保持 O(1)。
- 建议在 `LanChatListenerRuntime` 增加有界的 Socket → Lease 索引。注册/替换/移除时同步维护；索引容量受同一 Path Identity 上限约束。
- 发送任务应携带创建时捕获的准确 Lease（或等价不可变 Dispatch Context），不能只凭 Socket 重新查找“当前 Lease”，否则同一 Socket 被重新注册时，旧异步任务可能错误地借用新 Owner。
- Path-scoped 发送在 `LanDispatchGate.dispatch()` 的 Service Read + Path Read 临界区内，复核准确 Lease/Owner/PathVersion/Socket，并完成一次 `socket.send()`。Lease 校验顺序遵守 Service → Path → Runtime → Registry 的固定锁序。
- Path-less 旧兼容 Listener 没有 Path Identity，不能伪造 PathVersion/Owner。若继续支持，只能使用显式的 Service-only Gate 分支，并以准确的旧 Listener Instance/Generation 校验；不得把该分支用于正常 Path-scoped v2 发送。
- 异步接收任务（尤其 Fragment 处理）必须传递准确 Ingress Lease/Generation，并在持久化前、ACK 发送前复核；旧任务不得在 Listener 替换后继续修改账本或发送 ACK。

### 10.4 A4-4 资源替换与撤销缺口

以下路径仍会在 Gate 外撤销 Owner、移除 Lease 或关闭资源，必须逐一接入对应 Path Write 后才能启用生产发送 Gate：

- 主 Listener 重启：`requestRescueListenerRestart()` 及主 Listener receive-loop finally/启动失败清理。
- Secondary Listener 停止、异常退出、Socket 重绑、线程启动失败：`stopSecondaryLanChatListener()`、worker finally、attach/start 失败分支。
- Transfer TCP Listener、Pairing Control Host、Discovery 的刷新和停止路径。
- Snapshot-only 更新：Path Generation 必须保持不变；若具体资源需要替换，先在 Path Write 内撤销旧 Owner/摘除旧资源，再在锁外关闭；新资源创建后，重新取得 Path Write，确认 Service/PathVersion 仍有效后才发布。若资源无需替换（例如 Discovery 仅更新可安全原位更新的 Snapshot），则保留 Owner，并确保内部更新与发送不会读到混合状态。
- Service 销毁已通过 Service Write Gate 关闭并撤销当前 Owner；物理清理在 Gate 之外。

Transfer 当前的特殊风险：

- `refreshLanTransferTcpListener()`、`refreshLanTransferPairingControlHost()`、`refreshLanTransferDiscovery()` 目前会在持有 `lanTransferListenerLock` 时关闭旧资源、创建/启动新资源并写入映射。
- 不得在已经持有 `lanTransferListenerLock` 时再取得 Path Write，否则会违反 Gate → Transfer Map 的锁序并产生死锁风险。
- 应改为两阶段/三阶段：Path Write 内撤销旧 Owner 并从映射摘除；Gate 与映射锁释放后关闭旧资源、创建并启动新资源；再次取得 Path Write，复核 Service Epoch、PathVersion 和目标 Identity 后发布新资源；发布失败则在锁外关闭新资源。
- `stopLanTransferTcpListener()`、`stopLanTransferPairingControlHost()`、`stopLanTransferDiscovery()` 的批量停止路径也必须遵守相同锁序和锁外物理清理规则。

### 10.5 A4-3/A4-4 实施顺序

1. A4-4a：先将主/次 Chat Listener 的所有替换、停止、异常退出和启动失败路径接入 Path Write；Owner 撤销先于 Socket 关闭。
2. A4-4b：将 Transfer TCP/Pairing/Discovery 的替换与停止改为 Gate 内撤销/摘除、Gate 外物理清理、Gate 内复核发布；Snapshot-only 变化不推进 Path Generation。
3. A4-3a：为 Runtime 增加有界 Socket → Lease 索引和准确 Lease 获取/移除测试。
4. A4-3b：为异步发送/接收任务传递准确 Lease/Ingress Context，补齐 Fragment 处理的路径代际复核。
5. A4-3c：最后将 `sendLanUdpPacket()` 改为 Gate 授权的统一发送出口，并显式处理 Path-less legacy Service-only 分支。
6. 对发送、撤销、替换、Service 销毁做并发回归，证明不存在“发送已授权但 Owner 已撤销”或“旧异步任务借用新 Owner”的窗口。

A4-3 与 A4-4 必须作为一个闭环验收；不得先把发送入口接入 Gate，却让 Listener/Transfer 资源替换继续在 Gate 外撤销 Owner。

## 11. 当前准确接续点（2026-11-29）

- 最近一次已通过完整 CI 的代码基线：`686262b256f21a877e6e004505b43123d23562a0`。
- A4-1a、A4-1b、A4-2a、A4-2b 均已完成代码实现和 CI 验证。
- A4-2 最终 Push Run `46228714358`、PR Run `46228718674` 全部成功，包括 Android 单元测试和 Debug/Release 构建。
- 下一步不是立即修改 `sendLanUdpPacket()`，而是先实施 A4-4b 的 Transfer TCP/Pairing/Discovery 资源两阶段替换，确保 Owner 撤销与物理关闭分离并遵守锁序；之后再启用 A4-3 发送 Gate。
- 当前尚未进行真机验收；CI 通过不能表述为双机互通、热点切换或异常恢复验收通过。


### A4-4a：Secondary Chat Listener Owner 撤销接线（实施中）

- 新增统一的 `revokeLanChatListenerResource()`：Path-scoped Instance 的 Owner 撤销和 Runtime Lease 移除通过对应 Path Write 完成；Gate 已因 Service 销毁关闭时，执行仅用于完成本地清理的回退分支。
- Secondary Listener 的 Instance 安装、Socket 附着、Runtime Lease/Registry Listener 注册、线程附着均在对应 Path Write 下发布；Socket 创建、精确地址 bind、Socket close 和线程 interrupt 均在 Gate 外。
- Secondary Listener 停止/异常退出时，先在 Path Write 内撤销 Owner 并移除 Lease；保留 Instance reservation，待 Socket 关闭后才移除 Instance，避免旧端口尚未释放就允许新 Listener 绑定。
- 本批尚未覆盖 Primary Listener 的重启/异常退出/启动失败，也未覆盖 Transfer 资源替换；A4-4a 不能标记完成。


- A4-4a1 首轮 CI（Push Run `46229292782`）的 Python 契约测试有两项旧断言失败：一项要求保留旧注释，另一项要求线程启动失败分支直接调用 `instance.requestStop()`。实现已统一改为 `revokeLanChatListenerResource()`，并保证 Owner/Lease 先撤销、Socket 后关闭、Instance 最后移除；测试断言应验证这一新顺序，而不是要求旧调用文本。原有“Secondary ingress 仅处理认证 P2P”和“成功接收后重置失败计数”注释已恢复。


### A4-4a2：Primary Chat Listener 接线（实施中）

- 主 Listener Instance 的安装现在在 Path Write 内完成；path-scoped Socket 附着、Runtime Lease/Registry Listener 注册和 Socket 引用发布也在对应 Path Write 内完成。
- Socket 创建、网络绑定、Socket close、线程启动/interrupt 均在 Gate 外；Gate 内仅做 Owner/Lease/Instance 状态发布。
- 主 Listener receive loop 在处理 P2P 或旧命令前复核 Stop 状态和 PathVersion；路径退休后不再继续处理旧 Listener 收到的报文。
- 主 Listener finally 和线程附着/启动失败分支改为先通过 `revokeLanChatListenerResource()` 撤销 Owner，再释放 Socket 并移除 Instance。
- 仍需审查并改造网络变化触发的主 Listener 重启入口（`requestRescueListenerRestart()`、Pre-M 路由变化、Wi-Fi Transport 变化）；这些入口尚有旧的 rescueLock 内 Owner 撤销代码。


- A4-4a2 主 Listener 首轮 CI（Push Run `46229721369`、PR Run `46229724899`）在 Python 源码契约测试阶段失败，Android 构建因此跳过。失败是测试仍假设旧的直接 Lease remove、旧的 `listenerInstance.attachSocket(rescueSocket)` 文本和旧的单行 teardown guard；生产代码已改为统一 Owner 撤销 helper、Gate 包裹的 Socket 附着/注册和更严格的接收后代际检查。测试正在按新语义更新，不能回退生产 Gate 接线来满足旧文本断言。


- A4-4a2 主 Listener 的第二轮 Python 契约检查发现三项测试仍依赖旧局部 Socket 变量名 `rescueSocket` 直接发布和旧注册参数文本；实现已改为捕获不可变的 `publishedSocket` 后在 Gate 内发布。测试按新代码结构更新，行为约束（先绑定、后发布网络与 Socket、再恢复 Outbox）保持不变。


- 主 Listener Socket 发布断言的修正提交发现一次局部变量替换范围过宽：把字段名 `rescueSocketRef` / `rescueSocketPathFingerprint` 也误替换成了局部变量前缀，导致 Python 源码契约测试未找到预期字段。现已恢复原字段名，只保留不可变局部变量 `publishedSocket` 用于 Lambda 捕获。


### A4-4a2/4a3：主 Listener CI 与网络重启入口

- A4-4a2 主 Listener 安装、Socket 附着、Lease 注册/发布、receive-loop finally 和启动失败路径，在 PR Run `46230042684` 全部通过：Python、Windows Socket Binding、Android `testDebugUnitTest`、Debug APK、Release APK。
- 网络变化触发的主 Listener 重启入口仍有旧的 `rescueLock → Owner revoke` 逻辑。本批新增统一的 `retireActivePrimaryListenerForRestart()`：先读取确切 Instance，释放 `rescueLock)，再取得对应 Path Write 撤销 Owner/Lease，最后重新取得 `rescueLock` 比对 Instance 并推进 Service-wide Listener Generation。
- `requestRescueListenerRestart()`、Pre-M 默认路由变化、Wi-Fi LAN Fingerprint 变化和重试触发统一由 `lanPathReconcileLock` 串行化；没有在持有 `rescueLock` 时取得 Path Gate。
- Wi-Fi Snapshot 变化仍不推进 Path Generation；主 Listener 的具体资源 Owner 被撤销后，旧 Socket 在 Gate 外关闭。
- 本批尚未完成主 Listener 所有启动/失败路径的最终复核，也尚未处理 Transfer 资源替换。


- A4-4a3 首轮 CI（Push Run `46230288200`）的 5 项 Python 源码契约断言仍假设 Generation 递增和 Owner 撤销直接写在各个网络回调方法内。生产实现已集中到 `retireActivePrimaryListenerForRestart()`，并保证先释放 `rescueLock`、再取得 Path Write、再重新获取 `rescueLock` 做 Instance 比对。测试应检查统一 helper 的锁序和 Generation 推进，而不是要求旧的重复代码。


- A4-4a3 第二轮 Push CI（Run `46230377725`）只剩一项 Python 断言失败：测试要求 `lanChatBoundWifiNetwork = null` 直接出现在 `refreshWifiLanTransport()`，而实现已将其集中到 `retireActivePrimaryListenerForRestart()`。测试已改为验证 Wi-Fi 变化入口调用该 helper，并在 helper 内清除绑定 Network。


## 12. A4-4a Chat Listener 生命周期门禁完成记录（2026-11-29）

- A4-4a1 Secondary Listener：Instance 安装、Socket 附着、Runtime Lease/Registry Listener 注册、线程附着均在 Path Write 内；停止/异常退出先在 Path Write 撤销 Owner 并移除 Lease，Socket 关闭后才移除 Instance reservation。最终 PR Run `46229365124` 全部任务通过。
- A4-4a2 Primary Listener：Instance 安装、Socket 附着、Runtime/Registry 注册及 Socket 发布在 Path Write 内；finally、线程附着/启动失败先撤销 Owner，再在 Gate 外关闭 Socket。接收循环在处理 P2P 或旧命令前复核 Stop 和 PathVersion。最终 PR Run `46230042684` 全部任务通过。
- A4-4a3 网络变化入口：`requestRescueListenerRestart()`、Pre-M 默认路由变化、Wi-Fi LAN Fingerprint 变化和重试入口通过 `lanPathReconcileLock` 串行化；`retireActivePrimaryListenerForRestart()` 先释放 `rescueLock`，再取得 Path Write 撤销 Owner/Lease，最后重新取得 `rescueLock` 做 Instance 比对和 Service-wide Listener Generation 推进。最终 PR Run `46230452206` 全部任务通过。
- Service 销毁路径在 Service Write 内撤销 Chat Owner 并移除 Runtime/Registry Lease；Socket 和线程物理清理在 Gate 外完成。
- 以上是 CI 通过，不代表真机热点切换、Listener 异常恢复或双机互通验收通过。
- A4-4a 后，Chat Listener 的 Owner 生命周期两侧已具备 Gate 保护；但 Chat UDP 实际发送出口仍未接入 Gate，因此 B0-A 仍未完成。


### A4-4b0：Transfer 资源停止与 Service 物理清理（实施中）

- `stopLanTransferTcpListener()`、`stopLanTransferPairingControlHost()`、`stopLanTransferDiscovery()` 已改为先取得相关 Identity 的 Path Write，在 Gate 内撤销 Owner 并从映射摘除；Gate 与 `lanTransferListenerLock` 释放后再关闭 Listener/Host/Discovery。
- Service 销毁时，Service Write 已先撤销所有 Transfer Owner；`closeLanTransferResources()` 现在只在映射锁内摘除映射和取出 Store，再在锁外关闭 TCP、Pairing、Discovery 并等待 TCP Worker 排空后关闭 Store。
- 本批尚未改造三个 Transfer Refresh 方法中的逐路径替换；它们仍有在 `lanTransferListenerLock` 内关闭/启动资源的旧逻辑，A4-4b0 不能标记完整。


- A4-4b0 首轮 Push CI（Run `46230979055`）的两项 Python 契约测试仍要求旧的 `closeLanTransferPairingControlHostLocked()` / `closeLanTransferDiscoveryLocked()` 方法。新实现已删除这些“持映射锁物理关闭”的方法，改为 Gate 内撤销/摘除、Gate 外 close；测试正在改为验证这一新锁序。


### A4-4b1：Transfer TCP Listener 两阶段替换（实施中）

- `refreshLanTransferTcpListener()` 现在先计算保留/退休集合；旧 TCP Listener 的 Owner 撤销和映射摘除在对应 Path Write 内完成，Socket/Worker 关闭在 Gate 与映射锁之外完成。
- 新 TCP Listener 先在 Path Write 内发布 Owner 和映射，再在 Gate 外 bind/start；若 PathVersion、Service Epoch 或 Owner 已失效，则不允许发布/启动；启动失败时再次通过 Path Write 撤销并摘除，最后 Gate 外 close。
- SQLite Store 构造移出资源映射锁；TCP 诊断状态和 Discovery immediate announce 在映射锁外计算/执行。
- `LanTransferTcpListener.start()` 增加 bind 后 Owner/closed 复核；`close()` 与同步的 `start()` 串行化，避免 close 先读到 null ServerSocket、start 随后又发布新 Socket 的竞态。
- Pairing Control Host 与 Discovery 的逐路径 Refresh 仍未完成相同改造；A4-4b 尚未完成。


## 13. 最新交接点（2026-11-29，HEAD `c44998fbd4891257441827c12b2e7bd8e6b7a9f8`）

### 13.1 当前已确认结果

- 最新分支 HEAD 为 `c44998fbd4891257441827c12b2e7bd8e6b7a9f8`，不得从更早的 `686262b` 或 `a35b33d` 继续推断当前源码状态。
- 此前 Transfer 清理优化中遗漏的 `discoveriesToClose` 局部变量声明已恢复；最新 HEAD 的 Android Build 已成功，不能再把此前编译失败当作当前状态。
- A4-4b1 的 `refreshLanTransferTcpListener()` 已采用两阶段替换：计算目标与退休集合；在 Path Write 内撤销旧 Owner 并从映射摘除；Gate/映射锁外关闭旧 Listener；Gate 外创建候选 Listener；在 Path Write 内复核 Service/Path/Owner 并发布映射；Gate 外 bind/start；启动失败后再次撤销、摘除并关闭。
- `LanTransferTcpListener.start()` 在 bind 后复核 closed/Owner 状态；`start()` 与同步的 `close()` 互斥，避免关闭与绑定交错导致 Socket 泄漏。
- 最新 Push Run `46231233019` 和 PR Run `46231236330` 均成功，包含 Android Build、Python、Windows Socket Binding 和 Android 变更检测。
- CI 成功只证明对应自动化检查通过；热点、Wi-Fi、双机互发、断网恢复和真实设备资源回收仍需真机验收。

### 13.2 尚未完成且已定位的工作

- `refreshLanTransferPairingControlHost()` 仍在持有 `lanTransferListenerLock` 时执行旧 Host 的 `close()`、新 Host 的创建/启动和映射写入；必须改为 Gate 内撤销/摘除、Gate 外关闭/启动、Gate 内复核发布。
- `refreshLanTransferDiscovery()` 仍在持有 `lanTransferListenerLock` 时执行 Discovery 的关闭、创建/启动和快照更新；必须改为两阶段资源替换。对于同 PathVersion 的 Snapshot-only 更新，应确认更新操作不会与发送/接收线程并发观察到混合快照；若不能证明安全，则撤销旧 Owner、重建具体资源，但不得推进 Path Generation。
- Pairing/Discovery 停止函数已具有 Path Write 撤销和锁外物理关闭的基本结构；后续 Refresh 改造必须与其使用同一 Owner 身份和映射摘除规则，防止旧实例清理误删新实例。
- `refreshLanTransferTcpListener()` 还应继续审查并发 Refresh、候选 Listener 启动期间路径退休、Service 销毁、凭据变化、候选发布失败及 Store 生命周期；不能仅凭 CI 通过就认定所有交错均已覆盖。

### 13.3 下一批唯一目标

1. 实施 A4-4b2：将 Pairing Control Host Refresh 改为两阶段替换，保持现有配对协议、持久化 COMMIT Journal 和恢复语义不变。
2. 实施 A4-4b3：将 Discovery Refresh 改为两阶段替换；保留 Snapshot-only 原位更新的前提必须有线程安全证据，否则采用同 PathVersion 下 Owner 轮换。
3. 补充确定性测试：旧 Owner 撤销后不能继续处理请求；旧实例 finally/close 不能删除新实例；路径退休或 Service Write 发生在候选创建/启动期间时，候选不得成为活动资源；Snapshot-only 更新不推进 Path Generation。
4. 完成 Pairing/Discovery 后，统一复核 TCP/Pairing/Discovery 三类资源的 Refresh、Stop、Service Destroy 锁序与 Owner 所有权，再进入 A4-3 发送授权闭环。
5. 不提前迁移 `sendLanUdpPacket()`；只有 Chat 与 Transfer 的生产资源撤销两侧均受 Gate 保护后，才进入统一发送出口迁移。

### 13.4 继续工作前的防重复要求

- 每轮开始先读取远端分支 HEAD、最新提交差异、当前进度文档和目标方法源码；若 HEAD 与本节不同，以实时 HEAD 为准并重新审查差异。
- 不重复实施 A4-1、A4-2、A4-4a 或已经通过 CI 的 TCP 两阶段替换。
- 每个子批次尽量保持一个清晰生产改动范围及对应测试；CI 失败必须按失败类型修复，不得通过删弱测试或误报跳过构建来接受。
- `TrackingService` 继续作为核心 Service 入口和组合根；未来必须结构性重构，但本阶段不得引入与其争夺全局协调权的并列总控 Service，也不得让新模块反向依赖 `TrackingService`。

## 14. A4-4b2 / A4-4b3 最新交接记录（2026-11-29，代码 HEAD `2af51fab96a6184756320c88b2555875d269c03f`）

### 14.1 A4-4b2 Pairing Control Host

- `refreshLanTransferPairingControlHost()` 已改为两阶段资源替换：Path Write 内撤销旧 Owner 并按实例身份摘除映射；Gate/映射锁外关闭旧 Host、创建和启动候选；发布前重新校验 Service、PathVersion 与 Owner；启动失败按实例身份回滚。
- `LanTransferPairingControlHost.start()` 在 bind 后复核 closed/Owner，防止绑定期间 Owner 被撤销后仍作为有效资源运行。
- 代码提交：`34546d72fd32262bee567cd657652c56853e9c7b`。
- Push Run `46232542649`、PR Run `46232546117` 均成功，包含 Android Build、Python、Windows Socket Binding 与 Android 变更检测。

### 14.2 A4-4b3 Discovery Refresh

- `refreshLanTransferDiscovery()` 已区分 Snapshot-only 更新和资源退休/重建：
  - 同 Path Generation、同 Path Identity 的 Snapshot-only 更新保留现有 UDP 接收 Socket、工作线程和 Resource Owner，不推进 Path Generation。
  - 快照更新通过 Path Write Gate 排序，并在映射锁内确认映射仍指向原实例后替换不可变快照。
  - 退休资源在 Path Write 内撤销 Owner 并精确摘除映射；物理 close 在 Gate 和映射锁外。
  - 新候选先在 Gate 外创建，再在 Path Write 内复核 Service/Path/Owner 并发布，最后在 Gate 外 start；启动失败按实例身份回滚。
- `LanTransferDiscovery.start()` 在 Socket bind 后、Worker start 后均复核 Owner，避免撤销期间候选资源继续有效。
- `PathSnapshot` 通过 `volatile` 引用整体发布。Beacon 发送和候选接收各自只捕获一次快照；一次操作可能完成于旧快照，但不会混用新旧字段。Path Write Gate 负责协调刷新与路径退休，不会暂停 Discovery 自身工作线程；不能将其描述为阻止内部线程跨越快照更新。
- Discovery 的 UDP Beacon 发送仍只做 Owner/closed 快速检查，尚未纳入与 Chat UDP 相同的最终 Dispatch Gate 原子授权；后续必须在 Transfer/Discovery 发送边界专项评估旧快照 Beacon 在 Owner 撤销边界的可接受性，不能把 A4-4b3 资源生命周期接线误认为 Discovery 数据报发送已具备 Gate 原子性。
- 代码提交：`432bcc50c41e113c0d79fea6b50bc976ea6e86b3`（Discovery 生命周期与契约测试），`9822bcc3e2e65fccb2bcd2ea6ca055984c3c84ae`（修正 Gate API 调用），`2af51fab96a6184756320c88b2555875d269c03f`（明确快照并发契约并增加源码测试）。
- `9822bcc3` 的 Push Run `46233833387`、PR Run `46233837065` 均成功。
- `2af51fab` 的 Push Run `46234157227`、PR Run `46234163219` 均成功；Android Build、Python、Windows Socket Binding 与 Android 变更检测全部通过。

### 14.3 当前状态与后续边界

- A4-4b2 Pairing Host 与 A4-4b3 Discovery Refresh 已完成代码接线和上述 CI 验证；A4-4b 的三类 Transfer 资源（TCP、Pairing、Discovery）仍需进行一次统一的 Refresh/Stop/Service Destroy 锁序与 Owner 所有权审查，不能仅按各自单测通过就宣布整体生命周期审计结束。
- 统一审查必须验证：Gate → Transfer Map 锁序；任何 Socket close、线程 join、bind/start 均不在 Gate/映射锁内；旧实例清理不能移除同 Identity 的新实例；Service Write 与候选创建/启动交错时不得泄漏活动资源；Store 生命周期不被 Listener 锁持有。
- 还需确认 Path Write 关闭后 fallback detach 的所有调用点仅在 Service Write 已撤销 Owner 的前提下执行。
- Discovery 内部 Beacon 发送的 Owner 检查与实际 UDP send 之间仍有竞态窗口，需作为明确风险纳入后续发送授权闭环；不得将其与 Chat 的 `sendLanUdpPacket()` 混为同一入口。
- 完成上述统一复核后，进入 A4-3：Socket → Lease 有界索引、准确 Ingress/Dispatch Context 传播、异步 Fragment 任务代际复核，最后才将 Chat UDP 统一出口接入 Dispatch Gate。
- 当前自动化 CI 通过不等于真机验收；Wi-Fi/热点切换、路径退休/重现、双机发现/配对/传输和断网恢复仍需真机验证。
- `TrackingService` 继续保持唯一核心 Service 入口/组合根；未来必须结构性重构，但当前新增模块不得反向依赖它，也不得引入并列总控 Service。

## 15. A4-4b 统一生命周期审查与 TCP 会话 Owner 补强（2026-11-29）

### 15.1 统一审查结论

- 审查基线：`51dfc27b9e9ba3950c0818ad3a6407e4ddfdaf64`；本批开始前远端分支 HEAD 与该 SHA 一致。
- TCP、Pairing、Discovery 的 Refresh/Stop/Service Destroy 总体遵循 Gate → Transfer Map 锁序；Socket close、线程 join、bind/start 和物理清理均在 Gate/映射锁外。
- 旧实例按对象身份精确摘除，未发现旧实例清理误删同 Identity 新实例的路径。
- Service 销毁先取得 Service Write 并撤销 Owner，再执行 Gate 关闭后的资源摘除与物理清理；fallback detach 的安全性依赖此前 Service Write 已撤销所有相关 Owner。
- 候选资源在 Gate 外创建/启动，发布前复核 Service、PathVersion 和 Owner；启动后资源自身再次复核 Owner。Store 的创建/关闭不在 Transfer 映射锁内。
- TCP Listener、Pairing Host 的 start/close 同步关系未发现锁反转；Discovery 的 worker 不由 Path Write 暂停，快照通过不可变对象引用整体发布。
- Discovery Beacon 发送仍存在 Owner 检查与实际 UDP send 之间的窗口，尚未获得 Dispatch Gate 原子授权；必须在后续 Transfer/Discovery 发送边界单独处理，不能误认为 Chat UDP 的 A4-3 已覆盖。

### 15.2 A4-4b4：已接纳 TCP 会话生命周期

- 统一审查发现：TCP Listener 只在 `serveOne()` 入口检查 Owner，已经进入 `LanTransferTcpSession.serve()` 的会话可能在阻塞读取期间跨过路径退休边界，并在读取完成后继续处理帧。
- 本批为 `LanTransferTcpSession` 增加可注入 `SessionOwner`；Listener 传入 `!closed && pathOwner.isActive()` 的实时判断。
- 会话在开始认证前、认证后、每次帧读取完成后、帧处理完成而发送 ACK 前复核 Owner。路径退休期间仍在阻塞读取的旧会话，读取返回后会立即退出，不再对该帧执行 Store/Filesystem 操作。
- 若 Owner 在某一帧已经开始处理后才撤销，该单帧可能完成既有持久化操作，但不会发送过期 ACK，也不会继续处理下一帧；发送方可按既有收据查询与幂等恢复语义重试。没有把 SQLite、文件操作或 ACK 等待放进 Dispatch Gate。
- 新增确定性测试 `revokedPathOwnerAfterFrameReadPreventsDurableOfferMutation`：利用时钟回调在帧解码后撤销 Owner，验证 Offer 不会写入持久化账本。
- 保留既有构造函数兼容性；不改变 LNP2 帧格式、消息 ID、Offer/Chunk/ACK、断点续传或账本语义。

### 15.3 当前状态与下一步

- A4-4b4 代码提交：`3d0f02cf195604998a3af62046cbda021a24c36d`（会话 Owner 接线）及 `8b524656f94bc0bbb63ca8e9e5ea4fd5e13060bb`（帧边界时钟后再次复核）。最终 Push Run `46235431440` 与 PR Run `46235434908` 均为 `completed/success`；Android Build APK、Python、Windows Socket Binding 和 Android 变更检测全部成功。
- A4-4b 的资源生命周期统一审查及 TCP 已接纳会话 Owner 补强均已完成代码与 CI 验证；下一步转入 A4-3：Socket → Lease 有界索引、Ingress/Dispatch Context 准确传播、异步 Fragment 任务代际复核，最后再接入 Chat UDP `sendLanUdpPacket()`。
- 真机验收仍未完成：需覆盖 Wi-Fi/热点切换、路径退休/重现、双机发现/配对/传输及断网恢复。
- `TrackingService` 仍是唯一核心 Service 入口和组合根；未来必须结构性重构。本批不增加并列总控 Service，不让新模块反向依赖 `TrackingService`。

## 16. A4-3 首批并行工作包：Socket → Lease 有界索引（2026-11-29）

### 16.1 本批实施边界

- 本批以远端 HEAD `52bd89b931e0f621f0284519c9397f7b972a0b15` 为基线；开始前确认该提交仍是分支 HEAD，且其 PR CI Run `46235629361` 全部成功。
- A4-3 采用并行工作包与交叉审查：资源索引、Ingress/Dispatch Context、Fragment 异步任务分别审查接口契约；生产发送出口仍留到上下文和代际边界稳定后统一迁移。
- 本次先实施 A4-3a 的最小切面：在 `LanChatListenerRuntime` 内增加以 DatagramSocket 对象身份为键的 O(1) Socket → Lease 索引。索引与按路径 Lease 映射在同一同步边界内发布/撤销，不做全量扫描。
- 同一 Socket 不允许同时归属不同 Path Lease；同路径替换时旧 Socket 索引按 Lease 对象身份精确移除，旧 Lease 的迟到 remove 不得删除新 Lease 的索引。
- 该索引仅提供准确资源定位，不等同于 Dispatch Gate 授权；发送仍不得绕过 Service Gate、Path Gate、PathVersion 与 ResourceOwner 校验。
- 新增测试覆盖同路径替换、旧 Lease 迟到清理、精确 Socket 查找、移除和跨路径 Socket 重复注册拒绝。

### 16.2 并行交叉审查队列

- A4-3b：以接收 Socket 精确命中 Lease 为起点，定义不可变 Ingress/Dispatch Context，传播 Service Epoch、PathVersion、ResourceOwner、Lease 与 Socket；异步任务不得按当前全局状态重新猜测归属。
- A4-3c：检查 Fragment 窗口推进、ACK 驱动续发和完成探测任务是否捕获同一 Context，并在排队前及每次实际发送前复核代际；不把 SQLite、等待或窗口调度放入 Gate。
- A4-3d：在 A4-3b/3c 的上下文覆盖矩阵稳定后，统一迁移 Chat UDP 出口；同时单独设计 Transfer Discovery Beacon 的 Gate 授权，不能把 Chat 出口迁移视为自动覆盖。
- A4-3a Socket → Lease 索引提交 `77f596c541f1c2eedd40f0dbc19e36b39b57d90b`；Push Run `46236120220`、PR Run `46236124334` 均 `completed/success`，Python、Windows Socket Binding、Android Build APK、APK 标记和上传全部成功。
## 17. A4-3b/3c 并行交叉实施：不可变 Ingress Context 与 Fragment 代际复核

### 17.1 设计与生产接线

- 新增 `LanChatDispatchContext`，从 Socket → Lease 索引一次性捕获具体 Lease、Socket、Path Fingerprint、Listener Generation、PathVersion、ResourceOwner 和 Service Epoch。
- Context 在主/次具体 Listener 完成 Socket → Lease 注册后分别捕获一次，随后由接收循环随数据包传递；普通 UDP 数据包不额外执行 Runtime/Registry 查找。异步任务持有原始不可变对象，并通过 `isCurrent()` 对同一 Lease 对象做 O(1) 复核。
- `dispatch()` 仅允许携带完整 PathVersion/ResourceOwner 的上下文进入 Service + Path Gate；旧兼容 Lease 可以用于接收归属复核，但不能借此获得版本化发送授权。
- Chat ACK、Fragment ACK 的 IO 任务、短暂路由宽限重试、Fragment 窗口续发均改为传播同一个 Context；Fragment 任务排队前、开始执行前及每次窗口发送前复核该 Context。
- 不改变 ACK 来源验证、持久化顺序、分片窗口大小、重试预算或协议语义；Gate 内仍只允许最终单次非阻塞 UDP send。

### 17.2 交叉审查重点

- A4-3b 检查 Context 与 Socket/Lease 索引一致性、旧资源替换后的失效行为以及 Legacy Lease 的 fail-closed 发送边界。
- A4-3c 检查 ACK grace requeue 与 Fragment continuation 是否继续捕获最初 Context，避免从当前全局 Listener 状态重新猜测归属。
- `LanChatListenerRuntime.Lease` 增加单调递增的 `resourceLeaseId`，用于区分同一 Path Generation 下的具体资源替换；Fragment 窗口合并键同时包含 Message、Peer、Path Fingerprint、Path Generation 和 `resourceLeaseId`，避免不同资源代际的 ACK 被合并。
- 代码审查修正：Fragment 完成探测发送前及 ACK 持久化写入前再次复核同一 Context，避免任务在数据库读取期间跨过资源退休边界后继续提交状态。
- A4-3b/3c 与索引消费补强最终提交 `b6475f9f8a65bd5553138cfe84eb2ac5a62f3481`：Push Run `46237959947`、PR Run `46237964066` 均 `completed/success`，Python、Windows Socket Binding、Android Build APK、APK 标记和上传全部成功。
## 18. A4-3d 首批：Chat UDP 最终发送出口接入 Dispatch Gate

- `sendLanUdpPacket()` 改为必须接收不可变 `LanChatDispatchContext`，通过 `LanChatDispatchContext.dispatch()` 获取 Service Read + Path Read 授权。单路径同 Socket/同 Lease 的固定目标复用已捕获 Context，不为每个目标重复查 Runtime；只有确实跨 Listener 的 RouteBinding 才按其路径精确捕获另一个 Context。
- 实际 `socket.send(packet)` 仅在 Gate 持有期间执行；发送前在 Gate 内复核具体 Runtime Lease。路径撤销与 Service 销毁无法插入“验证完成、实际发送尚未执行”的窗口。
- JSON 编码、ACK 等待、SQLite、分片窗口调度、线程调度、Socket close 均留在 Gate 外；Gate 内只有一次 UDP send 和必要的 Socket closed 检查。
- 主/次 Listener、peer.hello/peer.ack、Chat ACK、Fragment ACK、Fragment continuation、广播和固定目标单播均传播对应上下文；固定目标单播从选中的 RouteBinding 精确捕获该 Listener Lease。Peer Challenge Nonce 也绑定 `resourceLeaseId`，同一路径同一 Path Generation 内发生资源替换时，旧 Nonce 不得跨 Lease 被新 Listener 接受。
- Legacy/pathless Lease 不具备 PathVersion/ResourceOwner，不能通过版本化 Dispatch Gate；过期上下文会 fail-closed，不允许退化为裸 `socket.send()`。
- Discovery Beacon 的 UDP `sender.send()` 不经过 Chat 的 `sendLanUdpPacket()`，因此单独进入第 19 节的 Transfer/Discovery Gate 工作包。
- Chat UDP Gate 批次提交 `03b73c2bf0ce73e97f9198646030972f77313198`：Push Run `46238732778` 的 Python、Windows Socket Binding 成功，Push 工作流按配置跳过 Android Build；PR Run `46238736283` 的 Python、Windows Socket Binding、Android Build APK、APK 标记和上传全部成功。
## 19. A4-3d 第二工作包：Transfer Discovery Beacon 独立发送授权

- `LanTransferDiscovery` 增加 `BeaconDispatcher` 注入边界。携带 Path Owner 的生产实例必须提供 Dispatcher；没有 Gate 授权适配器时构造失败，不允许默默回退到裸 UDP send。
- `announce()` 为当前 `PathSnapshot` 创建一次性发送 Socket，随后把 PathVersion、ResourceOwner、Socket、Packet 和 Snapshot Guard 交给 Dispatcher；实际 `sender.send(packet)` 由 TrackingService 的 Dispatcher 在 Service Read + Path Read Gate 内执行。
- Gate 内再次检查 Socket 未关闭及 Snapshot 对象仍是当前快照，防止同 Path Generation 的 Snapshot-only 更新发生在快照读取与 Beacon send 之间。
- Socket 创建、Network bind、Beacon payload 编码、异常日志和 Socket close 均在 Gate 外；Gate 内只有一次 UDP send 和轻量状态检查。
- 无 Path Owner 的旧兼容构造函数仍保留 ownerless 发送路径；生产 TrackingService 使用带 Owner 和 Dispatcher 的构造函数，不走兼容分支。
- Discovery Beacon Gate 批次提交 `70bfdb589b58bd04f03b1377f0b47959a3389b3e`：Push Run `46239178477`、PR Run `46239181748` 均 `completed/success`；Python、Windows Socket Binding、Android Build APK、APK 标记和上传全部成功。
## 20. A4-3 代码实施完成复核（2026-11-29）

### 20.1 完成范围

- A4-3a：Socket → Lease 使用对象身份索引，查找 O(1)；索引与按路径 Lease 映射在同一同步边界内更新。`resourceLeaseId` 区分同一 Path Generation 下的具体资源替换。挑战 Nonce、ACK 目标去重和 Fragment 续发合并均绑定具体资源 Lease。
- A4-3b：主/次 Chat Listener 在 Lease 发布后各捕获一次不可变 `LanChatDispatchContext`，接收循环直接传播；普通 UDP 数据包不逐包查 Runtime/Registry。异步任务不按当前全局状态重新猜测路径。
- A4-3c：peer.hello/peer.ack、Chat ACK、Fragment ACK、Fragment 接收、ACK 宽限重试和 Fragment 窗口续发均传播原始 Context；任务排队、执行、持久化边界和每次续发前复核。跨 Path/Lease 的 Fragment 工作不会被合并。
- A4-3d Chat：`TrackingService` 的全部 `sendLanUdpPacket()` 调用必须携带 Context，唯一的 Chat UDP `socket.send(packet)` 位于 Service Read + Path Read Gate 内。Gate 内复核 Service Epoch、PathVersion、ResourceOwner 和具体 Lease。
- A4-3d Discovery：携带 Path Owner 的 `LanTransferDiscovery` 必须注入 `BeaconDispatcher`；生产发送通过相同 Service + Path Gate，Gate 内同时复核 ResourceOwner、Socket 和当前不可变 PathSnapshot。Snapshot-only 更新与 Beacon send 被 Path Gate 排序。

### 20.2 边界与不变量复核

- Gate 内不执行 SQLite、JSON 编码、ACK 等待、分片窗口调度、线程调度、文件操作、Socket bind/close 或线程 join；只执行一次 UDP send 和轻量状态复核。
- Chat 协议帧、消息 ID、Outbox 预算、ACK 语义、分片窗口大小、重试预算和持久化顺序均未改变。
- `TrackingService` 仍是唯一核心 Service 入口/组合根；本批只增加小型 Context、Lease 索引和 Discovery Dispatcher 接口，没有引入并列总控 Service，也没有让新模块反向依赖 `TrackingService`。其未来结构性重构约束继续有效。
- 当前生产 Discovery 创建路径使用带 Path Owner 和 Dispatcher 的构造函数；无 Owner 的旧兼容构造函数保留 ownerless 发送分支，但不得用于生产 Path-owned Discovery。

### 20.3 最终 CI 与未完成验收

- A4-3a 初始索引提交：Push Run `46236120220`、PR Run `46236124334` 均成功。
- A4-3b/3c 及索引实际消费：Push Run `46237959947`、PR Run `46237964066` 均成功。
- A4-3d Chat UDP Gate：Push Run `46238732778` 的 Python/Windows 检查成功，Push 工作流按配置跳过 Android Build；PR Run `46238736283` 的 Python、Windows、Android Build APK、APK 标记和上传全部成功。
- A4-3d Discovery Beacon Gate：Push Run `46239178477`、PR Run `46239181748` 均成功，Python、Windows、Android Build APK、APK 标记和上传全部成功。
- 自动化 CI 成功不等于真机验收完成。仍需两台 Android 设备覆盖：STA ↔ 热点/AP 切换、同地址快照更新、路径消失/重现、旧 Listener/旧 Beacon/旧 Fragment 任务失效、发现/配对/双向文件传输、断网恢复与重复 ACK/重试。
- 后续应先完成上述真机验收，再决定进入下一阶段；不得把 CI 通过表述为真实网络环境已验证。

### A4-5a/b/c：首轮只读审计记录（2026-11-29）

本轮以远端 HEAD `bbb44ba17dcc0b47c821a21144af79095cc4e41d` 为基线，只读核查生产源码与现有测试；本小节记录的是静态审计结果，不代表 A4-5d 综合验收完成，也不代表真机验收完成。

**A4-5a：Ingress、RouteBinding、Peer Challenge 与 ACK 来源/目标绑定**

- `LanChatDispatchContext.capture()` 通过 Socket 对象身份取得具体 Runtime Lease，并同时核对路径标识、Listener Generation 和 Runtime 当前性；Context 后续只复核原 Lease，不会按路径名自动切换到替代 Lease。
- `peer.ack` 必须匹配 nonce 对应的 ingress Path、Socket、Listener Generation 和 `resourceLeaseId`；定向 Challenge 还核对预期 Peer ID 与精确 Endpoint。持久化、Registry 接纳和兼容缓存提升前均复核原 ingress Context。
- `LanChatPathRegistry.findCurrentPeerRouteBinding()` 同时核对 Peer、Path、Socket 对象、Generation 和来源 Endpoint；多 Listener 时不允许借用无 Path 维度的旧 SQLite Endpoint 作为 ACK 授权。
- `chat.ack` 与 `chat.fragment.ack` 分别校验目标设备 ID、发送者、状态、来源端口及消息/分片标识；ACK 处理任务继续携带原 ingress Context，并在异步持久化前复核其当前性。
- 现有 `LanChatPathRegistryTest` 覆盖跨路径认证不可借用、错误 Socket/Generation/Endpoint、过期路由和 Listener 替换；`LanChatDispatchContextTest` 覆盖 Lease 绑定与失效。

**A4-5b：Fragment ACK、窗口续发、完成探测与异步任务代际**

- Fragment 续发合并键包含 Message ID、Peer ID、Path Fingerprint、Listener Generation 和具体 `resourceLeaseId`；同一 Path Generation 内资源替换也不会与旧任务合并。
- 异步 worker 开始时、每次实际发送前均复核原 ingress Context；实际 UDP 发送仍经 `sendLanUdpPacket()` 和 Dispatch Gate。
- 分片 ACK 只推进持久化位图，不冒充最终消息送达；全分片完成后通过最后一个分片的 completion probe 促使接收端重发最终 `chat.ack`。接收端先完成分片一致性校验和完整正文持久化，再发最终 ACK。
- 异步队列拒绝时保留持久化 ACK 位图并记录有界失败，不启动无界线程或递归发送。
- 本轮未发现需要改变协议、Message ID、Outbox 预算或 ACK 语义的明确缺陷。A4-5d 仍需对发送重试、窗口边界、完成探测和资源替换时序做统一回归确认。

**A4-5c：UDP 发送绕过、Legacy API 与 Gate 锁序**

- Chat 生产 UDP 的集中发送出口 `sendLanUdpPacket()` 在 Dispatch Gate 授权回调内执行实际 `socket.send()`；Transfer Discovery 的生产 Beacon Dispatcher 也在 Gate 授权回调内执行实际 `sender.send()`，并额外核对 Snapshot Guard。
- `TrackingService.refreshLanTransferDiscovery()` 的生产构造点传入具体 `LanPathResourceOwner` 与 `dispatchLanTransferDiscoveryBeacon`；未发现该生产构造点使用 ownerless Legacy 构造函数。
- `LanTransferDiscovery` 仍保留 ownerless 兼容构造函数及其直接发送分支。它是明确的兼容风险边界，不应删除既有兼容 API，但后续生产调用必须继续禁止使用该重载；现有测试已验证“有 Owner 但无 Dispatcher”会 fail closed。
- Path-aware 主 Listener 发布遵循 Path Gate → `rescueLock`；Transfer 资源映射操作遵循 Path Gate → `lanTransferListenerLock`。Socket 发送在 Gate Read 内完成，Socket close、线程 join 和资源关闭在 Gate/映射锁外执行。path-less 兼容发布只使用 `rescueLock`，不得反向获取 Path Gate。
- 当前静态核查没有发现需要扩大抽象层或新增并列核心 Service 的理由；`TrackingService` 继续保持唯一 Service 入口与组合根，未来结构性重构约束不变。

**A4-5d：综合交叉回归结论（2026-11-29）**

- 交叉核对 `LanChatDispatchContext`、Runtime Lease、Registry Listener、RouteBinding 和 Dispatch Gate：RouteBinding 由 Registry 锁内捕获，`isCurrentBinding()` 再核对当前 Listener 对象及 Route 对象身份；Context 则绑定原始 Socket/Lease/Owner，不会按路径名切换到新资源。相同 PathVersion 下替换 Owner 或 Socket 后，旧 Route/Lease 不会自动复活。
- 交叉核对 Peer Challenge 与 ACK：Challenge nonce 绑定 ingress Path、Socket、Generation 和 `resourceLeaseId`；ACK 来源验证优先使用当前路径的精确 Endpoint/RouteBinding，多 Listener 场景禁止用没有 Path 维度的旧 SQLite Endpoint 作为跨路径授权。ACK 异步任务在持久化前复核原 Context；路径替换后旧 Context 不会继续获得发送授权。
- 交叉核对 Fragment 接收和发送：接收端先验证分片元数据、长度/顺序与 SHA-256，再提交完整 Inbox；Fragment ACK 仅表示分片缓存已持久化，最终 `chat.ack` 仍以完整 Inbox 提交为边界。发送端续发合并键包含具体 `resourceLeaseId`，完成探测与每个窗口分片发送均复核原 Context，并通过统一 Gate 发送。
- 交叉核对生命周期和锁序：完整 Path Plan 在受影响 Path Write 集合内发布并撤销 Owner；Transfer 映射更新遵循 Path Gate → `lanTransferListenerLock`，主 Listener Path-aware 发布遵循 Path Gate → `rescueLock`。Service Destroy 先通过 Service Write 关闭 Gate 并撤销 Owner，再在锁外关闭 Socket、停止线程和清理 Executor/存储。未发现需要新增反向锁序或扩大锁内工作范围的理由。
- 生产 UDP 发送边界在本次 LAN P2P V2 审计范围内归纳为两条：Chat 由 `sendLanUdpPacket()` 内的 `socket.send(packet)` 统一执行；Transfer Discovery 由 `dispatchLanTransferDiscoveryBeacon()` 内的 `sender.send(packet)` 执行。后者由带 Owner 的生产构造入口注入，Gate 内核对 Owner、PathVersion、Socket 和 Snapshot Guard。未发现 Chat 生产发送绕过统一出口的证据。
- ownerless `LanTransferDiscovery` Legacy 构造入口及直接发送分支继续保留兼容性；生产 Path-owned Discovery 不使用该入口。该约束保留为 A5 兼容边界，不以删除旧 API 代替生产调用点约束。
- 现有回归测试覆盖 RouteBinding 精确路径/Socket/Generation/Endpoint、旧 Listener/Owner 替换、Legacy 注册清除旧 Route、Context Lease 失效、Gate 多路径锁序/并发互斥/Service Destroy，以及 Discovery Owner 缺少 Dispatcher 时 fail-closed。本轮没有修改生产代码，也没有发现足以证明需要新增抽象或改变协议语义的缺陷。
- 自动化 CI Run `46242251682` 对 HEAD `f1ece45a776f0c771bd50c61e1a0e5ba905ae0b0` 第 2 次尝试已 `completed/success`：Python、Windows Socket Binding、Android 变更检测、Android Build APK、APK 标记与上传全部成功。第 1 次尝试因 Maven Central HTTP 429 限流失败；第 2 次重跑成功，未修改生产代码或 CI 配置。该 CI 日志同时确认执行并通过 `gradle testDebugUnitTest`、Debug APK 构建和 Release APK 构建；这证明本次 Gradle JVM 单元测试任务通过，但不等于真机网络验收。
- A4-5 静态审计至此完成。A5 继续检查最小生产接线和兼容边界，并安排双 Android 真机覆盖 STA ↔ 热点/AP、同地址 Snapshot 更新、路径消失/重现、旧 Listener/Beacon/Fragment 失效、发现/配对/双向文件传输、断网恢复和重复 ACK/重试；未实际执行的设备测试不得标记完成。

## 17. A5 首轮最小生产接线与兼容边界只读复核（2026-11-29）

首轮复核基线：远端 HEAD `67ade50c17ba325326d79450777796ebc80a51ac`。随后基于该基线完成 `TrackingService.java`、`TrackingServiceLifecycleTest.java` 的最小修复与回归测试；未修改 CI workflow。

### 已确认的生产接线

- `TrackingService.serviceInstanceId` 是每个 Service 实例独立生成的 Service Epoch，并同时注入 `LanPathLifecycle` 与 `LanDispatchGate`；未发现另建并列 Service 生命周期权威。
- Chat 次 Listener、主 Listener（有有效 Path Plan 时）均使用 `LanPathLifecycle` 校验的 `LanPathVersion` 创建独立 `LanPathResourceOwner`。Listener 安装、Socket 附着、Lease/Registry 注册和发送分别在对应 Path Gate 边界复核；旧资源清理不会仅凭路径名转移到新 Owner。
- Transfer TCP Listener、Pairing Control Host、Discovery 分别创建独立 Owner，并在 Path Gate 内发布/撤销；物理 Socket 关闭、线程停止等操作在 Gate/资源映射锁外执行。
- 生产 `LanTransferDiscovery` 构造点明确传入 Path Owner 和 `dispatchLanTransferDiscoveryBeacon`；Dispatcher 在实际 `sender.send(packet)` 前执行 Service/Path Gate、Owner、Socket 和 Snapshot Guard 复核。
- Chat 生产 UDP 的实际发送仍集中在 `sendLanUdpPacket()`，其 Gate 授权回调内执行 `socket.send(packet)`。未发现需要新增第二个发送总线或传输抽象的证据。

### 兼容边界与剩余约束

- `LanChatDispatchContext` 对 path-less Legacy Lease 保留接收兼容，但 `dispatch()` 对缺少 PathVersion/Owner 的 Context 明确 fail-closed；不能把该兼容接收路径误报为受 Path Gate 授权的发送路径。
- `startRescueListener()` 在没有可用 Path Plan 时仍保留 path-less 主 Listener 兼容分支。它不获得 PathVersion/Owner，也不能通过版本化 Chat Dispatch；是否能删除该分支，必须先以 Android API 21-22、启动时网络快照不可用及 AP-only 场景的真实支持矩阵证明，不在本轮贸然删除。
- `LanTransferDiscovery` 的 ownerless 构造重载及直接 `sender.send()` 分支仍存在，但唯一已核实的生产构造点使用 Path Owner + Dispatcher；ownerless 分支仅作为兼容 API 保留。后续如需删除，必须先完成全仓库调用点/外部测试兼容审查。
- `LanPathResourceOwner(LanPathVersion)` 无 Lifecycle 的旧构造形式仍是兼容入口；当前 TrackingService 的生产 Owner 创建点均使用 `(version, lanPathLifecycle)`。
- `LanDispatchGate` 的 Dispatch 顺序为 Service Read → Path Read，路径变更为 Service Read → 稳定排序的 Path Write，Service 销毁为 Service Write；关键临界区只执行授权检查和短时内存发布/单次 UDP send。未发现需要扩大 Gate 锁内工作或引入额外总控对象的理由。
- 首轮复核基线的 PR Run `46243135801` 已 `completed/success`，实际日志确认 Build job 执行并通过 `gradle testDebugUnitTest assembleDebug`、Debug APK 与 Release APK 构建；这是 JVM 单元测试通过的证据，不等于双 Android 真机网络验收。

### A5 首轮结论与下一步

- 首轮审查确认 Service Epoch、Path Lifecycle、Chat/Transfer Owner 和生产 Gate 发送接线符合 A4 约束；但发现一个实际恢复缺口：当网络快照短暂不可用时，path-less 主 Listener 可能被启动；随后完整 Path Plan 恢复时，原判断只检查已有 PathVersion 是否过期，未要求 path-less Listener 升级。由于 `LanChatDispatchContext.dispatch()` 对缺少 PathVersion/Owner 的 Context fail-closed，普通 Wi-Fi 路径可能出现 Listener 仍运行但 Chat 无法发送的状态。
- 最小修复已提交：`c8efefcfb907d6859d43a5b10fe920f10e5b566f` 在完整非空 Path Plan 发布后识别 path-less 主 Listener，并触发一次受控 Listener 重启，使其重新取得当前 PathVersion 与独立 Owner；该操作不推进 Path Generation、不改变协议、不改变消息/ACK 语义。回归测试提交 `64e758c82e76d3edc5e49f151ea7a46127117a41` 覆盖有/无有效 Path Plan、无活动 Listener 和已 path-owned Listener 的决策边界。
- 修复提交 `c8efefcfb907d6859d43a5b10fe920f10e5b566f` 的 Push/PR Run `46243375372`、`46243379942` 均成功；测试提交 `64e758c82e76d3edc5e49f151ea7a46127117a41` 的 Push/PR Run `46243385099`、`46243389731` 均成功。最终文档 HEAD `75decf4308b5b1b7fd6a43099fbdf05fbfd379d1` 的 PR Run `46243428675` 为 `completed/success`，Build 日志确认 `testDebugUnitTest`、Debug/Release 构建及 APK 上传全部成功。该恢复缺口修复已通过 CI；真机恢复行为仍需双 Android 验收。
- 下一步继续整理 Android JVM 测试覆盖与设备行为差距，并准备双 Android 真机验收矩阵。
- 真机验收至少覆盖 STA ↔ 热点/AP、同地址 Snapshot 更新、路径消失/重现、旧 Listener/Beacon/Fragment 失效、发现/配对/双向文件传输、断网恢复、重复 ACK/重试及空闲态资源。未实际执行的设备测试不得标记完成。

## 18. A5 自动化覆盖盘点与双 Android 真机验收准备（2026-11-29）

### 18.1 本次盘点范围与证据边界

- 盘点基线：`d924cc2b4c9941703d43c5e464a71ab16ffad533`。
- 仓库树中共有 45 个 LAN/TrackingService 相关 Java 测试文件，全部位于 `app/src/test/java/com/example/devicefinder/`；当前没有 `app/src/androidTest` 下的 LAN/TrackingService 仪器测试文件。
- 这表示已有大量 JVM/Robolectric/本机 Socket 集成测试，但尚无 Android Instrumentation 测试层。测试文件数量不是覆盖率指标，也不能替代真实设备网络验收。
- 本次只读盘点未修改生产代码、测试代码或 CI workflow。既有正式验收标准仍以 `LAN_P2P_ACCEPTANCE_MATRIX.md` 为准；本节仅细化 B0-A/A5 的设备执行顺序，不删除或降低 A01-A10、S01-S26、M-A-M-C、F01-F20、G01-G14。

### 18.2 已有自动化覆盖（代表性用例）

| 范围 | 已有覆盖 | 主要证据文件 | 证据边界 |
|---|---|---|---|
| Path Identity / Snapshot / Generation | Snapshot-only 更新保留 Generation；完整计划确认路径消失后退休；重现时 Generation 递增；不完整计划不覆盖最后完整快照 | `LanPathLifecycleTest`、`LanNetworkPathTest`、`LanPathGenerationRegistryTest` | JVM 状态模型测试，不证明 Android 网络回调和真实接口变化 |
| Dispatch Gate | Service/Path Read-Write 互斥、多路径独立性、锁序相关并发、销毁后拒绝 Dispatch/Path Mutation | `LanDispatchGateTest` | 确定性并发测试，不证明真实网络切换时系统回调时序 |
| Chat Listener / Owner / Runtime | 独立 Path Lease、Socket 对象身份索引、同路径替换、旧实例不得移除新实例、旧 Owner 撤销、双路径资源隔离 | `LanChatListenerInstanceTest`、`LanChatListenerRuntimeTest`、`LanPathResourceOwnerTest` | Runtime/所有权单测，不证明 OEM 接口可绑定或双设备可达 |
| Chat Ingress / RouteBinding | Context 绑定原 Socket/Lease/Owner；过期 Owner 不可 Dispatch；Legacy path-less Context 不能使用版本化 Gate；路径/Socket/Generation/Endpoint 错配拒绝 | `LanChatDispatchContextTest`、`LanChatPathRegistryTest` | 验证授权与路由状态，不证明空口 UDP 双向送达 |
| Listener Path Plan | 单路径不创建 secondary；STA 优先；候选 secondary 的选择与枚举顺序稳定；非法输入拒绝 | `LanChatListenerPathPlanTest` | 只验证计划决策，不代表第二个生产 Listener 已在真机成功启动 |
| Socket Binding | 指定地址/端口绑定、非法端口和已绑定 Socket 拒绝 | `LanSocketBindingTest`、`LanTransferTcpListenerTest` | JVM 当前主机网络环境，不等同 Android `Network.bindSocket` 和 OEM 热点接口验证 |
| Discovery | Beacon 解析、字段拒绝、节流、并发 claim、Peer Directory 接纳；本机 loopback UDP parser 集成 | `LanTransferDiscoveryTest`、`LanTransferPeerDirectoryTest` | 本机回环不证明 WLAN 广播、热点隔离和真实设备发现 |
| Transfer / Pairing | TCP Listener 关闭与凭据边界；Pairing Control Host 会话、双方确认、持久化提交和并发配对 | `LanTransferTcpListenerTest`、`LanTransferPairingControlHostTest`、相关 Pairing 测试 | 不证明两台真实 Android 设备之间的端到端传输 |
| Transfer TCP Session | Chunk 持久化 ACK、断线续传、重复 Offer/Chunk 幂等、进程恢复、文件校验和 Android/Python 本机 TCP 互通 | `LanTransferTcpSessionTest` | 测试进程/本机 Socket 互通，不等同两台 Android 设备间真实网络验收 |
| Service 生命周期 | Service Epoch 更新、销毁时 ingress 关闭、worker 中断；path-less 主 Listener 在完整计划恢复后要求升级 | `TrackingServiceLifecycleTest` | Robolectric 生命周期与决策测试，不完全模拟真实 Android OEM 生命周期 |

### 18.3 当前明确缺口

1. **Android 平台真实绑定**：尚无仪器测试覆盖真实 `ConnectivityManager.Network`、`Network.bindSocket`、LinkProperties 地址变化及热点接口广播。
2. **真实双设备 Chat**：尚未在两台 Android 上证明双方发现、nonce challenge、双向消息持久化及最终 ACK。
3. **真实路径恢复**：尚未证明断网/关闭 Wi-Fi/切换热点后，旧 Path Owner/旧 Listener 失效，新 Path Generation 和新 Owner 正确建立，消息恢复投递。
4. **真实资源替换竞态**：单元测试覆盖旧 Lease/Owner 失效，但尚未在设备上制造网络回调、Listener restart、正在发送的 UDP/Fragment 并发交错。
5. **真实 Transfer**：尚未完成双 Android 配对、双向文件传输、断线续传、重复 Chunk/ACK 和接收文件校验的设备级闭环。
6. **OEM 差异**：尚未验证热点开关广播、热点客户端隔离、STA 与 AP 并存、休眠/省电和厂商网络栈差异。
7. **空闲态资源**：尚未通过真实设备观测证明无有效伙伴/路径/待处理任务时没有额外扫描、无界重试、遗留 Socket 或多余常驻 Worker。

### 18.4 双 Android 首轮执行矩阵（只记录结果，不预填通过）

测试前固定：两台设备记为 A/B；安装同一代码 SHA 构建的 APK；记录设备型号、Android 版本、APK versionCode/versionName、网络拓扑、三个 Python 服务状态、时间和日志。优先关闭 `rescue2.py`、`chat.py`、`server2.py`，先验证 APK 自主 LAN 路径。

| ID | 场景与操作 | 必须观察的结果 | 当前状态 |
|---|---|---|---|
| D01 | 普通 Wi-Fi 路由器下 A、B 同网；双方冷启动服务并等待发现 | 双方稳定 Peer ID；完成双向 challenge；A→B、B→A 消息均先持久化再 ACK；历史各显示一次 | 未开始 |
| D02 | 保持同一逻辑路径，触发地址/Prefix/Snapshot 更新（可通过路由器 DHCP 或受控网络重连实现） | Path Identity 不变时 Generation 不变；只更新 Snapshot/必要资源 Owner；无旧 Endpoint 误用 | 未开始 |
| D03 | A 或 B 关闭 Wi-Fi/断开网络，再恢复原网络 | 完整计划确认路径消失时旧 Generation/Owner 失效；恢复时新 Generation 建立；旧 Listener/Context/任务不得继续发送；未 ACK 消息恢复 | 未开始 |
| D04 | 从普通 STA 网络切换到另一 Wi-Fi，或切换为热点客户端网络 | 旧路径不再被当作当前路径；重新发现和认证；不得把仅有候选接口/旧私网 IP 当作可信 Peer | 未开始 |
| D05 | A 开启 Android 热点，B 加入热点；先测热点主机与客户端双向 Chat | 热点接口事件触发有限刷新；只对可验证路径创建资源；双方独立认证并双向持久化 ACK | 未开始 |
| D06 | 在 D05 基础上关闭/重开热点，或让 B 离开再加入 | 旧 AP 路径资源正确撤销；恢复后路径代际/Owner 正确更新；无旧 Listener 清理新 Listener 的现象 | 未开始 |
| D07 | 在路径替换/断网恢复过程中连续发送消息，并制造 ACK 延迟或丢失 | 同一 message_id 有界重试；重复包不重复展示但重新 ACK；旧 Context 不得跨 Owner/Generation 发送 | 未开始 |
| D08 | 完成设备配对后 A→B、B→A 各传一个小文件，再传一个较大文件 | 接收端明确接受后才传输；Chunk ACK 对应持久化；文件完整性校验通过；无重复文件或状态回退 | 未开始 |
| D09 | 文件传输中断网，恢复后继续 | 依据持久化 Chunk Receipt 续传；已确认 Chunk 不重复写入；路径 Owner 失效后旧会话不能继续修改新任务状态 | 未开始 |
| D10 | 两台设备保持同网但不发送消息，观察稳定空闲态 | 无无条件高频扫描/广播/重试；无无效 Socket/线程泄漏；资源数与有效 Listener/任务数相符 | 未开始 |
| D11 | 强制停止并重启其中一台 App/Service，再重新发现 | Service Epoch 更新；旧 Epoch/Owner 失效；持久化 Outbox/Inbox/Transfer 状态按设计恢复 | 未开始 |
| D12 | 三个 Python 服务全部关闭，重复 D01 的双向消息验证 | APK 自主 LAN 通信仍成功；不依赖服务端代发或 ACK | 未开始 |

### 18.5 执行纪律与证据格式

- D01 为基础门槛；D01 未通过前不进入热点和故障注入批次，先定位基础发现/认证/ACK 问题。
- D02-D07 验证 Path Identity、Snapshot、Generation、ResourceOwner 和 Gate 的真实设备交互；任何仅有日志“发现/发送成功”而没有接收端持久化及 ACK 的情况均不算通过。
- D08-D09 在 Chat 基础链路通过后执行，Transfer 结果独立记录，不用 Chat 成功推断 TCP/Pairing 成功。
- D10-D12 分别验证低资源、Service Epoch/持久化恢复和 APK 无服务器自主运行。
- 每个 D 项记录设备/网络/服务版本、操作时间、发送与接收 Message ID、Peer ID、Path Identity、Path Generation、ResourceOwner/Lease 标识（若日志可得）、ACK/重试记录、文件 SHA-256（适用时）及原始日志。
- 没有设备、网络和日志证据的项目继续保持“未开始”；CI 和 JVM 测试只能作为自动化证据，不能填入“实机通过”。
- 当前尚未执行任何 D01-D12 真机步骤；本矩阵是准备稿，不构成实机验收结果。


## 19. Chat 广播接收回归、路径快照一致性与日志可读性修复（2026-11-29）

### 19.1 新增真机证据

- 用户在本轮代码审查期间补充：两台 Android 已能通过文件传输模块正常配对，并成功尝试发送一个文件；传输成功但速度偏慢。
- 该结果证明当前设备/网络至少存在可用的 LAN 发现与 TCP 数据通道，降低了“路由器完全隔离/网络整体不可达”的可能性；它不能证明 Chat 的 UDP Listener 正常，也不能替代 Chat 双向消息验收。
- 本次只记录一次配对和一次文件发送成功，不将 D08 标记为完整通过；文件大小、方向、SHA-256、吞吐和断线续传尚未形成完整记录。传输速度作为独立性能观察项保留，不在本批次扩大 TCP/Chunk 调度重构范围。

### 19.2 本批次实施边界

- Android `Network` 代表的 STA/多 Wi-Fi 路径：先对 Socket 执行对应 `Network.bindSocket()`，再通配绑定 UDP 接收端口，以恢复定向广播接收；每个 Listener 仍由自己的 Path Identity、PathVersion、Owner、Lease 和 Dispatch Gate 管理。
- 未被 ConnectivityManager 表示的 AP/本地接口候选：继续精确绑定本地地址，不改成无网络归属的通配 Socket，避免 AP Listener 捕获 STA 或其他接口流量。该策略保留既有路径隔离；由于 AP 候选没有 Android Network 句柄，本批次不宣称已经解决其定向广播接收，后续若要支持必须设计独立广播 ingress 与精确发送 Socket 的双 Socket 生命周期，并对重叠子网 fail-closed。
- 主 Listener 绑定必须消费启动时捕获的 `plannedPrimaryPath`，重新验证该 Network 仍为非 VPN Wi-Fi、接口和地址/Prefix 仍匹配；禁止重新选择另一个 Network 或 IPv4。Socket、PathVersion、Owner 和发布时的 Path Snapshot 作为同一资源元组管理。
- 广播目标来自当前 Listener 实际持有的不可变 Path Snapshot；Snapshot、Path Identity、Network 或 Listener Lease 不一致时不发广播，不再重新枚举接口并随意选择第一个 IPv4 广播地址。
- 主/次 Listener 对接收来源增加当前 Path 子网校验。Android Network 的内核 Network 绑定是 STA/多 Wi-Fi 的主要隔离边界，应用层子网校验是第二道约束；AP 候选仍使用精确本地地址绑定。
- FileLogger 文件写入恢复真实换行符，并将事件正文中的内嵌换行转义，保证每条日志事件占据一个物理行；内存日志的换行语义保持不变。

### 19.3 自动化验证

- 新增 Robolectric Socket Binding 测试：Android Network 路径必须使用 Network 绑定后的 wildcard receive address；未表示的 AP 候选必须保留 exact local-address bind。
- 新增 FileLogger 记录编码测试：两条事件产生两条真实物理行，事件正文中的换行不会拆成额外日志事件。
- 更新既有 Python 静态契约测试：从要求 Chat 对 Android Wi-Fi 精确单播绑定，改为验证 Network-scoped wildcard 接收、AP 候选精确绑定、Path Snapshot 复用及空广播目标 fail-closed。
- 本节记录的是本批次实施设计与测试范围；CI 结果和实际双 Android Chat 验收必须在执行后补记，不以代码提交或单机测试代替真机通过。
- 最终代码 HEAD `227888588bf206a8f55b737f2e4d049abdce380b` 的 Push CI Run `46261939715`、PR CI Run `46261943465` 均 `completed/success`。PR Build job 实际通过 `gradle testDebugUnitTest assembleDebug` 与 `gradle assembleRelease -PincludeDiagnostics=false`；Debug/Release 均 `BUILD SUCCESSFUL`，诊断与精简 APK 已上传，Artifact ID `15310935586`。Python 验证运行 531 项测试，结果 `OK (skipped=1)`；Windows Socket Binding 验证通过。自动化通过不等于双 Android Chat 真机验收通过。

## 2026-11-29：三节点综合仿真与第一批多路径修复

### 基线与提交

- 本批起始基线：`769ab0afdfea5bc1d88303e343c3cbb4c8167d2d`（此前记录的基线；实施前重新按分支当前源码核对了具体调用链）。
- 本批最新代码：`dd5828f5ede3c409ce3b042b60a512c5bcd1ad81`。
- PR CI Run：`46275759586`，全部成功。
- Python：538 项测试通过，1 项 Windows 专属测试按平台跳过。
- Windows Socket Binding、Android `testDebugUnitTest`、Debug APK、Release APK 均通过。
- APK Artifact ID：`15316075925`。
- CI 只证明自动化测试与构建通过，不代表真机路由器广播、三机即时通信和热点切换验收通过。

### 新增三节点参考仿真

- 新增根目录 `lan_p2p_three_node_simulator.py`。
- 新增 `tests/test_lan_p2p_three_node_simulator.py`。
- 新增中文说明 `docs/LAN_P2P_THREE_NODE_SIMULATION.md`。
- 首批覆盖：首次发现慢/二次路由复用快、三机六个有向方向、同子网不同广播域、单向 ACL、R4X 切网时仅撤销自身路径、Outbox 恢复、ACK 丢失与接收端幂等持久化。
- 仿真器是场景参考模型，不是 Android 网络栈/路由器仿真器；后续必须把关键不变量继续映射到生产 Java 单元测试，不能仅凭参考模型宣称生产代码通过。

### 第一批生产修复

1. 文件传输设备列表改用 `loadCurrentAll()`，按 Peer ID 合并显示一个设备，同时保留多路径候选。
2. 文件传输配对入口、文件选择后的端点复核和创建发送任务前复核改为跨路径候选查询；按当前有效性选择 endpoint，配对与数据端口的可连接性分别验证。
3. 待完成配对 COMMIT 的重试改为 `findCurrentAll()`，并按候选的 `networkFingerprint` 找到对应 `LanNetworkPath`，通过 endpoint 所属路径发送；不再把单个 Peer endpoint 与 `currentLanNetworkPath()` 的主路径拼接使用。
4. Chat 网络路径快照枚举异常时，原代码虽然注释称保留上次完整计划，实际却把 `lanChatListenerPathPlan` 置空并停止所有 secondary Listener。现已改为保留最后一次完整发布的计划和 Listener，等待后续 Network/热点回调重试完整快照，避免短暂枚举异常造成全局发现中断。

### 审计结论校正

- `LanAdaptiveRouteSelector.selectFallbackBindings()` 已存在；缺口是生产发送/ACK 超时流程是否以及何时接入备用路径，不能描述成选择器本身不存在。
- SQLite 持久化 endpoint 的 Chat payload 兼容发送路径受单 Listener、当前 Path Generation、同子网和持久化验证租约约束；不能将其直接认定为多路径跨 Socket 发送。多路径仍要求当前 Path-scoped RouteBinding。
- 当前 ACK 观察窗口会在未确认时触发合并后的路由刷新计划；下一批需审查该刷新与 Outbox 退避、已验证路由保留之间的时序，并决定是否增加有界备用路径快速重试。
- AP Chat 广播接收的 dual-socket 设计、生产发送失败后的备用路径接入、真实三机切网与恢复验收仍未完成。

## 2026-11-29：Chat 多路径发送失败后的有界备用路径接管

### 本批实施

- 当前分支基线：`5646a74d61665373c69a72d7c08c0efa6fb5ee8e`。
- 新增生产发送恢复：固定目标已有 Path-scoped RouteBinding、当前设备确实运行多个 Chat Listener，且主路径 UDP dispatch 抛出异常时，调用既有 `LanAdaptiveRouteSelector.selectFallbackBindings()`，最多选两个不同路径的已验证候选。
- 每个备用 endpoint 都重新验证 Registry Binding、Listener Lease、PathVersion/Owner dispatch context；实际 UDP 仍经 `sendLanUdpPacket()` 和 `LanDispatchGate`，没有绕过路径授权。
- 备用发送前再次调用 `LanChatStore.markAttempt()`，按不同 endpoint 受现有有限重试预算约束；发送成功后才调用 `recordSuccessfulSendEndpoint()`，因此 delayed ACK 仍只接受已成功发送的确切 endpoint。
- 覆盖普通消息和分片消息；分片只按持久化 ACK bitmap 选择当前 8 片窗口，完成态继续使用最后一片 completion probe。
- 分片备用窗口若发生部分发送后 Socket 失败，也会先持久化该备用 endpoint，再等待其 ACK；避免接收端已收到部分分片、但发送端拒绝该路径 ACK 的证据断裂。
- 单 Listener 普通网络快路径不枚举备用路径，不增加扫描、常驻线程或定时轮询。
- 新增 Python 静态契约测试，确保生产调用链实际接入备用路径选择器、Lease 验证、发送闸门和持久化发送预算。

### 适用范围与限制

- 这是**主路径本地 UDP dispatch 失败**时的同轮备用路径接管。
- UDP `send()` 返回成功但数据包在网络中静默丢失、最终 ACK 超时的情况，目前仍走 ACK grace + 有界 Outbox/route refresh；不能把本次修复表述成已实现 ACK 超时立即切换路径。
- 当前 AP local candidate Listener 仍是 exact-address 单 Socket。不能简单增加同端口 wildcard Socket：`LanChatPathRegistry` 与 `LanChatListenerRuntime` 目前按 Path Fingerprint 各自只允许一个 Listener/Lease/Receive-loop Owner。AP 双 Socket 必须先扩展为同一物理 Path 下的多角色资源（unicast ingress 与 broadcast-only ingress），并保持角色独立 Lease、统一 PathVersion/Owner、socket 级 ingress context、来源子网过滤及重叠子网 fail-closed；本批没有冒险改成无隔离 wildcard。

### 自动化验收

- 新增测试：`test_primary_send_failure_uses_bounded_verified_fallback_bindings`。
- CI Run：`46277266882`（实施提交 `5da8f6af7d0a53ba1281a81e46a70a2d27b9ed63`，执行中；最终结论待记录）。
- CI 通过前不将本批标记为验收完成。

## 2026-11-29：ACK 超时与多角色 Listener 第二阶段审计

### 已确认的生产行为

- 当前 `completeLanChatAckWindow()` 在固定目标未全部 ACK 时保留 SQLite Outbox 和已验证 Route，不会把单次 ACK 缺失解释成路径死亡，也不会全局清除 Route。
- ACK grace 收尾只置位 `lanChatRouteRefreshPending` 并请求合并后的 Outbox planner；`scheduleLanChatRetryPlan()` 使用 single-flight 标志，避免每个消息的 ACK timeout 都启动一轮并行全量补发。
- 因此当前对 UDP 静默丢包的恢复是：短 ACK 观察窗口 → 合并 route refresh / Outbox planner → 由持久化每目标预算和退避决定后续重试。它不是 250ms 立即切换到备用路径。
- 本轮新增源码契约测试，明确锁定“ACK 缺失不撤销已验证路径、planner 合并、没有伪称立即备用路径切换”的现状，避免未来优化时意外引入全局失效或紧循环。

### 不能直接采用的快速切换方案

- 不能在 ACK timeout 后简单调用 `retryPendingLanChatMessagesForPeer()`：该入口会登记 peer recovery event，可能触发 exhausted retry budget 恢复语义；ACK 缺失不是已确认的网络恢复事件。
- 不能只在内存中把首选路径改成另一条：Outbox 发送批次、每目标 attempt 账本、发送成功 endpoint 证据和 ACK 来源校验必须保持同一条可审计链。
- 真正的 ACK timeout 快速备用路径应引入独立的、有限的 per-message/per-peer/per-path retry tier：每个目标最多一次短时备用路径探测；与正常 Outbox retry epoch 分开计数；仅在第二条 Path-scoped RouteBinding 当前有效且 Listener/Owner/PathVersion 一致时发送；只有确切 endpoint 成功 dispatch 后才记 ACK 可接受端点；ACK 到达、消息完成、路径退休或 Service Destroy 时原子终止该 tier。当前尚未实现，不应把已有 dispatch exception fallback 混称为 ACK timeout failover。

### AP 双 Socket 的架构约束

- 当前 `LanChatListenerRuntime` 的 Lease、`LanChatPathRegistry.Listener` 和 receive-loop Instance 都按 Path Fingerprint 单实例索引；`getBySocket()` 通过 Socket identity 做 O(1) ingress 查找。
- 因此在 AP 同一 Path 上增加第二个 Socket，不能只在启动函数里再 bind 一个 wildcard Socket；现有 path-keyed map 会覆盖或拒绝同 Path 的第二个 Listener/Instance，异步 ACK/HELLO/Fragment ingress 也缺少角色级身份。
- 正确改造需要引入 `ListenerKey=(PathIdentity, ListenerRole)`，至少区分 `UNICAST` 与 `BROADCAST_INGRESS`；Lease、Registry Listener、Instance、Ingress/Dispatch Context 和 compare-and-remove 都必须按 ListenerKey 精确匹配，PathVersion/PathResourceOwner 仍归属于同一逻辑 Path。
- AP 广播 Socket 必须仅接收受限的 P2P 广播入口，按来源子网过滤；单播 Socket 继续精确绑定 AP 地址；子网重叠或来源不明确时 fail-closed。STA Network-backed wildcard 仍由 Android Network.bindSocket 隔离，不能改变其语义。
- 这是一次 ownership/index 结构改造，不应与 ACK 快速备用重试混成一个大补丁；先补 ListenerKey 的 Registry/Runtime 单元测试，再接入 TrackingService 的 AP ingress 双 Socket。

### 当前 CI 与下一步

- 备用路径修复及分片部分发送 endpoint 证据补强 CI：Run `46277819286`，重试后所有 job 成功。
- 本节新增 ACK timeout 源码契约测试；后续应先把 ListenerKey 做成独立小批次，随后再实现 per-target ACK-timeout fallback tier。
- 自动化测试不等于 AP 热点真机广播接收或 ACK 静默丢包切换验收。


## 2026-11-29：ListenerKey 角色身份基础层

### 本批实施

- 新增 `LanChatListenerKey`，将 Listener 的资源身份明确表示为 `(pathFingerprint, role)`，角色目前定义为 `UNICAST` 与 `BROADCAST_INGRESS`。
- 增加显式工厂方法、参数校验、值相等性、稳定 hash 和诊断字符串；同一路径不同角色可区分，不同路径相同角色也互不冲突。
- 新增 `LanChatListenerKeyTest`，覆盖同路径不同角色、同路径同角色等价、跨路径隔离、非法输入和角色诊断。
- 本批刻意只落地身份值类型与单元测试，尚未迁移 Runtime Lease、Registry Listener、Receive-loop Instance、Socket ingress 索引；也没有提前创建 AP wildcard Socket。这样避免在 ownership 表尚未支持角色复合键时引入覆盖、误删或 ACK ingress 串线。

### 后续迁移顺序

1. Runtime Lease 与 Instance 索引迁移到 ListenerKey，旧单 Listener API 默认映射到 UNICAST。
2. Registry Listener、Socket identity ingress 索引和 Dispatch Context 迁移到 ListenerKey；同 Path 的角色替换不得影响另一角色，Path retirement 才统一撤销全部角色。
3. 为 AP 接入精确单播 Socket + broadcast-only ingress Socket，并落实来源子网过滤及重叠子网 fail-closed。
4. 在多角色生命周期稳定后，再实现独立、有界的 ACK timeout 备用路径状态机。

### 验收边界

- 本批新增值对象测试，不代表 Runtime/Registry 已经支持同一路径双 Listener。
- AP 双 Socket、ACK timeout 快速备用路径和真机广播验收仍未完成。
- CI 必须以本批最终分支 HEAD 为准；当前提交后的完整 CI 结果待运行完成后补记。


## 2026-11-29：项目级自动化仿真测试规范

### 架构决策

- 新增项目级规范：`docs/AUTOMATED_SIMULATION_TESTING_GUIDE.md`。
- 将自动化仿真定位为长期测试基础设施，而不是 LAN P2P 一次性脚本；当前先以 LAN P2P 为试点，效果经验证后再推广到其他模块。
- 确立三层验证体系：场景仿真、直接验证生产实现的自动化测试、真实设备/环境验收。三者各自提供证据，不能互相冒充。
- 明确隔离边界：仿真器只在开发机/CI 的测试环境运行，不进入 APK、不成为生产运行时依赖、不在用户设备后台运行。
- 明确模型质量要求：逻辑时间、确定性输入/固定随机种子、故障注入、事件时间线、状态快照、明确建模假设与未模拟边界。
- 明确缺陷闭环：真实缺陷修复后，尽可能沉淀为可复现的仿真场景、生产代码回归测试；依赖 OS/OEM/硬件/真实网络的行为继续保留真机验收。
- 明确 CI 验收纪律：分别报告仿真、生产自动化测试、构建和真机结果；CI 全绿不等于真机验收完成。
- 不提前抽象庞大的跨模块框架；其他模块只有在试点收益和维护成本得到验证后才推广。

### 本次文档验收边界

- 本次只固化项目级规范并关联现有 LAN P2P 试点，不扩大生产代码改动，不改变 APK 行为。
- 现有三节点仿真器仍是独立 Python 场景参考模型；后续要继续补齐与生产 Java 测试的一一对应关系，不能单凭模型通过宣称生产链路正确。
- 文档变更的 CI 结果以本次最终提交对应的实际运行记录为准；此前 Run `46280106820` 的所有任务已完成且成功，但它验证的是本规范文档提交之前的代码快照，不作为本次文档提交的 CI 证据。


## 2026-11-30：S1 仿真器基础语义校准

### 本批目标与范围

- 开始项目级自动化仿真测试规范的 LAN P2P 首个试点阶段 S1。
- 本批只调整 Python 场景参考模型、对应测试和中文专项说明；不修改 Android 生产代码，不改变 APK 行为。
- 重点修正路径身份、广播/单播边界、消息 ACK 阶段表达和不变量断言，先提高模型可信度，再进入 STA+AP 双 Listener 场景。

### 已实施的模型调整

1. `Route` 同时保存本端 `path_id` 和对端 `target_path_id`，避免仅凭 endpoint IP 反查路径；同 IP 或重叠地址的多路径场景不再混淆。
2. 路径退休会撤销本节点使用该路径的路由，以及其他节点指向该 Peer 精确 Path Identity 的路由，不按 IP 清除无关路径。
3. 单播可达性改为显式四元组授权，默认不可达；同广播域不再隐式推出单播可达。
4. 广播发现独立受源/目标路径广播能力、广播域和方向性阻断控制；显式单播可达也不能绕过广播发现失败。
5. 消息阶段拆分为发送端 dispatch、接收端 durable persistence、接收端 ACK sent、发送端 ACK received 和 Outbox 状态。ACK 丢失时，接收端已持久化但发送端仍保留 Outbox。
6. 删除原先恒真、无法约束状态的 ACK 断言，替换为 ACK 必须先 dispatch、未 ACK 的已 dispatch 消息必须留在 Outbox、ACK sent 必须有持久化证据、路由两端路径身份必须仍有效等不变量。
7. 参考三机拓扑显式列出六个有向单播方向，保留首次发现慢、二次已验证路由复用快的行为。

### 新增/调整测试

- 保留原有七类核心场景。
- 新增广播发现成功但单播不可达、单播可达但广播发现失败、相同 IP 下对端路径身份精确绑定、非法 ACK 状态被断言拒绝等回归用例。
- ACK 丢失测试明确检查 dispatch、接收端持久化、ACK sent、发送端 ACK received 与 Outbox 的分离，并再次补发验证幂等。

### 验收边界与后续

- 本批自动化结果必须以本批最终 HEAD 的 CI 为准；CI 未完成前不宣称 S1 验收通过。
- 当前仍是 Python 场景参考模型，不等于生产 Java Listener/Registry/TrackingService 行为已验证。
- 下一批在 S1 通过后，继续将关键不变量映射到生产 Java 测试，并开展 STA+AP 多角色 Listener 的 S2 场景；不提前接入 AP 双 Socket 生产实现。


## 2026-11-30：S2 ListenerKey 角色化基础层

### 已实施

- `LanChatPathRegistry` Listener 索引由单一 PathFingerprint 改为 `LanChatListenerKey(pathFingerprint, role)`；保留旧 API 默认 UNICAST。
- `LanChatListenerRuntime.Lease` 增加 ListenerKey/Role；Lease Map 和 receive-loop Instance Map 按 ListenerKey 索引。
- 增加 role-aware register/get/remove API；Socket identity ingress 仍通过 IdentityHashMap O(1) 查询，且一个 Socket 不能被多个角色/路径重复认领。
- `LanChatListenerInstance` 增加显式角色构造；同一路径的 UNICAST 与 BROADCAST_INGRESS receive-loop 可以独立登记。
- `LanChatDispatchContext` 捕获 ListenerKey 并校验角色；兼容入口仍默认 UNICAST。
- 增加逻辑路径级 `removePath`，同时撤销该路径全部角色 Lease 和 Instance；底层 Registry 路径失效也会移除两种角色。
- Peer Route 的发送绑定仍只解析 UNICAST Listener，避免把 BROADCAST_INGRESS 误当作发送出口。

### Java 回归测试

- 同一路径两角色同时注册且分别可查询。
- 同角色替换不影响另一角色。
- stale Lease 无法移除新角色 Lease。
- 两角色 receive-loop Instance 可独立安装/移除。
- 路径退休同时清除两角色 Lease、Instance 和 Registry Listener。
- DispatchContext 必须匹配实际 Socket 对应的 ListenerRole。

### 当前限制与下一步

- 该批只完成角色身份、索引和生命周期基础层；尚未创建或启动 AP 第二个真实 Socket。
- 还需审查 TrackingService 的所有按 PathFingerprint 取单 Listener、停止 Instance、Network callback 和 Service Destroy 清理路径；逐一确认应默认 UNICAST 还是按 ListenerKey 枚举全部角色。
- 本批 CI 未完成前不宣布 S2 通过；即使 CI 全绿，也只证明当前自动化覆盖范围，不代表 AP 双 Socket 真机验收完成。


### S2 交叉审查补充

- 已将 `TrackingService` 中按 Instance 取 Lease 的清理/所有权检查改为 `get(pathFingerprint, instance.role)`，避免广播角色误取同路径 UNICAST Lease。
- 旧主 Listener 与现有 secondary listener 调用仍使用默认 UNICAST 兼容入口；未来创建 AP broadcast ingress 时必须显式传入 `BROADCAST_INGRESS`。
- Python 源码契约同步检查角色化 Runtime 注册、旧 UNICAST 兼容入口和 Service 按 Instance.role 精确取 Lease，避免只改生产接口而静态回归约束仍锁定旧签名。


### S2 快路径与清理语义补充

- `listenerCount()` 统计全部角色资源；新增 `unicastListenerCount()` 统计可发送路径。路由选择器只根据 UNICAST 数量决定单路径 O(1) 快路径，避免同路径增加 BROADCAST_INGRESS 后误触发多路径枚举。
- TrackingService 的 Instance 所有权检查同时按 `instance.role` 查询 Lease 与 Instance，防止同路径不同角色互相误认。
- BROADCAST_INGRESS 替换/移除不清除 UNICAST 已验证路由；UNCI 角色替换仍按原规则清除该发送路径上旧 Listener epoch 的路由。
- Runtime 路径级清理额外清理 Registry 中可能遗留的旧式/直接注册角色；Socket close 和线程 join 仍在 Runtime 锁外执行。


### S2 TrackingService 全量计数语义审计

- 审查发现 TrackingService 还有多处用 Listener 总数判断“是否仅有一条聊天发送路径”，包括缓存端点兼容、ACK 旧路径回退和备用发送资格。
- 这些条件已统一改为 Runtime/Registry 的 `unicastListenerCount()`；BROADCAST_INGRESS 只增加 ingress 资源，不会伪装成第二条发送路径，也不会错误关闭单路径兼容策略。
- Python 源码契约已同步要求这些授权/兼容判断使用 UNICAST 数量。


- 进一步固化 `BROADCAST_INGRESS` 的 receive-only 边界：DispatchContext 可以捕获它作为 ingress 身份，但其 `dispatch()` 明确拒绝发送；任何回复必须重新通过同路径 UNICAST Lease/RouteBinding 授权。


## 2026-11-30：S3 AP 双 Listener 接入前审计

- 新增 `docs/LAN_P2P_AP_DUAL_LISTENER_DESIGN.md`，固化 AP 双角色 Socket 的绑定边界、来源归属风险、fail-closed 策略、生命周期要求和验收矩阵。
- 审计确认：当前 primary/secondary listener 使用广播能力绑定，但仍承担单播发送和发现挑战，故仍正确归属 UNICAST；不能仅凭 bind 方法名把它们改成 BROADCAST_INGRESS。
- Android Network-backed 路径先 Network.bindSocket 再 wildcard bind；未表示的 AP candidate 目前 exact-address bind。二者不能混为同一种隔离能力。
- AP wildcard ingress 在无 Network handle 时无法仅靠源 IP 区分相同/重叠子网的 STA/AP 流量。重叠或来源归属不明确必须 fail-closed，禁止全接口 wildcard 兜底。
- 本批只完成只读审计和设计文档，不创建 AP 第二个 Socket，不改变现有收发行为。
- S3 下一步先建立“AP 子网唯一性/重叠拒绝”的模型场景与生产 Java 测试，再决定是否具备安全启用 wildcard ingress 的条件。


## 2026-11-30：S3 AP wildcard ingress 唯一子网策略

### 已实施的第一步

- 新增纯逻辑生产策略 `LanChatBroadcastIngressPolicy.canOpenWildcardIngress(candidate, completeActivePaths)`。
- 仅接受 `LOCAL_INTERFACE_CANDIDATE`，要求 candidate 出现在同一份完整路径快照中，snapshot fingerprint 一致，且 directed broadcast 与地址/prefix 相符。
- 新增 `LanTransferIpv4Subnet.overlaps()`，判断相同 CIDR、包含/嵌套 CIDR 的 IPv4 子网重叠。
- 任一其他路径缺失/无效、候选路径未包含在完整快照、重复 PathIdentity、子网相同或重叠，均拒绝 wildcard ingress。
- Python 场景模型同步覆盖唯一子网允许、相同子网拒绝、嵌套子网拒绝、快照不完整拒绝；Java 测试直接验证生产策略和 CIDR overlap 方法。

### 本批边界

- 目前只实现“是否允许”的纯逻辑策略和测试，尚未创建 wildcard DatagramSocket，也未接入 TrackingService。
- Android Network-backed 路径仍使用 Network.bindSocket 隔离，不经过 AP candidate wildcard policy。
- 策略通过不代表真实 Socket 绑定/广播收包成功；仍需独立 bind API、入口 allowlist、路径来源验证和真机验收。


### S3 第二步：AP wildcard ingress 独立绑定基础

- 新增 `LanChatBroadcastIngressPolicy.acceptsSource()` 和 `allowsFrameType()`：来源必须在 candidate 精确子网内，入口协议当前只允许 `peer.hello`。
- 新增 `LanSocketBinding.bindDatagramApBroadcastIngressSocket()`：仅当完整路径快照通过唯一子网策略后才 wildcard bind；策略拒绝时在 bind 前返回错误，不退化为普通 wildcard。
- Java 测试验证：唯一子网实际 wildcard bind、重叠子网 bind 前拒绝、源 IP 过滤、协议类型 allowlist。
- 该 API 目前没有接入 TrackingService，尚未创建运行中的 AP ingress Socket；下一步必须实现专用接收入口和通过同路径 UNICAST Lease 回复的流程，不能直接复用会从 ingress Context 发送的通用处理路径。


## 2026-11-30：S3 同路径 UNICAST 回复 Context 基础

- 新增 `LanChatDispatchContext.captureUnicastReplyContext()`，将 BROADCAST_INGRESS 的接收身份与 UNICAST 的发送授权分离。
- 回复 Context 必须来自同一路径、同一 PathVersion/Service Epoch 的当前 UNICAST Lease；ingress 与 unicast 各自 ResourceOwner 均须有效。
- 新增生产 Java 单测覆盖合法同路径解析和 ingress Owner 退休后的拒绝行为。
- 本批尚未接入 TrackingService receive-loop、`peer.hello` 异步回复流程，也未启动 AP 第二个 Socket；不得将 Context helper 测试通过描述为 AP 双 Socket 已接通。


## 2026-11-30：S3 接收角色与 HELLO 回复路径接入

- `captureLanChatDispatchContext()` 按 Socket Runtime Lease 的实际 ListenerRole 捕获 Context，不再默认将所有 ingress 识别为 UNICAST。
- `handleAuthenticatedLanPacket()` 对 `BROADCAST_INGRESS` 实施协议入口限制，只允许 `peer.hello`，其他控制包、聊天包和 ACK 均在通用处理前拒绝。
- `peer.hello` 异步处理保留原始 ingress Context；当 ingress 角色为 BROADCAST_INGRESS 时，通过 `captureUnicastReplyContext()` 解析同一路径、同一 PathVersion 的当前 UNICAST Lease，再发送 `peer.ack` 和定向挑战。
- 回复前同时复核 ingress Context 与 reply Context；无法解析有效同路径 UNICAST Lease 时 fail-closed，不从广播 Socket 发送，也不跨路径回退。
- 新增 DispatchContext Java 测试覆盖同路径回复 Lease 解析和 ingress Owner 失效拒绝。

### 本步边界

- 已完成接收角色识别、广播入口协议 allowlist 和 HELLO 回复出口分离的生产代码接入。
- 尚未启动 AP wildcard Socket，也尚未将 `LanChatBroadcastIngressPolicy.acceptsSource()` 与实际 AP 接收 Socket 的来源地址检查连接起来；来源子网校验必须在真实 ingress loop 接入时完成。
- 尚未完成 AP receive-loop Instance 创建/停止、路径退休和 Service Destroy 的双角色资源生命周期接入。
- 当前 CI 正在运行，以上代码不得在 CI 全绿前视为验收通过。


## 2026-11-30：自动化仿真分批执行——T2 路由发现/复用/租约回归

### 本批目标

- 按项目级仿真规范采用“先规划完整场景矩阵、再分批执行、发现问题分批修复、最后全场景回归”的方式。
- 本批聚焦首次发现、已验证路由复用及租约到期重新发现；不修改 Android 生产代码，不改变 APK 行为。

### 实施内容

- 为 `ThreeNodeLanSimulator` 增加显式逻辑时钟推进 `advance_time(delta_ms)`，拒绝负时间增量并记录 `clock.advance` 事件；测试不使用真实 sleep。
- 新增 `test_verified_route_reuse_and_expiry_are_deterministic`：
  1. 首次发送必须产生发现成本；
  2. 第二次发送必须复用已验证路由并产生较低的复用成本；
  3. 推进逻辑时间至 Lease 到期后，第三次发送必须重新发现；
  4. 检查 route.verified 与 clock.advance 事件数，并执行全局不变量。
- 更新 `docs/LAN_P2P_THREE_NODE_SIMULATION.md`，建立 T1—T5 测试矩阵，标记现有覆盖、待补场景及 T2 执行证据。

### 变更提交

- `507134fc`：增加确定性逻辑时钟推进。
- `8706b84b`：增加路由租约到期/重新发现回归用例。
- `d8a4ce8e`：记录分批测试矩阵和 T2 场景。

### 本批验收边界

- 测试逻辑时间用于验证相对成本与状态转换，不代表真实手机上的毫秒性能。
- 本批只扩展 Python 场景参考模型及测试/文档，没有修改 Android 生产代码。
- 该测试必须在上述提交之后的最终分支 HEAD CI 通过，才可标记为验收完成；CI 通过也不代表 STA/AP 真机行为已经验证。
- 后续按 T2 完成 ACK 丢失/幂等补发组合回归，再进入 T3 双路由与广播域组合场景。


### T2 补充：ACK 丢失后的重复投递与幂等确认

#### 本批发现与处理

- 原模型用 Set 表示接收端持久化去重，虽然能表达“同一 ID 不重复存储”，但没有显式区分首次持久化与重复到达事件，测试证据不够直观。
- 为避免把集合去重的实现细节误当作完整协议验证，新增 `duplicate_deliveries` 账本和 `message.duplicate` 事件。
- ACK 丢失后发送端 Outbox 保留同一 message_id；恢复重投时接收端必须将其识别为重复，不再产生第二次 `message.persisted`，但仍允许再次 ACK，使发送端最终完成确认。
- 新增不变量：重复投递账本中的消息必须已经有 durable persistence 证据。

#### 本批测试断言

- 首次 dispatch 后：接收端已持久化、ACK 已发送；发送端尚未收到 ACK，Outbox 仍保留。
- ACK 恢复后重投同一 ID：只出现一次 `message.persisted`、一次 `message.duplicate`；接收端仍可 ACK，发送端 ACKed 且 Outbox 清除。
- 这证明模型中的协议幂等状态转换，不证明 SQLite 事务崩溃恢复或真实 Android 数据库原子性；生产实现仍需独立 Java/集成测试。

#### 代码提交

- `ea317c38`：显式记录重复投递而不重复持久化。
- `661552cb`：扩展 ACK 丢失恢复测试，断言持久化事件仅一次。
- `3c457a2b`：增加重复投递必须已有持久化证据的不变量。
- `f13341c1`：更新仿真专项文档。

#### 验收边界

- 以上是 T2 的仿真模型与回归用例增强；最终验收必须以这些提交之后最新分支 HEAD 的完整 CI 为准。
- T2 仍需检查 ACK 延迟/重复 ACK、重启后的 Outbox/接收端持久化状态，以及 retry budget 边界，不能因本用例通过而宣布全部消息可靠性场景完成。


## 2026-11-30：T2 发送端与接收端重启恢复仿真

### 审计发现

- 原 Node 的 `outbox`、`acked`、`dispatched`、`durable_messages` 和 `ack_sent` 均为对象内存集合；原测试没有重建 Node 实例，不能证明重启恢复。
- 原 `send()` 将数据投递、接收端持久化和 ACK 发送同步完成，ACK 延迟/重复 ACK 仍未建模。

### 本批改进

- 新增与 Node 运行时对象分离的仿真持久状态容器；`restart_node()` 创建全新 Node，并重新绑定持久账本。
- 路由缓存与重复投递诊断集合按运行时状态清空；网络路径保留为外部网络快照。
- 新增发送端重启后 Outbox 恢复补发测试，以及接收端重启后消息去重/不重复持久化测试。
- 专项细节见 `docs/LAN_P2P_THREE_NODE_SIMULATION.md` 的“T2 补充：发送端/接收端运行时重建”。

### 明确边界

- 当前持久层仍是仿真器内存中的独立存储容器，不是磁盘或 SQLite；仅验证运行时对象替换时持久状态的装载契约。
- 真实数据库事务原子性、进程被杀时写入边界、SQLite 恢复仍未验证。
- ACK 延迟、重复 ACK、重启期间 ACK 在途仍待后续 T2 批次。

### 本批提交

- `93b81b65`：独立仿真持久状态与 Node 重建。
- `1884a07f`：发送端/接收端重启恢复回归测试。
- `cd3a05c2`：仿真专项文档记录。
- 本进度文档更新提交及最新 HEAD CI 待确认。


## 2026-11-30：T2 ACK 延迟、在途与重复确认

### 本批改进

- ACK 不再只能在消息投递函数内同步完成；新增独立在途 ACK 队列，按虚拟逻辑时间到期投递。
- ACK 到达前 Outbox 保持未确认状态；虚拟时间到期后，ACK 更新发送端当前 Node 实例并清理 Outbox。
- 支持按发送端/接收端方向注入重复 ACK；重复确认只记录诊断事件，不重复改变确认账本。
- 新增 ACK 延迟边界、发送端重启期间 ACK 在途、重复 ACK 幂等三个回归用例。

### 设计边界

- 在途 ACK 属于仿真网络状态，不随发送端或接收端 Node 重启而丢失；持久 Outbox/ACK账本属于独立仿真存储。
- 当前模型尚未覆盖 ACK 乱序、多消息并发 ACK、公平调度和真实 UDP/Android 网络栈；这些不应由本批结果推断为已验证。

### 本批提交

- `7a48e524`：增加 ACK 在途队列和逻辑时间投递。
- `a6bd6406`：增加 ACK 延迟、重启在途及重复 ACK 测试。
- `d89de77d`：更新仿真专项文档。
- 本进度文档更新提交及最新 HEAD CI 待确认。


## 2026-11-30：T2 多消息 ACK 乱序与接收端重启在途回归

### 审查发现

- 原 ACK 队列保存了每个包的逻辑到期时间，但投递循环按入队顺序遍历；当后入队 ACK 更早到期时，可能产生与逻辑时间不一致的确认事件顺序。
- 之前只覆盖发送端重启时 ACK 在途，以及接收端重启后重新补发；没有直接覆盖接收端重启时已发出的 ACK 仍在网络中等待到达的情况。

### 本批改进与测试

- ACK 投递改为按 due_at 稳定排序；同一到期时刻保留原始入队顺序。
- 新增多消息 ACK 乱序测试：先发消息 ACK 延迟 500ms，后发消息 ACK 延迟 100ms；推进逻辑时钟后验证 ACK 按到期时间先后到达，两个消息的 Outbox 独立清理。
- 新增接收端重启期间 ACK 在途测试：接收端完成持久化并发出 ACK 后重建 Node，确认在途 ACK 仍可更新发送端，接收端持久账本不丢失。
- 同步更新专项仿真文档，明确在途 ACK 的模型假设和切网丢包尚未覆盖的边界。

### 本批提交

- 2d914884：按 ACK 到期时间排序投递在途确认。
- f789f221：补齐多消息 ACK 乱序与接收端重启在途场景。


## 2026-11-30：生产 Outbox 重试预算边界回归

### 覆盖内容

- 基于 `LanChatStorePersistenceTest` 增加真实 SQLite/Robolectric 测试，不在 Python 仿真器中重复实现生产预算。
- 验证每个固定接收目标第 1 至第 8 次 `markAttempt()` 预留成功，第 9 次拒绝，目标计数保持 8，消息进入 `retry_paused`。
- 测试通过变化端点避免同端点退避规则干扰预算上限断言。
- 验证 Peer 恢复事件只重置指定 Peer 的耗尽未确认目标；同一消息中已经 ACK 的目标仍保持 `acked`。
- 验证恢复事件冷却窗口内重复回调不会再次重置预算。

### 生产边界

- 预算以 SQLite 中的接收目标为粒度；发现阶段无固定目标时另有消息级发现重试计数。
- 恢复事件重置不是普通定时重试，必须由调用方确认网络、Listener 或 Peer 的真实恢复事件。
- 本批只增加测试，不改变生产发送策略和运行行为。

### 提交

- `09c3bb20`：补齐 Outbox 重试预算边界与恢复隔离测试。


### CI 编译反馈与修正

- 首轮 Android 单元测试编译在 `LanChatStorePersistenceTest` 报错：项目当前 JUnit 版本不提供 `assertNotEquals(String, String)` 重载。
- 这是测试断言 API 兼容问题，不是生产逻辑或预算边界断言失败；改用当前项目已有的 `assertFalse("acked".equals(status))`，保留相同语义。
- 修正提交：`43be147b`。该提交对应的两条完整 CI（Run `46325115614`、`46325120953`）均已全绿，Python、Windows Socket Binding、Android 变更检测、APK 构建、变体标记和上传全部成功；生产 Retry Budget 测试批次验收完成。


## 2026-11-30：T2 ACK 在途期间路径退休与丢包

### 审查发现

- 原 `pending_acks` 只保存到期时间、Peer 和消息 ID，没有保存 ACK 实际使用的两端路径 identity。
- 因而原路径 detach 后，在途 ACK 仍可能在到期时被送达；这相当于 ACK 自动穿越网络切换，与普通 UDP 数据报绑定旧网络路径的模型不符。

### 本批改进与测试

- 在途 ACK 改为绑定原数据路由的反向路径：ACK 发送端使用原消息接收端路径，ACK 接收端使用原消息发送端路径。
- 任一端路径退休时，删除引用该路径的 ACK 在途包，记录 `ack.dropped_path_retired`；不把旧 ACK 自动迁移到新路径。
- 新增两种路径退休方向的回归：ACK 发送端路径退休、ACK 接收端路径退休。两种情况下均验证 ACK 丢失、Outbox 保留、路径恢复后同一 message_id 幂等补发并最终 ACK。
- 增加在途 ACK 路径有效性不变量，防止路径退休后遗留悬空包。

### 模型边界

- 本模型将路径 identity 退休视为该路径上的在途 UDP ACK 丢失；真实 Android 网络切换时，数据报是否已进入内核队列、是否被旧 Network 接收、是否在切换前抵达，仍取决于系统网络栈和时序。
- 该测试只验证明确的路径绑定与故障注入语义，不等于真实 UDP 或 Android Network 绑定行为已验证。

### 代码提交

- `12a846d8`：ACK 在途包绑定反向路径 identity，并在路径退休时丢弃。
- `2f8b4b64`：增加两端路径退休、ACK 丢失与恢复补发测试。
- `47b6d107`：修正 ACK 队列遍历语法。


## 2026-11-30：T2 选择性 ACK 丢包与双端重启组合回归

- 基于已通过的 ACK 路径绑定模型，增加两个目标并行 ACK 在途的故障隔离测试。
- 退休 ZTE 接收端的精确路径，只丢弃发往 ZTE 的 ACK；发往 R4X 的 ACK 仍正常到达，证明路径故障按包路径身份隔离。
- ACK 丢失后同时重启 Note8 发送端和 ZTE 接收端，确认发送端 Outbox 与接收端持久去重账本恢复。
- 恢复 ZTE 路径后，以相同 message_id 补发；接收端只记录重复投递，不重复持久化，新的 ACK 到达后 Outbox 清除。
- 新增测试提交：`810761b9`；修正逻辑时序提交：`868ed4ea`。
- 当前批次等待最新 HEAD 的完整 CI；未全绿前不验收。


## 2026-11-30：T2 选择性 ACK 丢包与双端重启组合回归验收

- 场景测试提交：`810761b9`；逻辑时序修正：`868ed4ea`。
- 退休 ZTE 的精确路径后，只丢弃绑定该路径的 ACK；R4X 的独立 ACK 正常到达并清理其 Outbox。
- 同时重启 Note8 发送端与 ZTE 接收端后，Note8 未确认 Outbox 和 ZTE 持久去重账本均恢复。
- 恢复 ZTE 路径并使用相同 message_id 补发，接收端识别重复、不重复持久化；新 ACK 到达后 Outbox 清理。
- 完整 CI Run `46325905134`：`validate-python`、`validate-windows-socket-binding`、`detect-android-changes`、Android `Build APK`、`Label APK variants`、`Upload APK` 全部成功。
- 本批自动化验收通过。模型仍只验证确定性路径/协议状态转换；Node 重启的持久状态由仿真存储容器承载，不代表 Android 真实进程崩溃、SQLite crash consistency 或真实 UDP 切网行为。
- 下一步继续 T2 多目标 Outbox 故障隔离及 ACK 乱序/路径切换组合回归，随后执行 T2 全矩阵回归，再进入 T3。


## 2026-11-30：T2 多目标 Outbox 重试预算隔离回归（等待 CI）

### 本批目标与测试

- 新增生产 SQLite/Robolectric 测试 `exhaustedTargetDoesNotBlockAnotherRecipientsRetryOrAck`。
- 同一消息固定两个接收目标：第一个目标连续预留 8 次后，第 9 次必须拒绝；第二个目标仍应能独立预留发送尝试。
- 第二个目标仍可独立预留发送尝试并完成发送；在它 ACK 前，消息整体保持 `pending`，证明第一个目标耗尽不会阻塞其他目标。
- 第二个目标 ACK 后，验证其状态为 `acked`，第一个目标仍未 ACK 且计数保持 8。
- 当唯一剩余的未 ACK 目标也已耗尽预算时，消息级汇总状态应为 `retry_paused`。这是正确的聚合语义，不是单个目标耗尽时提前暂停整个消息；已 ACK 目标仍可被正常确认。
- 本批只增加生产持久层回归测试，不修改 APK 生产代码或发送策略。

### CI 反馈与测试预期修正

- 首轮 CI Run `46326655584`：Python、Windows Socket Binding、Android 变更检测通过；Android 单元测试 383 项中仅新增测试失败。
- 失败位置为 `LanChatStorePersistenceTest.java:223`。生产代码在最后一个有预算的目标 ACK 后，将只剩耗尽目标的消息聚合状态设为 `retry_paused`；测试错误地仍期待 `pending`。
- 审查确认这是测试对消息级聚合状态的预期错误，不是生产重试预算隔离缺陷。修正为：ACK 前断言 `pending`，ACK 后断言 `retry_paused`；同时继续验证另一个目标在第一个目标耗尽后仍可独立发送并成功 ACK。
- 修正提交：`1b160643`。本次仅修正测试断言，不改生产逻辑。

### 代码提交与验收

- 初始测试提交：`10a2066c`；断言修正：`1b160643`。
- 修正提交及进度文档提交后的 HEAD：`159de33d06f97618daef5d3972c9a44b042740c1`。
- CI Run `46327090119` 全部 jobs 成功：Python communication services、Windows Socket Binding、Android change detection、Android Build APK、APK variant labeling、APK upload 均通过。
- 本批测试验收通过：证明单个目标达到重试上限不会阻塞同一消息的其他目标独立发送与 ACK；消息级状态在仍有可重试目标时保持 `pending`，仅当剩余未 ACK 目标均不可继续自动重试时聚合为 `retry_paused`。
- 本批无生产代码或发送策略变更。文档验收记录提交后，仍需对最新文档 HEAD 再执行完整 CI。

## 2026-11-30：T2 ACK 乱序、路径退休与双端重启交叉补测

- 在现有“多消息 ACK 按到期时间排序”和“选择性 ACK 丢包与双端重启”用例基础上，新增交叉测试 `test_ack_reordering_path_retirement_and_dual_restart_are_isolated`。
- 场景：Note8→ZTE 的 ACK 延迟 5000ms；随后 Note8→R4X 的 ACK 延迟 100ms；退休 ZTE 原路径，只丢弃 ZTE ACK；同时重启 Note8 与 ZTE；先推进 100ms，R4X ACK 正常完成，再推进到旧 ZTE ACK 原到期点，确认旧 ACK 不会复活。
- 恢复 ZTE 原路径后使用相同 message_id 补发，验证接收端去重、持久化事件仅一次、ACK 最终清除对应 Outbox，且 R4X 消息状态不受影响。
- 代码测试提交：`0245d31ee897575d0d8eafaa0d9ca164b27fda0a`；专项文档提交：`80ea2b37e46519a6de5db6b2b2cd61133c67a662`。
- 当前验收状态：等待最新文档 HEAD `80ea2b37e46519a6de5db6b2b2cd61133c67a662` 的完整 CI；通过前不标记本补测批次完成。
- 边界：仍为 Python 确定性仿真，不代表 Android 真实进程崩溃、SQLite crash consistency 或真实 UDP 切网行为。


## 2026-11-30：T2 交叉补测验收与 T3 双路径首批

- T2 ACK 乱序、路径退休、双端 Node 重启及相同 message_id 幂等恢复交叉测试已通过 CI Run `46328062863`，该 Run 的 Python、Windows Socket Binding、Android 变更检测、APK 构建、变体标记和 APK 上传全部成功。
- T2 现有覆盖包含三节点六个有向方向、广播域与单播独立、首次发现/路由复用/租约过期、ACK 丢失与重复、ACK 延迟和乱序、双端重启、ACK 路径退休、选择性丢包恢复、生产 SQLite Outbox 重试预算及多目标隔离。
- T3 新增 `test_dual_broadcast_domains_use_independent_paths_with_directional_acl`：A、B 两端各有 LAN1/LAN2 两条路径；LAN1 仅 A→B 放行，反向 ACL 不继承；开放 LAN2 的 B→A 后验证反向路径独立；撤销 LAN1 的 A→B ACL 后，缓存路由失效并自动重新发现 LAN2 备选路径。
- T3 测试提交：`8e5fccd14ab2a7bcba96f4845ffc7b6a44c6e3b3`；仿真说明文档提交：`5bb545c89534c4fd37249cb62ab18b347358023d`。
- 当前状态：等待本进度文档提交后的最新 HEAD 完整 CI。T3 本批只增加仿真测试和文档，不修改 Android 生产逻辑。
- 模型边界：不代表真实 Android Network/socket 绑定、Wi-Fi STA/AP 并发、系统路由优先级或漫游切换已通过真机验证。


## 2026-11-30：T3 STA/AP 路径隔离补测

- 在双广播域双路径方向性 ACL 测试之后，新增 `test_sta_and_ap_paths_are_isolated_and_independently_recoverable`。
- ZTE 同时具有 router2 STA 与自身热点 AP 路径；Note8 仅处于 router2 广播域，R4X 仅处于 ZTE 热点广播域。分别验证两端到 ZTE 使用不同目标 path identity。
- 退休 ZTE AP 路径只影响 R4X 的 AP 路由，Note8→ZTE 的 STA 路由继续工作；重新挂载原 AP identity 后，R4X 可独立重新发现并恢复。
- 测试提交：`dcdd725385e8532855ab0d74c9226a003f6a9914`；仿真说明文档提交：`8611abb925359b79caa7dd76b10e06ae6982a330`。
- 当前状态：等待后续最新 HEAD 完整 CI；本批仅新增 Python 场景测试和文档，不修改 Android 生产逻辑。
- 模型边界：不代表 Android 多 Network socket 绑定、热点客户端隔离或 STA/AP 并发真机行为已经验证。


### T3 补充：ACK 反向 ACL 模型修正

- 审计发现旧模型在 ACK 到达时未检查反向单播 ACL，可能让单向链路上的 ACK 错误清除发送端 Outbox。
- 已修正 ACK 投递：使用原数据路由的反向路径身份，并在到达时重新验证反向单播 ACL；被拒绝的 ACK 记录 `ack.dropped_unicast_acl`，发送端保持待确认状态。
- 新增测试覆盖反向 ACL 未开放、ACK 在途期间撤销，以及恢复反向 ACL 后相同 message_id 幂等补发。
- 自定义单路径测试明确配置反向 ACL；方向性 ACL 场景保留单向链路并断言 ACK 不会隐式返回。
- 代码提交：`b2be9dd4`、`ed2df9d5`。文档提交后仍需以最新分支 HEAD 的完整 CI 为准；本项尚未宣告验收。


- 首轮 CI Run `46329721440` 暴露新增恢复用例的时序断言问题：ACK 延迟仍为 500ms，测试却立即期待 `recover_outbox()` 返回已 ACK 数量 1。将恢复阶段延迟归零后，测试准确覆盖 ACL 恢复后的补发与 ACK 完成。
- 修正提交：`40adb1a4`。该提交 CI Run `46329804956`：Python 全量测试、Windows Socket Binding、Android 变更检测均成功；APK 构建按 test-only 变更规则跳过。
- 本记录提交后仍须检查最新文档 HEAD 对应 CI，避免只以代码提交的 CI 代替最终 HEAD 验收。


### T3 组合补测：STA/AP 并行 ACK 隔离

- 新增 STA/AP 双路径并行发送组合场景：两条 ACK 到期时间不同，退休 AP 路径只丢弃 AP ACK，STA ACK 正常完成；旧 AP ACK 到期后不复活。
- 只恢复 AP 路径后使用相同 message_id 补发，验证接收端去重、持久化恰好一次、最终 ACK 清除对应 Outbox。
- 测试提交：`10ca6dd83c24a07d96a512c432bd700b9b8439d4`。本批最新 HEAD 的 CI 尚待完成；此前 `b9036c8d` 的 APK 单测阶段遇到 Maven Central HTTP 429，已触发失败任务重跑，不能将该次失败归因于代码或宣告验收。


- 首轮 T3 STA/AP 并行组合测试失败（Run `46330330713`）：不是路径/ACL 逻辑错误，而是测试忽略默认路由发现成本 1,200ms；第二次发送的发现过程推进了时钟，使第一条 1,000ms 延迟 ACK 已先到期。已将 AP ACK 延迟调整到 5,000ms，并据实际 due_at 调整推进窗口，保证两条 ACK 在途时再执行路径退休。该失败作为仿真测试设计经验记录。


## 2026-11-30：T3 广播发现故障隔离与同 Peer 多路径并发消息补测

- 先检查前一批最新 HEAD `7b7c56b3eff37c965263d88108129eb9cc23ce43` 的 CI Run `46330520903`：Python、Windows Socket Binding、Android 变更检测、APK 构建、变体标记及上传全部成功，STA/AP 并行 ACK 组合批次验收通过。
- 先前因 Maven Central HTTP 429 触发重跑的 Run `46329905834`，重跑后 build、Python、Windows Socket Binding、Android 变更检测均成功；确认属于外部依赖限流的暂时性失败。
- 本批新增两项 T3 仿真测试：
  - 已验证单播路由在广播发现中断期间仍可于租约有效期内复用；租约到期后广播仍不可用，则重新发现失败并保留 Outbox。
  - 同一 Peer 的 LAN1/LAN2 两条路径并发承载不同消息；退休 LAN1 只丢弃绑定 LAN1 的 ACK，LAN2 消息独立确认；恢复 LAN1 后同一 message_id 幂等补发。
- 本批只修改 Python 测试和仿真/进度文档，不修改 Android 生产代码。待最新 HEAD CI 全部成功后验收。
- 本批继续不覆盖真实 Android Network/socket 绑定、ARP/邻居缓存、内核路由收敛和真实 STA/AP 并发行为；这些仍留给后续真机验收。


## 2026-11-30：T3 多路径缓存优先级与无广播切换补测

- 上一批最新 HEAD `9e46d48e` 对应 Run `46332112471` 已完整通过：Python、Windows Socket Binding、Android 变更检测、APK 构建、APK 变体标记和上传全部成功。
- 新增 `test_multiple_verified_paths_prefer_newest_and_fallback_without_rediscovery`：构造LAN1旧路由、LAN2新路由并让两者同时恢复可用，验证优先复用最近验证的LAN2；再注入LAN2 ACL失效，验证候选局部淘汰并无广播发现回退LAN1。
- 本批测试提交 `384d713f280dce4c78396e5338958c7bea9ba864`。待最新 HEAD 完整 CI 结束后验收。
- 当前候选策略仅按验证时间排序，不具备RTT、丢包率或吞吐质量评估；这属于明确模型边界，不将模拟器结论外推为真实网络性能结论。


## T3 多路径候选首轮失败复盘与修正（2026-11-30）

- 首轮代码提交 `384d713f` 的 Run `46332887514`：Windows Socket Binding、Android 变更检测成功；Python 569 项中仅新增多路径测试失败，1 项 skip。失败断言发生在撤销 LAN2 后期望无广播发现回退 LAN1。
- 根因是测试为建立 LAN2 候选，先关闭 LAN1 ACL；模拟器在下一次发送时按设计淘汰失效的 LAN1 缓存。之后仅恢复 ACL 不会让旧缓存自动复活，故测试前提不成立。
- 修正提交 `43b4455f`：在两条路径 ACL 均开放时分别建立两条有效缓存，再撤销较新 LAN2，验证失效候选清除、仍有效 LAN1 缓存直接接管且没有新的广播发现。
- 已同步修正仿真说明文档，明确首轮失败属于测试构造问题，未改模拟器或 Android 生产逻辑。以修正后的最新 HEAD CI 为准，当前批次仍待验收。


## 2026-11-30：T3 多路径独立租约到期与广播恢复重新发现

- 新增 `test_multiple_path_leases_expire_independently_and_rediscover_after_all_expire`，为 LAN1/LAN2 两条候选建立错开 500ms 的租约期限。
- LAN1 先到期时，验证 LAN2 仍可直接复用且不触发广播发现；LAN2 也到期后，阻断两个广播域，验证消息发送失败、Outbox 保留。
- 恢复广播后，以相同 message_id 重新发现并完成 ACK，验证新租约建立和 Outbox 清理。
- 同步更新 `docs/LAN_P2P_THREE_NODE_SIMULATION.md`。
- 本批仅增加 Python 仿真测试和文档，不修改 Android 生产代码。
- 测试提交：`89d019a8`；仿真说明文档提交：`08be6a35`。
- 当前最新进度文档提交后仍须等待该 HEAD 的完整 CI；通过前不标记本批验收完成。


## 2026-11-30：T3 恢复路径重新验证与旧缓存候选竞争

- 新增 `test_restored_path_gets_fresh_route_and_outcompetes_older_cached_path`。
- 覆盖旧 LAN1 路由仍有效时验证 LAN2 新候选、新候选优先复用、LAN2 精确退休后回退 LAN1，以及同一 Path Identity 重新挂载但 endpoint IP 改变后重新发现并刷新路由。
- 通过逻辑耗时断言确认缓存复用路径，不以消息成功本身误判是否发生了广播发现。
- 仿真说明同步更新；本批仅修改 Python 测试和文档，不修改 Android 生产代码或 CI workflow。
- 测试提交：`f9d15808`；仿真说明文档提交：`6dadbff8`。
- 等待最新进度文档 HEAD 对应完整 CI 结束后再验收。


## 2026-11-30：T4 多消息 Outbox 选择性恢复

- 新增 `test_multi_message_outbox_recovers_selectively_after_peer_path_outage`：Note8 向 ZTE 两条消息、向 R4X 一条消息，随后退休 ZTE STA 路径。
- 验证 ZTE 两条 ACK 被路径退休选择性丢弃，而 R4X ACK 正常完成；ZTE 两条消息仍留在 Outbox。
- 恢复 ZTE 路径后，仅补发原有两条 message_id，接收端去重并重新 ACK；重复调用恢复返回 0。
- 通过持久化事件计数确认 ZTE/R4X 三条消息均恰好持久化一次，最终 Outbox、pending ACK 清空，不变量通过。
- 同步更新仿真说明文档。本批只增加 Python 仿真测试和文档，不修改 Android 生产代码。
- 测试提交：`e2f089fd`；仿真说明文档提交：`a3d686af`。
- 等待最新进度文档 HEAD 的完整 CI 后验收。


## 2026-11-30：T4 多接收目标 Peer 级恢复预算隔离

- 新增生产 SQLite/Robolectric 测试 `peerRecoveryResetsOnlyItsOwnExhaustedTargetInMultiRecipientMessage`。
- 同一消息包含一个已 ACK 目标和两个各自耗尽 8 次预算的未 ACK 目标。
- 只恢复目标 A 时，A 的计数重置，目标 B 仍耗尽且无法预留发送；已 ACK 目标始终保持 ACK 状态。
- 验证 A 的恢复冷却窗口阻止重复重置；随后单独恢复 B，只有 B 获得新的发送预留。
- 同步更新 `docs/LAN_P2P_THREE_NODE_SIMULATION.md`。本批新增的是生产 SQLite 持久化边界测试，不改 Android 生产逻辑、Python 仿真器或 CI workflow。
- 测试提交：`65226f0d`；仿真说明文档提交：`a4debca`。
- 等待最新进度文档 HEAD 的完整 CI（含 Robolectric、APK 构建及上传）后验收。


## 2026-11-30：T4 Peer 恢复事件跨多条 Outbox 消息回归

- 新增 `onePeerRecoveryEventResetsOnlyThatPeersTargetsAcrossMultipleMessages` 生产 SQLite/Robolectric 测试。
- 同一 Peer 的恢复事件跨两条消息生效，但只重置该 Peer 尚未 ACK 的耗尽目标；另一离线 Peer 的预算不变，已 ACK 目标不能重新预留发送。
- 验证冷却窗口阻止同一 Peer 重复重置，并验证恢复后只允许符合条件的目标预留发送。
- 同步仿真说明文档；仅修改测试与文档，不修改 Android 生产逻辑。
- 测试初始提交：`3def7ca2`；测试构造修正：`a676f1d5`；仿真说明文档提交：`932e13c3`。
- 等待最新进度文档 HEAD 的完整 CI 后验收。

## 2026-11-30：T4 Peer 恢复冷却跨 Store 重启持久化回归（等待 CI）

- 新增生产 SQLite/Robolectric 测试 `peerRecoveryCooldownDeadlineSurvivesStoreRestart`。
- 验证指定 Peer 的恢复事件写入 `last_recovery_at_ms` 后，关闭并重新创建 `LanChatStore`，冷却截止时间仍可由 Peer 级与全局调度查询恢复。
- 冷却截止前重复恢复事件不得重置预算；到达截止时刻后允许下一恢复轮次，并再次验证新的预算状态。
- 本批仅增加持久层回归测试及仿真/进度文档，不修改 Android 生产逻辑、Python 仿真器或 CI workflow。
- 测试提交：`0f674bcb`；断言修正提交：`628ce13d`。
- 最新代码 HEAD `628ce13d7425453afdecb2a6c4438988bead7f11` 的 push/PR CI 正在运行；必须等待该 HEAD 的完整 CI（含 APK 构建、变体标记和上传）结束后再验收。

## 2026-11-30：T4 Peer 恢复冷却调度缺陷修复（等待 CI）

- Run `46339125458` 的 Python、Windows Socket Binding、Android change detection 均通过，但 APK job 中 `LanChatStorePersistenceTest.peerRecoveryCooldownDeadlineSurvivesStoreRestart` 失败（386 tests completed, 1 failed）。失败行是冷却截止时间查询。
- 根因：恢复事件将目标 `attempt_count` 归零，而 `nextPeerRecoveryEventEligibleAtMs()` 和全局 `nextRecoveryEventEligibleAtMs()` 对目标记录仍过滤 `attempt_count>=MAX_AUTOMATIC_RETRY_ATTEMPTS`，因此无法查询刚恢复目标的持久化冷却截止时间。
- 已修复生产 SQLite 查询：固定目标冷却时间按未 ACK、`last_recovery_at_ms` 和 Outbox 可投递状态查询；无固定目标的发现阶段消息仍保留消息级重试计数门槛。
- 回归测试扩展为 Store 重启后再次模拟预算耗尽，验证 Peer 级和全局查询均可发现截止时间，冷却截止前拒绝恢复、到期后允许恢复。
- 生产修复提交 `ed2c01d7`；测试扩展提交 `619e94ba`。当前最新代码 HEAD 为 `619e94ba529aa67420bcc63f7ffce6124ba3d18a`，等待其完整 CI。

## 2026-11-30：T4 恢复冷却截止时间持久化与调度修复（代码 CI 已通过）

- CI 失败曾暴露两处同类生产缺陷：Peer 固定目标恢复会清零 `attempt_count`，发现阶段恢复会清零 `retry_attempt_count`，但对应冷却截止查询仍要求计数保持在上限，导致调度器无法获知恢复后的冷却截止时间。
- 已修正 `nextPeerRecoveryEventEligibleAtMs()` 和 `nextRecoveryEventEligibleAtMs()`：固定目标按未 ACK 状态、`last_recovery_at_ms`、Outbox 状态查询；发现阶段按 `last_event_retry_at_ms` 和无固定目标约束查询，不再依赖已被恢复流程清零的重试计数。
- 新增/扩展两项 SQLite/Robolectric 回归：`peerRecoveryCooldownDeadlineSurvivesStoreRestart`、`discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`。覆盖 Store 关闭重建、冷却期内再次耗尽、Peer 级/全局调度查询、冷却截止前后恢复行为。
- 最初失败：Run `46339125458`，386 tests 中1项失败，明确定位到 Peer 冷却查询。修复中间提交 `619e94ba` 的重复恢复时间断言仍失败；随后完整交叉补齐发现阶段查询和测试。
- 当前代码提交 `c1562d7e521c8eecc0a863bb9b8067312d20fb79` 对应 PR Run `46340182933` 全绿：Python、Windows Socket Binding、Android change detection、APK Build、variant labeling、upload 全部成功。
- 随后的测试诊断断言提交 `914d1928` 正在进行 CI；本进度文档更新后仍需等待最新文档 HEAD 对应完整 CI 再验收。

## 2026-11-30：T4 生产缺陷修复登记与最新文档 HEAD 验收

- **生产缺陷 T4-R1（Peer 固定目标恢复冷却查询）**：恢复事件会将未 ACK 目标的 `attempt_count` 清零，但旧 `nextPeerRecoveryEventEligibleAtMs()` 仍依赖达到重试上限的计数条件，导致恢复后的冷却截止时间不可查询。已改为按 Peer、未 ACK、持久化 `last_recovery_at_ms` 和 Outbox 可投递状态查询。
- **生产缺陷 T4-R2（发现阶段全局恢复冷却查询）**：发现阶段恢复会将消息级 `retry_attempt_count` 清零，旧 `nextRecoveryEventEligibleAtMs()` 同样依赖该计数，导致全局调度丢失冷却截止时间。已改为按 `last_event_retry_at_ms`、无固定目标和 Outbox 状态查询；固定目标分支也不再依赖已清零的计数。
- 两项均为真实生产 SQLite 调度查询缺陷，不是仿真器模型问题。生产修复提交：`ed2c01d7`、`3c618856`；覆盖测试提交：`619e94ba`、`c1562d7e`、`914d1928`。
- 回归测试：`peerRecoveryCooldownDeadlineSurvivesStoreRestart`、`discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`。覆盖 Store 关闭重建、恢复后计数清零、冷却期内再次耗尽、Peer 级/全局截止时间查询及截止前后恢复。
- 修复前 Run `46339125458` 的 Robolectric 测试明确暴露 Peer 冷却截止查询失败；中间修复又通过发现阶段回归补齐第二处同类问题。不能把首轮失败归类为测试构造错误。
- 最新进度文档 HEAD `ebb95ecb3354311ca6cdbba3d9de3b56e293bfdb` 对应 Run `46340572203`：Python、Windows Socket Binding、Android 变更检测、APK Build、变体标记和上传全部成功。本批正式验收。
- 外部环境故障单独记录：此前 Run `46338225937` 的 Maven Central HTTP 429 属于依赖仓库限流，不是生产代码回归；不与上述真实缺陷混记。

## 2026-11-30：T5 Listener 双角色生命周期只读审计与交叉补测

- 只读审计范围：`LanChatListenerRuntime`、`LanChatListenerInstance`、`LanChatPathRegistry`、`TrackingService` 的 secondary listener 启停、路径退休和 `onDestroy()`；同时核对 `LanChatListenerRuntimeTest` 与 `test_lan_secondary_listener_contract.py`。
- 已确认的生产边界：Listener 注册、Socket attach、Thread attach 和启动前复核均通过 Path Write Gate；Owner/Lease 在物理 Socket 关闭前撤销；旧 worker 的 finally 通过精确 Lease/Instance identity compare-and-remove，不能删除替代实例；Service Destroy 先关闭 Service Gate 并撤销全部 Owner，再关闭 ingress。
- 现有覆盖已包含同路径双角色注册/替换、旧 Lease/Instance 无法移除新对象、路径退休、secondary start 与 Service Destroy 交错的静态契约，以及启动失败后的 path-scoped backoff。
- 本轮只读审计**未确认新的生产缺陷**，因此没有擅自修改生产代码。注意 secondary stop 当前采用 revoke → close socket → interrupt worker → compare-remove Instance；不像 primary teardown 那样对 worker 做显式 bounded join。Socket close 应唤醒阻塞 receive，但线程 finally 完成属于异步收尾；这作为后续运行时回归观察点，不先定性为缺陷。
- 新增 Java 交叉回归 `retiredDualRoleWorkersCannotRemoveRecoveredPathLeasesOrInstances`：同一路径 UNICAST 与 BROADCAST_INGRESS 一起退休、按新 PathVersion 恢复后，模拟旧 worker 延迟 finally，验证旧 Lease/Instance 均不能移除新一代对象，且两角色和 UNICAST 计数保持正确。
- 测试提交：`02dac00a`；PathVersion 构造修正提交：`5eb75280`。本测试及其后续文档提交的最新 HEAD CI 尚待完成；在完整 CI 通过前不标记 T5 补测验收。

### T5 Service Destroy 与排队中的 Listener 发布交叉补测

- 在已通过的 `retiredDualRoleWorkersCannotRemoveRecoveredPathLeasesOrInstances` 之外，新增 `serviceDestroyRejectsPathListenerPublicationQueuedBehindServiceGate`。
- 测试使用两个并发执行线程：先让 `closeService()` 持有 Service Write Gate 并暂停 teardown publication，再提交同一路径的 `withPathWrite()`（对应路径/Listener 发布边界）；确认该发布不能越过 Service Gate。释放 Destroy 后，排队的路径 mutation 必须返回 false，发布动作不执行。
- 该用例专门验证 secondary Listener 在 Service Destroy 已取得关闭权后，不能通过排队的路径写操作复活；与既有“Destroy 排斥 dispatch”“关闭后拒绝 path mutation”“Destroy 前后 dispatch”测试形成交叉。
- 本轮仍未发现新的生产代码缺陷；只增加并发回归，不修改生产逻辑。它验证的是 `LanDispatchGate` 的确定性锁语义，不等同于真实 Android Service/OEM 网络栈真机验证。
- 测试提交：`fb81f7db`。当前文档更新后的最新 HEAD CI 尚待结束；通过前不验收本补测批次。



## 2026-11-30：T5 Service Destroy 排队发布测试编译修正（等待 CI）

- 前一轮进度文档 HEAD 对应 Run `46342793089`：Python、Windows Socket Binding、Android 变更检测通过；APK 构建在 `compileDebugUnitTestJavaWithJavac` 失败。
- 编译错误定位：`LanDispatchGateTest.java:321` 将返回 `void` 的 `withPathWrite(...)` 当作 Boolean 返回值，赋给 `Future<Boolean>`。这属于新增测试的 API 使用错误，不是生产代码缺陷，也不是 Maven/网络依赖故障。
- 已修正为调用返回 Boolean 的 `withPathWrites(Collections.singletonList(path.identity()), ...)`，保留原测试意图：Service Destroy 持有 Service Write Gate 时，排队的路径发布不能越过；Destroy 完成后该 mutation 返回 false，发布动作不执行。
- 修正提交：`a0dc64ffeed81792f4c218818cdf629c7236ffe5`。
- 本文档记录提交后，必须以最新文档 HEAD 对应 CI 全部成功作为本批验收条件；在此之前不宣告通过。


## 2026-11-30：T5 Owner 撤销与延迟资源 Attach 交叉补测（等待 CI）

- 继续只读审查 TrackingService secondary listener 启动顺序：Instance reservation、Socket attach、Runtime/Registry Lease 注册、Thread attach 均在对应 Path Write Gate 内完成，并在 worker.start() 前再次检查 Service Destroy、PathVersion 和 Instance identity。
- Owner 与 Instance/Runtime Lease/Registry Listener 共享同一资源令牌。Owner 被撤销后，LanChatListenerInstance.attachSocket() 与 attachThread() 均会拒绝迟到的资源附着；因此即使资源创建/线程准备跨越了退休窗口，也不能重新获得有效 Owner。
- 新增 Java 回归 `revokedOwnerRejectsLateSocketAndWorkerAttachmentAfterReservation`：先发布 Instance reservation，再模拟 Service/Path 退休撤销 Owner，随后尝试附着 DatagramSocket 和 NEW Thread；两者均必须被拒绝，且 reservation 可安全 compare-and-remove。
- 本轮未发现新的生产代码缺陷，不修改生产逻辑。该测试验证 Owner token 的迟到 Attach 防线；不声称覆盖真实 Android Thread Scheduler、系统 Service 回调时序或 OEM Socket 行为。
- 测试提交：`570495e448d6821a50a176b76d81f348511e48cd`。最新进度文档 HEAD 对应 CI 尚待完成；通过前不验收本批。


## 2026-11-30：T5 Secondary Listener 异步收尾与 SQLite 关闭顺序审计

- 只读审计 `TrackingService.stopSecondaryLanChatListener()`、Secondary Worker receive/dispatch/finally、`closeLanChatIngressSocket()`、`closeLanChatStoreAfterExecutors()` 与 `onDestroy()`。
- Service Destroy 顺序为：先通过 Service Write Gate 设置 `serviceDestroyed` 并撤销全部 LAN Path Owner；关闭 Transfer 资源；关闭主 UDP ingress，并对 Secondary Listener 逐个执行 Owner revoke → Socket close → Worker interrupt → Runtime Instance compare-and-remove；随后停止/关闭 LAN Executor；最后由独立 closer 等待所有相关 Executor terminated 后关闭 SQLite Store。
- Secondary Worker finally 会再次按 Path Write Gate 撤销 Owner、关闭其本地 Socket、按 Instance identity remove；Service Destroy 时 `retry` 判定包含 `!serviceDestroyed`，因此不会安排 Secondary Listener 重试。
- 结论：目前没有证据表明 Secondary Worker 延迟 finally 会导致已撤销 Owner 复活、旧 Instance 删除替代实例，或 SQLite 在已接受 Executor 任务完成前关闭。SQLite 的生命周期由 Executor termination barrier 保护，而不是依赖 Secondary Thread join。
- 保留观察项：Secondary Worker stop 路径没有显式 bounded join；Socket close/interrupt 后 Worker finally 异步完成。当前审计未证明其会访问 SQLite 或绕过已关闭的 Service/Path Gate；但在真实 Android/OEM 环境仍应关注阻塞 receive 退出和正在处理数据报时的线程收尾时延。不能将 Executor drain 等同于所有 Listener Thread 已退出。
- 本轮为只读审计，无生产代码修改、无新增测试；结论不替代真机系统调度与网络栈验证。


## 2026-11-30：T5 Primary/Secondary Listener 角色切换审计与确定性补测（等待 CI）

- 已验收前一批文档 HEAD：Run `46345493114` 的 Python、Windows Socket Binding、Android 变更检测、APK Build、变体标记和上传全部成功。
- 只读审计 `TrackingService` 主 Listener 的 Path Plan admission、primary socket publish/finally、`requestRescueListenerRestart()`、`reconcileLanChatSecondaryListeners()`、`stopSecondaryLanChatListener()` 与 Service Destroy。
- **角色语义澄清**：Primary 与 Secondary 在当前 Runtime 中都以同一 `LanChatListenerKey.Role.UNICAST` 注册；两者不是两个可并行占用同一逻辑路径的 Runtime role。相同 path fingerprint 的 Instance/Lease key 因而形成互斥预约。独立的 `BROADCAST_INGRESS` 是另一类 ingress role，不应误认为 primary/secondary 的角色标识。
- **Primary → Secondary**：新 Path Plan 发布后，旧 Primary 不会被 Secondary reconciliation 当作普通 Secondary 立即停止；Primary restart 先撤销 Owner/Lease 并关闭旧 Socket。Primary worker finally 在关闭 Socket、移除旧 Instance 后清理 active-primary 状态，再按最新 Path Plan 重新 reconcile，原路径此时才可作为 Secondary 重新预约。旧 finally 对 Runtime Lease/Instance 使用 identity compare-and-remove。
- **Secondary → Primary**：新计划把该路径选为 primary 后，Secondary reconciliation 先执行 Owner revoke → Socket close → interrupt → Instance compare-remove；Primary 的 Runtime Instance admission 对同一路径执行同一 UNICAST key 预约，不能在旧预约仍存在时重复启动。路径身份未退休时可沿用同一 PathVersion；只有完整 Path Plan 确认路径身份消失/重建才改变 Path Generation。
- **与 Service Destroy 并发**：Destroy 通过 Service Write Gate 先设置 `serviceDestroyed` 并撤销 Owner；Primary/Secondary 的 Path Write admission、Socket attach、Lease publish、Thread attach 和启动前复核均检查关闭状态/Owner/PathVersion。Secondary retry 还会再次检查 Service、PathVersion 和当前计划。未发现角色切换能越过已关闭 Gate 复活 Listener 的证据。
- 新增两项 Java Runtime 确定性回归：
  - `primaryToSecondaryHandoffReleasesSamePathOwnerBeforeReplacement`：同一 PathVersion/UN​​ICAST key 下，模拟旧 Primary 撤销、Socket 释放、Instance 退出后由 Secondary 接管；再模拟旧 Primary 延迟 finally，确认不能移除新 Secondary。
  - `secondaryToPrimaryHandoffRejectsDelayedSecondaryFinally`：模拟 Secondary 先撤销并释放端口，再由 Primary 接管；旧 Secondary 延迟 finally 不得移除新 Primary。
- 测试提交：`097b761c0db06c4a1f00b62c8b02f17494779aa1`。本轮未发现新的生产代码缺陷，未修改生产逻辑。
- **限制/观察项**：这些测试验证 Runtime reservation、Owner、Lease、Socket 释放顺序和 stale-finally 身份隔离；不能代替 Android 实际 Network 绑定、同端口重绑、系统回调调度及 OEM Socket 行为。Secondary Worker 仍无显式 bounded join，继续保留真机观察。
- 本文档更新后必须等待最新进度文档 HEAD 对应完整 CI（含 APK Build、变体标记和上传）全部成功，方可验收本批。


### T5 Service Destroy 抢占 Secondary → Primary 角色提升交叉补测（等待 CI）

- 新增 Java Runtime 回归 `serviceDestroyWinsQueuedSecondaryToPrimaryHandoff`。
- 测试先安装 Secondary Instance、Owner、Socket 和 Runtime/Registry Lease；随后 Service Destroy 取得 Service Write Gate，先调用 `requestStop()` 撤销旧 Owner，再移除 Lease/Instance 并关闭 Socket。
- 在 Destroy 持有 Service Gate 时提交同一路径的 Primary promotion（Path Write Gate）。Destroy 完成后，排队 promotion 必须返回 false，发布动作不得执行；Runtime、Registry 中不得残留新 Primary Instance/Lease。
- 额外验证旧 Secondary 在 Destroy 后不能再附着新的 Worker Thread，且旧 Socket/Owner 已失效。
- 该用例把前两批分别验证的“角色交接 stale-finally 隔离”和“Service Destroy 拒绝排队 Path mutation”合并为一个确定性生命周期交叉场景。它仍是 Runtime/Gate 层回归，不替代真实 Android Service 回调、Network 绑定、端口重绑及 OEM 调度验证。
- 本批未修改生产代码；未发现新的生产逻辑缺陷。测试提交：`f028edfb2a4cd061078a2786fb5b0aa29cf09084`。
- 最新进度文档 HEAD 对应完整 CI（含 APK Build、变体标记和上传）通过前，不验收本批。


### T5 Service Destroy 抢占角色提升测试的编译修正（等待 CI）

- 测试提交 `f028edfb` 后，代码 Run `46347382698` 与当时最新进度文档 HEAD Run `46347416645` 均在 Android 单元测试编译阶段失败；Python、Windows Socket Binding、Android 变更检测均通过。
- 编译器定位到 `LanChatListenerRuntimeTest.java:772`：在 `withPathWrites` 的 Runnable mutation 内调用声明抛出受检 `Exception` 的测试辅助方法 `socket()`，导致 `unreported exception Exception`。这是新增测试构造/编译问题，不是生产代码缺陷，也不是外部依赖故障。
- 修正方式：将测试 DatagramSocket 的创建移到排队 mutation 外；Socket attach、Runtime Instance 安装和 Lease 发布仍严格留在 Path Write Gate mutation 内，因此 Service Destroy 获胜时发布动作仍不会执行。等待的 promotion Future 取得拒绝结果后显式关闭预创建 Socket，避免测试资源泄漏。
- 生产代码未修改。测试修正提交：`22dcb5c3cd90e2523dfccf1c2faa6937431c98d4`、`40dc350d5656e8eea1ca49ef420aac2fe8d82cf2`。
- 本记录提交后，以最新进度文档 HEAD 对应完整 CI（Python、Windows Socket Binding、Android 变更检测、APK Build、变体标记和上传）全部成功作为验收条件；在此之前不验收本批。


## 2026-11-30：T5 Service Destroy 抢占角色提升交叉补测验收

- 测试修正后的最新进度文档 HEAD 对应 CI Run `46348339155` 全部成功：
  - Python 场景验证：通过（572 tests）。
  - Windows Socket Binding：通过。
  - Android 变更检测：通过。
  - APK Build：通过，包含 `testDebugUnitTest` 与 `assembleDebug`。
  - APK 变体标记：通过。
  - APK Artifact 上传：通过（`app-diagnostic-and-slim-apks`）。
- 测试编译问题已在提交 `22dcb5c3`、`40dc350d` 修正；生产代码未修改。
- `serviceDestroyWinsQueuedSecondaryToPrimaryHandoff` 本批验收：Destroy 先取得 Service Gate 并撤销 Secondary Owner/资源后，排队的 Primary promotion 被拒绝；发布动作未执行，Runtime/Registry 无残留新 Instance/Lease，旧 Secondary 也不能在 Destroy 后附着 Worker。
- T5 本轮没有发现新的生产逻辑缺陷。测试编译失败被归类为测试代码异常处理/资源构造问题；不是生产回归，也不是外部依赖故障。
- **T5 生命周期确定性自动化补测阶段收束。** 保留真机观察项：Secondary Worker 没有显式 bounded join；真实 Android Network 绑定、UDP Socket 关闭/端口重绑、Service 回调与 OEM 调度仍需设备验收。

## T1—T5 自动化验证阶段总结（2026-11-30）

### 覆盖结论

- T1：三节点有向通信、广播域与单播可达独立、精确路径身份及局部退休。
- T2：首次发现与缓存复用、租约到期、ACK 延迟/丢失/重复/乱序、双端重启、接收端幂等、Outbox 恢复。
- T3：双广播域、方向性 ACL、STA/AP 独立路径、多路径候选优先级/回退、独立租约、广播发现中断与恢复。
- T4：断网/路径退休后的多消息选择性补发、目标级重试预算隔离、Peer 恢复事件跨目标/跨消息隔离、恢复冷却跨 Store 重启持久化。
- T5：Listener 双角色 Owner/Lease/Instance 生命周期、旧 Worker 延迟 finally、资源迟到 Attach、Primary/Secondary 交接、Service Destroy 与排队路径发布/角色提升竞态。

### 三层验收边界

1. Python 场景仿真验证可控拓扑、逻辑时间、故障注入、消息/ACK事件时序和模型不变量；CI 本轮 572 tests 通过。它不能证明真实 Android 网络互通或系统调度行为。
2. Android Java/Robolectric/SQLite/Runtime/Gate 自动化直接验证生产类的持久化、重试预算、冷却查询、资源所有权和并发 admission；CI 的 `testDebugUnitTest` 与 APK 构建通过。它仍不能完全代替设备上的真实 Socket、系统 Network 和 OEM 行为。
3. 真机验收继续保留真实 Android UDP 双向收发、路由器/二级路由隔离、STA/AP 并存、真实网络切换与恢复、Socket 端口重绑、进程/Service 生命周期、阻塞 receive 退出及 OEM 后台调度。必须记录设备、Android 版本、网络拓扑、步骤和日志/抓包证据。

### 缺陷与修正分类纪律

- 生产代码问题：Peer 与 discovery 两种恢复冷却截止时间查询在重置计数后丢失资格条件，已修复并由 SQLite/Robolectric 回归验证；详见本文件前述 `LanChatStore` 缺陷记录。
- 测试构造/编译问题：多路径时间线未计入发现成本、候选缓存前置条件构造不正确、Gate API 返回类型误用、受检异常未处理等，均按测试问题记录，不混记为生产缺陷。
- 外部 CI 环境问题：Maven Central HTTP 429 等依赖限流单独记录，不与代码回归混淆。
- 自动化全绿只验收当前提交覆盖的自动化范围；不自动宣告真机验收完成。


## 2026-11-30：T1—T5 自动化验收收束与真机验收计划建立

- 已重新检查 T1—T5 总结对应的进度文档 CI Run `46348911113`，全部任务成功；最新自动化测试指南提交对应 Run `46348950187` 也全部成功。两组均通过 Python、Windows Socket Binding、Android 变更检测、APK Build、变体标记和 Artifact 上传。
- 当前分支在建立真机计划前的 HEAD 为 `2dd6c1d13db12a043afbba19ce483fba593f3ff2`。
- 新增 `docs/LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md`，提交 `61ad09730f6bfb2700a236a39ab6ac50494b348c`。
- 计划按 R0—R8 分批：设备/软件基线、双机双向发现与消息、三机六个有向方向、二级路由、STA/AP 双路径、网络中断与 Outbox 恢复、Listener/Service/进程生命周期、代理/VPN 对照、稳定性观察。
- 明确每轮记录设备型号与 Android/API、commit/APK、网络拓扑/IP/网关、代理状态、发现方向、message ID、ACK/Outbox、耗时和日志证据；失败后先留存日志，再变更环境。
- 当前最新计划提交 CI Run `46349630048` 已触发，检查时仍为 in_progress；本计划文档提交及本进度更新对应 CI 全绿前，不宣告文档批次验收。
- 真机阶段当前不远程操作物理设备；待现场执行时先从 R0/R1 最小双机闭环开始，基础发现/消息未通过前暂停复杂三机与 STA/AP 场景。


## 2026-11-30：仿真工程实践复盘与重要问答归档

- 按用户确认，新增项目级复盘文档 `docs/AUTOMATED_SIMULATION_ENGINEERING_PRACTICE.md`，将 LAN P2P T1—T5 试点经验沉淀为可复用工程规范。
- 文档覆盖：仿真模型建立与分步校准、模型自身质量验证、生产代码修复后的相关/全量回归、五类失败归因、效率与资源测量、Windows/Linux/GitHub Actions/云端 Linux/Docker 部署、公共仿真基础设施复用、业务模型独立建模、缺陷修复与优化的边界。
- 单独归档本轮重要问答和决策摘要，包括：仿真完成范围、已确认的两处生产缺陷、仿真模型如何逐步完善、生产修复后是否回归旧场景、模型问题与生产问题如何区分、耗时与资源如何测量、能否脱离 GitHub 部署、仿真与普通测试的差异、仿真是否支持优化，以及本次健壮性收益的结论边界。
- 统计口径明确：572 是 Python 仿真测试通过数，不是生产缺陷数；已确认两处生产恢复冷却查询缺陷；模型语义问题、测试构造/编译问题和外部环境问题分别归类。现有资料没有完整阶段耗时、CPU/内存峰值统计，因此不虚构时间占比或资源效率百分比。
- 工程决策：公共层优先复用逻辑时钟、事件追踪、故障注入、状态快照、不变量断言、固定 seed、场景重放和统一报告；LAN P2P 的业务模型不直接套用到其他模块。
- 工程决策：Python 仿真器保持独立、可移植命令行工具；GitHub Actions 继续负责提交验收，Linux/云端主机可承接长时间或计划性测试；跨机器采用固定依赖、独立工作区和统一报告格式。
- 更新 `docs/AUTOMATED_SIMULATION_TESTING_GUIDE.md`，增加新复盘文档索引。
- 本轮仅更新文档，不修改生产代码、不新增仿真场景、不启动真机验收。
- 文档提交：`be0310ab75b6c7f5b4144c1d7f3b299229591c21`（复盘主文档）；`2182c4ee36c057fa1cf0e099c9177d512502f8c7`（测试指南索引）。
- 前一轮真机验收计划提交对应 CI Run `46349701300` 已全部成功；该 Run 不属于本次复盘文档提交。本次复盘文档与索引提交后尚未取得可核实的对应 CI Run 结果，因此暂不标记本轮 CI 验收通过。
- 下一步：如继续，先检查本次文档提交后的最新分支 HEAD 与 CI，再按复盘路线补齐缺陷分类/耗时统计模板及跨平台运行入口；真机验收仍按用户当前决定暂缓。

## 2026-11-30：T1—T5 第一版缺陷与问题台账建立

- 新增 `docs/LAN_P2P_SIMULATION_DEFECT_LEDGER.md`，依据既有进度记录和可核实 CI 证据建立第一版实际台账。
- 当前登记：生产缺陷 2 项（Peer 与 Discovery 恢复冷却截止查询，均已修复并通过 SQLite/Robolectric 回归）；模型缺陷 1 项（ACK 在途事件缺少原路径身份约束，已修正模型，原始 Case/提交证据待补）；测试缺陷 4 项（时间线成本、候选缓存前置条件、Gate API 返回类型、T5 受检异常/资源构造）；环境故障 1 项（Maven Central HTTP 429）；未决观察 1 项（Secondary Worker bounded join，当前不定性为生产缺陷）。
- 统计口径：572 是 T1—T5 Python 仿真测试通过数，不是缺陷数；不同类别独立统计。现有历史证据不足以证明测试/模型问题清单完整，因此本版不计算历史总缺陷数或类别占比。
- 对模型和部分测试问题，精确 Case ID、发现提交、修正提交或日志尚未全部补齐，台账明确标注待补证；不推测、不伪造。生产缺陷两项绑定已知修复提交、回归用例及 CI Run。
- 新增台账提交：`35194d99d3fee5163ba4bb5556abceef5686d1e0`。
- 已更新项目总索引 `docs/README.md`，提交：`f703100306e71eb4825a7c563fd9496a7aaf6d27`。
- 此前总索引提交 `ceaae8745cb6ad96026494cb25db64e2d4b98e0a` 对应 CI Run `46357163351` 已 `completed/success`。本次台账与索引更新提交后的 CI 尚待核实，不能沿用旧 Run 作为本次提交的验收证据。
- 本轮仅新增/更新工程文档；未修改生产代码、未启动真机验收。

## 2026-11-30：首批 CI 耗时与资源观测基线

- 新增 `docs/LAN_P2P_CI_RESOURCE_BASELINE_2026-11-30.md`，使用 GitHub Actions Run、Job 摘要及 Artifact 元数据建立首批可核实观测样本。
- 样本 Run：`46348339155`（2分18秒）、`46348911113`（2分14秒）、`46357163351`（2分47秒），均为成功；墙钟耗时按 `updated_at - run_started_at` 计算。
- 三个样本均有四个主要 Job 成功；Artifact `app-diagnostic-and-slim-apks` 分别为 792,156、792,460、792,332 bytes。
- 当前只能确认完整 CI 工作流墙钟时间和 Artifact 体积。Job 独立耗时、Runner 型号/CPU、内存峰值、CPU 时间、磁盘 I/O、网络流量、Python 仿真单独耗时和 Gradle/Robolectric 分阶段耗时均不可得，未作估算。
- 该样本混合了 T5 自动化验收、T1—T5 总结和文档更新工作负载，不构成同一测试集合的严格性能比较，也不代表仿真器自身耗时或真机性能。
- 新增基线提交：`ec999000305783299dc255960ff2445a44e3ffcc`；已更新总索引（提交 SHA 见后续 CI/分支记录）。
- 建立时，缺陷台账与索引提交对应的 CI Run `46357987697`、`46357999014` 尚在运行；未纳入成功样本，待完成后核实。
- 下一步改进：为 Python 仿真和 Android Gradle/Robolectric 关键阶段增加显式计时；如需 CPU/内存峰值，必须在 CI 中增加有采样间隔和测量工具说明的资源采样步骤。
- 本轮仅增加统计文档及索引，不修改生产代码，不启动真机验收。

## 2026-11-30：三节点仿真器跨平台运行入口规范

- 新增 `docs/LAN_P2P_SIMULATOR_CROSS_PLATFORM_RUN_GUIDE.md`，统一采用 Python 标准库命令 `python -m unittest discover -s tests -p test_lan_p2p_three_node_simulator.py -v` 运行独立三节点仿真测试。
- 明确独立仿真文件与完整 Python 测试集合的依赖边界：独立仿真文件使用标准库；完整仓库 Python 测试仍需安装对应 requirements。
- 梳理 Windows PowerShell、Linux/macOS Shell 和 Docker 临时隔离运行方式；Docker 只提供可执行示例，尚未作为已验证交付环境。
- 验证矩阵如实标注：GitHub Actions Linux 完整 Python 套件有 T1—T5 历史通过证据（572 tests）；GitHub Actions Windows 目前只验证 Socket Binding 专项，不代表 Windows 三节点仿真或全量 Python 套件通过；本地 Windows/Linux、macOS、Docker 均待实际执行。
- 本轮只建立运行约定与文档，没有新增跨平台运行结果，也没有更改仿真模型或生产代码。
- 新增指南提交：`3075bb9fb430fcf60fa798f00f4fde6641eca2fe`；已更新总索引（提交 SHA 见分支历史）。
- 后续应在真实 Windows/Linux 环境按同一 commit 执行独立仿真命令，保存测试数、通过/失败数、Python 版本、墙钟时间和完整输出；完成后再评估是否抽取统一脚本或 CI Job。

## 2026-11-30：新增 Linux/Windows 三节点仿真 CI 矩阵

- 审查既有 `.github/workflows/build.yml` 后发现，原 Windows Job 仅执行 `test_lan_p2p_socket_binding.py`，并未运行三节点仿真回归；push 路径过滤也未单独列出根目录 `lan_p2p_three_node_simulator.py`。
- 工作流新增 `validate-three-node-simulator` 矩阵 Job，目标环境为 `ubuntu-latest` 与 `windows-latest`，统一 Python 3.13。
- 两个平台执行相同的模型/测试语法编译命令，以及相同测试命令：`python -m unittest discover -s tests -p test_lan_p2p_three_node_simulator.py -v`。
- APK Build 的 needs 增加该矩阵 Job，确保相关代码提交在新回归门禁完成前不进入 APK Build；原 Windows Socket Binding 专项测试和 Linux 完整 Python 测试保留。
- push paths 增加 `lan_p2p_three_node_simulator.py`，确保仿真模型本身变更能够触发工作流。
- 工作流提交：`d21e9142d6cb9614348673721baa0ce93273e8e8`。本提交触发的 Linux/Windows 矩阵结果待 CI 完成后确认；在此之前不宣称跨平台测试通过。
- 同步更新 `docs/LAN_P2P_SIMULATOR_CROSS_PLATFORM_RUN_GUIDE.md`，明确矩阵配置和待验证状态。
- 本轮仅修改 CI 工作流和工程文档；未修改仿真模型、业务生产代码；未启动真机验收。

### Linux/Windows 三节点仿真矩阵首轮实测结果

- 工作流提交 `d21e9142d6cb9614348673721baa0ce93273e8e8` 的 Push Run [46358751930](https://github.com/shua00/rebackmyphone3/actions/runs/46358751930) 与 Pull Request Run [46358759464](https://github.com/shua00/rebackmyphone3/actions/runs/46358759464) 均实际运行新增矩阵。
- 两条 Run 中 `Validate three-node simulator (ubuntu-latest)` 与 `Validate three-node simulator (windows-latest)` 均已 `completed/success`；两端执行同一 Python 3.13 配置、同一语法编译和 unittest discover 命令。
- 两条 Run 中原 Windows Socket Binding 专项 Job、Linux 完整 Python Job、Android 变更检测 Job也均已通过。
- 本次检查时，两条 Run 的 APK Build Job 仍处于 `in_progress`，因此尚不能宣布完整 workflow 最终 success；矩阵 Job 本身的成功证据独立成立。
- 该结果是 GitHub-hosted Windows/Linux Runner 上的 CI 实测，不等于用户本地 Windows/Linux、macOS 或 Docker 已验证，也不等于真机网络验收。
- 跨平台运行指南已更新为首轮矩阵通过状态；指南更新提交后 CI 不因 docs-only 变更触发。


## 2026-11-30：Linux/Windows 矩阵及完整 CI 工作流最终验收

- 重新核查工作流提交 `d21e9142d6cb9614348673721baa0ce93273e8e8` 对应的 Push Run [46358751930](https://github.com/shua00/rebackmyphone3/actions/runs/46358751930) 与 PR Run [46358759464](https://github.com/shua00/rebackmyphone3/actions/runs/46358759464)，两条均为 `completed/success`，且 `head_sha` 与工作流提交一致。
- 两条 Run 的 Linux 三节点仿真矩阵、Windows 三节点仿真矩阵、Linux 完整 Python 验证、Windows Socket Binding 专项验证、Android 变更检测和 APK Build 均为 `completed/success`。
- 这是新增跨平台仿真门禁纳入完整 CI 后的首轮端到端成功证据；Build 成功不代表真机网络验收完成。
- 同步修订跨平台运行指南，更新 GitHub Actions Linux/Windows 的验证结论；本地 Windows/Linux、macOS、Docker 仍保持未验证，不将 GitHub-hosted Runner 结果外推到这些环境。
- 本轮仅更新工程文档；未修改生产代码、仿真模型或 CI workflow；未启动真机验收。
- 下一步转向统一测试报告与阶段计时：先审查当前仿真测试入口和 CI 日志输出，再设计最小侵入的计数/耗时报告；资源峰值采样另行评估，不虚构历史数据。


## 2026-11-30：统一仿真测试报告与阶段计时入口（首轮实施）

- 新增可复用标准库脚本 `tools/run_unittest_report.py`，通过 unittest discovery 执行指定测试集合，并输出 `TEST_REPORT_JSON=` 机器可读摘要。
- 摘要字段包括发现数、运行数、通过/失败/错误/跳过数、预期失败/意外成功数、发现耗时、执行耗时、总耗时、Python 版本、平台标识和退出码；同时保留 unittest 逐项输出。
- 三节点仿真 Linux/Windows 矩阵已改为统一调用该入口，并将 runner 纳入语法编译检查；push path filter 增加 runner 文件，避免 runner 变化漏触发 CI。
- runner 新增提交：`5555f501deb7eece30a8ea1f1ac4bbbab2810147`；workflow 接线提交：`23fcb90573dcfab1bad010a0460dff06df9881b1`。
- 同步更新跨平台运行指南，明确计时字段含义和测量边界。该计时是测试进程墙钟时间，不是 CPU 时间、内存峰值或完整 Workflow 耗时。
- 本轮未修改仿真模型或 Android 生产代码；新 runner 与 workflow 接线提交后的 Linux/Windows CI 结果尚待实际运行确认，不能提前宣称报告入口已通过跨平台 CI。
- 下一步：核实该提交的 Push/PR CI，检查两平台 JSON 摘要、测试计数与计时输出；若通过，再评估资源峰值采样是否值得加入，避免把非必要采样复杂度引入快路径。


### 统一测试报告入口的首轮 CI 输出核验

- 新入口接线提交 `23fcb90573dcfab1bad010a0460dff06df9881b1` 对应 Push Run `46359469888` 与 PR Run `46359476067`。
- 两条 Run 的 Linux 与 Windows 三节点仿真 Job 均已完成并成功；日志中的 `TEST_REPORT_JSON` 均可解析，字段完整，退出码为 0。
- Push Run：Linux Python 3.13.18，38 discovered / 38 run / 38 passed，0 failed / 0 errors / 0 skipped，discovery 0.014894s、execution 0.003168s、total 0.018069s；Windows Python 3.13.17，38/38 passed，0 failed / 0 errors / 0 skipped，discovery 0.014783s、execution 0.005342s、total 0.020134s。
- PR Run：Linux 38/38 passed，total 0.016758s；Windows 38/38 passed，total 0.024786s；均无失败、错误或跳过。
- 这些数据验证报告入口在两平台正常工作，不构成性能优劣结论；测试集合规模小、Runner 环境与 Python 补丁版本存在差异。
- 截至本次核查，Push/PR 两条完整 Workflow 的 APK Build Job 仍为 `in_progress`；因此报告入口与矩阵 Job 已通过，完整 Workflow 尚未最终验收。


## 2026-11-30：完整 CI 最终验收与可选资源指标

- 统一报告入口提交 `23fcb90573dcfab1bad010a0460dff06df9881b1` 对应 Push Run `46359469888` 与 PR Run `46359476067` 最终均为 `completed/success`；两条 Run 的 Linux/Windows 三节点仿真矩阵、Python 验证、Windows Socket Binding、变更检测和 APK Build 全部成功。
- 报告入口在两端均输出 38/38 通过、失败/错误/跳过为 0 的机器可读摘要；详细样本见跨平台运行指南。
- 资源指标策略：默认增加进程 CPU 时间 `process_cpu_seconds`；新增显式可选 `--profile-memory`，使用标准库 `tracemalloc` 报告 `python_peak_traced_bytes`。不默认启用内存跟踪，避免给短小快速回归引入额外开销。
- 指标边界：CPU 时间不是墙钟时间；tracemalloc 峰值不是进程 RSS，不覆盖所有 native/JNI 分配、子进程或系统总内存。需要 RSS/系统级峰值时应另行引入跨平台采样器并先评估依赖与采样扰动。
- runner 资源指标增强提交：`8eefee8dce7cd5893b0e117c1a07b4494483ef4d`。本次仅修改测试工具和工程文档，不修改 Android 生产代码或仿真模型。
- 同步纠正跨平台指南中 Windows Runner 已执行事实和 Build 已完成状态，防止历史状态漂移。
- 下一步先通过 CI 验证资源指标增强后的报告入口，再开展本地 Windows/Linux 和 Docker 实测；真机验收继续暂停。


### 可选内存跟踪的跨平台 CI 验证接线

- 在统一报告入口默认计时步骤之外，新增独立的 `--profile-memory` 测试步骤，Linux 与 Windows 矩阵均执行，避免把内存跟踪开销混入默认计时样本。
- workflow 接线提交：`3338da5da01c0a1f3330d85f7c3374d75918f353`。该提交的 Push/PR CI 结果待完成后核验；在拿到日志前不宣称 tracemalloc 采样已跨平台通过。
- 目的为验证可选测量路径在两种 Runner 上可执行、报告字段有值，非用于性能排名或生产内存诊断。


### 可选内存跟踪步骤的首轮 Linux/Windows 实测

- 新增内存跟踪步骤的提交 `3338da5da01c0a1f3330d85f7c3374d75918f353`，Push Run `46360121483` 与 PR Run `46360127794` 的 Linux/Windows 三节点仿真 Job 均成功。
- 两条 Run 的四个 `--profile-memory` 样本均 38/38 通过，失败/错误/跳过均为 0，且输出 `memory_profile_enabled=true` 与非空 `python_peak_traced_bytes`。
- Python 堆峰值样本：Linux 632,296 bytes；Windows 658,827 bytes。Push/PR 样本在相同平台 Runner 上一致。该指标仅是 tracemalloc 跟踪的 Python 堆，不是 RSS 或系统总内存。
- 内存跟踪运行耗时高于默认运行，确认采样会带来扰动；因此默认计时步骤保持关闭，CI 只用独立步骤验证可选路径。
- 短测试的 Windows CPU 时间字段存在 0.0 读数，已记录为计时分辨率限制，不解释为零 CPU 消耗。
- 当时检查时两条完整 Workflow 的 APK Build Job 尚在运行；后续已在“跨平台仿真与可选资源采样完整 CI 最终验收”一节补记两条 Run 的最终 success，不再将中间状态视为当前状态。


## 2026-11-30：跨平台仿真与可选资源采样完整 CI 最终验收

- 重新核查 workflow 接线提交 `3338da5da01c0a1f3330d85f7c3374d75918f353` 对应 Push Run [46360121483](https://github.com/shua00/rebackmyphone3/actions/runs/46360121483) 与 PR Run [46360127794](https://github.com/shua00/rebackmyphone3/actions/runs/46360127794)，两条均 `completed/success`，`head_sha` 与提交一致。
- 两条 Run 的 Linux/Windows 三节点仿真矩阵、默认报告步骤、独立 `--profile-memory` 步骤、Python 验证、Windows Socket Binding、Android 变更检测和 APK Build 全部成功。之前记录的 Build `in_progress` 已由最终状态闭环。
- 较早资源指标增强提交 `8eefee8dce7cd5893b0e117c1a07b4494483ef4d` 对应 PR Run `46360022970` 也最终 `completed/success`，APK Build 成功。
- 最新完整 CI 成功证据：Push [46360121483](https://github.com/shua00/rebackmyphone3/actions/runs/46360121483)；PR [46360127794](https://github.com/shua00/rebackmyphone3/actions/runs/46360127794)。本次验证仍属于 GitHub-hosted Runner 与自动构建，不代表本地 Windows/Linux、macOS、Docker 或 Android 真机验收。
- 本轮只更新工程文档，没有修改 Android 生产代码、仿真模型或 workflow；真机验收继续暂停。
- 下一步：评估独立 RSS 采样的必要性与跨平台方案；再选择第二个适合仿真的业务模块做小规模试点，复用公共报告/测试基础设施但不复用 LAN P2P 业务模型。


## 2026-11-30：RSS 采样必要性评估与暂缓决定

- 检查 `tools/run_unittest_report.py`、`requirements-lan-p2p.txt` 与 Linux/Windows 矩阵配置。当前 runner 保持标准库依赖；`psutil>=5.9,<8` 虽已用于 LAN P2P Python 测试/服务依赖，但专用三节点矩阵没有安装该依赖。
- 当前三节点集合为 38 项，默认运行仅几十毫秒。对如此短的进程进行高频 RSS 采样，采样线程/进程调度开销可能明显扰动样本；低频采样又容易漏掉瞬时峰值。
- 决定暂不为该短测试引入 RSS 采样，不扩展专用矩阵依赖，也不把 `tracemalloc` Python 堆峰值描述为 RSS。
- 重新评估条件：未来出现更长时间、更高内存负载或多阶段仿真，且 RSS 峰值确实影响工程判断时，再设计独立采样步骤，并先通过空载/采样对照量化扰动。
- 该决策已同步写入 `docs/LAN_P2P_SIMULATOR_CROSS_PLATFORM_RUN_GUIDE.md`。本轮仅文档更新，无生产代码、模型或 workflow 变更；真机验收继续暂停。


## 2026-11-30：Rescue2 诊断任务链路仿真可行性审查

- 按“第二个业务模块试点”方向，对当前分支 Rescue2 诊断任务链路做只读源码与测试审查，审查基线 `933271050f61948ce47ae00bc11ec29574f2564c`。
- 结论：适合开展有边界的小规模仿真试点，建议范围为任务生命周期、设备同意、Probe 执行/超时/取消、报告持久化和批次 at-least-once 投递；不代表恢复远程诊断产品开发。
- 现有可复用组件包括 `DiagnosticTaskEnvelope/Verifier/ReplayStore/ConsentStore`、`DiagnosticExecutor/TaskRunAdapter/RunRecorder`、`DiagnosticBatchCoordinator/LocalStore`；Python 已有任务/批次协议模型和测试。
- 当前封存约束继续有效：`docs/RESCUE2_DIAGNOSTICS_ARCHIVE.md` 明确 Transport 仍为抽象接口，完整远程任务下发、设备接收、授权执行和报告回传链路未完成。旧版 `pull_logs_multi()` 必须完整保留，不与新诊断链路耦合。
- 记录了待验证风险线索：执行适配器缺少执行前原子 claim；Replay 消费与 Consent 注册之间存在失败窗口；Store 跨实例同步边界；Probe 超时后忽略中断的工作线程可能残留；批次发送成功后标记 delivered 前崩溃会触发重复发送；LocalStore 清理时钟未注入。以上均是风险线索，不计为已确认生产缺陷。
- 最新可核实完整 CI：提交 `3338da5da01c0a1f3330d85f7c3374d75918f353` 的 Push Run `46360121483` 和 PR Run `46360127794` 均成功；Build Job 执行 `testDebugUnitTest assembleDebug` 与 slim Release 构建并成功。CI 不代表 DPAPI、真实设备 Probe、Transport 或远程端到端验收。
- 新增审查文档 `docs/RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md`，并已更新 `docs/README.md` 索引。
- 下一步为 RDS-0：审计真实调用入口，先通过确定性测试确认并发执行与 Replay/Consent 失败窗口，再冻结状态机和事件契约；模型尚未开始实施。本轮未修改生产代码、测试或 CI，未启动真机验收。


### Rescue2 诊断链路真实调用入口补充审查

- 进一步检查 `rescue2.py` 的 G 菜单 `menu_g_admin_identity()`：当前只创建/读取管理员身份并导出公钥文件，没有调用任务 envelope 签名或任务下发逻辑；`Rescue2AdminIdentity.sign_task_envelope()` 当前未在 Rescue2 主入口中发现调用点。
- Android 侧现有管理员信任 Activity 负责导入/撤销公钥；诊断历史 Activity 负责报告查看/分享/删除。本轮检查的诊断包中未发现生产入口将 `verifyAndConsume()`、`registerPending()` 与 `DiagnosticTaskRunAdapter.execute()` 串接起来。
- `DiagnosticBatchCoordinator.Transport` 仍为抽象接口，未发现具体网络 Transport 实现。因此当前应称为身份信任管理和诊断任务/批次组件原型，不能称为远程任务链路已接通。
- 组件级并发/失败窗口仍值得测试，但在真实调用入口尚未接通前不应定性为可触发的用户侧生产故障。
- 以上补充已写入 `docs/RESCUE2_DIAGNOSTIC_SIMULATION_FEASIBILITY.md`；不改变诊断封存状态、不恢复远程诊断开发。

- 仿真基础设施复用边界已明确：复用统一报告入口、CI 接线方式、固定 seed/逻辑时钟/事件轨迹/快照/不变量/故障注入等工程方法；不复用 LAN P2P 的 Node/Path/Route、广播域、ACL、ACK 路径模型。先建立 Rescue2 独立参考模型，再按真实需求决定是否抽取公共库，避免过早通用化。


## 2026-11-30：Rescue2 RDS-0 仿真契约基线

- 以当前分支源码为基线，核对 `DiagnosticTaskConsentStore`、`DiagnosticTaskVerifier`、`DiagnosticTaskReplayStore`、`DiagnosticTaskRunAdapter`、`DiagnosticExecutor`、`DiagnosticRunRecorder/HistoryStore`、`DiagnosticBatchCoordinator/LocalStore` 及 Python task/batch protocol。
- 新增 `docs/RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md`，将当前实现事实、契约目标和开放决策分开，避免参考模型擅自增加生产代码未定义的状态或重试语义。
- 明确任务状态：PENDING/APPROVED/REJECTED/CANCELLED/COMPLETED 为持久化状态；EXPIRED 当前由查询时根据有效期推导，并非 getState 自动写回。当前没有 RUNNING/CLAIMED。
- 明确执行边界：Adapter 先检查信任和 APPROVED，但没有原子执行 claim；Probe timeout/cancel 会尝试中断 FutureTask worker，但不等待其退出；报告保存与 Consent COMPLETED 更新不是单一事务。
- 明确批次语义：Outbox 持久化优先、at-least-once、eventId 接收端去重；send 成功但 markDelivered 前崩溃允许重发。Inbox 以 eventId 为主键，存在容量淘汰与 14 天保留规则。
- 定义 RDS-C01 至 RDS-C12 故障场景和版本化 JSONL fixture 格式，要求 Python 参考模型与 Java/Robolectric 读取同一事件轨迹；固定 seed、逻辑时钟和规范化状态快照。
- 将任务并发唯一执行者、Replay/Consent 原子性、跨实例一致性、Probe worker 生命周期、取消/完成竞态、SQLite 时钟注入、Inbox 淘汰语义列为 OPEN_DECISION。未决前不得将其伪装成已冻结不变量。
- 新增契约文档已登记到 `docs/README.md`。
- 本轮仅做源码核对与文档更新；未修改生产代码、测试、CI 或旧版 `pull_logs_multi()`；未恢复远程诊断开发；未启动真机验收。
- 下一步进入 RDS-1 前置决策：逐项处理契约第 10 节开放问题，优先确认任务并发执行与 Replay/Consent 失败窗口的预期语义，再建立最小 Python 模型和 JSONL fixtures。


### Rescue2 RDS-0 开放决策建议稿

- 复核 `DiagnosticTaskRunAdapter`、`DiagnosticTaskConsentStore`、`DiagnosticTaskReplayStore` 和 `DiagnosticExecutor` 及现有 Robolectric 测试。
- 确认并发执行风险不仅是“缺少 RUNNING 状态”：Adapter 在 Probe 前仅检查 APPROVED；runId 对同一 task 固定，重复 Probe 可能在历史保存阶段才发生冲突，无法阻止副作用重复。
- 确认 Consent/Replay 的 synchronized 是实例级锁；独立 Store 实例之间没有共同 monitor，SharedPreferences 的读-检查-写组合不构成跨实例事务。
- 新增 `docs/RESCUE2_RDS0_OPEN_DECISIONS.md`，对 D1–D7 给出推荐默认方案、实现边界和验收场景：持久化 claim/lease；Replay+PENDING 单库事务；单进程支持范围与 SQLite 原子约束；有界 Probe worker 池；先提交状态转换获胜；注入 Clock；Inbox 满载拒绝新数据而非静默淘汰。
- 特别区分“当前行为”和“推荐目标”：当前 Probe timeout/cancel 后不等待 worker 退出；当前 Inbox 满载会淘汰最旧 inbox 行；这些现状不应被参考模型美化。
- 推荐目标仍为建议稿，未获项目负责人确认前不视为冻结契约；RDS-1 可先建立 current_behavior 模型并将 target_contract 作为可选对照，不修改 Android 生产代码。
- 文档已加入 `docs/README.md`。本轮仅源码复核与文档更新；未修改生产代码、测试、CI、旧版 `pull_logs_multi()`，未恢复远程诊断开发，未启动真机验收。
- 下一步：核验建议稿和索引；之后优先建立 RDS-1 的 JSONL schema validator 与 current_behavior 纯 Python 模型骨架，保持所有推荐目标差异显式标注 `EXPECTED_GAP`。


## 2026-11-30：Rescue2 RDS-1 参考模型首轮 vertical slice

- 复核 Python task/batch protocol 与现有测试，确认它们是 schema/serialization 层，不提供管理员验签、设备授权或网络 Transport；新模型不替代这些协议模块。
- 新增独立纯 Python 模型 `tools/rescue2_diagnostic_simulator.py`，仅覆盖单进程/单 Store 的已知行为切片；不模拟 SharedPreferences/SQLite 并发、Android 线程中断、网络和远程任务链路。
- 新增 JSONL fixtures `tests/fixtures/rescue2_rds/rds1_initial.jsonl`：覆盖 send 成功后 markDelivered 前崩溃重发与 eventId 接收去重，以及 Consent 到期边界查询。
- 新增 `tests/test_rescue2_diagnostic_simulator.py`，覆盖 fixture schema、事件顺序、未知事件拒绝、固定 seed 重复轨迹、批次 at-least-once 和 EXPIRED 推导。
- 新增独立 Linux/Windows CI Job：`Validate Rescue2 diagnostic reference model`，执行模型/测试 py_compile 与统一报告入口专项测试；workflow 同时增加模型文件 path filter，并将该 Job 纳入 build 的 needs 门槛。
- 新增 `docs/RESCUE2_RDS1_REFERENCE_MODEL.md` 记录模型边界、归因规则和下一批场景；已更新 `docs/README.md`。
- 当前提交尚未取得新增 CI Job 的实际 Run 结果，故不宣称测试通过；等待 Push/PR Run 完成后核对。
- 本轮未修改 Android 生产代码、Android 测试、旧版 `pull_logs_multi()` 或网络 Transport；未恢复远程诊断开发；未启动真机验收。

### RDS-1 首轮 CI 结果与测试导入问题修正

- 初始完整 Python 回归在 Push Run `46362525182` 和 PR Run `46362531160` 失败；RDS-1 专项 Linux/Windows Job 均成功。完整 `unittest discover -s tests` 因测试未显式加入 `tools/` 搜索路径而出现 ImportError。
- 将其归类为 `TEST_DEFECT`，修正提交 `04f228ebfcd449652fed3c1f3172603f34a8a2f2`，测试模块显式插入仓库内 `tools/` 路径。
- 修正后的 Push Run `46362661365` 已 `completed/success`：完整 Python 回归、RDS-1 Linux/Windows 专项 Job、LAN 三节点 Linux/Windows Job、Windows Socket Binding 均成功；Android Build 因 Push 变更不涉及 Android 文件而按 path gate 跳过。
- 同 SHA 的 PR Run `46362669789` 在本记录更新时 Android Build 仍 `in_progress`，故 PR 完整 Workflow 暂不判定通过。
- RDS-1 当前只覆盖单进程/单 Store 的两个确定性切片；不能把 CI 通过外推为 Android 组件或远程诊断链路通过。

### RDS-1 PR 完整 CI 最终验收

- 修正提交 `04f228ebfcd449652fed3c1f3172603f34a8a2f2` 的 PR Run `46362669789` 最终 `completed/success`。
- Linux 完整 Python 回归 577 tests，1 skipped；RDS-1 专项 Linux/Windows Job 均成功。
- LAN 三节点仿真 Linux/Windows、Windows Socket Binding、Android Build 全部成功。PR Build 执行 `testDebugUnitTest assembleDebug`、`assembleRelease -PincludeDiagnostics=false`，APK 变体标记和 Artifact 上传成功。
- Push Run `46362661365` 也成功，但其 Android Build 按 Push path gate 跳过；PR Run 才提供本轮 Android 构建证据。
- 自动构建成功不等于真机验收、DPAPI、真实 Probe 或远程 Transport 端到端通过；真机验收仍暂停。

### RDS-1 第二个故障场景：Replay/Consent 部分提交窗口

- 新增模型事件 `REPLAY_CONSUME` 与 `CONSENT_REGISTER`，以及 fixture `RDS-C02-replay-consumed-consent-register-fails`。
- 该场景重现 Replay taskId/nonce 成功消费、Consent PENDING 写入失败、进程重启后同任务重投被 Replay 拒绝的状态组合；这是当前分离持久化 Store 的模型风险，不等于真实 Android 存储故障已复现。
- Push Run `46363034974` 已 `completed/success`：Linux 完整 Python 回归 578 tests、1 skipped；RDS-1 专项 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功。Android Build 按 Push path gate 跳过。
- 同 SHA PR Run `46363040863` 在记录时 Android Build 仍在执行，待最终状态补记。

### RDS-C02 PR 完整 CI 最终验收

- PR Run `46363040863` 对应提交 `b27874056a127fdbcdb2b3afd04bdf5243ce0009` 最终 `completed/success`；完整 Python 回归、RDS-1 专项 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding、Android Build 和 APK artifact 上传全部成功。
- 本轮 PR Build 的成功仅为 CI 自动化构建证据，不代表真机验收。

### RDS-C01 并发执行检查交错模型

- 新增 Adapter 状态检查、Probe start/finish、History save、Consent complete 事件，用确定性交错表达两个调用在完成状态提交前都通过 APPROVED 检查的情况。
- 新增 C01 fixture 与测试：模型输出两个 Probe starts、两次 History save attempt、同 runId 同内容时一条唯一历史记录、一个成功完成转换和一个失败转换。
- 这是源码结构的抽象 interleaving 模型，不是真实 JVM 多线程屏障测试；尚不能宣称 Android 运行时竞态已复现。
- C01 代码/fixture/测试已提交；对应 Push/PR CI 尚在运行，等待最终结果。

### RDS-C01 Push CI 结果

- C01 代码/fixture/测试提交 `e7b1f9453303cce5136e5e1984b115072c518e01` 对应 Push Run `46363336470` 最终 `completed/success`。
- Linux 完整 Python 回归 579 tests、1 skipped；RDS-1 专项 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 全部成功。Push Android Build 按 path gate 跳过。
- 同提交 PR Run `46363343021` 的 Android Build 在本记录时仍在执行；待最终状态补记。

## 2026-11-30：Rescue2 RDS-C04 Probe worker 忽略中断场景

- 重新核查当前分支 `DiagnosticExecutor.java` 与 `DiagnosticExecutorTest.java`。生产实现每个 Probe 创建一个 daemon Thread；超时/取消仅调用 `FutureTask.cancel(true)` 后返回，不等待线程退出。
- 明确当前不是有界线程池：没有全局并发 worker 上限、队列容量或拒绝策略；并发调用可分别创建 Probe worker。不能将 RDS-0 建议的有界线程池写成当前实现。
- 更新独立参考模型，增加 worker 启动、调用方 TIMEOUT/CANCELLED 返回、中断请求/忽略、worker 独立退出和 executor 返回快照事件。
- 新增 fixture `RDS-C04-timeout-worker-ignores-interrupt` 与专项测试：模拟两个 worker 均忽略中断，调用方返回时活动 worker 数为 2；一个退出后为 1；全部退出后为 0。
- 该场景是生产控制流的确定性生命周期抽象，不是 JVM/Robolectric 真线程复现，不足以单独登记生产缺陷。建议后续以屏障测试验证调用返回与 worker 退出的真实先后关系，并在 finally 中确保释放阻塞线程。
- 模型、fixture、测试和专题记录已提交；当前等待对应 Push/PR CI 最终结果，暂不宣称 C04 通过。
- 后续补充了 `DiagnosticExecutorTest.timeoutReturnsBeforeProbeWorkerThatIgnoresInterruptExits()` Java 单元测试：使用 CountDownLatch 验证 TIMEOUT 返回时 worker 仍存活，并在 finally 释放/等待 worker 退出。该测试对应 Push Run `46367118728` 与 PR Run `46367123753`，Android Build 尚在执行，待最终结果补记。未修改 Android 生产代码、CI workflow 或旧版 `pull_logs_multi()`；未恢复远程诊断开发；真机验收继续暂停。

### RDS-C04 CI 最终验收补记

- Java 屏障测试提交 `88c863df686bfd528cfcc79bec0d0025f699b19e` 的 Push Run `46367118728` 与 PR Run `46367123753` 均 `completed/success`；文档提交 `3937bedea8617fdd58e21de9f95a7a684b50ed33` 的 PR Run `46367312785` 也成功。
- C04 已具备 Python 模型、Linux/Windows 专项、Java/Robolectric worker 生命周期屏障测试及 Android Build 的 CI 成功证据；不等于真机或长期负载验收。

## 2026-11-30：Rescue2 RDS-C03 跨实例 Store 读改写风险模型

- 重新审查 `DiagnosticTaskReplayStore` 与 `DiagnosticTaskConsentStore`：方法级 `synchronized` 只锁各自实例；不同实例共享同名 SharedPreferences，但 `getAll/getString`、检查与 `Editor.commit()` 不构成跨实例原子事务。
- 新增参考模型事件 `REPLAY_INSTANCE_READ/COMMIT`、`CONSENT_INSTANCE_READ/COMMIT`，显式表达两个 Store 实例都读取旧快照、再分别提交的 stale-read interleaving。
- 新增 fixture `RDS-C03-two-store-instances-stale-read-then-commit`：Replay 两实例均可根据各自旧快照返回 ACCEPTED；Consent 两实例也均可返回 ACCEPTED，最终共享存储仍只有一个同键 task row。模型明确标记为 model-only，不表示真实线程竞态已复现。
- 新增 Python 专项测试断言上述双实例交错结果。尚未加入 Android/Robolectric 多线程压力测试；真实 SharedPreferences 运行时发生概率与具体后果仍待验证。
- 后续验证建议：先确定项目是否支持单进程多 Store 实例；如支持，评估共享协调锁或 SQLite 原子约束。若只支持单实例，需明确并强制实例生命周期约束。当前不擅自修改生产代码或将推荐目标写成已批准决策。
- 本轮只修改独立参考模型、JSONL fixture、Python 测试与工程文档；未修改 Android 生产代码、Android Store 测试、CI workflow 或旧版 `pull_logs_multi()`；远程诊断仍封存；真机验收继续暂停。

### RDS-C03 CI 最终验收

- 模型提交 `732681db4870a8400617a138f2bc4cae95195177` 的 Push/PR Run `46368384133` / `46368392141` 均成功；fixture 提交 `8b7ae5b3e8a4d56fa7dad9825a1d2635ff9ad42b` 的 Push/PR Run `46368426272` / `46368434246` 均成功；测试提交 `e2dcec6cc592c583c5cfa87b7fca9779d7bdc1f2` 的 Push/PR Run `46368458652` / `46368465904` 均成功，PR Build 成功。
- C03 证明的是模型与 CI 正确表达了 stale-read 交错，不证明 Android SharedPreferences 运行时已复现竞态。

## 2026-11-30：Rescue2 RDS-C05 取消/完成跨实例竞态模型

- 新增 `CONSENT_TRANSITION_READ` 与 `CONSENT_TRANSITION_COMMIT` 事件，分别表示从共享偏好存储读取 APPROVED 状态和写入 CANCELLED/COMPLETED 状态。
- 新增 fixture `RDS-C05-cancel-complete-commit-order-wins`：分别模拟取消先提交、完成后提交，以及完成先提交、取消后提交；两实例均基于 APPROVED 旧快照，模型允许两个操作都报告 ACCEPTED，最终状态由最后提交决定。
- 新增 Python 专项测试验证两种提交顺序的最终状态。该场景仅建模不同 Store 实例的读改写窗口；同一实例的 `synchronized` 调用会串行化。不是 Android 运行时竞态复现。
- C05 当前未修改 Android 生产代码或 Robolectric 测试；后续需先确定状态转换线性化点及多实例支持范围，再决定是否加入真实适配器并发测试或生产修复。
- 旧版 `pull_logs_multi()` 保持不变；远程诊断继续封存；真机验收继续暂停。

## 2026-11-30：Rescue2 RDS-C10 接收端 Inbox 持久化失败与重试

- 审查 `DiagnosticBatchCoordinator.receive()`：batch/participant/time 校验后调用 `Store.acceptIncoming()`；只有持久化方法正常返回才给出 ACCEPTED/DUPLICATE，存储异常向上传递。
- 审查 `DiagnosticBatchLocalStore.acceptIncoming()`：SQLite 事务中检查 eventId、插入 inbox row，eventId 主键配合 `CONFLICT_IGNORE` 实现重复去重；`received()` 只读取已持久化 row。
- 扩展独立 Python 参考模型事件 `RECEIVE_EVENT`，覆盖 inbox 写入失败、相同 eventId 重试成功、再次投递返回重复。新增 C10 fixture 与测试，最终唯一 inbox event 数为 1。
- 新增 Robolectric/SQLite 测试 `inboxInsertFailureRollsBackAndRetryIsDeduplicated()`：SQLite trigger 注入 INSERT ABORT，检查异常向上传递且没有 inbox row；去掉 trigger 后同 envelope 重试成功，再次接收返回 false，最终只存在一条记录。
- C10 只验证 SQLite 插入失败回滚与重试去重；未覆盖磁盘故障、commit 结果不确定、进程在 commit 临界点被杀或真实网络 Transport。Transport 仍为接口注入点，不代表远程诊断回传接通。
- C10 模型/fixture/Python 测试与 Android SQLite/Robolectric 测试所在提交 `032192ef487b5cc14acaaf94b3bd61003f2d3138` 的 Push Run `46369984937`、PR Run `46369991278` 均最终 `completed/success`；Android Build、完整 Python 回归、RDS-1 Linux/Windows 专项、LAN 三节点 Linux/Windows 和 Windows Socket Binding 全部成功。未修改 Android 生产代码、旧版 `pull_logs_multi()` 或远程诊断封存状态；真机验收继续暂停。

## RDS-C07 / RDS-C10 编号校正与契约补齐（2026-11-30）

- 对照 `RESCUE2_DIAGNOSTIC_SIMULATION_CONTRACT.md` 第 8 节发现编号映射错误：Inbox 持久化失败后同 eventId 重试是 C07；C10 是报告保存成功、`markCompleted` 失败。此前将 Inbox 场景标成 C10 属编号错误，已修正 fixture 与专题文档为 C07。
- C07 已有 Python 参考模型/fixture/测试，以及 `DiagnosticBatchLocalStoreTest.inboxInsertFailureRollsBackAndRetryIsDeduplicated()` SQLite/Robolectric 测试。测试使用 SQLite trigger 注入 INSERT ABORT，验证事务回滚、异常传播、重试成功和 eventId 去重。对应提交 `032192ef487b5cc14acaaf94b3bd61003f2d3138` 的 Push/PR Run `46369984937` / `46369991278` 均成功。
- 按契约新增真正的 C10：Probe 执行期间 Consent 状态被取消，随后报告仍成功保存，`markCompleted()` 返回 false，Adapter 抛出异常。Python fixture `RDS-C10-report-saved-mark-completed-fails` 断言历史记录保留且 Consent 为 CANCELLED。
- 为测试自定义 Probe，新增包内测试 seam `DiagnosticTaskRunAdapter.executeWithProbes()`；公开 `execute()` 仍固定调用正式 `DiagnosticProbeCatalog`，未改变生产执行目录与流程。Robolectric 测试 `reportRemainsSavedWhenMarkCompletedFailsAfterConsentChangesDuringProbe()` 直接验证报告保存与状态提交非原子。
- C10 生产语义没有被擅自修复：是否需要恢复协调/补偿机制仍属 OPEN_DECISION。代码测试提交 `f4178320ec51a376347a410ec9f7dca59fbc84f8` 的 Push Run `46371180145` 与 PR Run `46371189478` 均 `completed/success`，PR Android Build 成功。文档更新 Run `46371356765` 在本记录时仍在执行。
- 本次更正不涉及 Android 真机、网络 Transport 或旧版 `pull_logs_multi()`；远程诊断仍封存，真机验收继续暂停。

### C07/C10 CI 状态更新

- C07 编号与 fixture 选择器修正后的提交 `f4178320ec51a376347a410ec9f7dca59fbc84f8`，Push Run `46371180145` 已 `completed/success`：完整 Python 回归、RDS-1 Linux/Windows、LAN 三节点 Linux/Windows、Windows Socket Binding 均成功；Android Build 按 Push path gate 跳过。
- 同 SHA PR Run `46371189478` 的 Python/跨平台任务已成功，Android Build 尚在执行。此前错误选择 C10 fixture 的失败 Run 归类为 TEST_DEFECT，已由修正后的 Push 全量验证关闭。

### Rescue2 RDS-1 C08 有效期边界补测

- 新增 C08 JSONL fixture，验证任务有效期左闭右开：createdAt 前一毫秒拒绝、createdAt 接受、expiresAt-1 接受、expiresAt 拒绝。
- Python 参考模型新增 `TASK_VERIFY` 事件；Android Robolectric verifier 测试使用真实签名路径覆盖四个边界。
- 本轮仅增加测试与记录，不修改 Android 生产逻辑；待 CI 完成后补记具体 SHA/Run 证据。
- C09 容量边界仍待实施；C11/C12 仍未开始。真机验收继续暂停，远程诊断继续封存。

### Rescue2 RDS-C09 容量边界首轮适配器核查（2026-11-30）

- 对照生产源码确认五类存储上限：Replay 1,024 个 ledger key entry（每任务需要 task+nonce 两个槽位）；Consent 64 个活动任务/256 条保留记录；Outbox 128 条 pending；Inbox 512 条；History 100 条。
- 发现 Replay admission 判断遗漏本次需要新增两个 entry 的预留量：现存 1,023 个有效 entry 时仍会新增 task 与 nonce 两项，导致超过 1,024 上限。此为可由确定性边界测试证明的生产代码缺陷，修复为 activeEntries + 2 > MAX_ENTRIES，并补充 1,022/1,023 两侧 Robolectric 测试。
- 补充 Consent 64/256 上限测试、Inbox 第 513 条淘汰最旧记录测试、History 第 101 条淘汰最旧记录测试；Outbox 已有测试覆盖满 128 后拒绝且 pending 数量不减少。
- 新增独立参考模型的 CAPACITY_SEED 预置事件与七条 C09 JSONL fixtures，覆盖 Replay 1,022/1,023 两侧、Consent 64/256 两类满载、Outbox 128 满载拒绝、Inbox 513 淘汰最旧、History 101 保留最新 100；Python 测试逐项断言结果和保留对象。Android 适配器测试与模型 fixture 分层验证，不把模型通过等同于 Android 运行时通过。


### RDS-C09 首轮 CI 证据（2026-11-30）

- 提交 be31e53e56d705dae1b6540fb369f90617ead273 的 PR Run 46373703503 最终 completed/success：Python 全量、RDS-1 Linux/Windows、三节点 Linux/Windows、Windows Socket Binding、Android testDebugUnitTest、Debug/Release APK 构建和 Artifact 上传均成功。
- 同 SHA Push Run 46373696133 的非 Android 检查成功；Android Build 因 Maven Central 对多个依赖返回 HTTP 429 Too Many Requests 而失败，归类 ENVIRONMENT_FAILURE。相同 SHA 的 PR Build 成功，因此不将 Push 的依赖仓库限流记为代码缺陷。
- 本次 PR Build 提供了 Replay/Consent/Inbox/History 新增 Robolectric 测试的编译与执行证据；真机验收仍暂停，远程诊断仍封存。

### Rescue2 RDS-C09 容量边界阶段验收（2026-11-30）

- 已完成 Replay、Consent、Outbox、Inbox、History 五类容量边界审查与测试。Replay 发现并修复每个任务新增 task+nonce 两个 ledger entry 却未预留两个容量槽位的生产缺陷；其余 Store 按当前生产策略验证满载拒绝或最旧记录淘汰。
- Android 适配器证据：提交 `be31e53e56d705dae1b6540fb369f90617ead273` 的 PR Run `46373703503` 成功，包含 `testDebugUnitTest` 与 Debug/Release APK 构建。Push Run `46373696133` 的 Android Build 因 Maven Central HTTP 429 失败，归类环境故障；同 SHA PR 成功。
- Python 模型/JSONL 证据：提交 `47c010fd736ad1bbe44e38fdf8617a65242ebd46` 的 Push Run `46374661132` 与 PR Run `46374667475` 均成功，包含完整 Python 回归、RDS-1 Linux/Windows 和跨平台仿真；PR APK 构建也成功。
- C09 可标记为仿真与适配器自动化验证完成。真机验收仍暂停；远程诊断仍封存；旧版 `pull_logs_multi()` 未修改。下一项按契约顺序进入 C11（进程重启后 Replay/Inbox 持久化去重），C12（SQLite 清理时钟边界）仍待后续。
### Rescue2 RDS-C11 进程重启后持久化去重场景（2026-11-30）

- 新增两条 JSONL fixture：Replay taskId/nonce 在 PROCESS_CRASH + PROCESS_RESTART 后再次消费仍 REPLAY_REJECTED；Inbox eventId 在持久化接收后模拟重启，再次接收返回 RECEIVE_DUPLICATE。
- Python 参考模型测试断言重启前后结果、ledger entry 数、Inbox 唯一记录数及 receive attempt 数。
- Android Replay 复用现有 Robolectric Store 重建测试（同一 SharedPreferences backing store）；Inbox 新增关闭并重建 SQLite Store 后重复 eventId 仍被去重的适配器测试。
- 本轮只增加测试、fixture 与文档；不修改生产存储策略、远程 Transport 或旧版 pull_logs_multi()；真机验收继续暂停。

## 2026-11-30：Rescue2 RDS-C12 SQLite 清理时钟边界

- 核查 `DiagnosticBatchLocalStore`：14 天保留，删除条件为 `created_at_ms < now - RETENTION_MS`，只清理 Inbox 和已 delivered Outbox；未投递 Outbox 不受保留清理影响。
- 核查 `DiagnosticRunHistoryStore`：30 天保留，按 `started_at_ms < now - RETENTION_MS` 清理；`saved_at_ms` 仅用于写入/排序，不是过期判定字段。
- 为两个 SQLite Store 增加包内 `TimeSource` 注入入口；原公开构造器继续使用 `System.currentTimeMillis()`，不改变生产默认时钟来源。
- 新增确定性 Robolectric 测试，覆盖 cutoff 前一毫秒、cutoff 精确相等、cutoff 后一毫秒，并验证 pending Outbox 不会被误删。C12 自动化结果待 CI。
- 当前只让 SQLite 适配器清理路径可控；`DiagnosticExecutor` 的 monotonic timeout/duration 与逻辑 epoch clock 仍是不同时间域，不能混称为全链路统一时钟。


## 2026-11-30：RDS-1 C05 原子 Claim 修复与 C13 SQLite Outbox 重开验证

- 自动巡检发现：C05 原始测试首轮失败属于签名域 NUL 分隔符测试夹具错误；修正后 CI 成功，随后并发 Probe 屏障测试确定性复现同一 APPROVED 任务执行两次。
- 已在 `DiagnosticTaskConsentStore` 增加 `RUNNING` 状态和单进程静态锁保护的 `claimApproved()`；Adapter 在启动任何 Probe 前必须完成 APPROVED→RUNNING。完成、执行异常、执行中取消分别处理为 COMPLETED、FAILED、CANCELLED。
- 并发回归测试改为两个独立 ConsentStore 实例竞争同一已批准任务，预期一个 Probe 执行、另一调用收到 SecurityException；单赢家屏障已修正。该锁只覆盖当前单进程模型，不提供跨进程原子性。
- 代码提交：`e3f2c2372988fdc7ab0746b838f11a47f0d01906`（首版原子 Claim）；`3970930642802edfc189bd1c63ed733a6bb86306`（修正注册路径锁边界并新增 SQLite Outbox 重开测试）；`88a2ef0aa1376f2ed2543690cfe08c71708d2ce5`（修正单赢家测试屏障）；当前文档/测试加固提交另行记录。
- C13 批次投递检查点测试先由 MemoryStore 模型证明接收端去重，但不作为 crash recovery 结论；新增 SQLite LocalStore 关闭/重开后重试同一 eventId 的测试，验证持久化 Outbox 仍可重投且 Inbox 不重复。
- 自动巡检时最新完整通过的 CI：C05 签名夹具修正 SHA `aefc9185` Push/PR Run `46380451487`/`46380460745` 成功；MemoryStore 批次投递 SHA `3fa2b140` Push/PR Run `46380520647`/`46380531802` 成功。新原子 Claim 与 SQLite 重开测试的 CI 仍在执行，尚不标记通过。
- 下一步：等待最新代码/测试加固提交的 Android `testDebugUnitTest`、Debug/Release APK、Python 与跨平台任务完成；如失败立即读取 job logs 并修正。之后做 RDS-1 阶段回归并补齐 CI 证据。
- 边界保持不变：不启动真机验收；不恢复远程诊断；不修改旧版 `pull_logs_multi()`。


## 2026-11-30：RDS-1 自动巡检修复批次最终状态（C03/C04/C05/C13）

- **C03 Replay/Consent 跨 Store 并发**：修复前两个实例可基于旧快照同时报告成功。提交 `2fe315057f97f05710b8186645412d2abb0cfd52` 为 Replay 消费、Consent 注册及状态转换增加进程级共享锁；提交 `3c26e39fa7e5b793b6a6829ace298ea3c0cd7f95` 加固有界屏障测试，要求同进程两个 Store 实例只有一个成功。两提交的 Push/PR Runs（`46383626140`/`46383636857`、`46384086557`/`46384095754`）均成功。**范围只覆盖同一 Android 进程，不覆盖多进程。**
- **C04 Probe worker 生命周期**：修复前 Probe 忽略 interrupt 时，调用方虽返回 TIMEOUT，worker 仍可存活且下一 Probe 会重叠启动。提交 `0a6c43b8888ea35ff931f54bc5f0efdffebfe2ce` 增加进程级单 worker 槽位；旧 worker 实际退出前，后续 Probe 返回 `SKIPPED / WORKER_BUSY`，不再新建线程。Push Run `46384503375`、PR Run `46384516314` 均成功，含 Android Build。该修复限制累积，不会强制终止忽略中断的 Probe。
- **C05 Adapter 原子 Claim**：同一已批准任务的并发 Adapter 调用现在必须先争抢 `APPROVED → RUNNING`，只有一个调用可进入 Probe。最终回归提交 `38e32d740df9729b286bf8cfd5b1500b7e3eaddb` 的 Push/PR Runs `46383046872`/`46383054598` 均成功。
- **C13 Outbox 检查点失败**：MemoryStore 故障注入测试验证 Coordinator 的 at-least-once 重试/接收去重；SQLite 测试只验证发送端 Outbox 关闭/重开后保留并重投同一 eventId，接收端在该用例中是 MemoryStore。SQLite Inbox 关闭/重建后的持久化去重由独立测试覆盖。**尚未完成双端 SQLite + OS 强杀的端到端崩溃恢复验证。**
- 本批自动化 CI 通过不代表真机验收、真实网络 Transport、厂商 ROM 行为或远程诊断链路通过。远程诊断继续封存；不启动真机验收；旧版 `pull_logs_multi()` 保持原样。


## 2026-11-30：RDS-C02 SQLite 原子接收实施设计

- 最新文档基线 `cec5fe301bd041c88f050d1af247809657660850` 对应 PR Run `46386409649` 已 completed/success，包含 Python、Linux/Windows 仿真、Socket Binding 和 Android Build。
- 复核 C02 生产链路：Verifier 先将 taskId/nonce 写入 Replay SharedPreferences，随后 ConsentStore 才写入 PENDING；两者独立提交，容量满载/写入失败可留下不可恢复的半完成接收状态。
- 新增实施前设计稿 `RESCUE2_RDS_C02_SQLITE_INTAKE_DESIGN.md`：规定 Replay task key、nonce key 与初始 PENDING 在同一 SQLite 事务提交/回滚；包含表约束、64/256 容量、过期语义、旧 SharedPreferences 幂等迁移、信任撤销边界、故障注入与退出门槛。
- 本次仅新增设计与索引/决策/进度记录，**尚未修改生产存储代码**。下一小批按“先建单库存储与迁移测试，再切换 Verifier/ConsentStore”实施；不得以增加进程锁代替事务。
- 边界：远程诊断继续封存；不启动真机验收；旧版 `pull_logs_multi()` 保持原样。


## 2026-11-30：RDS-C02 原子接收实现继续推进

- 最新基线 HEAD：`2d900c3c12c98314bb98f43a64e0ac4f71e7f7f6`；Push Run `46390556429` 与 PR Run `46390569175` 均 completed/success。前一修正提交 `d8fc4d5` 的 Push/PR 失败由后续 `2d900c3` 修正签名域 NUL 字节后通过；不将旧失败隐藏。
- 代码审查确认：SQLite Intake Store 已有事务式接收、唯一键、容量门槛和旧 SharedPreferences 迁移；Verifier 已有 `verifyAndRegisterPending()`。但 ConsentStore 仍直接操作 SharedPreferences，因此 C02 正式调用链尚未完成。
- 本批加固 Adapter：在 `APPROVED → RUNNING` 原子 Claim 后、Probe 开始前再次检查管理员信任；若撤销已生效，则标记执行失败并拒绝 Probe。该代码边界仍需配套时序测试，不能仅凭静态代码标记完全验证。
- 使用 IntakeStore 已有的注入时钟新增无显式时间参数的原子接收重载，避免 `TimeSource` 成为无效依赖；原显式 now API 保留供事件时间/确定性测试使用。
- C02 仍未关闭：下一步将 ConsentStore 改为 SQLite facade，迁移正式状态转换/查询路径，清理旧分离式 intake 的生产调用，再补端到端状态链、信任撤销和多实例竞争测试。
- 远程诊断继续封存；仿真完成后统一汇总生产缺陷并集中修复、多轮回归，修复后仍继续封存。真机验收暂停；旧版 `pull_logs_multi()` 保持原样。


## 2026-11-30：RDS-C02 ConsentStore 正式状态门面迁移（待 CI 验证）

- 本批将 `DiagnosticTaskConsentStore` 改为 `DiagnosticTaskIntakeStore` 的 SQLite 状态门面；状态查询、审批、拒绝、取消、原子 Claim、完成/失败标记和待处理任务列表均委托 SQLite。
- 旧 `registerPending()` 降为 `@Deprecated` 只读兼容检查：仅确认原子 Intake 已经创建 PENDING，不再执行任何 SharedPreferences 或 SQLite 写入。新任务只能由 `DiagnosticTaskVerifier.verifyAndRegisterPending()` 创建 task Replay、nonce Replay 和 PENDING。
- Adapter 的执行前信任复核增加包内 `TrustCheck` 时序 seam；新增测试让管理员在 APPROVED→RUNNING Claim 后、Probe 启动前撤销信任，要求 Probe 执行次数为 0、Consent 转为 FAILED。
- ConsentStore 与 Adapter 测试的任务接收入口已切换为 `verifyAndRegisterPending()`。原先“Replay 已提交但 Consent 满载失败”的缺陷测试改为验证原子拒绝：满载时无 Replay/Consent 半记录，释放容量后相同签名任务可成功重试。
- ConsentStore 多实例测试改为两个 SQLite facade/helper 竞争同一 PENDING→APPROVED 转换，验证只有一个状态转换成功。容量测试分别验证 64 个活动任务和 256 条保留记录的满载拒绝。
- 代码与测试变更尚未提交，CI 尚未执行；不得提前标记 C02 关闭。还需在提交前做静态检查、检查完整调用点、核对旧 SharedPreferences 迁移与 DB 重建测试。
- 证据边界：SQLite helper/Store 重建测试不是 OS 强杀、设备重启或断电测试；同一数据库多 helper 的 SQLite 协调不等于跨 Android 进程的全链路保证。远程 Transport 继续封存，真机验收继续暂停；旧版 `pull_logs_multi()` 未修改。


## 2026-11-30：RDS-C02 正式调用链审计与迁移边界补测（提交前）

- 静态审计生产 Java 源码（`MainActivity`、`Rescue2AdminTrustActivity`、`TrackingService`、diagnostics 包）：未发现 `verifyAndConsume()`、`new DiagnosticTaskReplayStore` 或 `registerPending()` 的生产调用点。旧 Verifier API 与 ConsentStore 兼容桥仍保留为 deprecated，但不属于正式调用链。
- `DiagnosticTaskConsentStore` 不再直接读写 SharedPreferences；状态操作全部委托 SQLite IntakeStore。生产任务接收入口是 `verifyAndRegisterPending()`，在单个 SQLite 事务中提交 task Replay、nonce Replay 与初始 PENDING。
- 补测不同 taskId 争用同一 nonce 的拒绝行为，以及旧 SharedPreferences 迁移遇到非法 Consent 状态时的事务回滚和修复后重试；测试清理旧 `registerPending()` 调用，直接检查原子接收结果。
- CI 尚未运行；提交后必须检查 Android `testDebugUnitTest`、Debug/Release APK 与 Python/跨平台任务。C02 在 CI 通过和最终调用点复核前仍为进行中。
- 证据边界不变：不代表跨进程、OS 强杀/断电或真实 Transport 验证；远程诊断继续封存，真机验收暂停，旧版 `pull_logs_multi()` 不变。


## 2026-11-30：RDS-C02 旧 Replay 实际格式迁移验证与启用前清单

- c15e1170 的 Push Run 46397130194 与 PR Run 46397139897 均最终 completed/success；PR 包含 Android testDebugUnitTest、Debug/Release APK、Python 与 Linux/Windows 仿真。C02 迁移失败回滚、nonce 冲突等测试通过。
- 新增迁移兼容性测试：先由旧 DiagnosticTaskReplayStore 真实写入 task/nonce SHA-256 key，再由 SQLite IntakeStore 迁移，验证两个旧 key 均导入，旧任务 Consent 状态保留，迁移后相同任务仍被拒绝重放。该测试需本提交 CI 验证。
- 新建 RESCUE2_RDS_ENABLEMENT_CHECKLIST.md，区分自动化验证、待验证升级兼容性、必须真机/真实网络验证、安全审查、启用配置与回滚门槛；并登记到 docs/README.md 总索引。
- 退出边界：即使新迁移测试 CI 通过，也只证明 Robolectric/SQLite 适配器行为；不证明 OS 强杀/设备重启、厂商 ROM、磁盘故障、真实 Transport 或安全审查通过。远程诊断继续封存，真机验收暂停，旧 pull_logs_multi() 不变。


## 2026-11-30：RDS-C02 迁移兼容与撤销时序回归通过

- 当前分支 HEAD `f014a2128f6178eb1a5d28d1fb3240f8d28b3930` 的 Push Run `46398184542`、PR Run `46398192956` 均 `completed/success`，两组各 8 个任务全绿；PR 包含 Android `testDebugUnitTest`、Debug/Release APK Build、Python、RDS 诊断参考模型 Linux/Windows、三节点模拟器 Linux/Windows 和 Windows Socket Binding。
- 旧 Replay 格式迁移测试通过：测试先由旧 `DiagnosticTaskReplayStore.acceptOnce()` 生成实际历史 task/nonce key，再由 SQLite IntakeStore 导入，验证旧 Consent APPROVED 状态保留且迁移后相同任务被拒绝重放。
- 同批已存在的 `trustRevokedAfterClaimPreventsProbeExecution` 时序测试也通过 Android CI：第一次信任检查通过，Claim 后第二次检查模拟撤销，Probe 执行次数为 0，Consent 状态为 FAILED。
- C02 现在具备关键自动化测试与 CI 证据；下一步做最终生产调用链/迁移边界退出审查，再决定是否关闭 C02。不要把该结论扩展为跨 Android 进程、OS 强杀/断电、真实设备升级、厂商 ROM 或真实 Transport 通过。
- 远程诊断继续封存，真机验收继续暂停；旧版 `pull_logs_multi()` 保持不变。


## 2026-11-30：RDS-C02 代码级退出审查

- 对 `DiagnosticTaskIntakeStore`、`DiagnosticTaskVerifier`、`DiagnosticTaskConsentStore`、旧 `DiagnosticTaskReplayStore` 与 `DiagnosticTaskRunAdapter` 做最终代码路径审查：原子 intake 的事务范围覆盖 task Replay、nonce Replay 和初始 PENDING；条件状态更新防止过期/竞争覆盖；旧 Consent facade 不再自行创建 PENDING；Adapter 在 Probe 前有 Claim 和二次信任检查。
- 生产调用链静态审计基线 `ee8bbcc0` 未发现 `verifyAndConsume()`、`new DiagnosticTaskReplayStore` 或 `registerPending()` 的生产调用点；后续批次未把旧两步入口接回生产路径。旧方法仍保留 deprecated 兼容性，不应作为正式接收API。
- 旧 SharedPreferences 迁移已覆盖真实旧 ReplayStore 生成的 key、Consent 状态保留、重放拒绝、畸形数据失败关闭和修复后重试。`f014a212` 的 Push/PR CI（`46398184542` / `46398192956`）均全绿。
- **C02 代码级缺陷修复与本轮仿真/自动化验收完成，可从本轮 RDS 生产缺陷修复队列中关闭。** 该关闭不延伸为真实设备、OS 故障、跨进程或 Transport 验收。
- SQLite schema 当前为 v1，`onUpgrade()` 尚无后续版本迁移实现；未来任何 schema 变更必须补充增量迁移与升级测试。启用前仍须完成检查清单列出的真机、真实网络和安全审查。
- 远程 Transport 继续封存，真机验收继续暂停；旧版 `pull_logs_multi()` 完整保留。


## 2026-11-30：Rescue2 RDS 仿真试点阶段收敛与交接

- RDS 试点与 LAN P2P 三节点网络仿真是两条不同工作线；本节仅记录 Rescue2 诊断模块 RDS，不得将 LAN P2P 场景数或结果混入 RDS 统计。
- RDS-1 Python 参考模型、JSONL fixtures、Android Robolectric/SQLite 适配器测试和 Linux/Windows CI 已形成分层验证资产。C01—C13 场景目录、详细证据和边界见 `docs/RESCUE2_RDS1_REFERENCE_MODEL.md`；总总结见 `docs/RESCUE2_RDS_SIMULATION_PILOT_SUMMARY.md`。
- C02 Replay + Consent 原子接收生产缺陷已通过 SQLite 单事务接收修复；旧 SharedPreferences 迁移、真实旧 ReplayStore key 兼容、畸形迁移回滚/重试和信任撤销时序均有自动化测试。提交 `f014a212` 的 Push Run `46398184542` 与 PR Run `46398192956` 均成功。
- 代码级退出审查记录于 `9e16b5a`；其 PR Run `46399502714` 的 8 个任务全部成功。随后文档收敛提交 `93dcb2f`、`2828c88`、`f41982b`、`d61a0b5`、`d35040e` 已触发后续 PR 工作流；各自最终状态必须以对应 Actions Run 为准，不得沿用旧 SHA 的成功结果替代最新文档提交 CI。
- 当前阶段策略：停止无边界增加普通仿真场景；核对生产缺陷台账与修复证据，完成集中修复回归和经验总结。若回归发现可复现的核心生产缺陷，再按证据分类补充专项测试。
- 远程诊断 Transport 继续封存，不开放远程任务入口；真机验收继续暂停；旧版 `pull_logs_multi()` 必须完整保留。C02 关闭只代表代码级原子接收缺陷和自动化验收完成，不代表 RDS 整体启用或真实环境验收通过。


## 2026-11-30：LAN P2P T6 方向性发现模型第一批（实施后待 CI）

- 接续基线：分支 feature/lan-p2p-v2-only，父提交 cf10d6f6d6c36008ce7787f843181d163dae6d4b；RDS 试点已独立收敛，不将 RDS 场景/缺陷统计并入 LAN P2P。
- 复核 T1—T5 既有成果：三节点专项测试文件原有 38 个用例；完整 Python 回归历史记录为 572 tests。T1—T5 自动化通过不代表真实 Android 网络/热点/路由器验收完成。
- 发现模型缺口：旧模型只按广播域与全局域级阻断判断发现，无法表达同一广播域内精确到 Peer/Path 的单向广播可见性。
- 本批扩展 ThreeNodeLanSimulator.allow_broadcast()，新增方向性广播 ACL；默认行为保持旧的同广播域语义，单播 ACL 与广播发现继续分离。
- 新增三类回归：同广播域单向发现与恢复、热点主机/客户端方向不对称、R4X 切换主副路由后的跨域隔离。专项测试由 38 项增至 41 项。
- 本批范围仅为 Python 参考模型、专项测试与仿真文档；不修改 Android 生产代码、CI workflow 或真机验收计划。待本提交 CI 通过后再验收 T6 第一批。
- 后续 T6 将继续补齐 VPN/接口类型和实际现场矩阵；随后单独建立模型资源计数（广播/单播/候选扫描/重试/无效后台活动），不得把 Python 测试进程 CPU/RSS 冒充 Android 设备资源开销。


## 2026-11-30：T6 方向性广播矩阵首轮失败归因与测试修正

- T6 首轮提交 b18f31f8 的 CI Run 46414194601：Linux/Windows 三节点专项均运行 41 项，39 项通过、2 项失败；完整 Python 验证仍在执行/以 Run 最终状态为准。
- 两项失败均来自测试 ACL 前置条件：方向性广播 API 对未配置的路径对保留旧同广播域默认行为，测试仅配置正向 allow，却误将反向未配置当作 deny。
- 归类为 TEST_DEFECT（LAN-TST-005），不是模拟器或 Android 生产缺陷。修正为单向用例显式设置反向 allowed=false，热点场景对所有 Peer 方向建立完整 allow/deny 矩阵。
- 同步更新三节点仿真说明和 T1—T5 缺陷台账；本次不修改模型语义或 Android 生产代码。修正后的 CI 通过前，不验收 T6 第一批。


## 2026-11-30：T6 方向性广播第一批验收与 T6/T7 第二批扩展（待 CI）

- 第一批修正提交 `2f1d4e2de3f1b01af9b39fe7023228861067e89f` 的 PR Run `46414597680` 最终 completed/success，8/8 Job 全部成功；Linux/Windows 三节点仿真 41 项通过，完整 Python、Windows Socket Binding、Rescue2 模型双平台、Android Build、APK 变体标记与上传均成功。Artifact `app-diagnostic-and-slim-apks` 为 797,827 bytes。
- LAN-TST-005 已按测试缺陷关闭：反向未配置 ACL 沿用兼容默认值，测试改为完整显式方向矩阵；未修改模拟器发现语义和 Android 生产代码。
- 第二批增加 Path.path_kind 元数据与热点/VPN 可复用拓扑构造器；VPN 仅作为方向性发现故障注入标签，不模拟 VpnService/V2RayNG 系统路由或 socket 绑定。
- 第二批增加模型逻辑资源计数与三项成本回归：稳定单路径 100 次复用、Outbox 60 秒 idle 不产生后台补发、四路径候选扫描计数。
- 资源计数仅反映模型操作，不等于 Android CPU/RSS/耗电/真实网络包；统一报告入口的测试进程指标仍独立记录。
- 本批修改范围：仿真器、专项测试、仿真说明、缺陷台账与进度文档；不修改 Android 生产代码、CI workflow 或真机验收计划。以最新 HEAD 的 CI 结果验收。


## 2026-11-30：T8 现场拓扑与消息可靠性组合回归（实施后待 CI）

- 在 T6/T7 已通过基础上新增三个交叉场景：热点主机/客户端方向不对称叠加 ACK 丢失与反向发现恢复；VPN 方向过滤撤除后的 Outbox 原 ID 恢复；R4X 主副路由切换期间 Outbox 保留及回到共享 LAN 后恢复。
- 每个场景均检查 Outbox、发送端 ACK、接收端持久化/重复投递账本及最终不变量；不以“send 返回成功”单独作为送达证据。
- 三节点专项测试预计由 45 项增至 48 项。此批不修改 Android 生产代码，先完成拓扑/可靠性组合仿真，再按结果决定是否需要生产适配器专项测试。
- 同步将缺陷台账文件名从 T1-T5 专项名整理为 LAN_P2P_SIMULATION_DEFECT_LEDGER.md，内容继续保留历史缺陷证据并纳入 T6/T7；项目文档索引同步更新。


## 2026-11-30：T9 长文本分片可靠性模型与生产原语直接测试（待 CI）

- 只读审查发现三节点模型此前只将一条逻辑消息视为一个原子数据包，没有表示 300-byte UTF-8 分片、每目标 ACK bitmap、8 片窗口选择性补发和最终消息 ACK 的分层语义。
- 新增模型持久状态：发送端每目标 outgoing fragment count/ACK bitmap；接收端每 sender+message 的部分片段集合/fragment count；Node runtime 重建时由独立 persistence 恢复。
- 新增故障注入：指定数据片段丢失、指定 fragment ACK 丢失、最终消息 ACK 丢失；新增乱序/重复片段输入。
- 新增四项分片网络场景：缺片后双端重建并只补缺片；fragment ACK+final ACK 丢失；全部 fragment ACK 到达但 final ACK 丢失时最后一片 completion probe；乱序/重复片段只重组持久化一次。
- 新增 Android 生产原语测试 LanP2pFragmentsTest，覆盖 UTF-8/乱序、300/301 byte、256 KiB、缺片/重复/元数据错配、Base64/SHA/Unicode fail-closed。
- T9 只修改仿真器、测试和文档，不修改 Android 生产逻辑；等待 Python Linux/Windows 与 Android testDebugUnitTest/Build CI 后再验收。


## 2026-11-30：T9 分片模型与生产原语测试 CI 通过；T10 接收端 SQLite 适配测试（待 CI）

- T9 提交 `f2c49bd0240fd3a12cb49fac03b000637c1b6255` 对应 Run `46418875565` completed/success，8/8 Job 全部成功。
- 三节点专项 52/52：Linux Python 3.13.18 默认 total 0.029778s、execution 0.012611s、CPU 0.018526s；tracemalloc total 0.066501s、peak 778,373 bytes。Windows Python 3.13.17 默认 total 0.027420s、execution 0.010361s、CPU 0.015625s；tracemalloc total 0.081494s、peak 805,147 bytes。
- Android `testDebugUnitTest`、`assembleDebug` 成功；APK Artifact `app-diagnostic-and-slim-apks` 为 797,770 bytes。T9 新增 LanP2pFragmentsTest 四项生产分片原语测试随 Android 单元测试执行。
- T10 新增 LanChatStoreFragmentSessionTest，验证接收端 SQLite 分片缓存关闭/重建恢复、索引排序、重复/冲突、完整重组→Inbox commit→临时缓存清理、32 会话上限及 TTL。
- 本批不修改 Android 生产代码；等待 Linux/Windows Python、Android 单元测试及 APK CI 完成后再验收。


## 2026-11-30：T10 测试构造问题预检修正

- 在 CI 结果返回前审查新增测试，发现 LanChatStore 仅公开单参数 Context 构造器；新增测试误用了不存在的二参数构造器。
- 归类 LAN-TST-006 / TEST_DEFECT；已改用生产公开构造器，未修改生产代码。待修正提交 CI 确认。


## 2026-11-30：T10 接收端分片 SQLite 适配测试验收与生产追踪矩阵

- T10 首次提交 `3acdd3d70773d3cb0396559d7a4f6a094afea8d3` 的 Run `46420173782` 因测试误用不存在的双参数 LanChatStore 构造器，在 Android Build 编译失败；已登记 LAN-TST-006 / TEST_DEFECT。
- 修正提交 `a64f93024e79825b87129ae6d951cfa16c6dbe63` 对应 Push Run `46420427947` completed/success，8/8 Job 成功；PR Run `46420438178` 也全部成功。Android testDebugUnitTest、assembleDebug、APK 变体标记与 Artifact 上传成功；Artifact `app-diagnostic-and-slim-apks` 为 797,816 bytes。
- LAN-TST-006 已关闭：使用 LanChatStore(Context) 公开构造器，未修改生产代码。
- 新增 `docs/LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md`，将 T1—T10 Python 模型与 Android 生产类/测试/真机边界逐项映射；抽查 13 个 Android 测试文件，共 125 个 @Test 方法。该数值是选定文件抽查，不是全仓测试总数。
- 追踪审查确认下一项重要缺口是 TrackingService 实际 UDP 分片接收→SQLite→重组→Inbox→最终 ACK 的集成测试；当前模型、LanP2pFragmentsTest 和 LanChatStoreFragmentSessionTest 分别覆盖不同层，不能外推为端到端集成已通过。
- 真机验收仍暂停；不修改 TrackingService 生产逻辑，先评估最小可测试协调器边界。


## 2026-11-30：T11 多收件人分片状态隔离（已验收）

- 对照生产 LanChatStore 的 per-target ACK bitmap 后发现 Python 模型旧实现将 acked/outbox 仅按 message_id 聚合，无法准确表达同一消息发给多个固定收件人时的部分完成状态；一个收件人 ACK 可能使模型误判整个 message 已完成。
- 新增 source-of-truth target ledgers：outbox_targets、acked_targets、dispatched_targets；旧的 message 级集合保留为兼容聚合视图。
- 普通消息 ACK、分片最终 ACK、Outbox 恢复与不变量检查均改为 target-scoped。
- 新增三节点多收件人分片回归：Peer B 丢失片段 2、Peer C 丢失片段 7；Sender runtime 重建后分别恢复，B 完成不得影响 C 的位图/Outbox。
- 归类为 MODEL_DEFECT（LAN-MD-002），不涉及 Android 生产代码。修复提交 `12de7117c5d8bc2826ce844aa1a23d7495993c4c` 对应 Run `46422441815`，8/8 Job 成功，Linux/Windows 专项 53/53；已关闭。


## 2026-11-30：T11 目标级恢复返回值边界修正（已验收）

- T11 第一轮 Run `46422441815` 已 8/8 成功、53 项 Linux/Windows 通过；随后代码审查发现 recover_fragmented 的返回值仍查询 message 级聚合 acked，而非目标级 acked_targets。
- 场景：Peer B 已 ACK 同一 message_id，Peer C 的最终 ACK 仍丢失；旧返回值可能将 C 的恢复误报为成功。
- 修正为按 (target, message_id) 查询 acked_targets；扩展 T11 测试先让 C 的最终 ACK 丢失，断言恢复返回 0 且 C 仍在 Outbox，再恢复最终 ACK 后才返回 1。
- 归类 LAN-MD-003 / MODEL_DEFECT；不涉及 Android 生产代码。修复提交 `9665e4e24fd28e3dc86c7eba37c3a48701614568` 对应 Run `46423138448`，8/8 Job 成功，Linux/Windows 专项 53/53；已关闭。


## 2026-11-30：T12 普通消息多收件人状态隔离（已验收）

- 在 T11 修正分片消息 per-target 状态后，新增普通消息同 message_id 多收件人的独立回归，覆盖 ACK 丢失、另一个目标先完成、单目标 Outbox 恢复及最终聚合状态清理。
- 目标是确保 _deliver_due_acks、recover_outbox 和 send 的 target-scoped 语义不只适用于 fragmented 消息。
- 专项测试由 53 项增至 54 项；不修改 Android 生产代码。PR Run `46423810631` completed/success，8/8 Job 成功，Linux/Windows 专项 54/54；已验收。


## 2026-11-30：T13 固定收件人快照与迟到设备隔离（已验收）

- 将“消息发送后不加入迟到设备”提升为仿真器显式契约：freeze_message_recipients 在首次发送前固定目标集合；旧单目标 API 在首次 send 时隐式冻结单一目标。
- 固定目标快照进入 Node persistence，Sender runtime 重建后保持不变；send/send_fragmented 对快照外目标拒绝，且不写入目标 Outbox/dispatch/ACK 状态。
- 更新 T11/T12 多收件人用例，在首次发送前显式冻结 B/C 完整目标集合。
- 新增显式快照重建后拒绝迟到设备，以及隐式单目标快照拒绝迟到设备两项回归。
- 本批不修改 Android 生产代码；专项测试由 54 项增至 56 项。提交 `119b4756b20667a4d1687290c6e3fc4477c2adad` 对应 PR Run `46424785348` completed/success，8/8 Job 成功；Linux Python 3.13.18 与 Windows Python 3.13.17 均为 56/56，完整 Python 验证、Windows Socket Binding、Rescue2 参考模型双平台验证、Android Build APK、变体标记和 Artifact 上传全部成功。Artifact `app-diagnostic-and-slim-apks` 为 797,881 bytes（SHA-256 `0874cee06853159c15d1e54877533f025487ff870aec462ca11efe45329c4b40`）。


## 2026-11-30：T13 CI 验收收敛与下一阶段交接

- 当前 T13 代码提交：`119b4756b20667a4d1687290c6e3fc4477c2adad`；PR Run `46424785348` 已 completed/success，8/8 Job 全部成功。
- 三节点专项：Linux 56/56，Windows 56/56；完整 Python 验证、Windows Socket Binding、Rescue2 参考模型 Linux/Windows 验证均成功。
- Android Build APK、APK 变体标记和 Artifact 上传成功；Artifact `app-diagnostic-and-slim-apks` 为 797,881 bytes。该构建成功是当前 CI 证据，不代表真机验收。
- T11/T12/T13 已完成模型层目标级状态与固定收件人快照闭环；T11/T12 修复的 LAN-MD-002、LAN-MD-003 均已通过对应 CI 关闭。T13 是契约增强，不是生产缺陷修复，也未修改 Android 生产代码。
- T16 已完成：新增 Android SQLite/Robolectric 测试 `ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline()`，覆盖 deadline=0 拒绝、开放窗口内 ACK 新增 target、重复 ACK 幂等、deadline 不延长及窗口过期后拒绝新 Peer。Push Run `46437440435` 8/8 成功；未修改生产代码。
- 之后再评估 TrackingService UDP 分片接收→SQLite→重组→Inbox→最终 ACK 的最小集成测试边界；不做大规模 TrackingService 重构。
- 真机验收仍暂停，除非用户明确重新授权。模型测试、Android 单元测试和 CI 不能代替真实设备网络验证。


## 2026-11-30：T14 有界首次发现窗口语义对齐（已验收）

- 生产链路：`TrackingService.persistPendingLanChat()` 调用 `LanChatStore.enqueueWithRecipientSnapshot()`；首次实际 UDP dispatch 调用 `beginOrReadDiscoveryWindow()`；认证 Peer route 通过 `markPeerRouteRegistryAdmitted()` 在同一 SQLite 事务内调用 `addDiscoveryPeerToOpenMessages()`。
- 已知 Peer 在消息创建时进入固定 target 集合；初始集合为空时，仅首次真实广播开始后、deadline 到期前验证成功的 Peer 可加入；排队阶段 deadline=0 不加入；窗口过期后 finalize 并拒绝迟到 Peer。已知 target 集合进入 pending 后不扩张。
- Python 模型新增 `begin_recipient_discovery_window()`、`admit_discovered_recipient()`，deadline 与固定集合一同持久化，Sender runtime 重建后保持。
- Android 新增 `verifiedPeersJoinOnlyTheStartedDiscoveryWindowAndWindowSurvivesReopen()`、`directKnownRecipientSnapshotDoesNotExpandWithLaterVerifiedPeers()` 两项 SQLite/Robolectric 测试。
- 提交 `12e4607a82581ace4d73a2c903b808692b1e08d2`；Push Run `46432572545` 与 PR Run `46432588638` 均 8/8 成功，Linux/Windows 三节点 57/57；Android `testDebugUnitTest`、`assembleDebug`、APK 标记和 Artifact 上传成功。
- PR Artifact：797,827 bytes，SHA-256 `447bae2240ddb2086797f8421ebca92138b42065051e3108b34d4f631fc4faae`。没有发现新生产缺陷；CI/Robolectric 不代表真机网络验收。


## 2026-11-30：T15 Peer 路由准入与发现窗口目标准入原子性（已验收）

- 新增 `verifiedPeerRouteAdmissionAndDiscoveryTargetJoinCommitAtomically()`：验证 `markPeerRouteRegistryAdmitted()` 在开放发现窗口中同时提交 `verified_route_admitted=1` 与目标 Peer 的 `lan_outbox_targets` 行。
- 新增 `failedDiscoveryTargetInsertRollsBackVerifiedPeerRouteAdmission()`：通过 SQLite trigger 注入 target INSERT 失败，验证 route admission 标记回滚、目标行不存在；移除 trigger 后重试，两者共同提交。
- 审查 ACK 准入：普通 `acknowledge()` 仅能更新既有目标，或在真实打开且未过期的 discovery window 内创建目标；`admitBroadcastFragmentAckTarget()` 仅接受首轮分片索引 0..7、有效窗口、有效端口并限制最多 64 个临时目标；`acknowledgeTargetFragment()` 只更新已存在的目标行，不会自行创建目标或 Peer 信任记录。已有测试覆盖未知目标、窗口关闭和 per-peer bitmap 隔离。
- 本批只修改 Android SQLite/Robolectric 测试，没有修改 Android 生产逻辑，也没有新增缺陷。
- 提交 `ed326b7b8ba7f760c2879eb606e51ffc9976c28a`；Push Run `46434952057`、PR Run `46434965796` 均 completed/success，8/8 Job 成功；Linux/Windows 三节点 57/57，Android `testDebugUnitTest`、`assembleDebug`、APK 标记与 Artifact 上传成功。
- PR Artifact：`app-diagnostic-and-slim-apks`，797,580 bytes；SHA-256 `736543574cede5fc3b6a2cfc8252f1856a309536bd5331306c34cbd412cbd3be`。
- 下一步 T16 聚焦普通消息 ACK 在开放发现窗口内的正向 admission，以及窗口 deadline 不被 ACK 延长。


## 2026-11-30：T16 普通消息 ACK 有界发现窗口准入（已验收）

- 新增 Android SQLite/Robolectric 测试 `ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline()`。
- 覆盖排队阶段 `deadline=0` 时未知 Peer ACK 不创建 target；首次真实 dispatch 打开窗口后，普通 ACK 可为该 Peer 创建已 ACK target；同一 Peer 重复 ACK 不产生重复 target；ACK 不改变原始 discovery deadline；窗口过期后未知 Peer ACK 被拒绝。
- 生产路径审查：`TrackingService.processAuthenticatedLanChatAck()` 在调用 `store.acknowledge()` 前，要求当前 ingress context 仍有效，并验证当前 path-scoped authenticated route 或受限的单 Listener persisted-send-endpoint fallback；未通过来源验证的 ACK 不进入持久化。Store 测试验证的是持久化准入边界，不单独代表 UDP/真机认证链路验收。
- 本批只增加一项必要 Android 持久化测试；未增加 Python 三节点场景，未修改 Android 生产代码；未发现新的 PRODUCTION_DEFECT、MODEL_DEFECT 或 TEST_DEFECT。
- 提交：`0bd146ef0f676effe059c1874840952ef06d462d`；Push Run `46437440435` completed/success，8/8 Job 成功，包含 Linux/Windows 三节点、完整 Python、Windows Socket Binding、Rescue2 参考模型双平台及 Android Build。
- 真机验收仍暂停；CI/Robolectric 不代表真实网络或设备级验收。


## 2026-11-30：T1—T16 回归收敛与下一阶段交接

- 当前分支：`feature/lan-p2p-v2-only`；阶段基线 HEAD：`3b557fcd04ae29377c2b832a1ee09c4cbcec6d95`。
- T16 已完成；不再扩展无明确风险依据的测试场景。普通消息 ACK 的 deadline=0、开放窗口正向准入、重复 ACK 幂等、deadline 不延长、窗口过期拒绝均由一项 Android SQLite/Robolectric 测试覆盖。
- T1—T16 针对性回归通过：Linux/Windows 三节点 57/57；完整 Python 606 项通过（含独立 Rescue2 参考模型，不等于 LAN P2P 测试数）；Android 单测与 APK 构建成功；Windows Socket Binding 成功。
- 文档提交 Run `46443766460` 8/8 Jobs 成功；APK Artifact 797,823 bytes。
- 缺陷台账当前登记：生产缺陷 2 项（均已修复并通过 SQLite/Robolectric 回归）、模型缺陷 3 项、测试缺陷 6 项、环境故障 1 项、未决观察 1 项。类别不得互相折算。
- 未决观察 LAN-OBS-001：Secondary Worker 没有显式 bounded join。当前代码先撤销 Owner、关闭 Socket、interrupt Worker，finally 进行身份受限清理；Service Destroy 对主 ingress Worker 有 bounded join，但 Secondary stop 路径未见等价 join。自动化未证明资源/状态不变量被破坏；真实 Android/OEM Socket/线程收尾证据缺失，因此维持 INCONCLUSIVE，不在本阶段擅自修改生产代码。
- 当前明确未验证：真实广播方向、热点/VPN/双路由设备矩阵、OS 强杀/断电、TrackingService UDP 分片端到端、设备 CPU/RSS/耗电和实际网络流量。
- 本阶段不启动真机验收。后续优先维护缺陷修复证据与测试边界；只有出现可复现生产不变量违例才进入生产修复批次。


## 2026-11-30：T1—T16 阶段证据追踪校正

- 统一区分代码测试基线与文档版本：T16 实现提交 `0bd146ef0f676effe059c1874840952ef06d462d` 是 T1—T16 回归所对应的代码基线；`950fe32ddf23f32cdb066aec9097f9c1a5cb4956` 是本次文档校正的父版本，不再混称为当前代码 HEAD。
- Peer 恢复冷却截止时间缺陷生产修复：`ed2c01d74e52c8cf2b2bc31e2e00064b4c4db6ce`；生产文件 `LanChatStore.java`；回归 `peerRecoveryCooldownDeadlineSurvivesStoreRestart`。
- Discovery 恢复全局冷却截止时间缺陷生产修复：`3c61885609c8ba7b94b9b24b8f810c98c395504c`；生产文件 `LanChatStore.java`；回归 `discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`。
- 上述两项修复均为生产代码变更，分别有 SQLite/Robolectric 回归；本次追踪校正仅修改文档，不改生产代码、测试代码或 CI workflow。
- Secondary Worker 仍标记 `INCONCLUSIVE`。后续若要定性，需补充真实 Android/OEM 阻塞 receive 退出、网络切换期间旧/新 Worker 隔离、Socket 端口释放重绑及 Service Destroy 时无 SQLite 越界访问的可复现证据；不因缺少显式 join 单独判定缺陷。


## 2026-12-01：R-08 目标级 ACK/dispatch 协调接入（L2 CI 已通过）

- 当前分支：`feature/lan-p2p-v2-only`。
- 当前验证 HEAD：`635148617660b14318c3abf0befa7f4265c130db`。
- 生产接线提交：`c419c0ee37a8f474759af50d193318788af993a0`；源码契约测试更新：`506a944fbae28d61e453c23c56e3a68293d6ea34`、`49c37735b38d72c49df7d79aaf579497b300f8a7`；协调器边界测试：`635148617660b14318c3abf0befa7f4265c130db`。
- 新增 `LanChatTargetDispatchCoordinator`，内部使用 `LanChatTargetDispatchGate`；锁 key 为 `(messageId, peerId)`，公平锁，活动引用归零即回收。
- 目标级最终 ACK 和 fragment ACK 写入，与每个目标单播/分片/完成探测/备用路径/ACK-driven continuation 共用同一协调门闩。每次只锁一个数据报；不同 Peer 可并行；不跨 Socket send 持有 SQLite transaction；保留原 Path Generation/Lease Gate。
- `LanChatStore.isTargetAcked()`、`isTargetFragmentAcked()` 对缺失/错误/不可读状态 fail closed；completion probe 只绕过 fragment bitmap 检查，仍受 final ACK 阻止。
- 新增 Java 协调器确定性并发测试，覆盖 ACK 等待当前数据报、阻止后续数据报、fragment ACK 局部跳过、completion probe、最终 ACK 阻止探测、状态读取失败关闭及不同目标并发。
- 完整 CI Run [46536308733](https://github.com/shua00/rebackmyphone3/actions/runs/46536308733)，8/8 Jobs success。Android `testDebugUnitTest`、Debug APK、`assembleRelease -PincludeDiagnostics=false` 均成功；诊断 Debug APK 与精简 Release APK 上传成功。Artifact 813,936 bytes，SHA-256 `2ec1f48957c9c8f0229af4dc6b07454b43ff34b74671979a7e2f6a8c7250c21a`。
- 中间 Python 源码契约失败是测试仍查找旧直接 Socket 调用形式；已更新为检查协调器生产 seam，最终完整 Run 全绿。未删除或跳过测试。
- 证据边界：当前达到 L2；协调器测试使用可控状态读接口，并非真实 TrackingService + DatagramSocket 网络注入。Store 新增 SQL 查询仍需 SQLite/Robolectric 直接测试。多 Android 真机验收继续暂停。
- 下一步：补充 Store fail-closed SQL 测试；覆盖多目标长消息 ACK 与分片窗口交错；继续审查空目标发现窗口的严格冻结语义。不要为测试引入全局锁、常驻线程或额外扫描。


## 2026-12-01：R-08 Store fail-closed 查询的 SQLite/Robolectric 回归完成

- 新增测试：`targetDispatchStateQueriesTrackFinalAndFragmentAcks`，验证 pending target、逐片 ACK bitmap 和 final ACK 后的读取语义。
- 新增测试：`targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows`，验证目标缺失、位图损坏、SQLite 表读取失败时均 fail closed。
- 提交：`c6ae8dc2a60fb7488ef1879c78f6d686d8c223c5`。
- CI Run [46537380201](https://github.com/shua00/rebackmyphone3/actions/runs/46537380201)，8/8 Jobs success；Android `testDebugUnitTest`、Debug APK、精简 Release APK 和上传全部成功。Artifact ID `15435535877`，813,921 bytes。
- 本轮 Store 查询边界达到 L2 SQLite/Robolectric 验证；不代表 TrackingService + DatagramSocket 端到端网络或真机验收。
- 下一步：多目标长消息 ACK/fragment window 交错验证；空目标发现窗口更强冻结语义仍需单独决策。真机验收继续暂停。


## 2026-12-01：R-08 多目标长消息 ACK 交错联合回归完成

- 新增 `perTargetCoordinatorKeepsLongMessageFragmentAcksIsolatedAcrossPeers`：同一 message ID 两个 Peer、每个目标 10 片；Peer A fragment ACK 等待 A 当前数据报时，Peer B 仍可并发发送；A 的 fragment ACK 只阻止 A 对应分片；A final ACK 阻止 A completion probe，但不阻止 B 继续发送。
- 测试使用真实 `LanChatStore` SQLite/Robolectric 与生产 `LanChatTargetDispatchCoordinator`，通过 CountDownLatch 固定交错顺序。
- 中间 Run `46538150170` 的失败是测试断言参数顺序错误；修正后最终 Run [46538201678](https://github.com/shua00/rebackmyphone3/actions/runs/46538201678) 8/8 Jobs success，Android 单测、Debug/精简 Release APK 和上传成功。
- 当前验证 HEAD：`02f8f013a8d4c3b402e8b3ce087b88ba0a1437fb`。Artifact ID `15435293681`，813,962 bytes。
- 证据边界：L2 SQLite/协调器并发测试通过；真实 TrackingService + DatagramSocket 网络注入、完整 8-fragment flight 的所有 ACK 排列、L4/L5 真机证据仍缺失。


## 2026-12-01：R-08 八片 flight 选择性重传回归完成

- 新增 `eightFragmentFlightInterleavesAcksAndSelectivelyResendsOnlyMissingParts`：首轮发送 0..7；在 flight 中 ACK 2、7；同窗口重试只允许剩余 6 片；全部 bitmap ACK 后允许 completion probe；final ACK 后禁止 completion probe。
- 使用真实 `LanChatStore` SQLite/Robolectric + 生产 `LanChatTargetDispatchCoordinator`，不是仅用 fake bitmap。
- CI Run [46538930829](https://github.com/shua00/rebackmyphone3/actions/runs/46538930829)，HEAD `6f54a4317756d304deba61912012fd8bbcc69bb7`，8/8 Jobs success；Android 单测、Debug/精简 Release APK 和 Artifact 上传成功。Artifact ID `15435587092`，813,853 bytes。
- 证据边界：L2 Store/coordinator 选择性重传语义通过；真实 UDP 丢包/乱序注入、TrackingService Socket 端到端和 L4/L5 真机证据仍缺失。


## 2026-12-01：生产目标 dispatcher + 真实 UDP loopback

- 新增 `LanChatTargetDatagramDispatcher`，把目标级 final ACK/fragment ACK 检查与单个数据报发送 callback 收敛为最薄生产 seam；ACK mutation 同样通过该 dispatcher 的 `runExclusive()`。
- `TrackingService.dispatchLanChatTargetPacket()` 已接入该生产 seam；sender callback 继续调用原 `sendLanUdpPacket(context, packet, kind)`，未改变 `LanChatDispatchContext`、`LanDispatchGate`、`LanPathLifecycle` 的所有权和语义。
- 新增真实 UDP loopback + SQLite/Robolectric 集成测试：A 数据报在目标门闩内等待时，A ACK 排队；B 可独立发送；A 数据报结束后 ACK 落账；A 后续数据报被拒绝；接收端只收到 A 首包与 B 首包。
- 测试 fixture 两次 CI 失败原因：先使用了不正确的 DB 文件名，后续又发现临时 UDP 端口不在 Store 的协议允许端口白名单中，未生成 target row；生产 fail-closed 行为正确。现已使用实际 DB 名 `lan_p2p_delivery.db`，路由 metadata 使用合法端口 8888，实际 loopback 接收 Socket 继续使用临时端口。
- 最终代码提交：`d40a7c6779921b98be6b9da0d55d3fda95353081`。
- CI Run [46543929483](https://github.com/shua00/rebackmyphone3/actions/runs/46543929483)，8/8 Jobs success；Debug 单测、Debug APK、精简 Release APK、变体标记及上传成功。Artifact 814,591 bytes，ID `15438231484`。
- 证据等级 L2：真实 loopback DatagramSocket + SQLite/Robolectric + 生产目标 dispatcher；没有实例化 TrackingService，也未走真实 `LanChatDispatchContext.dispatch()` / Path Gate / Path Lifecycle。真实网络与 L4/L5 真机证据仍缺失，R-08 保持 OPEN。
- 下一步：评估最薄的 `LanChatDispatchContext` / Path Gate 测试装配方式，尽量复用现有 `LanChatListenerRuntime` 与 Lease 机制，只有能提供新证据时才提取测试 seam；随后再做 UDP 丢包、乱序、Socket close 和 Path Generation 失效交错。避免大规模 Service 拆分。


## 2026-12-01：loopback 组合测试接入真实 Path Context / Path Gate

- 在 `LanChatTargetDatagramDispatcherTest` 中加入真实 `LanChatDispatchContext.dispatch()` / `LanDispatchGate`：通过 `LanChatListenerRuntime.Lease`、`LanPathVersion`、`LanPathResourceOwner`、`LanPathLifecycle` 建立有效路径授权。
- 测试的真实 DatagramSocket 数据报现在必须经过 Path Gate 授权后才能发出；同一时序继续覆盖 A 发送中 ACK 排队、B 独立目标发送、A ACK 落账后抑制后续数据报。
- 未调用完整 TrackingService 实例或其私有 `sendLanUdpPacket()` wrapper；生产 TrackingService 仍使用相同 `LanChatTargetDatagramDispatcher`，并将 sender callback 交给原 `sendLanUdpPacket()`。
- 代码提交：`db956549ceb1921f570621eeb668e9752278c8f7`。
- CI Run [46544902240](https://github.com/shua00/rebackmyphone3/actions/runs/46544902240)，8/8 Jobs success；Debug 单测、Debug/精简 Release APK、APK 标记和上传成功。Artifact 814,824 bytes，ID `15437912998`。
- 当前证据等级 L2，覆盖 SQLite + 生产目标 dispatcher + 真实 UDP loopback + Path Lease / Path Gate 授权。真实 TrackingService wrapper、物理 LAN、Wi-Fi/热点切换、UDP 丢包/乱序/Socket close 和 L4/L5 真机验收仍未完成。R-08 保持 OPEN。


## 2026-12-01：Path Datagram Sender 生产 helper 化

- 新增 `LanChatPathDatagramSender`：统一执行 `LanChatDispatchContext.dispatch()`、Path Gate / Lifecycle 授权、Socket 关闭复核和实际 UDP send。
- `TrackingService.sendLanUdpPacket()` 继续保留输入预检查、耗时统计和慢发送日志，数据报实际发送委托给 `lanChatPathDatagramSender.send(dispatchContext, packet)`。
- loopback 集成测试调用同一生产 Path Sender 类，不再复制 context.dispatch 逻辑；仍组合真实 SQLite、目标 dispatcher、真实 UDP Socket、Path Lease / Path Gate 和 ACK 屏障。
- Run [46545875291](https://github.com/shua00/rebackmyphone3/actions/runs/46545875291) 3 项 Python 源码契约失败，已将旧方法体断言更新为检查 Service → Path Sender 委托关系和 helper 内部 Path Gate/Socket send；A 首包回调也改为调用 Path Sender。
- 最终代码提交：`324ce9d95533271cadc70cde6841edd58d607e68`。
- CI Run [46546196901](https://github.com/shua00/rebackmyphone3/actions/runs/46546196901)，8/8 Jobs success；Android 单测、Debug/精简 Release APK、APK 标记和上传成功。Artifact 815,114 bytes，ID `15438663045`。
- 证据等级 L2：真实 UDP loopback + SQLite + 生产目标 dispatcher + 生产 Path Datagram Sender + Path Lease/Path Gate。仍未运行完整 TrackingService wrapper，也未验证物理 LAN、Wi-Fi/热点切换、丢包/乱序/Socket close。R-08 保持 OPEN。


## 2026-12-01：Path Lease revoke 后的真实 UDP 抑制测试

- 在 loopback 组合测试中增加 stale-context 交错：A/B 首包真实送达后，通过 `LanDispatchGate.withPathWrite()` 撤销 ResourceOwner 并移除 Listener Lease。
- 继续使用同一目标 dispatcher 和生产 `LanChatPathDatagramSender` 对仍 pending 的 Peer B 发包，sender 必须因 Context stale 抛出 `SocketException`；receiver 未收到第三个数据报。
- 代码提交：`ad59d0043aeaa9c2f009741c36952e11d2d519a7`。
- CI Run [46546941058](https://github.com/shua00/rebackmyphone3/actions/runs/46546941058)，8/8 Jobs success；Android 单测、Debug/精简 Release APK、变体标记与上传成功。Artifact 815,155 bytes，ID `15439595433`。
- 当前 L2 覆盖：目标 ACK gate、不同 Peer 并发、真实 UDP loopback、生产 Path Sender、Path Lease/Path Gate 授权和撤销后 stale-context 抑制。真实物理网络切换、Socket close、丢包/乱序和 L4/L5 真机仍未完成，R-08 保持 OPEN。

## 2026-12-01 R-08：Socket close / Path Generation replacement loopback

- [x] 新增 `socketClosedWhileTargetDispatchIsHeldFailsWithoutReportingSuccess`：目标级 dispatch 持锁期间关闭真实 loopback sender Socket，验证生产 `LanChatPathDatagramSender.send()` 抛出 `SocketException`，不报告成功、不产生接收数据报、不误改 ACK 状态。
- [x] 新增 `oldContextCannotBorrowReplacementLeaseAfterPathGenerationChanges`：通过真实 `LanDispatchGate.withPathWrite()` 撤销旧 ResourceOwner、移除旧 Lease、退休并重建同一逻辑 Path；验证 Generation 前进、旧 Context 仍 stale、旧 Context 无法借用新 Lease，而新 Context 可以完成 loopback UDP。
- [x] 两项测试复用 `LanChatTargetDatagramDispatcher`、`LanChatPathDatagramSender`、`LanChatDispatchContext`、`LanDispatchGate`、`LanPathLifecycle` 和真实 DatagramSocket；未改生产代码、未实例化整个 TrackingService、未引入新的授权抽象。
- [x] 测试编译修正：`withPathWrite()` 返回 void；断言改为既有 API。修正提交 `0fdd1c8b189db12c65424fc4f0d5e6096d94ddd4`。
- [x] CI Run [46549826826](https://github.com/shua00/rebackmyphone3/actions/runs/46549826826)：8/8 Jobs success；Android Build、APK variant labeling、Artifact upload 全部成功。Artifact `app-diagnostic-and-slim-apks`，ID `15441405319`，815,109 bytes，SHA-256 `78957a2a248f3a29c1ae97f41fff27fe8211d2eaaff860dc8b348768f34732fe`。
- 证据等级：L2（Android 单测/CI 中的真实 UDP loopback + 生产目标 dispatch 与 Path Sender + Path Lease/Generation/Lifecycle）。不等于真实 LAN/Wi-Fi/热点/VPN/OEM 网络验收，也不覆盖物理网络丢包/乱序。
- 未覆盖边界：完整 TrackingService 实例及真实服务销毁/网络回调时序尚未集成验证；不因本轮测试通过而关闭 R-08。真机验收继续暂停。


## 2026-12-01：Secondary Listener Destroy 生命周期测试与 CI 收敛

- 提交 `54b801c0cab5c2dd053de92d38961ede1193e150`：新增 `destroyRevokesAndStopsSecondaryListenerWorker`；只改 `TrackingServiceLifecycleTest.java`，生产代码零改动。
- 测试真实执行 Robolectric `TrackingService` Destroy 流程，验证 Secondary Owner revoke、Socket close、Runtime Instance/Lease remove、Worker interrupt 和退出。
- CI Run [46552854642](https://github.com/shua00/rebackmyphone3/actions/runs/46552854642)：8/8 Jobs success；`:app:testDebugUnitTest`、Debug APK、精简 Release APK 构建成功；Artifact `app-diagnostic-and-slim-apks`，ID `15442885277`，815,109 bytes。
- 只读审计：Secondary Worker 未被 join；但 Service Epoch/Owner 在 Executor shutdown 前撤销，已接受的 Executor 任务由 termination drain 等待，已检查的数据报 dispatch 对 late submission rejection 有处理。尚无证据认定 Store close race 为生产缺陷。
- 证据等级 L2；Worker 使用受控替身，不代表完整生产 receive loop。真实生产 receive loop 的无效数据报处理交错已覆盖；有效认证消息与 Store drain 仍待验证，R-06 保持 OPEN。真机验收继续暂停。


- 测试方法名准确性修正：`destroyRevokesAndStopsSecondaryListenerWorkerBeforeStoreDrain` → `destroyRevokesAndStopsSecondaryListenerWorker`（提交 `72e9ed0b74aedc6ddb7f2fed9c325b7f0507643f`）；仅改测试名，不改断言、生产代码或运行行为。CI Run [46555653201](https://github.com/shua00/rebackmyphone3/actions/runs/46555653201) 8/8 Jobs success；Android 单测、Debug/精简 Release 构建及上传成功，Artifact ID `15443426810`。


## 2026-12-01：真实 Secondary receive loop 的 Destroy 交错测试

- 提交 `39803b09546ee3fb0853f1bd271665a6f4ae6843`：新增包内可覆盖的 `handleSecondaryLanRealtimePacket(...)` 窄入口，默认委托原 handler；生产 Secondary receive loop 使用该入口。只做最薄测试注入，不重构 Service。
- 提交 `02bfdea26385c1f12af315fc9e7f3c48a0eb92ab`：更新两项 Python 静态契约，使其验证新入口及原 handler 委托关系；修复测试反射 helper 对父类字段的读取。
- 提交 `aa336b22f7dce528af4fc5935a4323d2c1de0fb0`：修正中断屏障通知时机。
- 新测试 `destroyStopsProductionSecondaryReceiveLoopDuringPacketProcessing`：真实启动生产 Secondary Listener、loopback UDP 8888 收包、在包处理入口建立屏障、执行真实 Service Destroy；验证 Owner revoke、Socket close、Lease/Instance remove、Worker interrupt；释放屏障后生产 receive loop 退出。
- 新确认边界：处理回调被人为阻塞时，Service Destroy 可以先返回而 Secondary Worker 仍存活；Worker 没有 join。释放屏障后 Worker 正常退出。
- CI Run [46557916573](https://github.com/shua00/rebackmyphone3/actions/runs/46557916573) success；Android `:app:testDebugUnitTest`、Debug APK、`includeDiagnostics=false` Release APK、Python、Windows Socket、双平台模拟器及 Rescue2 参考模型全部通过。Artifact ID `15444421479`，815,470 bytes。
- 证据等级 L2；loopback/CI 不能替代物理 LAN/Wi-Fi/热点/OEM 测试。测试数据报是无效帧，没有进入 Store 写入/ACK 分支；Store drain 与有效消息处理交错仍待验证，R-06 保持 OPEN。


## 2026-12-01 R-06：有效 authenticated message 的 Destroy / Store / Executor 交错补证

- 窄测试边界：`persistIncomingLanChat(senderId, messageId, body, displayName)` 改为包内可覆盖，默认实现仍直接执行原有 SQLite `storeIncoming()`；只为确定性控制持久化时序，不改变生产持久化策略或 `TrackingService` 架构。
- 已接受任务测试 `destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck`：通过真实生产 Secondary receive loop 收到有效认证 `chat.message`，任务进入 `lanChatIoExecutor` 后在 SQLite commit 前暂停；执行 Service Destroy 后释放任务，持久化成功。验证 Store 引用在 accepted IO task drain 期间仍有效，IO Executor 终止后才清空 Store 引用；旧 ingress Lease 已撤销，未发送 `chat.ack`。
- 晚到任务测试 `destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop`：真实 receive loop 已收到有效认证数据报，但处理入口被屏障暂停；Service Destroy 先 shutdown IO Executor，随后释放处理屏障，原生产 handler 的任务提交被拒绝，receive reservation 被清理，未发送成功 ACK，Worker 最终退出。
- 源码顺序复核：`onDestroy()` 先关闭 Service Epoch/撤销 Path Owner，再停止 ingress、shutdown 通信 Executor；`closeLanChatStoreAfterExecutors()` 等待相关 Executor terminated 后才清空 Store 引用并 `closeStore()`。普通消息 ACK 仅在 SQLite 持久化成功后尝试发送，且发送时重新校验 ingress context/Path Gate；销毁后的旧 Lease 无法授权 ACK。
- 结论：两类时序均有 L2 确定性测试证据；当前未发现已接受任务 Store use-after-close、晚到任务误入已 shutdown Executor 或 Destroy 后误发成功 ACK 的生产缺陷。Secondary Worker 仍无 bounded join，且可能在处理回调被阻塞时短暂晚于 Destroy 返回；这不等于线程泄漏，不据此预先增加阻塞等待。
- 提交：`d4de3dec92cdd1b6cdd0a9388d63f662407201b9`（有效消息 drain 测试与窄 seam）、`f27bba9a2a26fa516a691e8e81c550b93d31db81`（Python 静态契约首轮同步）、`5122bb1a9754c400411c8b7e013ee8331e563632`（静态契约修正与 seam 注释）、`b88d72030a8ae373f3b57c7d5efec79cb9ff31f0`（晚到有效认证包拒绝测试）。
- CI Run [46566357188](https://github.com/shua00/rebackmyphone3/actions/runs/46566357188)：8/8 Jobs success；Python 609 项、Windows Socket、双平台三节点模拟器、双平台 Rescue2 参考模型、Android `:app:testDebugUnitTest`、Debug APK、`includeDiagnostics=false` 精简 Release APK 与 Artifact upload 全部通过。Artifact ID `15447868131`，815,456 bytes，SHA-256 `cfb6ab597de766ec736c32937fbb670e0247c0d4e0689fd273b5ffad4045fb20`。
- 证据等级 L2；loopback/Robolectric/CI 不替代物理 LAN、Wi-Fi、热点、VPN、OEM 或真机资源验证。真机验收继续暂停。


## 2026-12-01：R-06 有效认证分片接收的 Destroy / Store / ACK 交错

- 提交 922fbe673778cd2b1ed833a92db6be5075c9a4f1 新增真实 Secondary receive loop 分片生命周期测试；首轮 CI 发现测试夹具使用随机 UDP 源端口，不符合生产分片入口仅接受 8888/8887/8889/8890 的校验。该失败属于测试夹具问题，不是生产缺陷。
- 提交 7ea9af0f417189e61e21360f75264c5f261c9593 将测试发送 Socket 固定到允许的 8887 端口；未改生产代码、协议或运行策略。
- destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck：通过真实生产 Secondary Listener 与 loopback UDP 发送多片有效认证 chat.fragment；逐片收到 chat.fragment.ack。最后一片到达后，生产 LanChatFragmentReceiveCoordinator 完成分片缓存/组装，并在 Inbox commit seam 暂停；执行 Service Destroy 后释放屏障，真实 LanChatStore.storeIncoming() 成功。
- 测试确认 Store 引用在已接受的 IO 任务完成前保持，IO Executor terminated 后才清空；fragment ACK 已在分片缓存持久化后发送，但 Service Epoch/Path Lease 撤销后没有发送最终 chat.ack。
- 最终 CI Run [46570411051](https://github.com/shua00/rebackmyphone3/actions/runs/46570411051) 8/8 Jobs success；Android 单测、Debug/精简 Release APK、Python、Windows Socket、双平台三节点模拟器、双平台 Rescue2 参考模型与 Artifact upload 全部通过。Artifact ID 15449692479，815,544 bytes，SHA-256 faf7a9136bbb09e2bb18308ce4c3b8ea568f6fa9c65fe8080aaa55dd310121f8。
- 源码审计：fragment receive 在 lanChatIoExecutor；入站 fragment ACK 与普通 final ACK 在 lanChatAckExecutor；ACK 位图提交后通过 lanChatFragmentSendExecutor 安排窗口推进；Peer HELLO/ACK 分别走 Peer/Control Executor。各 Executor 在 Destroy 时 shutdown，Store 等所有相关 Executor terminated 后才关闭。窗口推进再次检查 Service/Ingress 状态，拒绝或失效时保留持久化位图供后续恢复。
- 当前未发现生产 Store use-after-close、Destroy 后最终 ACK 越权或已关闭 Executor 的未捕获二次提交缺陷。未直接覆盖所有 ACK/Peer Executor 组合级联竞态，R-06 保持 OPEN；真机/OEM 验证继续暂停。


## 2026-12-01 R-06：Fragment ACK → Fragment Send Executor 的 Destroy 交错

- 生产代码增加包内窄边界 executeLanChatFragmentAdvance(Runnable)，默认仍直接调用 lanChatFragmentSendExecutor.execute(task)；不新增 Executor、线程或常驻资源。
- 新增 TrackingServiceLifecycleTest.destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap：真实生产 Secondary Listener 接收有效认证 chat.fragment.ack；ACK Executor 先完成 SQLite fragment_ack_bitmap 更新，再进入 Fragment Send Executor 提交边界。
- 测试在 execute 前设置屏障，执行真实 Service Destroy 关闭 Fragment Send Executor 后再释放；生产 Executor 确实抛出 RejectedExecutionException，scheduleLanChatFragmentWindowAdvance() 的 catch 清理 activeLanChatFragmentAdvances / pendingLanChatFragmentAdvances 合并键，已提交 ACK bitmap 不被回滚或改写。
- 该测试验证的是 ACK 持久化与续传提交之间的关闭竞态；不声称已验证下一个窗口在真实 LAN 上成功发送，也不声称跨 Service 重启恢复链已完成验收。
- Python 静态契约已调整为检查窄边界默认实现仍委托生产 Fragment Send Executor。中间 CI 曾发现静态契约仍假设调度方法内直接调用 Executor，以及测试中残留一处未导入的 assertEquals；均已修正，未涉及生产逻辑修复。
- 最终 CI Run [46573259712](https://github.com/shua00/rebackmyphone3/actions/runs/46573259712) 8/8 Jobs success；Android 单测、Debug APK、includeDiagnostics=false 精简 Release APK、Python 609 项、Windows Socket、双平台三节点模拟器、双平台 Rescue2 参考模型及 Artifact upload 全部通过。Artifact ID 15452006126，815,178 bytes，SHA-256 c583e5f552b4a13744e49b79fc88f731aae914989f32094133b2401caf2149a5。
- 当前结论：已确认 ACK 位图在续传任务被拒绝时保留，拒绝路径释放 coalescing key；未发现生产缺陷。R-06 保持 OPEN，下一步检查持久化位图的后续窗口恢复和 Peer/Control Executor 交错。


## 2026-12-01：R-06-A / R-06-B 剩余计划加速收敛（只读复核，无生产代码变更）

- R-06-A：确认 LanChatStorePersistenceTest.broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable 已对两个 Peer 的 fragment ACK bitmap 执行 SQLite close/reopen，并验证位图恢复值保持不变；因此不重复增加同类 Store 测试。
- 生产恢复路径追踪：Listener 成功绑定后安排 retryPendingLanChatMessages(true)；恢复任务读取持久化 Outbox 并调用统一 transmitLocalUdpMessage()；发送路径按目标重新加载 ACK bitmap，跳过已 ACK 片段，按原 8 片窗口选择性重发。
- 真实 UDP 续传闭环仍未被单个跨 Service 测试证明。advanceLanChatFragmentWindow() 对 loopback / 非 site-local 来源有明确拒绝条件；不为测试而放宽生产安全边界。当前证据由 SQLite close/reopen 测试、生产调用链审查及既有 UDP dispatch 测试分别组成，不能合并表述为跨 Service 真实网络验收。
- R-06-B：只读检查 peer.hello Peer Executor 与 peer.ack Control Executor。任务执行前后均复核原 ingress context；Peer route registry admission、持久化 admission 标记和 peer recovery retry 之间也有再次校验；销毁时 Service Epoch 先关闭，随后 Executor shutdown，Scheduler wrapper 会再次检查 serviceDestroyed。未发现已确认的销毁后路由提升、Store use-after-close 或销毁后补发缺陷。
- 决策：不增加 Peer/Control Executor 全组合排列测试、不增加新生产 seam、不增加 bounded join。当前自动化剩余计划收敛完成；OEM Worker 退出时延、真实 Wi-Fi/热点及跨 Service 真实 UDP 续传仍列为外部验证边界。
- 本轮为只读审计与文档归档，无生产代码变更；不触发 CI。R-06 风险项仍保留外部验证残余，不将 L2 证据升级为 L4/L5。


### 2026-12-01：R-08 收件人准入注释校正与测试缺口

- 复核确认 Peer route Registry admission 不会把新 Peer 加入开放 discovery window 的 Outbox target 集合；原有两处注释错误地声称会加入，已在 TrackingService / LanChatStore 中校正。
- 已有 Store 测试覆盖路由准入不创建 target、普通 ACK 在开放窗口内创建 target、窗口关闭后拒绝迟到 ACK，以及 fragment ACK 首轮受限准入。
- 本批没有新增 TrackingService 普通 chat.ack 正向 UDP 集成测试：当前 Secondary Listener 测试使用 loopback，而生产 Route Registry 拒绝 loopback 作为可信 Peer Route。不会为测试放宽该安全约束。
- 后续需在可绑定的 site-local 测试端点上补齐真实生产入口正向/窗口关闭拒绝测试。此项仍是 R-08 OPEN，不计作已完成。


## 2026-12-01 R-08：普通 chat.ack 生产接收路径缺陷修复与 CI

- 生产测试：`TrackingServiceLifecycleTest.ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow` 启动真实 `startSecondaryLanChatListener()`，使用 UDP 源端口 8887 向监听端口 8888 发送 HMAC 认证普通 `chat.ack`；数据报走生产 Secondary receive loop、`handleSecondaryLanRealtimePacket()`、认证分发、`lanChatAckExecutor` 和 `processAuthenticatedLanChatAck()`，最终检查 SQLite `lan_outbox_targets`。
- 正向断言：空收件人快照 + 已开启的发现窗口 + 有效 ACK → 只为该 message 创建一个 `acked` target；`verifiedChatPeers` 不增加该发送方，说明消息级准入没有污染全局可信路由。
- 负向断言：同一测试中的第二条消息先开启发现窗口、再将 deadline 置为过期；相同认证 ACK 不得创建 target。
- 首轮测试提交 `6448135a0a44ebb95e10266ebad27075afbd4771` 的 CI Run `46583729749` 与断言校正提交 `da439eb688987fbd03b7e894ccb66b61edf5986a` 的 CI Run `46583796602` 均在新测试的开放窗口正向断言处失败。两次失败定位到同一生产路径行为，不是测试编译或 UDP 端口夹具错误。
- 根因：普通 ACK 处理把开放发现窗口仅当作等待并行 `peer.ack` 建立 route 的 200ms grace 条件；grace 后即使窗口仍开放，仍无 route / persisted endpoint 就无条件拒绝，导致 Store 已实现的 message-scoped ACK 准入无法从真实生产入口到达。
- 生产修复提交 `f6e5b4c98a0b26742e2858c2806ce4d78efbb259`：grace 后若该 message 的 discovery window 仍有效，允许执行 `store.acknowledge(messageId, senderId)`；如果窗口已关闭则继续拒绝。只写消息级 target，不写 reusable Peer route，不延长窗口，不新增线程/Executor/轮询。
- 测试断言同时验证 `verifiedChatPeers` 不包含 ACK 发送方，避免将 listener Lease 存在误当成路由未提升的证据。
- 最终 CI Run [46584247215](https://github.com/shua00/rebackmyphone3/actions/runs/46584247215) 8/8 Jobs success；Android testDebugUnitTest / Debug APK / 精简 Release APK、Python、Windows Socket、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型和 Artifact upload 全通过。Artifact ID `15455763058`，815,755 bytes。
- 证据等级 L2：真实生产 Secondary UDP 接收循环 + authenticated protocol frame + ACK Executor + SQLite 持久化；loopback 不等于物理 LAN，R-08 仍 OPEN，真机验收继续暂停。


## 2026-12-01 R-08：固定收件人快照的生产入口负向验证

- 在 `ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow` 中新增第三种场景：`enqueueWithRecipientSnapshot()` 创建一个已知 Peer 的非空固定快照；快照之外的 Peer 通过真实 Secondary UDP Listener 发送 HMAC 认证 `chat.ack`。
- 断言：收到未知 Peer ACK 前后，`lan_outbox_targets` 始终只有原始固定 Peer，状态保持 pending。该场景走生产 authenticated packet handler 与 ACK Executor，不是 Store 直接调用。
- 与同一方法已有的空快照开放窗口正向准入、空快照过期窗口拒绝一起，覆盖三态准入契约：
  1. 非空已知收件人快照：固定目标集合，未知 Peer ACK 不扩张；
  2. 空快照 + 实际开启且仍开放的首次发现窗口：有效消息 ACK 可建立仅属于该消息的临时已 ACK target；
  3. 空快照 + 窗口已过期：迟到 ACK 不创建 target。
- 这与 `enqueueWithRecipientSnapshot()` 的生产状态机一致：插入已知 targets 后消息进入 pending；只有没有已知目标的空快照继续保持 discovery_pending 并可开启首次发现窗口。
- CI Run [46584899400](https://github.com/shua00/rebackmyphone3/actions/runs/46584899400) 8/8 Jobs success；Android testDebugUnitTest、Debug/精简 Release APK、Python、Windows Socket、双平台三节点模拟器、双平台 Rescue2 模型与 Artifact upload 全部通过。Artifact ID `15456921876`，815,850 bytes。
- 当前结论：R-08 的收件人冻结与空目标首次发现窗口契约已有 L2 生产 Secondary UDP 入口回归证据；多 Android 真实群聊与物理 LAN/Wi-Fi/热点/OEM 仍未验收，R-08 保持 OPEN。

## 2026-12-01：R-08 收件人准入与 flight identity 语义复核（docs-only）

- 基线核对：分支 feature/lan-p2p-v2-only 仍为 5c5ce52f28d5cee6b61a8ae5fd676d0c9e235ba0。
- 已复核普通 ACK、分片 ACK、发现窗口、固定快照和 route admission 的生产入口。普通 ACK 的 message-scoped admission 与 fragment ACK 的首个 8 片索引范围 admission 是两种不同规则。
- 发现并明确记录：admitBroadcastFragmentAckTarget() 未验证 ACK 对应的实际发送 flight；fragment index 0..7 不等于 first-flight identity。当前不能证明后续 retry 才发现的 Peer 一定被排除。
- 已把该语义差异写入生产追踪矩阵、风险图谱和 TODO；旧 T14/T15 路由准入历史条目保留为历史记录，不再作为当前实现描述。TrackingService 方法注释在当前 HEAD 仍有过时表述，暂不为纯文档批次改动 Java 文件，以免触发代码 CI；待下次相关代码修改时顺手修正。
- 本批只修改文档，不改生产代码、协议、测试或 CI 配置。R-08 保持 OPEN；R-09 不启动；真机验收继续暂停。


## 2026-12-07：TS-NET-01 Python 进程退出治理——chat.py 首个服务接入

- 专题记录：`docs/TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md`。本节是当前接续入口；完整 Stage 0 状态仍以六条审计线总控记录为准。
- 隔离仓库/分支：`shua00/rebackmyphone3test` / `test/ts-net-01-p0-ingress-lease-20261205`。生产分支 `feature/lan-p2p-v2-only` 未修改；本批只改隔离分支 Python `chat.py` 和测试/文档，没有改协议、DB schema、依赖或 CI workflow。
- 先前已通过的通用组件：`BoundedPacketDispatcher` 原子 admission/close、共享 deadline drain、结构化 shutdown report；`ProcessShutdownCoordinator` 的信号请求、单飞 shutdown、回调超预算报告。组件 CI Run [47778110625](https://github.com/shua00/rebackmyphone3test/actions/runs/47778110625) 成功，Python 主测试 647 项通过（1 项 skipped）。
- chat.py 接入：新增 `_run_service()`；SIGTERM handler 只设置请求 Event，Ctrl-C 进入相同清理流程；HTTP 用 0.5s timeout 的 `handle_request()` 循环；UDP Listener 用 0.5s receive timeout，进程退出时停止重试；Recovery Worker 保存线程句柄并支持 Event 唤醒退出；Dispatcher 先关闭 admission 并 drain，再撤销发送权限，最后关闭 HTTP/UDP 资源并做有界 join。
- 发送权限：网页 `/send` 与 `send_chat_v2` 通过共享准入锁与撤销动作串行化；Recovery Worker 的短消息重发和分片窗口推进也使用同一准入锁，避免 shutdown 已撤销后继续发起新恢复发送。已接受的 Dispatcher handler 在 drain 阶段完成；最终资源关闭后 UDP Socket 才关闭。
- 真实子进程验收：SIGTERM 与 KeyboardInterrupt（SIGINT）分别触发真实 `chat._run_service()`；验证进程以退出码 0 结束，并确认 HTTP TCP 端口和 UDP 监听端口在进程退出后重新可绑定。
- 最新代码提交：`d9c4dd4eafdd2c231c4c926c7c1ccc758021d0f3`（`fix(chat): gate recovery sends during process shutdown`）。最终 CI Run [47781137806](https://github.com/shua00/rebackmyphone3test/actions/runs/47781137806)：8 Jobs 中 7 success、Android build 按路径过滤 skipped；Python 主测试 647 项通过、1 项 skipped；Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型、Windows Socket Binding 均成功。
- CI 历史如实保留：首轮 Run `47779520445` 有 8 failures / 6 errors；第二轮 `47780169416` 仍有 6 failures；第三轮 `47780612728` 有 1 failure / 1 error。原因包括抽取函数测试命名空间未包含进程级状态、旧测试固定断言 sleep/while 源码形态、故障注入 SocketNamespace 缺少 timeout，以及测试屏障仍挂接旧 sleep；已分别调整兼容路径和测试注入 seam。后续 Run `47780798949` 与最终发送门控 Run `47781137806` 成功。失败历史未删除。
- 证据边界：这是隔离分支 Linux CI/子进程/loopback 级证据，不等于 Armbian systemd 现场停止预算实测，不等于 Termux/Windows 交互输入验证，也不等于真机 LAN 验收。Coordinator 的 callback 是同步契约；任意阻塞 callback 无法被 Python 安全强杀，报告只记录超预算。Listener/Recovery Worker join 各 1 秒，若仍存活会在 shutdown report 中报告，不能把有界 join 说成强制线程终止。
- 服务范围：只完成 chat.py 第一轮接入。rescue2.py、server2.py 尚未接入；三服务整体退出治理仍未完成。
- Stage 0 状态仍为 `IN_PROGRESS / NOT EXIT`。TS-NET-01 的 chat.py 子项 CI 通过，不构成 Stage 0 Exit。严格顺序继续保持：`Stage 0 Exit → Framework Design Freeze → Implementation`；在 Stage 0 Exit 与框架设计冻结完成前，不进入大规模实现。
- 下一批：在隔离分支按单服务批次推进 rescue2.py；先审计菜单输入阻塞、UDP Listener、日志接收 Listener、Recovery Worker 和发送入口，再实现统一退出流程及真实子进程测试。server2.py 保持后续单独批次。


## 2026-12-07 续：TS-NET-01 Python 进程退出治理——Rescue2 接入

- chat.py 首个服务子项此前已在隔离 CI 通过；本次继续完成 Rescue2，不触碰生产分支。
- Rescue2 新增统一 `_run_service()`，将主菜单、日志接收 HTTP、UDP Listener、Recovery Worker 纳入同一个 `ProcessShutdownCoordinator`。
- SIGTERM handler 请求 shutdown 并抛出 KeyboardInterrupt，以中断阻塞的菜单 `input()`；Ctrl-C 与正常选择 0 均汇入相同清理流程。启动流程也纳入 try/finally，避免信号落在启动等待阶段时绕过清理。
- HTTP log receiver 改为 0.5 秒 `handle_request()` 循环；UDP Listener 改为 0.5 秒 receive timeout；Recovery Worker 具有退出 Event、唤醒等待和线程句柄。
- `send_udp()`、`send_chat_v2()`、Outbox 恢复发送和分片窗口推进均纳入进程级发送准入锁；Dispatcher drain 后撤销发送权限，再关闭资源。
- 子进程验收：菜单正常返回、SIGTERM、SIGINT 三种退出路径；实际启动 log receiver、UDP Listener 与 Recovery Worker；检查退出码 0 及 TCP/UDP 端口释放。
- 中间失败如实记录：Run `47781928090` 失败（8 failures / 3 errors），Run `47782666559` 只剩 chat.py SIGINT 启动捕获边界失败；最终 Run [47783852835](https://github.com/shua00/rebackmyphone3test/actions/runs/47783852835) 成功。Python 主测试 648 项运行、1 项 skipped；chat/rescue2 子进程测试、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型、Windows Socket Binding 全部成功；Android Build 按路径过滤 skipped。
- 当前隔离分支最新代码 HEAD：`f47d7e4c4c5628d97f1bb9c7207054eec1b914ee`。专题完整记录见 `docs/TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md`。
- 剩余范围：Server2 尚未接入；Rescue2 的 ThreadingHTTPServer daemon request handler 尚未做上传事务 drain 验收；Termux/Windows 交互终端与 Armbian systemd 实际停止预算仍未实测。
- Stage 0 仍为 `IN_PROGRESS / NOT EXIT`。chat.py + Rescue2 的 Python 子项 CI 通过，不代表六条 Stage 0 审计线整体退出。顺序必须保持 `Stage 0 Exit → Framework Design Freeze → Implementation`。
- 下一批只处理 Server2：先完成 TCP accept、health listener、UDP listener、offline detector、cmd cleaner、ThreadPoolExecutor worker 和发送入口的退出审计，再进行单服务接入；不得把 `executor.shutdown(wait=False)` 视为线程退出证明。


## 2026-12-07 续：TS-NET-01 Python 进程退出治理——Server2 接入完成

- 本批继续在隔离仓库 `shua00/rebackmyphone3test`、分支 `test/ts-net-01-p0-ingress-lease-20261205` 推进；生产分支 `feature/lan-p2p-v2-only` 运行时代码保持只读。
- Server2 的 `start_server()` 现在先绑定主 TCP 端口，再创建 Executor 和 health / UDP / offline detector / cmd cleaner 后台线程，消除旧版“后台线程先启动、主端口 bind 失败后遗留线程”的启动顺序缺陷。
- 主 TCP / health TCP / UDP Listener 使用可中断 timeout；offline detector 300 秒、cmd cleaner 3600 秒周期改为 Event.wait；Recovery Worker 具有线程句柄、可中断等待，UDP Socket 保留到 Dispatcher drain 后才关闭。
- 统一 Coordinator 退出顺序：停止新接收 → Dispatcher close admission → drain 已接受 packet handlers → revoke sends → 关闭活动 HTTP sockets、监听 Socket 与 Executor 资源，并汇总 Future / worker / socket 关闭状态。
- HTTP Executor 关闭时先关闭活动连接、取消未开始 Future、等待最多 2 秒；只有 Future 全部完成才调用 `shutdown(wait=True)`。如果仍有 pending Future 或 alive worker，报告真实残留，不宣称强制停止。
- Server2 的主动发现、Outbox chat、UDP 控制广播、Recovery Worker 短消息重发和分片窗口推进都经过进程级发送门控；已准入 Dispatcher handler 可在 drain 阶段完成 ACK/Fragment 响应。
- 真实子进程测试覆盖：SIGTERM 时有一个真实 HTTP Executor handler 阻塞在 Socket recv，关闭活动连接后 handler finally 执行；主 TCP、health TCP、UDP 端口均释放；shutdown report 检查 Future、Executor workers、后台线程和活动连接均无残留。
- 启动回滚测试：预先占用主 TCP 端口后启动 Server2，确认没有启动 health / UDP / offline detector / cmd cleaner 线程，health 与 UDP 端口仍可绑定。
- CI Run [47801533284](https://github.com/shua00/rebackmyphone3test/actions/runs/47801533284) 第一次尝试失败，Python 650 tests 中只有一个 chat.py 子进程用例遇到临时 HTTP 端口冲突（Errno 98）；Server2 验收测试通过。仅重跑失败 job 后 attempt 2 全绿：Python、Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型全部 success；Android Build 按路径过滤 skipped。
- 当前隔离分支最新 HEAD：`2757688ad3d52df55fa912f688c0a8756cbab69d`。完整审计记录见 `docs/TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md`。
- 剩余风险：Rescue2 HTTP daemon request handler 未证明上传事务级 drain；Server2 Executor 在 2 秒等待后仍有任务时只报告残留，Python 无法安全强杀任意线程；SQLite schema 初始化长锁、HTTP 慢上传、UDP Fragment/ACK 高压并发停止仍未覆盖；Armbian systemd StopTimeout 10 秒、Termux/Windows 交互终端及物理 LAN/OEM 场景尚未实测。
- Python 三服务进程退出治理子项已通过隔离 CI，但 Stage 0 仍为 `IN_PROGRESS / NOT EXIT`。TS-NET-01 的整体审计线与其他五条审计线仍须按各自 Exit 条件核验。顺序严格保持：`Stage 0 Exit → Framework Design Freeze → Implementation`。
- 下一步回到 Stage 0 总控审计，核对六条审计线剩余证据与 Exit 条件；本专题不提前启动大规模实现或框架冻结。


## 2026-12-08 进度核对与 WINDOW deadline 联合 Store 验证

- 重新读取隔离仓库分支实际 HEAD：`33401fbc38cd54c4de81e053441de2103f25fbde`；相比旧进度记录的 `1294327` 已前进 16 个提交。随后本轮新增 Store 测试提交 `72f4c66e7e14496a5b66cedfb9fec1dcf25bd4a1`，为当前分支最新 HEAD。
- 三服务退出治理的真实子进程接入均已完成：chat.py、rescue2.py、server2.py。Server2 代码提交 `2757688ad3d52df55fa912f688c0a8756cbab69d` 的 Run `47801533284` attempt 2 成功；Android Build 按路径过滤跳过。不得再沿用本文件更早章节中“Rescue2/Server2 尚未接入”的历史状态作为当前结论。
- Android marker transaction 与 Listener revoke 的真实 SQLite writer-lock 测试：代码 SHA `22f70e09b3b04a73a2670016bc0b9ce6f1c6917b`，Run `47834069267` 全部适用 jobs 成功，Android Build 实际执行。
- 本轮新增 `LanChatStorePersistenceTest.lateCompatibilityCandidateCannotExpandExpiredDiscoveryWindow`：在仍开放的 discovery_pending 窗口内允许已有目标集合增加一个 Peer；过期后对 `setTargets()` 提交第三个 Peer，验证它是幂等 no-op、目标集合不扩张、绝对 deadline 不被延长。测试直接验证 Store transaction gate；不是从 compatibility cache 到 UDP handler 的同一端到端测试。
- 本轮提交 `72f4c66e7e14496a5b66cedfb9fec1dcf25bd4a1`，Run [47916893507](https://github.com/shua00/rebackmyphone3test/actions/runs/47916893507) 精确匹配且 8/8 Jobs success；Android testDebugUnitTest、Debug/Release APK 成功；Python 650 tests / 1 skipped；双平台三节点模拟器、Rescue2参考模型、Windows Socket Binding 成功。提交后约3分钟首次检查、约第4分钟复查，最终成功。
- 文档状态校正：本文件早期章节存在服务接入状态的历史描述，以上述日期和实际 HEAD 为当前状态；Python 三服务退出子项 `ISOLATED_VERIFIED`，不代表 TS-NET-01 整体或 Stage 0 Exit。
- 当前 Stage 0 仍为 `IN_PROGRESS / DRAFT / NOT EXIT`。TS-LC-01、TS-DB-01、TS-RES-01、TS-NET-01、TS-DATA-02、TS-NET-02 必须分别满足 Exit 条件；不得用三服务 shutdown 或本轮 Store 测试代替总控退出审查。
- 下一步继续 TS-NET-01 ACK Receipt / Fragment ingress 的未关闭边界，并同步梳理其他五条审计线的剩余证据。生产运行时代码仍只读。严格顺序：`Stage 0 Exit → Framework Design Freeze → Implementation`。


## 2026-12-08 TS-NET-01 Fragment continuation 发送竞态证据边界

- 复核现有 `TrackingServiceLifecycleTest`：已覆盖 Destroy 后接受中的 Fragment 持久化完成、最终 Chat ACK suppression，以及 ACK bitmap 持久化后 executor 关闭拒绝尚未提交的 continuation。
- 尚未覆盖 continuation 已通过初始 context 检查、正在读取 Outbox/target/bitmap 时发生 Listener revoke，随后旧 Socket 实际发送计数为零的 TOCTOU 竞态。
- 源码发送路径最终由 `LanChatPathDatagramSender` 经 `LanDispatchGate` 重新授权；这是重要安全边界，但源码审计不替代动态竞态测试。
- 当前测试注入限制：Service 的 sender 为 final 字段，`LanChatStore` 为 final 类；没有可直接在 continuation 的 `loadPending()` 边界插入确定性 latch 的现成 seam。本轮不修改生产代码、不添加弱测试。
- 详细核查及后续验证要求见 `docs/TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md` §10。
- 本项仍未关闭；不得将 Destroy 场景外推为同路径 Socket 替换或跨 Generation 替换已通过。Stage 0 仍 `IN_PROGRESS / DRAFT / NOT EXIT`。


## 2026-12-08 Path Owner revoke / final UDP sender gate 动态验证

- 新增 `TrackingServiceLifecycleTest.pathOwnerRevocationWhileFinalSenderWaitsOnPathGateSuppressesUdpSend`：真实 Service secondary Listener/Socket/Lease/DispatchContext，发送线程在 Path read gate 等待时撤销对应 Resource Owner，释放 gate 后生产 sender 返回拒绝，loopback receiver 收到 0 个 UDP datagram。
- 代码 SHA：`cfa3723ff27ede1e51ff08c4c555bc5bef5ae89a`；CI Run [47924159684](https://github.com/shua00/rebackmyphone3test/actions/runs/47924159684) 8/8 Jobs success；Android unit tests、Debug/Release APK success；Python 650 / 1 skipped；Windows Socket Binding、Linux/Windows simulator、Linux/Windows Rescue2 reference model success。
- 本测试补足最终 sender gate 对已撤销 Resource Owner 的实际 UDP 零发送动态证据；不等同于 `advanceLanChatFragmentWindow()` 在 Store 读取期间被撤销的端到端 TOCTOU 测试，也不关闭同路径 Socket 替换、跨 Generation 替换。
- 详细边界见 `docs/TS_NET_01_PYTHON_PROCESS_SHUTDOWN_AUDIT.md` §10–11。Stage 0 仍 `IN_PROGRESS / DRAFT / NOT EXIT`。


## 2026-12-08 TS-NET-01 Fragment continuation 撤销后旧 Socket 零发送动态验证

- 本批在隔离分支新增 TrackingServiceLifecycleTest.fragmentContinuationBlockedAtFinalDispatchGateCannotSendAfterLeaseRevocation，覆盖之前缺失的 continuation 真实执行体竞态：不是只在 executor 提交前 Destroy，也不是只直接测试 isCurrent()。
- 测试创建真实 TrackingService secondary Listener、Socket、Runtime Lease、Resource Owner 和 LanChatDispatchContext；真实 LanChatStore 持久化 Fragment ACK bitmap，并由生产 processAuthenticatedLanChatFragmentAck() 触发 continuation。测试在 Path Write gate 内触发 ACK processor，等待 continuation 完成 Store 读取并阻塞于生产 LanDispatchGate.dispatch() / LanChatPathDatagramSender.send() 的最终 Path read gate。
- 确认 continuation 已抵达最终发送门控后，撤销精确 Resource Owner 并移除旧 Lease，再释放 Path Write gate。旧 Socket 保持打开；断言 continuation 收敛完成，UDP loopback receiver 实际收到 0 个 Fragment 数据报。
- 夹具使用 site-local IPv4 地址，消息 2701 bytes（10 个 Fragment），以 index 7 ACK 形成首个窗口边界，使 continuation 确实进入 Fragment window 发送路径；此前 127.0.0.1 夹具未满足 continuation 的 site-local 来源检查，未抵达最终 gate，已纠正。
- 测试通过反射直接调用生产 processAuthenticatedLanChatFragmentAck()，把 HMAC/外层 packet decode 留在既有 authenticated ingress 测试覆盖范围；因此本测试证明“已通过认证 ACK processor 的 continuation → Store → final sender gate → UDP Socket”竞态，不声称单个测试同时覆盖 HMAC 解码与全部网络接收循环。
- 最终代码 SHA：0fc925052d9453de9e2514ef855e3412878734e2；CI Run [47955769174](https://github.com/shua00/rebackmyphone3test/actions/runs/47955769174) 精确匹配、8/8 Jobs success；Android testDebugUnitTest、Debug/Release APK、Python、Windows Socket Binding、Linux/Windows 三节点模拟器及 Rescue2 参考模型均通过。
- 同批此前新增的同路径 Socket 替换与跨 Generation 替换 UDP 零发送/新 Lease 正常发送测试，代码 SHA 61caa3cbee3a18ad3cdfced67e8f5ee9440a9e85，Run [47948420955](https://github.com/shua00/rebackmyphone3test/actions/runs/47948420955) 8/8 Jobs success。
- 测试构造迭代中的失败已定位为测试问题：错误继承 final Store、误用 void gate API、字符转义、loopback 地址不满足 continuation 前置条件及 ACK bitmap 等待索引不一致；最终提交均已修正，最终 CI 全绿。生产运行时代码、协议、SQLite schema、依赖和 CI workflow 均未修改。
- 当前结论：Fragment continuation 已通过初始 context 检查并完成 Store 读取后，若在最终发送 gate 等待期间撤销 Owner/Lease，旧 Socket 实际发送 0 个数据报，子项 ISOLATED_VERIFIED。这不关闭 TS-NET-01 整体，也不代表真实 Android OEM/物理 LAN 已验收；Stage 0 仍 IN_PROGRESS / DRAFT / NOT EXIT。
- 下一步继续核对 ACK Receipt 与最终 Chat ACK 权限分离、跨路径/多 Listener 组合及其余 Stage 0 审计线；Stage 0 Exit 后先 Framework Design Freeze，再 Implementation。


## 2026-12-08：ACK Receipt 消息级持久化与旧 Listener 发送权分离

- 复核生产 AckIngressReceipt：匹配 messageId、peerId、ackType、fragmentIndex、Socket、Path Fingerprint、Listener Generation、Resource Lease ID、endpoint 和 RouteBinding；它只为已接受的消息级 ACK mutation 提供有限凭证，不授权 peer-wide route promotion 或旧 Socket UDP send。
- 既有 TrackingServicePeerChallengeHandlerTest.authenticatedAcksQueuedBeforeSamePathRebindPersistWithoutOldSocketAuthority 使用真实 HMAC Fragment ACK / chat.ack 与生产 packet handler：两类 ACK 入队后撤销旧 Owner/Lease，再注册同路径替代 Listener；释放 ACK executor 后 Fragment bitmap 与 final target ACK 均成功持久化，旧 CountingDatagramSocket.sendCalls=0，replacement Context 仍 current；另有新 Context 正向控制。
- TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck 独立证明已接受 Fragment 持久化可 drain 完成，而 Service Epoch/ingress Lease 撤销后最终 chat.ack 被抑制。
- 上述测试与 Fragment continuation final sender gate 竞态测试均在 SHA 0fc925052d9453de9e2514ef855e3412878734e2 的 Run [47955769174](https://github.com/shua00/rebackmyphone3test/actions/runs/47955769174) 中通过；8/8 Jobs success。
- 结论：ACK Receipt 的持久化权限与旧 Listener 的发送权限严格分离；该项 ISOLATED_VERIFIED。生产运行时代码未修改，TS-NET-01 与 Stage 0 仍 IN_PROGRESS / DRAFT / NOT EXIT。

## 2026-12-08：TS-NET-01 Python shutdown P4-15 服务级故障注入（隔离候选）

- 本节记录测试仓库隔离分支 `test/ts-net-01-p0-ingress-lease-20261205` 的 P4-15 候选；不代表生产当前状态或同步授权。
- 候选代码/测试 SHA：`0cc3a8951d6abd58f8eb9d51e7f9a4f1cbce6df1`；CI Run [48027387023](https://github.com/shua00/rebackmyphone3test/actions/runs/48027387023) 精确匹配，7 Jobs success，Android Build skipped，Python 659 tests / 1 skipped。
- 新增动态覆盖：Rescue2 双 SIGTERM 在 Dispatcher drain 中发生；chat/Rescue2 活动 HTTP handler + 真实 Recovery Worker 的 SIGTERM；Server2 health/UDP bind 冲突；Server2 SQLite EXCLUSIVE writer lock；Dispatcher drain timeout 后真实 UDP Socket 关闭。
- 隔离修正：Rescue2 SIGTERM one-shot interrupt；活动 HTTP request thread 非 daemon 且 server_close 等待；chat/Rescue2/Server2 shutdown report 反映 join 后仍存活的线程/连接/Future 并置位 timed_out。
- **未完成边界：** Listener rebind 与已排队旧 Socket task 的 generation/所有权交接仍未验证；Armbian systemd StopTimeout 未实测；长时间不结束的 HTTP/SQLite 调用是否满足固定总退出预算仍未证明。
- 生产 `chat.py` / `rescue2.py` / `server2.py` Blob 与测试候选不同，生产未同步。该子项为 `ISOLATED_VERIFIED_WITH_FOLLOWUP_OPEN`，不构成 TS-NET-01 或 Stage 0 Exit。


## 2026-12-08：R-08 WINDOW 单策略决策与实现差距校准

- 本节覆盖 2026-12-01“flight identity 语义复核”中把 FIRST_FLIGHT 当作待决选项的历史建议：产品策略现已选择 WINDOW 单策略，不实现 FIRST_FLIGHT，不新增 flight ID/nonce。旧分析作为历史证据保留，不再作为当前产品待决项。
- 每条消息创建时读取可配置窗口时长，固定配置值并持久化绝对 deadline；配置变更不影响已创建消息。窗口关闭只禁止新增 Peer，不停止已准入目标的 ACK、重试与恢复。
- 默认时长候选 2/5/10 秒尚未定稿。当前生产 Android 与 Python 仍固定 10 秒，并在首次实际发现发送时写入 deadline；这与创建时快照契约不一致，尚未实现。
- 这条记录只校准设计决策和实现缺口，不修改 runtime/protocol/schema/tests，也不改变当前优先级：P4-19 关闭后先完成 Python Listener 服务级 Harness 后续复现与边界报告，再按治理顺序重新安排 R-08 实施。R-08 仍 OPEN，Stage 0 仍 IN_PROGRESS / NOT PASSED / NOT EXIT。