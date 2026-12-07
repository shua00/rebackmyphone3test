# TS-NET-01 Python 三服务进程退出治理审计

> 状态：`IN_PROGRESS`。chat.py 与 rescue2.py 已通过隔离 CI 子进程验收；server2.py 尚未接入。本文只记录隔离分支证据；不构成生产分支合并或 Stage 0 Exit。

## 1. 范围与硬约束

- 仓库：`shua00/rebackmyphone3test`
- 分支：`test/ts-net-01-p0-ingress-lease-20261205`
- 当前代码基线：`d9c4dd4eafdd2c231c4c926c7c1ccc758021d0f3`
- 生产分支 `feature/lan-p2p-v2-only` 运行时代码只读；本专题修复只在隔离分支进行。
- 未获单独授权，不修改协议、SQLite schema、依赖和 CI workflow。
- 三服务范围：`chat.py`、`rescue2.py`、`server2.py`。当前只完成 chat.py 的首轮真实接入。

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

1. Rescue2 菜单 `input()` 阻塞及 SIGTERM/KeyboardInterrupt 的跨平台行为尚未接入统一 Coordinator。
2. Rescue2 UDP Listener、日志接收 Listener、Recovery Worker 的停止顺序和 Socket 关闭尚未接入。
3. Server2 TCP accept、health listener、UDP listener、offline detector、cmd cleaner、ThreadPoolExecutor 的退出及 worker deadline 尚未接入。
4. Coordinator callback 同步执行，无法安全强杀任意阻塞 callback；callback 超预算只报告。必须用真实子进程测量总停止时间。
5. chat.py UDP Listener / Recovery Worker 各执行 1 秒 bounded join；若仍存活，shutdown report 会标记 alive。bounded join 不等于强制线程终止。
6. 尚未在 Armbian systemd StopTimeout 10 秒环境、Termux 或 Windows 交互终端测量实际停止预算。
7. 本批未验证 LAN 消息收发、设备发现、真机网络路径或 Android 生命周期行为。

## 6. Stage 0 与下一步门槛

- Stage 0 总状态：`IN_PROGRESS / NOT EXIT`。TS-NET-01 的 chat.py 子项通过 CI，不代表 TS-LC-01、TS-DB-01、TS-RES-01、TS-NET-01、TS-DATA-02、TS-NET-02 六条线全部完成。
- 不得跳过框架冻结门槛，顺序必须是：

`Stage 0 Exit → Framework Design Freeze → Implementation`

- 下一批只处理 Rescue2；完成其真实子进程 SIGTERM/KeyboardInterrupt、Listener/Socket 释放、Worker 退出和发送权限撤销后，再独立处理 Server2。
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
