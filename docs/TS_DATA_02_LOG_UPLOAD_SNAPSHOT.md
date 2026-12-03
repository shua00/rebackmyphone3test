# TS-DATA-02：日志上传快照与并发清理隔离验证

> 日期：2026-12-03  
> 仓库：`shua00/rebackmyphone3test`  
> 隔离分支：`test/ts-data-02-log-upload-snapshot`  
> 验证基线：`85b9472b8f121d8dd5d18b2df485c1998cf35add`  
> 当前代码验证提交：`5bbb78ece24cad2773574be0612df6e6a10891cc`  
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

测试使用 Robolectric 文件系统和确定性调用；不等于真实 Android 文件系统、真实网络上传或系统进程强杀测试。当前没有对 HTTP 服务端响应/断网进行端到端故障注入。

## 4. CI 证据

- Run：[47021532733](https://github.com/shua00/rebackmyphone3test/actions/runs/47021532733)
- Head SHA：`5bbb78ece24cad2773574be0612df6e6a10891cc`
- 结果：`completed / success`，8/8 Jobs 成功。
- 成功任务：Python 全套测试、Windows Socket Binding、Linux/Windows 三节点模拟器、Linux/Windows Rescue2 模型、Android 单元测试与 Debug/Slim Release APK 构建。
- Artifact：`app-diagnostic-and-slim-apks`，820,553 bytes，ID `15680670168`。

较早提交也曾运行完整 CI；最终判定只采用上述与最新代码提交 SHA 精确对应的 Run。

## 5. 验证边界与遗留事项

- 当前证据等级：E3（隔离分支自动化回归与完整 CI）。
- 尚未完成：独立代码审查、Android 真机/OEM 文件系统验证、真实上传中断/服务端响应故障注入、长时间上传期间持续日志增长测试。
- 失败上传的保留语义由快照释放/重试单元测试覆盖，但尚未以可控 HTTP 服务端完成完整上传失败集成测试。
- 该候选没有解决日志内容脱敏、归档策略或 7 天保留期限设计；这些不属于本专题。
- 生产分支代码、生产测试、生产工作流均未修改；生产同步需要独立审查和用户另行授权。

## 6. 变更范围

相对隔离分支基线，代码变更涉及：
- `FileLogger.java`：快照封存、上传租约、快照清理及保留清理保护。
- `TrackingService.java`：上传流程读取快照，成功后清理快照，finally 释放租约。
- `FileLoggerUploadSnapshotTest.java`：四项快照/租约/清理回归测试。
- `.github/workflows/build.yml`：隔离分支触发过滤加入本专题分支。

未修改测试仓库 `main` 的 workflow；重新核验发现本专题分支本身已能触发完整 CI。未修改生产仓库任何文件。

## 7. 下一步

保持隔离候选，不合并、不生产同步。先完成独立审查；若审查发现问题，继续在本隔离分支修正并重新跑完整 CI。独立审查和真机证据通过后，再单独向用户申请生产同步授权。
