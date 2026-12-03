# TS-DATA-02：日志上传快照与并发清理隔离验证

> 日期：2026-12-03  
> 仓库：`shua00/rebackmyphone3test`  
> 隔离分支：`test/ts-data-02-log-upload-snapshot`  
> 验证基线：`85b9472b8f121d8dd5d18b2df485c1998cf35add`  
> 当前代码/测试验证提交：`27d242a5b2c0f29f651f38fbdf6c3b080c730b8a`  
> 生产仓库代码：未修改；未同步；未合并。

## 1. 风险与根因

原 `TrackingService.uploadLog()` 在上传前捕获 `File[]`，网络请求成功后按原路径直接删除文件。上传期间活动日志可能继续追加或轮转，导致旧路径重新指向新活动日志，或者上传内容与并发写入交错。

此外，`FileLogger.cleanOldLogs()` 会在日志写入时按 7 天保留期限清理归档文件。快照封存后若仍被该清理逻辑选中，旧快照可能在上传读取期间被删除。

## 2. 隔离候选实现

- 由 `FileLogger` 单线程文件执行器串行封存活动日志与归档日志；上传线程只读取封存后的快照文件。
- 封存使用同目录重命名，活动日志路径可立即重新创建并继续写入。
- 上传成功且 `clearAfter=true` 时，仅删除本次快照文件；不再按封存前的原路径删除。
- 上传失败或 `clearAfter=false` 时保留快照，释放上传租约后允许后续上传重新收集。
- 使用单一 `AtomicBoolean` 上传租约拒绝重叠快照，避免并发上传重复封存/清理。
- 上传租约有效期间，普通 7 天保留清理跳过 `device_log_upload_*` 快照，避免活动上传被后台清理打断。
- 未新增线程池、定时器、第三方依赖或常驻任务；沿用原上传线程和 FileLogger 单线程执行器。

## 3. 自动化回归覆盖

新增 `FileLoggerUploadSnapshotTest`，覆盖：

1. 成功清理只删除封存快照，上传期间新建的活动日志保留。
2. `clearAfter=false` 保留快照，供后续重试。
3. 同一时间只允许一个上传快照租约；释放后可以重新创建快照。
4. 将快照修改时间设置为超过 7 天，在上传租约仍有效时执行保留清理，确认快照不会被删除。
5. 连续模拟 8 次失败上传重试，确认已封存快照文件名和原始显示名保持稳定，不会反复嵌套 UUID 前缀。
6. 第二个文件封存失败时，注入成功回滚，确认先前文件恢复原路径，既有快照不受影响。
7. 第二个文件封存失败且回滚也失败时，确认已封存文件仍保留为可发现快照，并在下一次快照创建时与既有快照、活动日志一起恢复收集。

测试使用 Robolectric 文件系统和确定性调用。rename失败通过方法参数注入，不改变生产默认路径（仍使用 `File.renameTo()`）；验证了回滚成功及回滚失败后的数据可恢复性，但不等于真实 Android/OEM 文件系统在空间不足、权限拒绝、跨设备挂载等条件下的rename行为。

## 4. 第二轮真实 HTTP 故障注入与 CI 证据

新增 `TrackingServiceUploadLogHttpTest`，使用本地可控 `ServerSocket` HTTP 服务端，直接调用真实 `TrackingService.uploadLog()` 上传线程，不 mock FileLogger 快照流程；上传期间通过真实 `FileLogger.log()` 追加日志，并以 `fileExecutor` 队列屏障等待实际文件写入及其内置保留清理执行：

1. HTTP 200：服务端收到完整请求体后暂缓响应；测试在上传等待期间追加新日志，并把上传快照时间改为超过 7 天后触发 `cleanOldLogs()`；确认活动快照未被保留清理删除；服务端返回 200 后确认只清理上传快照，新活动日志仍保留。
2. HTTP 503：服务端收到完整请求体后返回 503；确认上传线程释放租约，未过期的上传快照仍保留供重试。

测试服务器检查 POST 路径、Content-Length 和非空 gzip 请求体。此测试覆盖本地环回 HTTP 的成功/服务端失败响应，不等于蜂窝/Wi-Fi真实断网、TLS、远端服务器中途断连或 OEM 文件系统验证。

- 第二轮 HTTP 故障注入 Run：[47026439909](https://github.com/shua00/rebackmyphone3test/actions/runs/47026439909)，head `ec2cae48ff9d6b6d0566af6a0a0fcd5add983dc5`，8/8 Jobs 成功。
- 重试文件名修复 Run：[47040001292](https://github.com/shua00/rebackmyphone3test/actions/runs/47040001292)，head `90c3714c58f8cd325f49e7ea41f9218282e48378`，8/8 Jobs 成功。
- HTTP/真实 FileLogger写入路径 CI Run：[47040906634](https://github.com/shua00/rebackmyphone3test/actions/runs/47040906634)，head `0e285c540c241088ea50d3d2c385e2cf1e43b004`，8/8 Jobs成功。
- rename失败/回滚故障注入最终 CI Run：[47047132814](https://github.com/shua00/rebackmyphone3test/actions/runs/47047132814)，head `27d242a5b2c0f29f651f38fbdf6c3b080c730b8a`，`completed / success`，8/8 Jobs成功。
- 最新成功任务：Python全套测试、Windows Socket Binding、Linux/Windows三节点模拟器、Linux/Windows Rescue2模型、Android `testDebugUnitTest`、Debug APK与Slim Release APK构建。
- 最新 Artifact：`app-diagnostic-and-slim-apks`，821,100 bytes，ID `15690837311`。

先前纯快照 CI Run `47021532733`（8/8）作为基础证据；第二轮本地 HTTP 故障注入最终采用 Run `47026439909`，其 head SHA 与代码提交 `ec2cae48ff9d6b6d0566af6a0a0fcd5add983dc5` 精确一致。第三轮修复重试文件名增长后，Run `47040001292` 与代码提交 `90c3714c58f8cd325f49e7ea41f9218282e48378` 精确一致；第四轮增加真实FileLogger写入路径后，Run `47040906634` 与提交 `0e285c540c241088ea50d3d2c385e2cf1e43b004` 精确一致；第五轮rename失败/回滚故障注入最终采用 Run `47047132814`，与代码/测试提交 `27d242a5b2c0f29f651f38fbdf6c3b080c730b8a` 精确一致。


- 二次代码审查补充修正：`TrackingService.uploadLog()` 的 `HttpURLConnection` 现在在 `finally` 中统一 disconnect；即使建立连接后读取/写入/响应处理抛异常，也会释放连接，再释放上传快照租约。此前只在正常响应路径调用 disconnect。

## 4.1 B级多视角反向审查与修正

- 审查等级：B级受控替代审查，不是A级独立人员审查；候选主要作者与审查执行者并未形成真正独立的人员审查关系。
- 审查发现：原实现对失败上传留下的 `device_log_upload_*` 快照，在每次重试时再次添加 UUID 前缀。文件名会按重试次数持续增长，可能在常见文件系统单文件名长度限制附近导致后续 `renameTo()` 失败，使长期失败后的日志无法顺利重新封存上传。
- 最小修正：重试时直接复用已封存的 `device_log_upload_*` 文件，不再重复重命名；本次新封存文件单独跟踪，重命名失败时只回滚本次新封存项，不影响此前保留的快照。
- 新增 `repeatedFailedUploadRetriesDoNotGrowSnapshotFileName`，连续执行 8 次“释放租约但保留快照→重新创建快照”，断言文件名、显示名和文件本身均稳定。
- 修正提交：`90c3714c58f8cd325f49e7ea41f9218282e48378`；Run `47040001292`，8/8 Jobs 成功。随后将HTTP集成测试中的并发追加改为真实 `FileLogger.log()` 写入，并等待 `fileExecutor` 队列屏障，确认实际写入路径触发的7天保留清理不会删除上传中的快照；测试提交 `0e285c540c241088ea50d3d2c385e2cf1e43b004`，最终Run `47040906634`，8/8 Jobs成功。
- B级审查后追加rename失败故障注入：部分文件封存后，后续文件rename返回失败；分别验证回滚成功恢复原路径，以及回滚失败时已封存文件继续保留并可由下一次快照创建重新发现。对应最终Run `47047132814`，8/8 Jobs通过。
- 对当前候选进行并发/生命周期、异常与资源释放、数据一致性/清理策略、测试有效性和反向审查后，未再确认其他静态代码阻塞项；这不证明真实 Android/OEM 文件系统行为，也不替代A级审查。

- 当前证据等级：E3（隔离分支 FileLogger 单元回归 + TrackingService 本地 HTTP 集成故障注入 + 真实 FileLogger.log() 并发写入/保留清理路径 + 完整 CI）。
- 审查状态：B级多视角反向审查已完成（有明确限制）；A级独立人员审查仍缺少审查账号/人员，不能将B级写成独立审查通过。
- 尚未完成：Android 真机/OEM 文件系统验证、真实网络断网/远端服务端中途断连、长时间上传期间持续日志增长测试。
- 失败上传的保留语义由快照释放/重试单元测试覆盖，但尚未以可控 HTTP 服务端完成完整上传失败集成测试。
- 该候选没有解决日志内容脱敏、归档策略或 7 天保留期限设计；这些不属于本专题。
- 生产分支代码、生产测试、生产工作流均未修改；本专题属于数据安全/日志保留高风险，B级不能自动放行生产同步。生产同步仍需A级审查或用户在充分披露残余风险后明确作出例外决策，并另行取得具体生产同步授权。

## 6. 变更范围

相对隔离分支基线，代码变更涉及：
- `FileLogger.java`：快照封存、上传租约、快照清理及保留清理保护。
- `TrackingService.java`：上传流程读取快照，成功后清理快照，finally 释放租约。
- `FileLoggerUploadSnapshotTest.java`：七项快照/租约/清理/连续重试/rename失败与回滚恢复回归测试。
- `.github/workflows/build.yml`：隔离分支触发过滤加入本专题分支。

未修改测试仓库 `main` 的 workflow；重新核验发现本专题分支本身已能触发完整 CI。未修改生产仓库任何文件。

## 7. 下一步

保持隔离候选，不合并、不生产同步。B级反向审查已识别并修复连续重试文件名增长问题；rename失败及回滚成功/失败后的恢复路径已完成隔离自动化验证；下一步补充 Android 真机/OEM 文件系统、真实网络中断/远端中途断连和长时间日志增长证据。A级独立审查仍未完成；生产同步必须另行取得用户明确授权，B级本身不构成放行。
