# Plan 5（P3 工程与工具链）：PowerShell 调试脚本修复与构建供应链加固

任务 ID：`20261211-p3-scripts-and-build-hygiene`
总路线图：[20261211-remediation-roadmap/Plan.md](../20261211-remediation-roadmap/Plan.md)
当前状态：[Progress.md](Progress.md)

---

## 一、背景与要解决的核心问题

解决日常开发部署脚本中的明确运行故障、Windows PowerShell 5.1 兼容性及供应链校验缺口：
1. `scrcpy.ps1` 传递含空格标题参数给 `Start-Process` 导致拆参直接启动失败；
2. `pull-logs.ps1` / `pull-transcripts.ps1` 未清洗无线 ADB `ip:port` 冒号导致 Windows 建目录必崩；
3. `download-sherpa-onnx.ps1` / `setup-toolchain.ps1` 直接下载到最终路径，断网中断永久污染缓存；
4. 多个脚本未校验 `sdkmanager` / `adb` / `logcat` 退出码，断连被误报为“无文件”；
5. 缺少 PowerShell 5.1 TLS 1.2 显式启用、SHA-256 完整性校验、`gradle-wrapper.properties` 哈希校验及自适应图标 `<monochrome>` 层。

---

## 二、修复目标与范围

### WP-5.1：修复高频失败的设备调试脚本（High）
- **`scripts/scrcpy.ps1`**：为含空格参数显式加双引号（或改用正确引用策略）并配合 `-PassThru` 校验进程是否异常秒退。
- **`scripts/pull-logs.ps1`、`scripts/pull-transcripts.ps1`**：拼接 `_local_pulls\$SafeSerial` 前将 `$TargetSerial` 中 Windows 非法路径字符（`:`、`/`、`\` 等）替换为 `_`，兼容无线 ADB 调试。
- **`scripts/download-sherpa-onnx.ps1`、`scripts/setup-toolchain.ps1`**：统一下载到 `.tmp` 临时文件，校验成功后再原子 `Move-Item -Force` 落盘，彻底杜绝半成品污染缓存。

### WP-5.2：退出码校验、断连区分、TLS 1.2 与安全转义（Medium/Low）
- **退出码与断连区分**（`_device-common.ps1`、`setup-toolchain.ps1`、`pull-logs.ps1`、`pull-transcripts.ps1`、`deploy-phone.ps1`、`watch-logs.ps1`）：
  - 在 `adb devices -l`、`sdkmanager.bat`、`logcat` 后严格检查 `$LASTEXITCODE -ne 0`；
  - 远端目录探测改为 `test -d "..." && echo EXISTS || echo MISSING` 配合 `$LASTEXITCODE -eq 0`，区分“设备断连”与“远端目录缺失”；
  - `watch-logs.ps1` 补全 `SpeakerAnalyzer`、`HealthMonitor` 等新增日志 tag，避免被 `*:S` 静默。
- **下载安全与临时目录清理**（`download-sherpa-onnx.ps1`、`push-models.ps1`、`setup-toolchain.ps1`）：
  - 顶部显式开启 TLS 1.2：`[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12`；
  - 为固定版本下载产物补充 `Get-FileHash` SHA-256 校验；
  - `push-models.ps1` 远端路径改单引号安全转义防文件名命令注入；解压流程使用 `try/finally` 清理临时目录，目录缓存采用临时目录 + 原子重命名。
- **`scripts/build.ps1`**：仅在环境变量为空时填充默认 `D:\AllSoftwares\...` 路径，避免覆盖用户自定义环境或污染调用方父进程环境。

### WP-5.3：构建可复现性与图标资源规范化（Low）
- **`gradle/wrapper/gradle-wrapper.properties`**：补充官方 Gradle 8.11.1 的 `distributionSha256Sum`。
- **自适应启动图标**（`ic_launcher.xml`、`ic_launcher_round.xml`）：补充 `<monochrome>` 单色图层支持 Android 13+ 主题图标，并补齐向量或分密度前景资源。

---

## 三、验证与验收标准

| 验收项 | 验收方式 | 预期结果 |
| --- | --- | --- |
| AC-501 投屏与无线拉取 | 执行 `scrcpy.ps1` 及无线 ADB (`ip:5555`) 执行 `pull-logs.ps1`/`pull-transcripts.ps1` | `scrcpy` 正常弹窗，无线序列号安全落盘无路径异常 |
| AC-502 断点下载防污染 | 模拟下载中途异常中断后重跑下载脚本 | 不残留残缺缓存，重跑自动重新拉取并校验哈希通过 |
| AC-503 断连报错准确 | 设备拔线/错误序列号运行 `pull-logs.ps1` / `deploy-phone.ps1` | 返回非零退出码并明确报设备断连，不再误报“无文件” |
| AC-504 Gradle Wrapper 校验 | 清理 Wrapper 缓存后执行 `build.ps1 :app:testDebugUnitTest` | 通过 `distributionSha256Sum` 校验并构建成功 |
