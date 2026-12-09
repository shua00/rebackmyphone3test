# TS-NET-01 Python 三服务进程退出治理审计

> 状态：`IN_PROGRESS / P4-15 ISOLATED_VERIFIED_WITH_FOLLOWUP_OPEN`。三服务已完成基础进程退出接入；P4-15 服务级故障注入和隔离修正由 Run `48027387023` 验证通过。Listener rebind/排队任务 Socket generation、Armbian systemd StopTimeout 和不可结束 HTTP/SQLite 调用的硬停止上界仍未验证。本文只记录隔离分支证据；不构成生产分支合并或 Stage 0 Exit。

## 1. 范围与硬约束

- 仓库：`shua00/rebackmyphone3test`
- 分支：`test/ts-net-01-p0-ingress-lease-20261205`
- **历史进程退出接入代码提交：** `2757688ad3d52df55fa912f688c0a8756cbab69d`；对应 Run [47801533284](https://github.com/shua00/rebackmyphone3test/actions/runs/47801533284) attempt 2 success。该 SHA 是前一阶段 process-shutdown 接入证据，不是本报告最新 P0 Harness 代码 SHA。
- **最新 Python P0 Harness 代码提交：** `07aadce80e2657de1951daeb0d9ff54adaff57b6`；对应 Run [47982911095](https://github.com/shua00/rebackmyphone3test/actions/runs/47982911095)，7 Jobs success、Android Build skipped（路径过滤），Python 652 tests / 1 skipped。
- **Harness 审计起点分支 HEAD：** `c3c9f546c7cddf1d66b3e5f763190c9cd676f0b9`；这是本轮文档治理前的分支快照，不是 Harness 代码 CI 的 head SHA。随后仅有文档整理提交，当前分支 HEAD 以 GitHub 实时分支记录为准。
- **固定生产 Baseline：** `1570d632f6be86a7895ad95b401b49706b90c13e`；仅用于 §14 的固定源码对照，不是当前生产权威分支 HEAD。
- 生产分支 `feature/lan-p2p-v2-only` 运行时代码只读；本专题修复只在隔离分支进行。
- 未获单独授权，不修改协议、SQLite schema、依赖和 CI workflow。
- 三服务范围：`chat.py`、`rescue2.py`、`server2.py`。三个服务均已完成隔离分支真实子进程接入验收；生产分支仍只读。

## 2. 组件基础

### 2.1 BoundedPacketDispatcher

已在前序隔离批次完成并通过 CI：
- `submit()` 的 closed 检查、Worker 启动和队列入队位于同一状态锁临界区，定义 admission 线性化边界。
- `close_admission()` 是进程级 admission 关闭；普通 Listener rebind 不得调用。
- `drain(timeout)` 使用共享 monotonic deadline。
- `shutdown_report()` 暴露 accepted/completed/rejected/cancelled/in-flight/queue depth/workers alive/timed out 等状态。
- `close()` 的超时不等于 Worker 已停止。

### 2.2 ProcessShutdownCoordinator

已新增通用组件并通过 CI：
- SIGTERM handler 只设置 shutdown Event，不执行阻塞清理。
- 状态顺序：RUNNING → QUIESCING → ADMISSION_CLOSED → DRAINING → SEND_REVOKED → RESOURCES_CLOSED → STOPPED。
- shutdown 单飞、幂等；并发调用共享最终报告。
- Dispatcher drain 受预算控制；callback 必须短小非阻塞，超预算会报告而不是声称 Python 能强制终止任意阻塞 callback。
- 组件 CI Run [47778110625](https://github.com/shua00/rebackmyphone3test/actions/runs/47778110625) 成功，Python 主测试 647 项通过（1 项 skipped）。

## 3. chat.py 接入结果

### 3.1 生命周期入口

- 新增 `_run_service()`，独立模式/代理模式启动逻辑归一到该入口。
- SIGTERM 由 Coordinator 设请求 Event；KeyboardInterrupt 也进入相同 shutdown。
- HTTPServer 使用 `timeout=0.5` 的 `handle_request()` 循环，不再使用阻塞式 `serve_forever()`。
- UDP Listener 使用 `settimeout(0.5)`，检查进程 shutdown Event；错误退避等待改为 Event.wait，退出时不会继续 5/10 秒睡眠后才响应。
- Recovery Worker 保存 Thread handle；重试循环和监督循环均响应 shutdown Event，等待可被唤醒。
- Listener 在进程 shutdown 后停止接收，但保留当前 UDP Socket，直到 Dispatcher drain 完成后由最终资源回调关闭，避免已接受的 handler 在 drain 阶段失去 ACK/发送 Socket。

### 3.2 发送权限

- HTTP `/send` 与 `send_chat_v2()` 通过进程级共享准入锁串行化。
- Recovery Worker 的 Outbox 重发与分片窗口推进同样经过该锁及 shutdown/allowed 检查。
- Coordinator 顺序为：停止接收 → Dispatcher close admission → drain → revoke sends → close HTTP/UDP 资源。
- Peer/ACK 等 Listener Dispatcher handler 属于已接受任务，允许在 drain 阶段完成；资源关闭发生在 drain 后。

### 3.3 真实子进程测试

`tests/test_ts_net_01_chat_rescue2_listener_shutdown.py`：
- SIGINT/KeyboardInterrupt：启动真实 chat HTTP + UDP Listener，触发中断，进程退出码 0，端口释放。
- SIGTERM：安装真实 Coordinator signal handler，触发后优雅退出，进程退出码 0，端口释放。
- 原测试中“SIGTERM 直接由操作系统强杀”的行为作为历史缺陷复现保留在审计历史，不再作为新验收预期。

## 4. CI 记录

| Commit | Run | 结果 | 归因/说明 |
|---|---:|---|---|
| `bd4f24f` | [47779520445](https://github.com/shua00/rebackmyphone3test/actions/runs/47779520445) | failure | 8 failures / 6 errors；抽取测试命名空间缺少新全局、旧源码形态断言、SocketNamespace 未提供 timeout，导致部分故障屏障超时。 |
| `f86fc56` | [47780169416](https://github.com/shua00/rebackmyphone3test/actions/runs/47780169416) | failure | 旧 backoff 测试仍注入 time.sleep，且旧静态测试仍定位原 main 结构。 |
| `753c8ff` | [47780612728](https://github.com/shua00/rebackmyphone3test/actions/runs/47780612728) | failure | 1 failure / 1 error；静态测试未按新服务入口与 Event.wait 形式更新。 |
| `5d6a5ef` | [47780798949](https://github.com/shua00/rebackmyphone3test/actions/runs/47780798949) | success | 8 Jobs：7 success，Android build skipped；Python 647 passed / 1 skipped。 |
| `d9c4dd4` | [47781137806](https://github.com/shua00/rebackmyphone3test/actions/runs/47781137806) | success | Recovery Worker 发送也纳入 shutdown 准入锁；8 Jobs：7 success，Android build skipped；Python 647 passed / 1 skipped。 |

### 4.1 最终 Run 的 job 边界

- Python 服务验证：success；647 tests，1 skipped。
- Linux/Windows 三节点模拟器：success。
- Linux/Windows Rescue2 参考模型：success。
- Windows Socket Binding：success。
- Android change detection：success。
- Android Build：skipped（路径过滤），不是构建通过。
- CI/loopback 证据不等于物理 LAN、OEM、热点、VPN 或 Armbian systemd 实测。

## 5. 尚未关闭的风险与限制

1. Rescue2 的 `ThreadingHTTPServer` request handler 使用 daemon thread；当前测试确认监听 Socket 释放，但没有证明 SIGTERM 时正在执行的日志上传事务全部完成。
2. Server2 的 HTTP `ThreadPoolExecutor` 在 shutdown 时先关闭活动客户端 Socket、取消未开始的 Future，并等待最多 2 秒；若仍有 pending Future / alive worker，会写入 shutdown report。Python 无法安全强制终止任意阻塞线程；非 daemon Executor worker 若卡在不可中断的 DB/文件/外部调用中，仍可能延迟解释器退出，systemd 最终可能触发 SIGKILL。
3. Server2 的 UDP Recovery Worker 启动前会同步执行 `ensure_outbox_retry_schema()`；SQLite 锁等待期间无法由 shutdown Event 直接中断。真实子进程测试覆盖正常 schema 路径，未覆盖该初始化步骤被长时间数据库锁阻塞的停止竞态。
4. Coordinator callback 同步执行，无法安全强杀任意阻塞 callback；超预算只报告。必须用真实部署环境测量总停止时间。
5. chat.py / Rescue2 的 bounded join 只提供等待与存活状态报告，不等于强制线程终止。
6. 尚未在 Armbian systemd `StopTimeout=10s` 现场测量实际停止预算；Termux 实际终端输入、Windows 交互控制台 Ctrl-C 行为也未做现场验收。
7. 本批 CI 是 Linux 子进程 / loopback 级证据，不等于真实手机 LAN 消息收发、Wi-Fi/热点/VPN/OEM 网络矩阵验收。
8. 当前尚未做三服务高压并发停止测试：包括持续 HTTP 上传、慢速/半关闭客户端、SQLite 写锁竞争、UDP ACK/Fragment 处理与 SIGTERM 同时发生的组合场景。

## 6. Stage 0 与下一步门槛

- Python 三服务进程退出治理子项：chat.py、Rescue2、Server2 均已接入并通过隔离 CI 的真实子进程验收；不等于 TS-NET-01 整条审计线完成。
- Stage 0 总状态仍为 `IN_PROGRESS / NOT EXIT`。TS-LC-01、TS-DB-01、TS-RES-01、TS-NET-01、TS-DATA-02、TS-NET-02 六条线的整体 Exit 条件必须分别核实，不能用本专题通过替代。
- 不得跳过框架冻结门槛，顺序必须是：

`Stage 0 Exit → Framework Design Freeze → Implementation`

- 下一步回到 Stage 0 总控审计，继续处理尚未关闭的审计线与外部证据缺口；Python 三服务退出治理不再作为未接入服务的阻塞项。
- 在 Stage 0 Exit 与 Framework Design Freeze 完成前，不进入大规模实现。

## 7. rescue2.py 接入结果（2026-12-07）

### 7.1 生命周期入口与资源所有权

- 新增 `_run_service()`；启动、菜单执行、SIGTERM、KeyboardInterrupt 和正常菜单退出均汇入 Coordinator。
- SIGTERM handler 请求 shutdown 并抛出 `KeyboardInterrupt`，用于打断主线程阻塞的 `input()`；该异常在覆盖整个启动与菜单运行的 try 范围内捕获。Ctrl-C 使用相同清理路径。
- 菜单主循环检查 shutdown Event；正常选择 0 返回后也主动请求 shutdown。
- 日志接收端从阻塞 `serve_forever()` 改为 `ThreadingHTTPServer` + 0.5s `handle_request()` 循环，并保存 server 引用。
- UDP Listener 设置 0.5s socket timeout；shutdown 时停止接收和重试，当前 Socket 保留到 Dispatcher drain 后再关闭。
- Recovery Worker 保存 Thread handle；重试循环、schema retry 和 supervisor 等待均响应 shutdown Event；测试不再 stub 掉 Recovery Worker，而是实际启动并在 SIGINT/SIGTERM 下退出。
- `send_udp()`、`send_chat_v2()`、Outbox 恢复发送与分片窗口推进使用共享发送准入锁；Coordinator 在 Dispatcher drain 后撤销发送权限，再关闭 HTTP/UDP 资源。
- 关闭阶段对 log receiver、UDP Listener、Recovery Worker 分别执行 1 秒 bounded join；线程仍存活时在 shutdown report 中标记，不声称 Python 可强制终止任意线程。

### 7.2 真实子进程验收

`tests/test_ts_net_01_chat_rescue2_listener_shutdown.py` 当前覆盖：
- Rescue2 菜单输入返回 0：真实 HTTP log receiver、UDP Listener 和 Recovery Worker 启动后统一退出。
- SIGTERM：主线程阻塞在模拟菜单输入时，由 handler 中断输入并完成统一退出。
- SIGINT：使用 Python 默认 KeyboardInterrupt 路径完成相同退出。
- 每个子进程检查退出码 0，并确认 HTTP TCP 端口与 UDP 端口重新可绑定。
- Recovery Worker 在这三种 Rescue2 测试中真实启动，不再以空函数替代。

### 7.3 Rescue2 CI 历史

| Commit | Run | 结果 | 归因/说明 |
|---|---:|---|---|
| `4e4a310` | [47781928090](https://github.com/shua00/rebackmyphone3test/actions/runs/47781928090) | failure | 8 failures / 3 errors；抽取函数夹具缺少进程 Event、旧 sleep/while 静态契约、故障屏障仍挂接旧 sleep；SIGTERM 可能落在启动捕获范围外。 |
| `8a6a8e0` | [47782666559](https://github.com/shua00/rebackmyphone3test/actions/runs/47782666559) | failure | 仅剩 chat.py SIGINT 可能落在启动 try 范围外；将 chat 启动流程纳入统一异常捕获。 |
| `987e233` | [47783287014](https://github.com/shua00/rebackmyphone3test/actions/runs/47783287014) | success | Python 647 tests / 1 skipped；chat 与 Rescue2 SIGTERM/菜单返回测试通过。 |
| `f47d7e4` | [47783852835](https://github.com/shua00/rebackmyphone3test/actions/runs/47783852835) | success | Python 648 tests / 1 skipped；增加 Rescue2 SIGINT + 真实 Recovery Worker 退出测试。 |

### 7.4 仍需验证的边界

- `ThreadingHTTPServer` 的 request handler 是 daemon thread；当前验收确认监听 Socket 释放，但未证明正在执行的上传 handler 在关闭前全部完成。若要求上传事务级 drain，需要独立界定和测试。
- Termux 实际终端输入、Windows 控制台 Ctrl-C、Armbian systemd StopTimeout 10 秒环境尚未实测。
- 1 秒 bounded join 只提供等待与报告，不等于线程被强制终止。
- 尚未测试 Rescue2 进程退出期间真实手机持续发包、上传日志事务、或网络发送与 SIGTERM 的高压并发场景。


## 8. server2.py 接入结果（2026-12-07）

### 8.1 生命周期与资源所有权

- `start_server()` 首先绑定主 TCP 端口；只有 bind/listen 成功后才创建 ThreadPoolExecutor 并启动 health、UDP、offline detector、cmd cleaner 四个后台线程。主端口 bind 失败时直接关闭尝试 Socket 并返回，不遗留后台线程。
- 主 TCP accept 使用 0.5 秒 timeout；SIGTERM handler 只向 Coordinator 发出 shutdown request，KeyboardInterrupt 也进入同一 finally 清理路径。
- health listener 自己拥有 health TCP Socket，accept timeout 为 0.5 秒；UDP Listener 设置 0.5 秒 receive timeout。
- UDP Listener 收到 shutdown Event 后停止接收，但保留当前 UDP Socket，直到 Dispatcher admission 关闭且已接受 packet handlers drain 完成，再由 Coordinator 关闭 Socket，避免 ACK/Fragment handler 在 drain 阶段失去发送 Socket。
- `offline_detector` 的 300 秒周期、`cmd_cleaner` 的 3600 秒周期都改为 Event.wait；Recovery Worker 的 schema retry、主循环与 supervisor 等待均响应 shutdown Event，并保留最后 Thread handle 供最终报告观察。
- 主 HTTP Executor 使用有界 semaphore 50、最多 15 个 worker；shutdown 时关闭已接收 HTTP client sockets、取消尚未开始的 Future、调用 `executor.shutdown(wait=False, cancel_futures=True)`，等待 Future 最多 2 秒。若全部完成，再执行 `shutdown(wait=True)`；否则在报告中列出 pending Future 和存活 worker，不将 `wait=False` 描述为已退出。
- 主 TCP、health TCP、UDP Socket 的关闭状态，活动连接、Future 和后台线程 alive 状态均写入结构化 shutdown report。

### 8.2 发送权限撤销

- 新增进程级发送门控 `_server_send_call()`，通过 `_SERVER_SEND_LOCK` 与 `_SERVER_SENDS_ALLOWED` 串行化实际发送和 shutdown revoke。
- 网页主动发现、Server2 Outbox 聊天发送、UDP 控制广播、Recovery Worker 短消息重发与分片窗口推进均经过发送门控。
- Dispatcher 中已准入的 Peer/ACK/Fragment handler 在 drain 阶段仍可完成其必要响应；Coordinator 在 Dispatcher drain 后撤销新发送权限，再关闭 UDP Socket。
- 发送撤销不改变 LAN 协议、消息持久化、SQLite schema 或目标准入规则。

### 8.3 真实子进程验收

`tests/test_ts_net_01_server2_sigterm_shutdown.py`：
- 启动真实主 TCP、health TCP、UDP Listener 与 Recovery Worker。
- 建立真实 HTTP Executor 工作任务，并让 handler 阻塞在客户端 Socket 接收；SIGTERM 后由资源所有者关闭该 Socket，断言 handler finally 已执行。
- 断言进程退出码 0；主 TCP、health TCP、UDP 端口均可重新绑定。
- 从 shutdown report 检查 HTTP Future pending 为 0、Executor workers alive 为空、后台线程 alive 为空、活动 HTTP 连接为 0，且三个监听 Socket 均报告关闭。
- 另一个子进程测试先占用主 TCP 端口，再启动 Server2；断言 bind 失败后 health/UDP/维护线程均未启动，health/UDP 端口仍可绑定。

### 8.4 Server2 CI 记录

| Commit | Run | 结果 | 归因/说明 |
|---|---:|---|---|
| `2757688` | [47801533284 attempt 1](https://github.com/shua00/rebackmyphone3test/actions/runs/47801533284) | failure | Python 650 tests 中 1 项 chat.py 子进程测试因临时 HTTP 端口被占用（Errno 98）而启动失败；Server2 子进程测试通过。 |
| `2757688` | [47801533284 attempt 2](https://github.com/shua00/rebackmyphone3test/actions/runs/47801533284) | success | 重跑失败 job 后全套 8 jobs success；Python 主测试通过；Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型、Windows Socket Binding 均成功；Android Build 按路径过滤 skipped。 |

### 8.5 证据边界

- 本批证据为隔离分支 Linux CI 子进程与 loopback 端口验收；不是 Armbian 实际部署、systemd StopTimeout 实测或物理 LAN 测试。
- Executor 如果有任务在 2 秒 drain 后仍存活，会被报告，但 Python 不提供安全强杀任意线程的机制；非 daemon worker 仍可能拖延解释器退出。
- 仍需补充长时间 SQLite 锁、慢速 HTTP 上传、多个活跃请求、UDP Fragment/ACK 正在处理时的 shutdown 压力场景。

### 8.6 当前代码位置

- 隔离仓库：`shua00/rebackmyphone3test`
- 分支：`test/ts-net-01-p0-ingress-lease-20261205`
- 最新代码 HEAD：`2757688ad3d52df55fa912f688c0a8756cbab69d`
- 生产分支 `feature/lan-p2p-v2-only` 未修改。


## 9. WINDOW deadline 与 Store recipient gate 动态验证（2026-12-08）

- 新增测试：`LanChatStorePersistenceTest.lateCompatibilityCandidateCannotExpandExpiredDiscoveryWindow`。
- 测试通过真实 `LanChatStore.setTargets()` 事务验证：消息仍处于 discovery_pending 且已有至少一个目标时，绝对 deadline 前可增加候选 Peer；deadline 过期后再次调用 setTargets() 返回幂等成功，但不得插入新 target，也不得延长原 deadline。
- 测试通过直接设置 SQLite 行状态和 deadline 构造开放/过期窗口边界；它验证的是最终 Store transaction gate，不是完整 compatibility cache → authenticated UDP handler → Store 的单一端到端竞态注入。既有 `realPeerAckHandlerCanPromoteCompatibilityRouteAfterLeaseRevocation` 继续提供 revoke 后 compatibility cache 更新行为证据。
- 代码提交：`72f4c66e7e14496a5b66cedfb9fec1dcf25bd4a1`；CI Run [47916893507](https://github.com/shua00/rebackmyphone3test/actions/runs/47916893507) 精确匹配，8/8 Jobs success。Android testDebugUnitTest、Debug/Release APK success；Python 650 tests / 1 skipped；Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型 success。
- 该结果关闭“Store 在已过期 deadline 后仍可能新增 target”这一动态证据缺口；不关闭 compatibility cache 与 handler 的完整跨层竞态，也不改变 WINDOW 策略、协议或生产运行时代码。
- 当前隔离分支 HEAD：`72f4c66e7e14496a5b66cedfb9fec1dcf25bd4a1`。生产分支运行时代码未修改；Stage 0 仍 `IN_PROGRESS / DRAFT / NOT EXIT`。


## 10. Fragment continuation 旧 Socket 发送竞态核查（2026-12-08）

### 10.1 现有动态证据重新分类

- `destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck`：证明已接受的 Fragment/Inbox 持久化工作可在 Destroy 后完成，Store 在 IO executor drain 后才关闭；最终 `chat.ack` 不会在 Service Epoch / ingress Lease 撤销后发出。
- `destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap`：证明 authenticated Fragment ACK bitmap 已持久化，且续传尚停留在 Fragment Send executor 提交屏障时，Destroy 关闭 executor 后会拒绝迟到的 continuation；coalescing key 被清理，bitmap 在 Store reopen 后仍存在。
- 第二项不是“continuation 已进入执行体、通过初始 context 检查、在 Store 读取期间被撤销”的竞态测试；不能据此声称已证明旧 Socket 的实际发送计数为零。

### 10.2 生产路径核查

- `advanceLanChatFragmentWindow()` 在入口检查 `serviceDestroyed`、Store 和 `ingressContext.isCurrent()`，读取 pending message、target、Fragment ACK bitmap 后，在每个 Fragment dispatch 前再次检查 context。
- 最终发送进入 `dispatchLanChatTargetPacket()` → `sendLanUdpPacket()` → `LanChatPathDatagramSender.send()`。
- `LanChatPathDatagramSender` 最终通过 `LanChatDispatchContext.dispatch()` 与 `LanDispatchGate` 在 Service/Path read gate 内重新授权，只有授权仍有效才执行实际 `DatagramSocket.send()`。因此“初始检查之后发生撤销”的安全性依赖最终 gate，而不只依赖前置 `isCurrent()`。
- 当前 Service 的 `lanChatPathDatagramSender` 是 final 字段；`LanChatStore` 是 final 类，无法通过普通子类覆写 `loadPending()` 插入确定性 latch。现有测试也没有一个在生产 Fragment continuation 的 Store 读取边界上可直接阻塞/释放的注入点。

### 10.3 本轮结论与证据边界

- 已确认生产发送链存在最终 gate 授权；这属于源码路径审计，不等同于动态竞态证明。
- 本轮没有新增弱化测试，也没有为测试而修改生产运行时代码或增加测试专用生产 seam。
- “已接受持久化可完成”与“撤销后旧 Socket 不可发送”仍是两项独立验收条件。后者尚缺 TrackingService continuation 集成层的确定性并发注入及真实 UDP 接收计数断言。
- 下一批优先评估不改变生产行为的测试构造：通过 Path write gate 与实际 UDP loopback receiver，在最终 sender gate 前后建立可观测屏障；若无法证明 continuation 已到达最终发送点，则必须继续标记为未验证，不能用线程状态猜测替代。
- 同路径 Socket 替换与跨 Generation 替换也必须分别覆盖；不能把 Service Destroy 的旧 Socket 测试外推为 rebind/replacement 证明。

Stage 0 仍为 `IN_PROGRESS / DRAFT / NOT EXIT`；本节不构成 TS-NET-01 Exit。


## 11. Path Owner revoke 与最终 UDP sender gate 动态竞态（2026-12-08）

### 11.1 新增测试

- 测试：`TrackingServiceLifecycleTest.pathOwnerRevocationWhileFinalSenderWaitsOnPathGateSuppressesUdpSend`。
- 使用真实 TrackingService 创建的 secondary Listener Instance、实际 UDP Socket、Runtime Lease 和捕获的 `LanChatDispatchContext`。
- 测试先持有该 Path 的 write gate，再启动生产 `LanChatPathDatagramSender`；确认发送线程已阻塞在最终 Path read gate 后，撤销该 Instance 的精确 Resource Owner，随后释放 write gate。
- 断言发送线程以 `SocketException` 被拒绝，loopback UDP receiver 在超时窗口内没有收到任何 datagram。该测试不是只检查 `isCurrent()`；它观察实际发送线程到达最终 gate，并以接收计数证明没有 UDP 包发出。

### 11.2 CI

- 代码提交：`cfa3723ff27ede1e51ff08c4c555bc5bef5ae89a`。
- CI Run [47924159684](https://github.com/shua00/rebackmyphone3test/actions/runs/47924159684)：最终 `success`，8/8 Jobs 成功。
- Android `testDebugUnitTest`、Debug APK、Release APK 均成功；Python 650 tests / 1 skipped；Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 参考模型均成功。
- 前一轮 Run [47923735430](https://github.com/shua00/rebackmyphone3test/actions/runs/47923735430) 的 Android 编译失败是测试代码把 void `withPathWrite()` 当作 boolean 使用；已修正调用形式，最终提交 Run 通过。

### 11.3 证据边界

- 本测试动态证明：当同一路径的精确 Resource Owner 在发送线程等待最终 Path gate 时被撤销，生产 sender 不会对该旧 Socket 发出 UDP 数据报。
- 本测试没有驱动 `advanceLanChatFragmentWindow()` 完整执行，也没有在 `loadPending()` 中间撤销 Listener；因此不能替代 §10 所述 TrackingService Fragment continuation → Store read → final sender 的端到端 TOCTOU 测试。
- 同路径 Socket 替换、跨 Generation 替换，以及 Fragment ACK / 最终 Chat ACK 发送权限隔离仍需分别核实。当前关闭的是“最终 sender gate 对已撤销 Resource Owner 的实际 UDP 发包”这一窄项，不是全部 continuation 竞态。


## 12. Fragment continuation 在最终发送 gate 等待期间撤销 Owner / Lease（2026-12-08）

### 12.1 动态测试

- 测试：TrackingServiceLifecycleTest.fragmentContinuationBlockedAtFinalDispatchGateCannotSendAfterLeaseRevocation。
- 真实 TrackingService secondary Listener、Socket、Runtime Lease、Resource Owner、DispatchContext 和 LanChatStore；消息包含 10 个 Fragment。生产 processAuthenticatedLanChatFragmentAck() 持久化 index 7 ACK bitmap 并调度真实 continuation。
- 测试先持有精确 Path Write gate，再调用生产 ACK processor；continuation 仍可通过初始 context 检查并完成 Store load / target load / bitmap load。通过线程调用栈确认 worker 已到达 LanChatPathDatagramSender.send() → LanDispatchGate.dispatch()，并阻塞在最终 Path read gate。
- 在该确定性屏障处撤销精确 LanPathResourceOwner、移除旧 Runtime Lease，随后释放 Path Write gate。旧 Socket 没有提前关闭；最终 loopback receiver 实际收到 0 个 Fragment UDP 数据报，continuation coalescing key 正常释放。

### 12.2 证据等级与边界

- 最终隔离代码 SHA：0fc925052d9453de9e2514ef855e3412878734e2；CI Run [47955769174](https://github.com/shua00/rebackmyphone3test/actions/runs/47955769174) 8/8 Jobs success，Android unit tests 与 Debug/Release APK success；Python、Windows Socket Binding、Linux/Windows 三节点模拟器及 Rescue2 参考模型均 success。
- 测试通过反射直接进入生产 processAuthenticatedLanChatFragmentAck()，将外层 HMAC packet decode 留给既有 authenticated ingress 测试覆盖；它不是单个测试内从真实 ACK datagram 解码开始的完整全链路复现。它直接验证已认证 ACK processor 接受后，真实 continuation 的 Store 读取与最终 Socket send gate 之间的 TOCTOU。
- site-local IPv4 来源用于满足 continuation 对来源地址的生产前置校验；消息 2701 bytes / 10 fragments，ACK index 7 使 firstMissing 落在首个 8-fragment window 边界，保证 continuation 进入实际发送路径。
- 旧 Socket 在 Owner/Lease revoke 后仍保持打开，receiver=0 datagrams 是真实 UDP 发送结果，不是仅凭 isCurrent() 或 Socket closed 状态推断。
- 本批未修改 TrackingService / LanChatStore 生产运行时代码、协议、SQLite schema、依赖或 CI workflow。

### 12.3 结合 Socket 替换证据的当前结论

- 同路径 Socket 替换：旧 Lease/Owner 发送被拒绝，新 Lease 仍可发送。
- Path Generation 消失后重现：Generation 递增，旧 Context 零发送，新 Generation 可发送。
- Fragment continuation 在 Store 读取完成后、最终发送 gate 等待期间撤销 Owner/Lease：旧 Socket 零发送。
- 上述三项均为隔离分支动态测试，不等于真实 OEM 网络回调、物理 LAN 或 STA/AP/VPN 真机矩阵完成。
- Fragment ACK bitmap 已持久化、最终 Chat ACK 受 ingress/Service Epoch gate 约束的既有 Destroy 测试仍是独立证据；不得把 Fragment ACK、最终 Chat ACK 与 UDP Fragment 发送授权混为一谈。

Stage 0 仍为 IN_PROGRESS / DRAFT / NOT EXIT；本节不构成 TS-NET-01 Exit。旧 §10.2 关于“没有 continuation Store 读取注入点”的判断由本节新构造 supersede：本轮没有覆写 final Store，而是利用 Path Write gate 将 continuation 确定性阻塞在最终 sender gate。


## 13. ACK Receipt 的消息级持久化权限与 UDP 发送权限分离（2026-12-08）

### 13.1 源码约束

- AckIngressReceipt.matches() 同时绑定 messageId、peerId、ackType、fragmentIndex、精确 Socket、Path Fingerprint、Listener Generation、Resource Lease ID、source endpoint 和 RouteBinding。
- Receipt 仅在真实 UNICAST ingress、当前 DispatchContext 与当前 RouteBinding 匹配时捕获；捕获与 Owner/Lease revoke 由 Path Dispatch Gate 串行化。
- Fragment ACK / final chat.ack worker 在 Receipt 匹配时可完成已经接受的消息级持久化，但 Receipt 本身不更新 peer-wide reusable route，不为旧 Listener 恢复发送权限。
- Fragment window continuation 仍要求原 ingress Context 当前；最终 UDP Fragment send 还必须经过 LanChatPathDatagramSender / LanDispatchGate。最终 Chat ACK 的回包同样不能仅凭 Receipt 绕过当前 Service/Path 发送门控。

### 13.2 既有动态集成测试

- 测试：TrackingServicePeerChallengeHandlerTest.authenticatedAcksQueuedBeforeSamePathRebindPersistWithoutOldSocketAuthority。
- 使用真实 TrackingService、真实 handleSecondaryLanRealtimePacket()、真实 HMAC Fragment ACK 与 chat.ack、真实 ACK executor、SQLite Store、旧 CountingDatagramSocket、Owner/Lease 和同 Path Generation 的替代 Listener。
- 两类 ACK 入队后先阻塞 ACK executor；随后撤销旧 Owner、移除旧 Lease，再注册同路径替代 Listener 并发布新 RouteBinding。释放 executor 后，Fragment ACK bitmap 从 00 持久化为 10，final chat.ack target 变为 acked；replacement Context 仍 current，但旧 Socket sendCalls=0。
- 测试另有 replacement Context 正向控制：通过仍有效的新 Listener Context 处理两类 ACK，证明结果不是因为所有 ACK 一律被拒绝。
- 该测试证明 Receipt 可完成已经接受的 ACK 持久化，但不能把旧 Listener 的 Lease/Socket 变成发送授权。

### 13.3 Destroy 场景的最终 ACK 独立证据

- TrackingServiceLifecycleTest.destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck：已接受的 Fragment/Inbox 持久化在 Destroy drain 中完成，必要的 Fragment ACK 在权限仍有效时发送；Service Epoch 与 ingress Lease 撤销后最终 chat.ack 被抑制。
- 该测试与 same-path rebind ACK queue 测试分别覆盖 Service Destroy 与同 Generation Listener replacement，不可互相替代。
- 上述 ACK Receipt、Fragment continuation final-send gate 与 Destroy 测试均包含在隔离分支最终 SHA 0fc925052d9453de9e2514ef855e3412878734e2 的 Run [47955769174](https://github.com/shua00/rebackmyphone3test/actions/runs/47955769174) 中；8/8 Jobs success，Android testDebugUnitTest、Debug/Release APK 成功。

### 13.4 结论与边界

- Fragment ACK 与 final chat.ack 的持久化语义彼此区分；Receipt 按 ACK 类型和 Fragment 索引绑定，不跨消息/类型复用。
- 已接受的 Receipt 可让消息级 ACK 持久化在 revoke 后完成；这不等于旧 Socket 仍有 Fragment、final ACK 或其他 UDP send 权限。
- 结合 §12 的 final sender gate 实际 UDP 零发送、同路径 Socket replacement 与跨 Generation replacement 测试，相关隔离动态子项可标记 ISOLATED_VERIFIED。
- 生产运行时代码未修改；真实 Android framework/OEM、物理 LAN、STA/AP/VPN 多网络矩阵仍待验证。TS-NET-01 与 Stage 0 均未 Exit。


## 14. Production Baseline / Candidate 双实现服务级 P0 Harness（2026-12-08）

### 14.1 精确源码身份

- 生产仓库：`shua00/rebackmyphone3`，分支：`feature/lan-p2p-v2-only`。
- 本轮固定生产 Baseline commit：`1570d632f6be86a7895ad95b401b49706b90c13e`。
- 本轮隔离 Candidate 分支：`test/ts-net-01-p0-ingress-lease-20261205`，完成本批后的 HEAD：`07aadce80e2657de1951daeb0d9ff54adaff57b6`。
- Baseline 快照：`tests/fixtures/ts_net_01_python_baseline.json`。快照含源码文本及原始 Git Blob SHA，测试运行前按 Git blob SHA-1 规则校验，避免只信任分支名或文件名。
- 固定的生产源码 Blob：
  - `chat.py`：`a52f3fec6ee8e3d13955513bd99b5cc168c4c87c`
  - `rescue2.py`：`80817b4dfb5b5e39d197c0d627440f62950abaab`
  - `server2.py`：`72b4709d5a78583af022e0e034a161dc44978d91`
  - `lan_p2p_core.py`：`4a88d97316b09e64662001592de1b902d457549c`
  - `lan_p2p_network_paths.py`：`53dd385d5e6a3c17136449c6e2bbbbf3402b72ea`
- 特别说明：`lan_p2p_core.py` 的生产 Blob 与隔离 Candidate 不同（Candidate：`1428a74472e6c152539a2e1c3f3d0e6cf322f373`），因此 Baseline 必须同时固定该传递依赖，不能只替换三个入口脚本。
- Candidate 三个入口文件 Blob：`chat.py 7b7cea6f4d3eccfc671a789da2b1c2f2c72c9d42`、`rescue2.py 4cda44e7b0163402022981acfe1a709081ccba80`、`server2.py 91e8dc754a5449659dea95384025d22c17495e11`。Candidate 仅用于对照，不覆盖 Baseline。

### 14.2 Harness 运行方式

- 新增 `PythonProductionBaselineHarnessTests.test_p0_characterization_against_exact_production_baseline`。
- 该测试将固定快照解包到独立临时目录，逐文件验证 Git Blob SHA，再通过 `TS_NET_SOURCE_ROOT` 让同一套 `PythonRealServiceP0IngressLeaseAuditTests` 对生产 Baseline 源码运行。
- Candidate 则由同一测试类在隔离仓库正常执行。两边共享测试场景，不共享被测源码。
- 子进程使用真实 UDP Socket、真实 bind/recvfrom/sendto、真实 SQLite 临时数据库和 loopback receiver；测试只注入确定性故障与屏障，不 mock bind 成功。
- Baseline 快照包含 5 个文件，JSON fixture 当前约 593 KB。该方式的缺点是快照较大且需要人工维护 pinned commit；优点是不依赖 CI 从可变分支拉取源码，也不需要修改 workflow 或增加依赖。

### 14.3 本轮新增及复用的服务级证据

| 场景 | Baseline 生产源码 | Candidate | 结论与边界 |
|---|---|---|---|
| P0-1 / P0-1b endpoint 回退 | 三服务真实 UDP/SQLite 复现 | 同场景执行 | 旧 Message lane 可覆盖新 HELLO endpoint；P0-1b 进一步证明可把 nonce-verified active endpoint 覆盖回旧地址并降级 suspect |
| P0-1c 旧 challenge | 三服务真实 Listener 重绑复现 | 同场景执行 | 旧 Listener challenge nonce 可在新 Listener 上被接受；缺少发起挑战时的 Listener Generation 绑定 |
| P0-2 Server2 health | 真实 recvfrom 故障与 HTTP health 查询 | 同场景执行 | Listener 已进入接收故障退避时，health 仍返回 HTTP 200、ready=true、udp_status=listening；这是 Server2 单项，不外推到 chat/Rescue2 |
| P0-3 退避期间发送 | 三服务 v2 + Server2 legacy，真实 loopback receiver | 同场景执行 | Listener 退避期间全局旧 Socket 仍可被发送入口取得，真实 receiver 收到消息 |
| P0-4 旧 Dispatcher | 三服务真实 Listener 重绑与 SQLite | 同场景执行 | 旧 Message lane 任务可在新 Listener bind 后继续完成 durable claim，并尝试经已关闭的旧 Socket 发送 ACK；未证明 ACK 成功送达 |
| P0-5 启动发布窗口 | 三服务真实 bind；在 Socket 全局发布后、Recovery Worker 启动完成前设置屏障 | 同场景执行 | Recovery Worker 启动完成前，`UDP_LISTENER_SOCKET` 已发布；此时 Rescue2 `UDP_OK=false`、Server2 `UDP_LISTENING=false`，但发送入口仍能用该 Socket 发出真实 UDP chat.message。chat.py 没有同等 readiness flag |

P0-5 的准确解释：它证明了“Socket 已 bind 并全局发布”与“Listener 完整 ready”是两个不同状态，当前发送入口以 Socket 引用为主要可用性依据，不以 Rescue2/Server2 readiness 标志授权。由于 Socket 已成功 bind，UDP sendto 本身可以工作；这不自动证明该行为必然是错误。需要在框架设计中明确 outbound-send readiness 与 inbound-listener readiness 是否应分离。该测试的屏障位于 Recovery Worker 启动调用内部、异常抛出之前；它**没有**证明启动失败异常发生后、进入 backoff 的整个区间内仍保持旧 Socket 发布。P0-3 单独覆盖了正常 Listener 启动后 recvfrom 失败的 backoff 窗口。

### 14.4 CI 与最终状态
- **测试命名校正：** 最终代码将 P0-5 用例命名为 `test_p0_5_published_socket_is_sendable_before_listener_readiness`，准确表达其屏障位于 Recovery Worker 启动完成前；该用例不声称验证启动异常后的整个 backoff。Run [47982911095](https://github.com/shua00/rebackmyphone3test/actions/runs/47982911095) 对应最终代码 SHA，7 Jobs success / Android Build skipped，Python 652 tests / 1 skipped。

- 最终隔离提交：`07aadce80e2657de1951daeb0d9ff54adaff57b6`。
- CI Run [47982911095](https://github.com/shua00/rebackmyphone3test/actions/runs/47982911095)：8 个 Jobs 中 7 个 success，Android Build 因路径过滤 skipped；Python 652 tests / 1 skipped。该最终提交还修正了 P0-4 测试的源码根目录选择，使旧 Dispatcher 用例也通过 TS_NET_SOURCE_ROOT 真正运行固定生产 Baseline，而非误用 Candidate。
- Python 日志确认：Baseline 包装测试通过；P0-2 health 测试未跳过并通过；P0-3、P0-5 通过；P0-5 的 Baseline 子套件也由包装测试执行。
- 本批只修改隔离测试仓库的 fixture 和测试代码；生产运行时代码、生产测试、协议、SQLite schema、依赖和 CI workflow 均未修改。
- 证据等级：P0-1/1b/1c/2/3/4/5 均为固定生产源码快照下的 loopback/SQLite 服务级证据，同时在 Candidate 上复跑；不是物理 LAN、Armbian systemd、手机 OEM 或真实网络接口现场验收。
- Stage 0 仍为 `IN_PROGRESS / DRAFT / NOT EXIT`；TS-NET-01 整体仍 OPEN。该 Harness 子批完成不代表 Stage 0 通过，也不授权生产代码同步。

## 15. P4-15：服务级 shutdown 故障注入与隔离修正（2026-12-08）

### 15.1 精确候选与 CI 身份

- 测试仓库：`shua00/rebackmyphone3test`，分支 `test/ts-net-01-p0-ingress-lease-20261205`。
- P4-15 最终代码/测试 SHA：`0cc3a8951d6abd58f8eb9d51e7f9a4f1cbce6df1`。
- 最终 CI Run [48027387023](https://github.com/shua00/rebackmyphone3test/actions/runs/48027387023) 的 `head_sha` 与该 SHA 精确一致；workflow conclusion success。7 个 Jobs success，Android Build job skipped（路径过滤）；Python `Ran 659 tests`、`OK (skipped=1)`。
- 后续本报告/README/证据登记册文档提交若只改 Markdown，不改变本次被测代码/测试 SHA；恢复时仍需实时查询分支 HEAD 并 compare。
- 候选 Blob：chat.py `5ff1b05f1acebae64d0af3a2f44704e31560e8d2`；rescue2.py `1c9826f1f20eb7769cdc2897cf6a7402c7a3e217`；server2.py `c4ce7193c4b972feb6512cc56dfa371fcfa817a6`。
- 专项测试 Blob：`test_ts_net_01_chat_rescue2_listener_shutdown.py 67491d29fc3b89ed4f0d81af039ecc7312516a3c`；`test_ts_net_01_server2_sigterm_shutdown.py 50276e86eba77d288da2075c1571108140947d74`；`test_ts_net_01_python_shutdown_audit.py bf5688d249ded3a3c00fb96ffdb47c15c698a94f`。

### 15.2 新增故障注入与结果

1. **Rescue2 双 SIGTERM：** 第一次 SIGTERM 已进入 Coordinator Dispatcher drain 后，再发送第二次 SIGTERM。旧 handler 重复抛出 KeyboardInterrupt，真实子进程退出码 `-2`，清理中断；改为 one-shot interrupt 后通过。
2. **chat 活动 HTTP handler + 真实 Recovery Worker：** handler 在主线程持有期间收到 SIGTERM；服务等待 handler 正常返回，再关闭 Listener；真实 Recovery Worker 被唤醒并在 join 后退出。
3. **Rescue2 活动 HTTP handler + 真实 Recovery Worker：** 确认 daemon request thread 可在 server_close 后被遗弃；改为 `daemon_threads=false`、`block_on_close=true)，server_close 等待活动请求完成；真实 Recovery Worker 在 SIGTERM 下退出。
4. **Server2 health/UDP bind 冲突：** 外部进程占用 health TCP 和 UDP 端口时，主 TCP 服务仍能运行；SIGTERM 后 health/UDP worker 退出，主端口停止接受连接。
5. **Server2 SQLite EXCLUSIVE writer lock：** 锁住 schema 初始化后，UDP startup worker 在有界 join 后仍存活；旧报告 `timed_out=false`，修正为聚合线程、连接、Future 和 executor worker 状态后，资源仍存活会明确报告 `timed_out=true`。
6. **Dispatcher drain timeout + 真实 UDP Socket：** in-flight handler 阻塞导致 drain 超时后，仍执行 send revoke 与 Socket close；返回报告保留 `timed_out=true)，释放 handler 后 Worker 退出。

### 15.3 当前结论与边界

- P4-15 的三服务基础 shutdown、活动 HTTP handler drain、Recovery Worker 退出、secondary bind failure 关闭和资源存活报告已获得隔离自动化证据；状态为 `ISOLATED_VERIFIED_WITH_FOLLOWUP_OPEN`。
- SQLite writer lock 用例证明报告能识别仍存活的 UDP startup Worker，不代表 Python 能强制终止阻塞 SQLite 调用；服务进程退出后操作系统才会回收该进程资源。
- Rescue2 `block_on_close` 会等待活动请求完成；本批只验证可释放的 held request，未证明客户端永不结束时仍满足固定总停止预算。chat 同步 HTTP handler 同样没有在本批证明任意业务阻塞均有硬上界。
- Listener rebind 时旧 Socket 与已排队 Dispatcher 任务的 generation/所有权交接仍未做服务级专项验证；本节 Dispatcher 进程退出测试不能外推为 Listener rebind 正确。
- Armbian systemd 的真实 SIGTERM、KillSignal、TimeoutStopSec/StopTimeout、日志和实际进程退出时间仍待设备部署验证。
- 生产分支对应 Python 源文件 Blob 仍不同，生产未同步。没有修改协议、SQLite schema、依赖或 CI workflow。
- Stage 0 保持 `IN_PROGRESS / NOT PASSED / NOT EXIT`；本节不构成 TS-NET-01 Exit 或 Framework Design Freeze。

## 16. TS-NET-01 Python 三服务永久阻塞与外部强制终止边界（2026-12-09）

### 16.1 精确提交与 CI

- 隔离仓库/分支：`shua00/rebackmyphone3test` / `test/ts-net-01-p0-ingress-lease-20261205`。
- chat.py / rescue2.py hard-stop 修正提交：`cb55ac5b43ef795725f556e828854b462399b2eb`；Run [48219618284](https://github.com/shua00/rebackmyphone3test/actions/runs/48219618284)（#307）成功，Python 661 passed / 1 skipped。
- Server2 永久 SQLite schema lock 探针提交：`88c8c9cf34ecc94e87f1ca3badcedac1127f9b93`；Run [48220294568](https://github.com/shua00/rebackmyphone3test/actions/runs/48220294568)（#308）成功，Python 662 passed / 1 skipped。
- Server2 外部 supervisor hard-stop 探针最终提交：`5bd73065267753ecbdc867d88ee4063d109eaa59`；Run [48220504264](https://github.com/shua00/rebackmyphone3test/actions/runs/48220504264)（#309）成功，Python 663 passed / 1 skipped。
- 三轮 Run 的其他平台/模拟器/诊断任务均成功；Android Build 按路径过滤 skipped。上述每个 Run 均以其对应提交 SHA 触发，不把后续文档提交 SHA 当作被测代码 SHA。

### 16.2 新增服务级故障注入

1. **chat.py / rescue2.py 永久 HTTP Handler：** Candidate 与固定生产 Baseline wrapper 均执行真实子进程、真实 TCP/UDP Listener 和永久阻塞 Handler。Candidate 的协调关闭不能强杀 Python 线程；测试确认 SIGTERM 后进程仍存活，再由父进程模拟 supervisor 强制终止并验证进程退出及 TCP/UDP 端口释放。Pinned Baseline 没有当前协调器，按旧入口启动并验证 OS 默认 SIGTERM 行为，不伪造其拥有新生命周期入口。
2. **Server2 永久 SQLite schema lock：** 父进程持有 SQLite `BEGIN EXCLUSIVE`，子进程真实 UDP startup Listener 在 schema migration 中等待锁。SIGTERM 后，Server2 有界 shutdown report 必须保留 `timed_out=true` 和存活的 UDP Worker 事实，同时关闭 main TCP、health TCP、UDP Socket；daemon Worker 不能阻止进程按有界路径退出。
3. **Server2 永久 HTTP Executor Worker：** 真实 `start_server()`、TCP accept loop 和 ThreadPoolExecutor 接收一个忽略 Socket close 的永久阻塞 Handler。SIGTERM 后必须报告仍有未完成 Executor 工作，进程因非 daemon Executor Worker 而继续存活；父进程随后模拟 supervisor `SIGKILL`，确认进程退出且 TCP/UDP 端口释放。

### 16.3 证据边界与当前结论

- 上述测试证明的是隔离 Linux 子进程中的应用层 shutdown、资源撤销/关闭、阻塞 Worker 可观测性，以及外部强制终止能够给永久阻塞线程提供最终进程级上界。
- chat.py / rescue2.py hard-stop 测试同时在固定生产 Baseline 与 Candidate 执行；Server2 新增 SQLite lock / Executor hard-stop 测试运行在 Candidate。Server2 固定 Baseline 的入口/生命周期差异没有被本批 Server2 探针覆盖，不得外推。
- `proc.kill()` 是 CI 父进程模拟外部 supervisor，不是 systemd integration；没有验证 Armbian unit 的 `KillSignal`、`TimeoutStopSec`、`SendSIGKILL`、stop timeout 实际值、journald 或部署主机进程树。
- 与此前 P0-1b stale endpoint overwrite + Listener rebind 组合测试（提交 `e67ff1bf42ba331b642103291cbe8b7565037416`，Run #300）合并看，当前隔离 Harness 已覆盖固定 Baseline 的主要 P0 ingress/rebind 复现，并覆盖 Candidate 的三服务 shutdown/hard-stop 故障边界。
- 这只关闭 TS-NET-01 Python 三服务真实 Listener Harness 的本批隔离验证子项；不关闭 Stage 0 的 Android/TrackingService 完整调用图、Transfer/Peer Route/Retry/API-OEM 矩阵、全局事实/推断/未知清单等其余审计线。
- 生产分支本批开始核验时 HEAD（2026-12-09）为 `f49c7e4367acc836439ae85d94f6bd7291798bc4`；生产运行时代码、生产测试、协议、schema、依赖均未修改。隔离测试代码 SHA 为 `5bd73065267753ecbdc867d88ee4063d109eaa59`；本节文档提交后隔离分支 HEAD 推进至 `ca7f80516a5e9b417c0f4b22d9e0d37f4679aad2`，仅增加本报告记录，不改变本节所引用的被测代码 SHA。
- Stage 0 仍为 `IN_PROGRESS / NOT PASSED / NOT EXIT`；P4-19 状态不因本节改变。不得进入 Stage 1，不得同步生产。Stage 0 Exit 后仍必须先完成 Framework Design Freeze；Armbian systemd 现场证据仍须用户授权后单独取得。
