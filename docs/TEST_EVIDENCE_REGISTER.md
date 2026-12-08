# 隔离测试证据登记册

> 目的：把专题候选代码 SHA、当前分支 HEAD、精确 GitHub Actions Run、运行结果和证据边界放在同一处，避免用分支最新文档提交代替实际被测代码提交。
>
> **权威边界：** 本登记册是测试仓库的证据索引，不是生产状态总控。生产当前状态、风险和授权以生产仓库 `docs/GOVERNANCE_MASTER.md` 为准。所有条目均为隔离测试证据；不自动授予生产同步权限。
>
> **快照日期：** 2026-12-08。表中分支 HEAD 是本轮证据盘点起点快照；随后文档整理提交不改变表中 Run 实际被测代码 SHA。当前分支 HEAD、PR 和 Actions 状态会变化，恢复时必须重新查询。

## 1. 已核实的成功候选证据

| 专题 | 隔离分支 | 分支 HEAD（盘点起点） | Run 实际测试代码 SHA | CI 证据 | Run 结果 | Run 后分支变化 |
|---|---|---|---|---|---|---|
| TS-RES-01 WifiLock Solution A | `test/trackingservice-wifilock-solution-a-2120cef` | `65289303b84f140b039f1e53698c20e76eac4da3` | `65289303b84f140b039f1e53698c20e76eac4da3` | [46817694652](https://github.com/shua00/rebackmyphone3test/actions/runs/46817694652) | 8/8 Jobs success | Run SHA 与盘点时分支 HEAD 相同 |
| TS-RES-02 WakeLock fix | `test/trackingservice-wakelock-ts-res02-fix` | `5fc356ccdd54198c8878506b04f91d3dd9a95f96` | `5fc356ccdd54198c8878506b04f91d3dd9a95f96` | [46820903943](https://github.com/shua00/rebackmyphone3test/actions/runs/46820903943) | 8/8 Jobs success | Run SHA 与盘点时分支 HEAD 相同 |
| TS-TEST-01 | `test/trackingservice-ts-test-01` | `da66d7c17f61f1e0c11ba0542bb67625d591489e` | `da66d7c17f61f1e0c11ba0542bb67625d591489e` | [46825787742](https://github.com/shua00/rebackmyphone3test/actions/runs/46825787742) attempt 2 | 8/8 Jobs success | Run SHA 与盘点时分支 HEAD 相同；attempt 2 是最终成功尝试 |
| TS-DB-06 Storage Pressure | `test/ts-db-06-storage-pressure` | `cae82b5e15d6a8a383ca4e97aa3d41d37dc213c0` | `e17ba9a649ceef7260e8be10a9e277fbbd5a1c9b` | [46833148923](https://github.com/shua00/rebackmyphone3test/actions/runs/46833148923) | 8/8 Jobs success | Run 后 36 个提交；逐文件 compare 仅 docs/ 变化，未发现运行时代码/测试变化 |
| TS-DB-07 Python Outbox Bounds | `test/ts-db-07-python-outbox-bounds` | `85b9472b8f121d8dd5d18b2df485c1998cf35add` | `7a8bf2e15e7bcd91daaad92d7c8755f2a30cd780` | [46855931048](https://github.com/shua00/rebackmyphone3test/actions/runs/46855931048) | 8/8 Jobs success | Run 后 13 个提交；逐文件 compare 仅 docs/ 变化，未发现运行时代码/测试变化 |
| TS-LC-01/02 当前 ServiceRegistrationGate 候选 | `test/ts-lc-01-02-registration-race` | `cb69f75d64d3c46008871e3fd59366669c9559c5` | `7d8b510c579d9e07ef627ca74c0619e922eef764` | [47008816846](https://github.com/shua00/rebackmyphone3test/actions/runs/47008816846) | 8/8 Jobs success | Run 后 1 个提交；逐文件 compare 仅 docs/ 变化 |
| TS-LISTENER-01 No-op Reschedule | `test/ts-listener-01-noop-reschedule-prod-baseline` | `150d52398c34f1073310a4a1749429cbc64e52d9` | `5812c70fa09e52124ce9e7ecfcf95280339b071d` | [46883571471](https://github.com/shua00/rebackmyphone3test/actions/runs/46883571471) attempt 2 | 8/8 Jobs success | Run 后 2 个提交；compare 仅增加/修改专题文档。attempt 1 环境下载失败，attempt 2 成功 |
| TS-DATA-02 Log Upload Snapshot | `test/ts-data-02-log-upload-snapshot` | `a4e74c9e5f53c6b0c1b7b515c117047c5d53bf1e` | `27d242a5b2c0f29f651f38fbdf6c3b080c730b8a` | [47047132814](https://github.com/shua00/rebackmyphone3test/actions/runs/47047132814) | 8/8 Jobs success | Run 后 5 个提交；逐文件 compare 仅 docs/ 变化 |
| TS-NET-01 Python Listener P0 Harness | `test/ts-net-01-p0-ingress-lease-20261205` | `c3c9f546c7cddf1d66b3e5f763190c9cd676f0b9` | `07aadce80e2657de1951daeb0d9ff54adaff57b6` | [47982911095](https://github.com/shua00/rebackmyphone3test/actions/runs/47982911095) | 7 Jobs success；Android Build skipped（路径过滤） | Run 后 1 个提交；compare 仅审计文档变化 |
| TS-NET-01 Python shutdown P4-15 | `test/ts-net-01-p0-ingress-lease-20261205` | `0cc3a8951d6abd58f8eb9d51e7f9a4f1cbce6df1` | `0cc3a8951d6abd58f8eb9d51e7f9a4f1cbce6df1` | [48027387023](https://github.com/shua00/rebackmyphone3test/actions/runs/48027387023) | 7 Jobs success；Android Build skipped；Python 659 tests / 1 skipped | Run head_sha 精确匹配；后续仅文档更新待 compare |

### 1.1 TS-LC-01/02 另一套历史候选（不可与当前候选混用）

| 候选 | 分支 | Run 实际测试代码 SHA | CI | 当前说明 |
|---|---|---|---|---|
| registrationLock 旧候选 | `test/ts-lc-01-02-registration-destroy-race-prod-baseline` | `d311be6745e7e2a7d4c260def6e462568caa6010` | [46881280116](https://github.com/shua00/rebackmyphone3test/actions/runs/46881280116)，8/8 Jobs success | 对应 Draft PR #4；与当前 `ServiceRegistrationGate` 候选不是同一实现。两套测试结果不得合并成一项证据 |

## 2. 已核实的失败历史分支

以下失败记录是历史候选/交叉验证证据，不应作为当前成功候选的 CI 结果，也不应直接推断生产代码缺陷。

| 分支 | Run | 结果 | 说明 |
|---|---|---|---|
| `test/trackingservice-wakelock-baseline-3cd9def` | [46818936707](https://github.com/shua00/rebackmyphone3test/actions/runs/46818936707) | failure | WakeLock 历史基线 |
| `test/trackingservice-wakelock-tsres01-crosscheck` | [46819761023](https://github.com/shua00/rebackmyphone3test/actions/runs/46819761023) | failure | WakeLock/TS-RES-01 交叉验证历史候选 |
| `test/trackingservice-wifilock-94f7dcda` | [46806955520](https://github.com/shua00/rebackmyphone3test/actions/runs/46806955520) | failure | WifiLock Solution A 前置历史候选 |
| `feature/lan-p2p-v2-only`（测试仓库） | [46765399546](https://github.com/shua00/rebackmyphone3test/actions/runs/46765399546) | failure | 测试仓库历史 feature 分支；不是当前 TS-NET-01 隔离分支 |

## 3. 使用规则

1. **区分四种 SHA：** 生产 Baseline SHA、隔离 Candidate 被测代码 SHA、当前隔离分支 HEAD、报告文档提交 SHA。它们可能不同，必须分别记录。
2. **CI 绑定实际 Run head SHA：** 以 Actions Run API 返回的 `head_sha` 为准，不以当前分支 HEAD 或报告文字猜测。
3. **Run 状态精确表达：** `success`、`failure`、`cancelled`、`skipped` 分开记录。Job skipped 不等于 success；整个 workflow success 也不能把 skipped job 写成通过。
4. **后续文档提交：** 若 Run 后的分支提交经 compare 证明只改文档，可说明被测代码未变化；若含运行时代码、测试、依赖、协议或 workflow 变化，必须重新验证，不能沿用旧 Run。
5. **无 Run 记录：** “未找到当前 HEAD 的 Push Run”只代表没有该精确 SHA 的 Push 事件证据，不等于通过或失败。
6. **生产边界：** 隔离 CI 只证明该候选和指定测试环境。生产同步必须单独授权；生产 CI、设备验收和 Stage 0 Exit 仍分别判断。
7. **维护：** 新增/替换候选、Run 或分支时，更新本登记册和 `docs/README.md`；候选被替代时保留历史记录并明确标记，不直接删除分支或报告。

## 4. 当前未覆盖专题提示

- TS-NET-01 整体仍 OPEN；Python P0 Harness 子批完成不代表 Android 多网络/OEM、物理 LAN、Armbian systemd 或资源预算已验证。
- TS-NET-02 尚未形成与本登记册同等级的独立隔离候选和完整动态矩阵。
- TS-DB-01～05 的断电、强杀、磁盘故障和长期数据库空间行为仍有独立证据缺口。
- TS-DATA-02 的单设备现场验证不代表多设备、热点/VPN/移动数据切换和真实中途断连均通过。
- TS-RES-01/02 自动化 CI 不代表全部 OEM 后台限制与真实资源预算已完成。
