# Sentinel 发版与签名指南（Release Guide）

本文档说明如何从零完成 Sentinel Android Release 签名配置、GitHub Actions 自动化发版与产物校验。

---

## 1. 本地生成 Release Keystore（一次性配置）

> **安全红线**：签名私钥（`.jks` / `.keystore`）与 `keystore.properties` **绝对禁止提交到 Git 仓库**（已在 `.gitignore` 中拦截）。请务必将 `.jks` 与密码备份至密码管理器，一旦丢失将导致后续版本无法覆盖升级安装。

在仓库根目录执行辅助脚本（默认生成在仓库外上级目录 `..\sentinel-release.jks`）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1
```

可选参数：

- `-OutputPath`：指定输出路径，默认 `..\sentinel-release.jks`
- `-Alias`：密钥别名，默认 `sentinel`
- `-ValidityDays`：有效天数，默认 `10000`
- `-WriteLocalProperties`：在仓库根目录写出未追踪的 `keystore.properties`（供本地执行 `assembleRelease` 使用）

脚本运行过程中可选择手动输入密码或直接回车自动生成 24 位高强度随机密码。

---

## 2. 配置 GitHub Actions 4 个签名 Secrets

将生成的 `.jks` 转为单行 Base64 字符串并复制到剪贴板：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("..\sentinel-release.jks")) | Set-Clipboard
```

前往 GitHub 仓库页面：**Settings → Secrets and variables → Actions → New repository secret**，依次添加以下 4 个 Secrets：

| Secret 名称 | 说明 | 示例 / 来源 |
| --- | --- | --- |
| `KEYSTORE_BASE64` | `.jks` 文件的 Base64 编码内容 | 上一步剪贴板内容 |
| `KEYSTORE_PASSWORD` | Keystore 仓库密码（`storepass`） | 生成脚本输入或输出的密码 |
| `KEY_ALIAS` | 密钥别名 | `sentinel` |
| `KEY_PASSWORD` | 密钥密码（`keypass`） | 生成脚本输入或输出的密码 |

---

## 3. 递增版本号并准备发版提交

1. 编辑 `app/build.gradle.kts`，递增 `versionCode` 与 `versionName`（例如从 `1` / `"0.1.0"` 升至 `2` / `"0.2.0"`）。
2. 更新 `CHANGELOG.md`，将「开发中」下的变更整理归档至对应版本标题下。
3. 提交并发起 PR 合并至 `main` 分支，确认 `.github/workflows/ci.yml` 全绿通过（单元测试 + Debug APK 编译）。

---

## 4. 打 Tag 触发自动构建与 GitHub Release

确保本地 `main` 分支已拉取最新代码且工作区干净：

```bash
git checkout main
git pull origin main
git tag -a v0.2.0 -m "Release v0.2.0"
git push origin v0.2.0
```

推送符合 `v*.*.*` 格式的 Tag 后，`.github/workflows/release.yml` 将自动执行：

1. 拉取并严格校验 `sherpa-onnx-1.13.0.aar` 的 SHA-256。
2. 运行 `:app:testDebugUnitTest` 单元测试。
3. 解码 `KEYSTORE_BASE64` 并通过环境变量注入 `RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`，执行 `./gradlew :app:assembleRelease --console=plain`。
4. 将签名产物重命名为 `Sentinel-v0.2.0-arm64-v8a.apk`，生成 `SHA256SUMS.txt`。
5. 自动创建 GitHub Release 并上传 APK 与 `SHA256SUMS.txt`（开启 `generate_release_notes: true`）。

> 也可以在 GitHub **Actions → Release APK → Run workflow** 手动触发 `workflow_dispatch` 验证签名打包流程（若在分支上触发而非 Tag，产物将保留在 Workflow Artifacts 中）。

---

## 5. 验证 Release APK 与 SHA-256

从 [GitHub Releases](https://github.com/banned104/Sentinel/releases) 下载 `Sentinel-v0.2.0-arm64-v8a.apk` 与 `SHA256SUMS.txt` 到同一目录后校验：

### Linux / macOS

```bash
sha256sum -c SHA256SUMS.txt
```

### Windows PowerShell

```powershell
Get-Content SHA256SUMS.txt
(Get-FileHash .\Sentinel-v0.2.0-arm64-v8a.apk -Algorithm SHA256).Hash.ToLowerInvariant()
```

### 验证 APK 签名证书（可选，需要 Android Build Tools `apksigner`）

```bash
apksigner verify --print-certs Sentinel-v0.2.0-arm64-v8a.apk
```
