# Progress — Plan 5（PowerShell 调试脚本修复与构建供应链加固）

- 关联计划：[Plan.md](Plan.md)
- 状态：`IN_PROGRESS`（本地语法、资源编译与 `build.ps1` 验证通过，待真机脚本实测）

## 工作包进度

- [x] WP-5.1 修复 `scrcpy.ps1` 窗口标题引号与 `-PassThru` 校验、`pull-logs.ps1`/`pull-transcripts.ps1` 无线 ADB `:` 清洗、`download-sherpa-onnx.ps1`/`setup-toolchain.ps1`/`push-models.ps1` `.tmp` 原子缓存落盘
- [x] WP-5.2 补齐 `_device-common.ps1` / `setup-toolchain.ps1` / `watch-logs.ps1` 退出码校验与远端断连区分、TLS 1.2、SHA-256 校验、`ConvertTo-ShSingleQuoted` 安全转义、`try/finally` 清理与 `build.ps1` 环境变量非覆盖恢复
- [x] WP-5.3 `gradle-wrapper.properties` 补齐 Gradle 8.11.1 `distributionSha256Sum` 与自适应图标 `<monochrome>` 单色矢量层

## 验证记录

- 本地验证：全部 10 个 `.ps1` 通过 PowerShell Parser 语法校验；`scripts/build.ps1 --version` 校验父进程环境变量未被污染；`ic_launcher_monochrome.xml` / `ic_launcher*.xml` 通过 `:app:processDebugResources` 与 Release 构建。
- 待验收：真机运行 `deploy-phone.ps1 -SkipBuild`、`pull-logs.ps1`、`watch-logs.ps1` 实测。

## 变更日志

- `2026-12-11`：完成 PowerShell 脚本与构建资源审查，建立计划。
- `2026-12-11`：完成 WP-5.1 ~ WP-5.3 全部落地与本地静态/构建验证。
