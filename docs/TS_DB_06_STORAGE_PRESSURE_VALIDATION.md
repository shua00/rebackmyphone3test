# TS-DB-06 长期运行与 SQLite 存储压力验证记录

> 历史验证记录（2026-12-02）：自动化验证通过（Robolectric/CI）；真实 Android 设备长期运行与性能验收未执行。本文末尾“下一步”仅表示该次验证后提出的建议；DB-07 当前范围/状态以生产仓库同名策略文档和生产治理总控为准。  
> 验证分支：`test/ts-db-06-storage-pressure`  
> 最终提交：`e17ba9a649ceef7260e8be10a9e277fbbd5a1c9b`  
> CI： [Run 46833148923](https://github.com/shua00/rebackmyphone3test/actions/runs/46833148923)

## 1. 目标与边界

本批验证 TrackingService 所使用 LAN Chat SQLite 数据在规模增长、显式清理、重启恢复和 Fragment 缓存边界下的行为。测试只在隔离测试仓库执行，没有修改生产仓库代码、测试或文档，也没有改变生产数据库清理策略。

新增测试文件：`app/src/test/java/com/example/devicefinder/LanChatStoreLongRunPressureTest.java`，共 4 个测试：

1. Outbox 600 条 delivered 历史 + 1 条 Pending，检查摘要查询、显式终态清理、Pending 与 target 保留。
2. Inbox 800 条历史，检查 displayed 投影、重复 ID 同内容幂等/异内容拒绝、关闭重开后的去重与投影恢复。
3. Peer 300 条记录，重复 upsert 同一 Peer 后检查行数不增加。
4. Fragment 会话上限、超限拒绝和过期后惰性清理；测试夹具由生产协议编码器生成多片有效载荷。

## 2. CI 验证结果

- Run：`46833148923`，最终状态 `completed / success`。
- 7 个非 Android Job 全部通过：Python、Windows Socket Binding、Ubuntu/Windows 三节点模拟器、Ubuntu/Windows Rescue2 模型及 Android 变更检测。
- Android build Job 通过：
  - `:app:testDebugUnitTest`
  - `:app:assembleDebug`
  - `:app:assembleRelease -PincludeDiagnostics=false`
  - APK 变体标记与 Artifact 上传均成功。
- Artifact：`app-diagnostic-and-slim-apks`，817,712 bytes，ID `15579973554`。
- 本次 CI 没有暴露 JUnit 总测试数摘要；可以确认 Gradle 单元测试任务成功完成，不在本记录中猜测测试总数。

## 3. Robolectric 压力观测

| 场景 | 数据规模 | 观测结果 |
|---|---:|---|
| Outbox | 600 条终态 + 1 条 Pending | 插入 367 ms；最近 20 条摘要查询 2 ms；显式清理 1 ms；page_count 83 → 26；DB 文件 339,968 bytes（清理前后未缩小） |
| Inbox | 800 条并标记 displayed | 写入及投影 186 ms；未显示查询 0 ms；65 pages；DB 文件 262,144 bytes；关闭重开、去重和 displayed 恢复通过 |
| Peer | 300 条 | upsert 115 ms；查询返回 300 条；42 pages；DB 文件 163,840 bytes |
| Fragment | 32 个会话 | 第 33 个会话被拒绝；超过 30 分钟 TTL 后下一次读取触发清理；session 与 fragment 行均归零 |

这些耗时来自 GitHub Linux Runner 上的 Robolectric/SQLite 测试，不是手机实测，不可用于设备性能承诺或绝对性能门槛。单次数据仅作为同环境的基线样本。

## 4. 结果解释与未决风险

1. Outbox 的显式终态清理能够删除 600 条终态历史，同时保留 Pending 记录及其 target；清理后 SQLite page_count 减少，但数据库文件字节数未缩小，说明逻辑空间回收不等于文件立即缩容。
2. Inbox 历史在本次 800 条规模下可跨 Store close/reopen 保留去重与 displayed 状态；这不代表无限增长问题已解决。生产代码仍需明确长期保留/清理策略，且不能破坏 message ID 去重、ACK 恢复和 UI 历史。
3. Peer 300 条 upsert 没有产生重复身份行；尚未证明长期 Peer 清理、查询索引在更大规模下的退化边界。
4. Fragment 上限与惰性过期清理在该测试路径通过；空闲期间无后续读取时，惰性清理不会主动触发，这仍是既有设计边界。
5. 不应仅凭这些小规模 Robolectric 测试直接引入自动清理、VACUUM 或新的后台任务。下一步应先设计保留期限/去重窗口/分批清理策略，再单独评估真机资源成本和恢复语义。

## 5. 验证边界与后续

- 自动化：通过（隔离测试仓库 CI）。
- 生产代码：未修改、未同步。
- 生产 CI：未触发。
- 真机/OEM/长时间运行/磁盘接近满/进程强杀/断电恢复：未执行。
- 真实设备 CPU、内存、耗电、SQLite I/O 和文件缩容：无数据。
- 下一步：结合业务对 Inbox 历史、Peer 记录及 Outbox 终态历史的保留需求，提出最小必要的清理策略方案；在方案和风险边界确认前不修改生产清理逻辑。
