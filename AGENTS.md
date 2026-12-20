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
