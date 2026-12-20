# AGENTS.md

## 构建与测试

- 首次克隆后先拉取内置 Mihomo 核心：`bash scripts/fetch-mihomo.sh`（写入 `app/src/main/jniLibs/`，不进仓库）。
- 单元测试：`./gradlew testDebugUnitTest`
- 调试包：`./gradlew assembleDebug`（包名 `com.jianghe.ailauncher.dev`，可与正式版共存）
- 正式包：`./gradlew assembleRelease`，产物在 `app/build/outputs/apk/release/`（arm64-v8a / x86_64 分包）。
- 需要 JDK 17、Android SDK（platform 34 / build-tools 34）。

## 签名

- 正式签名配置不进仓库：`local.properties` 里写 `aml.signing.properties=<签名配置文件路径>`，或设环境变量 `AML_SIGNING_PROPERTIES`。
  文件内容为 `storeFile / storePassword / keyAlias / keyPassword`。找不到时 release 退回 debug 签名。

## Windows 注意

- 项目路径和 SDK 路径都不能含中文：AGP 会拒绝，单元测试会 `ClassNotFoundException`，aapt2 找不到 `android.jar`。
- 本机环境：JDK `D:\DSH\workspace\android_tools\jdk`，SDK `D:\DSH\workspace\android-sdk`（指向 LegadoBuilder SDK 的目录联接），
  签名配置 `D:\DSH\keys\ai-multi-launcher-signing.properties`。

## 设备测试

- `./gradlew connectedDebugAndroidTest`（需要已启动的模拟器/真机，WebView ≥ 115）。
- `ProxyRoutingE2ETest` 需要宿主机 `127.0.0.1:27990` 上有一个上游代理（模拟器里是 `10.0.2.2:27990`），没有时自动跳过；
  跑完核对上游日志：只有「viaUpstream」账号的站点经过上游。
- 本机模拟器：AVD `auramail_test`（API 34），自带 WebView 113 太旧，需安装 Chromium 的 SystemWebView 并
  `adb shell cmd webviewupdate set-webview-implementation com.android.webview`；用 `-read-only` 启动不会改动 AVD。

## CI

- `.github/workflows/android.yml`：push/PR 跑单元测试（下载 Linux 版 Mihomo 设为 `MIHOMO_TEST_BIN`）并构建调试包；
  `v*` 标签用仓库 Secrets（`AML_KEYSTORE_BASE64` 等，已配置）签名，核对证书指纹（job 级 `AML_CERT_SHA256`）后发布 Release；
  缺少 Secrets 时跳过 CI 发布，指纹不符时中止。手动触发（`gh workflow run android.yml --ref main`）只构建并核对签名，不发布。
- 发新版：改 `app/build.gradle` 的 `versionCode` / `versionName`，提交推送后 `git tag vX.Y.Z && git push origin vX.Y.Z`。
