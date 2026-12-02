# LAN P2P 网络模拟器阶段复盘（T1—T16）

> 日期：2026-11-30  
> 仓库：`shua00/rebackmyphone3`  
> 分支：`feature/lan-p2p-v2-only`  
> 代码测试基线：T16 实现提交 `0bd146ef0f676effe059c1874840952ef06d462d`；本次文档校正的父版本：`950fe32ddf23f32cdb066aec9097f9c1a5cb4956`。两者分别标识代码验证对象与文档版本，避免混用。  
> 性质：自动化仿真与生产代码追踪阶段总结；不是设备验收报告。

## 1. 阶段结论

T1—T16 已完成一轮有明确风险目标的仿真与 Android 生产适配验证。当前没有证据支持继续增加普通拓扑或 ACK 场景；下一步应维护缺陷追踪、验证生产修复证据，并把未覆盖风险留给未来明确授权的设备验收。

本阶段不是 LAN P2P 产品最终完成声明，也不代表真实 Android 网络验收完成。

## 2. 覆盖成果

| 风险主题 | 已建立的验证资产 | 证据层级 |
|---|---|---|
| 拓扑与方向性发现 | 三节点模型、方向 ACL、热点/双路径可达性注入 | Python 确定性模型 |
| 路径和 Listener 生命周期 | Path Identity/Generation、Owner、Lease、Gate、角色交接与迟到 Worker | Android Java/Robolectric + 模型 |
| 消息可靠性 | Outbox、逐目标 ACK、重试恢复、幂等与收件人快照 | Python 模型 + Android SQLite |
| 分片可靠性 | 分片编码/重组、分片 ACK、接收端 SQLite session、恢复和清理 | Python 模型 + Android 原语/SQLite |
| 有界发现窗口 | deadline=0、真实 dispatch 启动、迟到 Peer 拒绝 | Python 模型 + Android SQLite |
| 准入原子性 | Peer route admission 与 discovery target 同事务提交/回滚 | Android SQLite 故障注入 |
| 普通 ACK 准入 | 开放窗口正向创建 target、重复 ACK 幂等、deadline 不延长、过期拒绝 | Android SQLite/Robolectric |

## 3. T1—T16 最终回归证据

- LAN P2P 三节点专项：Linux 57/57，Windows 57/57。
- 完整 Python CI：606 项通过；包含多个独立测试集合（含 Rescue2 参考模型），不可将 606 全部计为 LAN P2P。
- Android：`testDebugUnitTest`、`assembleDebug` 成功。
- Windows Socket Binding：成功。
- T16 Push Run：`46437440435`，8/8 Jobs 成功。
- 阶段文档提交 Run：`46443766460`，8/8 Jobs 成功。
- 最新 Artifact：`app-diagnostic-and-slim-apks`，797,823 bytes。

CI 只证明当前提交所运行的自动化任务成功，不证明真实网络、OEM 行为、耗电或现场可用性。

## 4. 缺陷分类与生产修复

| 类别 | 登记数 | 当前结论 |
|---|---:|---|
| PRODUCTION_DEFECT | 2 | 两项恢复冷却截止时间查询缺陷均已修复，并有 SQLite/Robolectric 回归 |
| MODEL_DEFECT | 3 | 模型路径身份与多目标状态聚合问题已修正 |
| TEST_DEFECT | 6 | 测试前置条件、API 使用、资源构造等问题已修正 |
| ENVIRONMENT_FAILURE | 1 | Maven Central HTTP 429，重试恢复 |
| INCONCLUSIVE | 1 | Secondary Worker 缺少显式 bounded join，证据不足以定性 |

两项生产缺陷：
1. Peer 恢复后因 attempt counter 清零而无法查询冷却截止时间；生产修复提交 `ed2c01d74e52c8cf2b2bc31e2e00064b4c4db6ce`，回归 `peerRecoveryCooldownDeadlineSurvivesStoreRestart`。
2. Discovery 恢复后因 retry counter 清零而无法查询全局冷却截止时间；生产修复提交 `3c61885609c8ba7b94b9b24b8f810c98c395504c`，回归 `discoveryRecoveryCooldownDeadlineSurvivesStoreRestart`。

两项修复均有 Store 重建后的 SQLite/Robolectric 回归。缺陷分类与证据详见 `LAN_P2P_SIMULATION_DEFECT_LEDGER.md`。模型和测试问题不计入生产缺陷。

## 5. 未决风险：Secondary Worker bounded join

当前 Secondary stop 顺序为撤销 Owner、关闭 Socket、interrupt Worker、按 Instance 身份 compare-and-remove；Worker finally 异步收尾。Service Destroy 对主 ingress Worker 有 bounded join，但 Secondary stop 路径未见等价显式 join。

现有自动化没有证明 Secondary Worker 会绕过关闭 Gate、复活 Owner、删除替代 Instance 或导致 SQLite 提前关闭。仍缺少真实 Android/OEM 环境下阻塞 receive 退出、正在处理数据报时收尾、Network 绑定变化和 Socket 端口重绑证据。

因此保持 `INCONCLUSIVE`，不在缺少复现证据时为了形式一致而加入 join 或修改生产生命周期。

## 6. 重要未覆盖边界

1. Android Wi-Fi 驱动、AP 客户端隔离、路由器固件和 OEM 广播接收方向。
2. VpnService/V2RayNG 应用分流、系统路由表、Network.bindSocket 和端口占用。
3. Android OS 强杀、设备重启、断电、多进程竞争；模型重建和 SQLite close/reopen 不等价于这些故障。
4. TrackingService 真实 DatagramSocket/Network/Executor 端到端分片链路。
5. Android 设备 CPU、RSS、耗电、真实 LAN 字节和广播包数量。
6. ZTE、Note8、R4X 在热点、双路由、VPN 和路径切换下的设备矩阵。

这些项目不由当前 CI 绿灯覆盖。真机验收仍暂停，需用户另行明确授权。

## 7. 本阶段形成的可复用方法

- 先冻结风险与不变量，再设计场景；不以测试数量为目标。
- 使用 Python 确定性参考模型覆盖拓扑、方向、消息状态和故障注入。
- 对关键持久化和生命周期语义，直接针对 Android 生产类做 Robolectric/SQLite 测试，不能用模型通过替代生产证据。
- 用 SQLite trigger、运行时重建、重复事件和时间边界做可重复故障注入。
- 每个问题先分类为生产、模型、测试或环境问题；记录根因、修复提交、回归用例和 CI。
- 将“已自动化证明”“代码级证据”“真实设备待验证”分开陈述。
- 只在发现可复现的新不变量违例时增加测试或修改生产代码；修复后回归已有基线。
- CI 成本按 Runner 工作流、Artifact 和测试分阶段数据记录；缺失的 CPU/RSS/电量/网络指标明确标为不可得。

## 8. 下一阶段建议

1. 维护两项已修复生产缺陷的根因—修复—回归链路，避免后续重构回归。
2. 保留 Secondary Worker 为唯一未决生命周期观察项；等待明确的设备验收授权与可复现证据。
3. 不扩展常规测试场景，不重构 TrackingService 仅为制造测试入口。
4. 若未来修改相关生产路径，先添加针对性回归，再执行 Linux/Windows/Android 完整 CI。
5. 真机验收另立批次，逐设备、逐网络拓扑记录原始日志和 Message ID/ACK 证据。

## 9. 相关权威文档

- `LAN_P2P_V2_IMPLEMENTATION_PROGRESS.md`：实施总路线与交接。
- `LAN_P2P_SIMULATION_DEFECT_LEDGER.md`：缺陷分类、修复和证据。
- `LAN_P2P_SIMULATOR_PRODUCTION_TRACEABILITY.md`：仿真—生产—真机追踪矩阵。
- `LAN_P2P_THREE_NODE_SIMULATION.md`：三节点模型与场景。
- `LAN_P2P_CI_RESOURCE_BASELINE_2026-11-30.md`：CI 与资源观测边界。
- `LAN_P2P_REAL_DEVICE_ACCEPTANCE_PLAN.md`：未来经授权后的设备验收计划。
