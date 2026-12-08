# LAN P2P 三节点仿真器跨平台运行指南（第一版）

> 目标：在不依赖 Android Studio、Android 设备或真实局域网的前提下，独立运行 LAN P2P 三节点确定性仿真测试。  
> 适用范围：`lan_p2p_three_node_simulator.py` 与 `tests/test_lan_p2p_three_node_simulator.py`。  
> 状态：GitHub Actions 的 Linux/Windows 三节点仿真矩阵已在 Push 与 PR 两条完整工作流中通过；用户本地 Windows/Linux、macOS 和 Docker 尚未实测。

## 1. 运行对象与边界

- 模型实现：仓库根目录 `lan_p2p_three_node_simulator.py`。
- 场景测试：`tests/test_lan_p2p_three_node_simulator.py`。
- 测试框架：Python 标准库 `unittest`。
- 该独立仿真测试文件当前不要求 Android SDK、Gradle、ADB 或真实网络接口。
- `requirements-lan-p2p.txt` 当前包含 `psutil>=5.9,<8`，用于 LAN P2P Python 测试/服务的其他部分；单独运行三节点仿真测试时，模型本身使用 Python 标准库，不需要为本文件安装额外第三方依赖。
- 仿真器是确定性参考模型，不是 Android 网络栈、路由器、Wi-Fi STA/AP 或 UDP 物理链路模拟器。

## 2. 统一运行命令

所有平台优先使用同一报告入口，避免为不同系统维护不同测试逻辑。入口仅依赖 Python 标准库，先完成 unittest discovery，再执行测试，并输出稳定的 JSON 摘要：

```bash
python tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py
```

如需执行整个 Python 测试集合（不只是仿真器）：

```bash
python -m pip install -r requirements-rescue2-admin.txt -r requirements-lan-p2p.txt
python -m unittest discover -s tests -v
```

完整测试集合涉及更多模块和依赖；不要将独立仿真测试的依赖边界套用到整个仓库。

## 3. Windows PowerShell

在仓库根目录执行：

```powershell
python --version
python tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py
```

如果当前环境使用 Python Launcher，也可先用 `py -3 --version` 确认版本，再将命令中的 `python` 替换为 `py -3`。

注意：GitHub Actions 除 Windows Socket Binding 专项 Job 外，另有 `windows-latest` 三节点仿真矩阵 Job，已在 Push 与 PR 两条完整工作流中实际运行并通过。该证据只代表 GitHub-hosted Windows Runner，不代表用户本地 Windows 已验证。

## 4. Linux / macOS Shell

在仓库根目录执行：

```bash
python3 --version
python3 tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py
```

当前 GitHub Actions 的 Linux Python Job 使用 `python3` 执行依赖安装、语法编译和完整 `unittest discover -s tests -v`。独立矩阵 Job 在 `ubuntu-latest` 与 `windows-latest` 使用 Python 3.13 执行同一三节点仿真文件和统一报告入口。矩阵已在 Push/PR 两条完整工作流中通过；T1—T5 历史 CI 曾报告 572 项 Python 测试通过。

## 5. Docker（可选隔离运行）

仓库当前没有将该仿真器专用 Docker 镜像作为已验证交付物。若本机已安装 Docker，可用官方 Python 镜像做一次临时隔离运行：

```bash
docker run --rm \
  -v "$PWD:/workspace" \
  -w /workspace \
  python:3.13-slim \
  python tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py
```

此命令只用于独立仿真测试；它不是仓库当前 CI 的等价镜像，也不验证 Docker 网络模式、真实接口绑定或容器资源限制。首次运行需要拉取镜像，因而依赖 Docker Hub 网络可达性。

## 6. 当前验证矩阵

| 环境 | 已有证据 | 当前结论 |
|---|---|---|
| GitHub Actions Linux | T1—T5 完整 Python 测试集合历史通过（572 tests）；提交 `d21e9142d6cb9614348673721baa0ce93273e8e8` 的专用三节点仿真 Job 在 Push/PR 两条 Run 均通过，完整 workflow 与 APK Build 也均成功 | <strong>矩阵及完整工作流均已验证通过</strong> |
| GitHub Actions Windows | Windows Socket Binding 专项测试通过；提交 `d21e9142d6cb9614348673721baa0ce93273e8e8` 的专用三节点仿真 Job 在 Push/PR 两条 Run 均通过，完整 workflow 与 APK Build 也均成功 | <strong>矩阵及完整工作流均已验证通过</strong> |
| 本地 Windows | 尚无本轮可核实的运行记录 | 待执行 |
| 本地 Linux | 尚无本轮可核实的运行记录 | 待执行 |
| macOS | 尚无本轮可核实的运行记录 | 未验证 |
| Docker Python 镜像 | 仅提供可执行命令，尚未运行 | 未验证 |

## 7. 运行记录要求

每次跨平台执行至少记录：

- 日期、操作系统及版本；
- Python 版本；
- 仓库分支与完整 commit SHA；
- 测试命令；
- 测试总数、通过、失败、跳过；
- 运行墙钟时间；
- 失败时保存完整输出、退出码和环境信息。

跨平台比较时固定 commit、测试集合、Python 版本和依赖；如环境无法完全一致，应明确标记差异。不要只记录“通过”，也不要把 Windows Socket Binding 专项通过写成 Windows 全量仿真通过。

## 8. 统一测试报告

跨平台 CI 使用 `tools/run_unittest_report.py`，报告入口本身为可复用的 Python 标准库工具。输出行以 `TEST_REPORT_JSON=` 开头，字段包括：发现数、实际运行数、通过/失败/错误/跳过数、预期失败与意外成功数、发现耗时、执行耗时、总耗时、Python 版本、平台标识和退出码。CI 日志保留 unittest 逐项结果及机器可读摘要，便于后续采集和比较。

计时边界：`discovery_seconds` 包含测试发现/加载；`execution_seconds` 包含 unittest 执行；`total_seconds` 覆盖发现与执行及报告准备。它们是测试进程内墙钟时间。`process_cpu_seconds` 是进程 CPU 时间，不等同墙钟时间。默认不启用内存跟踪；CI 矩阵额外执行一次显式启用 `--profile-memory` 的验证步骤，普通计时样本仍保持不启用；手动运行时显式增加该参数后，报告 `python_peak_traced_bytes`，它只代表 tracemalloc 跟踪到的 Python 分配峰值，不是进程 RSS、原生扩展内存或系统总内存，并且会带来额外测量开销。上述指标均不代表网络流量或整个 GitHub Workflow 耗时。

## 9. 报告入口首轮实测样本

新 runner 在提交 `23fcb90573dcfab1bad010a0460dff06df9881b1` 的 Push Run `46359469888` 与 PR Run `46359476067` 中均实际运行。两条 Run 的 Linux/Windows Job 都输出有效 `TEST_REPORT_JSON`，每端均发现并运行 38 项、38 项通过、失败/错误/跳过均为 0，退出码为 0。

Push Run 的 Linux/Windows `total_seconds` 分别为 0.018069s / 0.020134s；PR Run 分别为 0.016758s / 0.024786s。该样本仅验证计时报告链路，测试很短且 Runner/Python 环境并非完全一致，不用于性能排名。两条完整 Workflow 随后均完成且总体 `success`，APK Build 均成功。

## 10. 可选资源指标

报告入口默认采集低开销的 `process_cpu_seconds`（进程 CPU 时间）。如需 Python 堆分配峰值，可执行：

```bash
python tools/run_unittest_report.py --start-dir tests --pattern test_lan_p2p_three_node_simulator.py --profile-memory
```

启用后报告 `memory_profile_enabled=true` 与 `python_peak_traced_bytes`。该值来自 Python `tracemalloc`，仅覆盖被跟踪的 Python 分配，不代表进程 RSS、JNI/native 分配、子进程或系统总内存。内存跟踪会增加开销，因此默认计时步骤不启用；CI 另有独立的显式采样步骤验证该路径，结果与默认样本分开记录。

## 11. 可选资源采样首轮 CI 结果

在提交 `3338da5da01c0a1f3330d85f7c3374d75918f353` 的 Push Run `46360121483` 与 PR Run `46360127794` 中，Linux/Windows 均完成默认运行和 `--profile-memory` 运行。四个内存跟踪样本均为 38/38 通过、失败/错误/跳过为 0。Linux Python 堆峰值为 632,296 bytes，Windows 为 658,827 bytes（同一 Runner 镜像/执行批次中 Push 与 PR 结果一致）。

启用内存跟踪后的进程总耗时高于默认运行，说明采样本身存在可见扰动；因此普通回归默认不启用。数值仅为该测试进程的 tracemalloc Python 堆峰值，不可解释为应用或系统 RSS。短测试下 Windows `process_cpu_seconds` 曾出现 0.0，反映计时粒度不足，不能解释为 CPU 消耗为零。

最终结果（补充核验，2026-11-30）：Push Run `46360121483` 与 PR Run `46360127794` 均已 `completed/success`，两条完整 Workflow 的 Linux/Windows 三节点仿真、默认报告、`--profile-memory`、Python 验证、Windows Socket Binding、Android 变更检测及 APK Build 全部成功。完整工作流结论与矩阵 Job 结论现已闭环。

## 12. 初版下一步建议（2026-11-30，后续已复核）

1. 在用户本地 Windows/Linux 环境按统一报告命令执行，单独记录本地证据。
2. 选择性运行 `--profile-memory`，评估测量开销及指标对定位问题的实际价值。
3. Docker 运行应在实际执行并核对依赖、路径挂载与报告输出后，才升级为受支持环境。
4. 将统一报告入口推广到第二个适合仿真的业务模块前，先核实该模块测试发现边界与依赖；不复制业务模型或改变模型语义。


## 13. 完整 Workflow 最终验收补充（2026-11-30）

- 重新核查提交 `3338da5da01c0a1f3330d85f7c3374d75918f353` 对应 Push Run [46360121483](https://github.com/shua00/rebackmyphone3/actions/runs/46360121483) 与 PR Run [46360127794](https://github.com/shua00/rebackmyphone3/actions/runs/46360127794)，两条均为 `completed/success`，`head_sha` 均与该提交一致。
- 两条 Run 的 Linux/Windows 三节点仿真矩阵、默认统一报告步骤、独立 `--profile-memory` 步骤、Python 验证、Windows Socket Binding、Android 变更检测和 APK Build 全部 `completed/success`。
- 之前记录的 APK Build `in_progress` 是检查时的中间状态，现已由最终 Run 结论取代；不再保留为当前状态。
- 较早的资源指标提交 `8eefee8dce7cd5893b0e117c1a07b4494483ef4d` 对应 PR Run `46360022970` 也已最终 `completed/success`，包括 APK Build。
- 该证据只覆盖 GitHub-hosted Linux/Windows Runner 与 CI APK 构建；用户本地 Windows/Linux、macOS、Docker 和 Android 真机网络验收仍未因此获得验证。

## 14. 后续环境与资源采集建议（2026-11-30 复核）

1. 在用户本地 Windows/Linux 环境按统一报告命令执行，单独记录本地证据。
2. RSS 采样暂缓：当前三节点用例仅 38 项、默认运行约为几十毫秒，短时高频采样会显著扰动被测对象，低频采样又可能漏掉瞬时峰值；待更长时间或更高内存负载的测试场景出现后再评估。
3. 选择第二个适合仿真的业务模块做小规模试点，复用报告与公共测试基础设施，但保持业务模型独立。
4. macOS、Docker 仍未实测；不得把 GitHub-hosted Runner 结果外推到这些环境。


## 15. RSS 采样决策（2026-11-30）

当前不为三节点仿真报告入口增加 RSS 采样，理由如下：

- 当前测试集合为 38 项，默认运行仅几十毫秒；后台高频采样线程/进程会给短测试带来不可忽略的时间与调度扰动。
- 低频采样可能漏掉短暂峰值；提高采样频率又会改变被测进程的运行特征，得到的数字不一定更有代表性。
- `psutil` 已存在于 `requirements-lan-p2p.txt`，但独立三节点仿真报告入口刻意保持 Python 标准库依赖；为 RSS 采样给专用 Linux/Windows 矩阵增加依赖安装与采样逻辑，会扩大基础设施复杂度。
- 当前 `tracemalloc` 指标已明确覆盖范围与测量扰动，足以验证可选 Python 堆跟踪路径；它不等于 RSS，不能替代系统级内存指标。
- 重新评估触发条件：出现运行时间足够长、峰值内存成为实际风险、或需要比较多阶段/持续负载的仿真任务时，再设计独立 RSS 采样器，并通过空载对照量化采样扰动。

因此，本轮将 RSS 采样列为按需能力，不作为当前三节点测试的默认或强制 CI 步骤。
