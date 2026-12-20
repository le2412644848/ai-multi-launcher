# AI Multi Launcher · 多 AI 多账号隔离启动器

<p align="center">
  <img src="https://img.shields.io/badge/Version-v2.1.0-blue" alt="Version">
  <img src="https://img.shields.io/badge/Android-10%2B-green" alt="Android 10+">
  <img src="https://img.shields.io/badge/System%20WebView-115%2B-orange" alt="System WebView 115+">
  <img src="https://img.shields.io/badge/Proxy%20Core-Mihomo%20v1.19.35-purple" alt="Mihomo Core">
  <img src="https://img.shields.io/badge/UI-Material%203-informational" alt="Material 3">
  <img src="https://img.shields.io/badge/License-MIT-lightgrey" alt="MIT License">
</p>

把 **Muse、Cue、ChatGPT、Claude、Gemini、DeepSeek** 以及任意网站装进一个 App：每个账号一个完全独立的 WebView Profile（Cookie / 存储互不相通），并且可以各自走不同的代理出口。

本仓库 Fork 自 [jianghe-wanli/ai-multi-launcher](https://github.com/jianghe-wanli/ai-multi-launcher)（其上游为 [seekstars306/muse-launcher](https://github.com/seekstars306/muse-launcher)，均为 MIT License），重写了代理内核并改用 Material 3 界面。

## 界面预览

| 账号抽屉（出口与延迟一目了然） | 代理节点页 | 全局设置 | 添加账号 |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/drawer.png" width="200"> | <img src="docs/screenshots/nodes.png" width="200"> | <img src="docs/screenshots/settings.png" width="200"> | <img src="docs/screenshots/add_platform.png" width="200"> |

## 功能

### 多平台 · 多账号真隔离
- 内置 6 个 AI 平台，也可添加任意 `http/https` 网站；侧栏按平台筛选、按名称 / 标签 / 域名搜索。
- 基于 AndroidX WebKit `ProfileStore` + `WebViewCompat.setProfile`：每个账号独立 Cookie、存储、缓存与代理认证状态，按内存动态回收不活跃页面（回收不会掉登录）。
- AI 团队群聊（总管 + 多角色派工）、跨账号任务看板、媒体下载、桌面快捷方式、全屏沉浸等。

### 代理内核（内置 Mihomo）
- **多账号同时走各自的出口**：账号在后台、群聊在多个账号间轮转时，每个账号的请求始终走它自己的节点，不会被前台账号"带走"。
- **失败即断网，绝不回落直连**：节点缺失、手动代理无效或核心异常时页面直接打不开，并在错误页说明原因；冷启动时页面会等路由就绪再加载。
- **节点来源**：Clash YAML / Base64 订阅（自动处理重定向、gzip、BOM，显示已用流量与到期时间），或单条 / 多条分享链接：`vless`（含 Reality、xhttp）/ `vmess` / `trojan` / `ss` / `ssr` / `hysteria2` / `hysteria` / `tuic` / `anytls` / `wireguard` / `socks5` / `http`。Clash YAML 里的节点原样交给 Mihomo，Mihomo 支持的协议都能用。
- **每账号出口模式**：直连 / 手动代理（http、https、socks5，可带账密）、指定节点、自动轮询（不同账号尽量分到不同节点）、自动最快。
- 并发测速、失效节点自动切换、导入前用 `mihomo -t` 校验并只剔除核心不认识的节点。
- **WebRTC 防泄露**（默认开启）：WebRTC 走 UDP、不经过代理，网页可借此拿到真实 IP，所以对走代理的账号禁用 `RTCPeerConnection`（直连账号不受影响）。
- **后台保持运行**（默认开启）：有账号走代理时用低打扰的前台服务防止系统冻结 App，后台对话与出口持续可用。
- 原生下载、更新检查也走对应账号的出口；系统下载器不走 App 代理，代理账号不会拿它兜底。

### 安全
- 网关端口、控制端口每次启动随机挑选；控制接口带随机密钥；网关需要认证，本机其他 App 无法借用你的节点或改写核心配置。
- 订阅与节点只保存在 App 私有目录。

## 按账号分流是怎么实现的

Android WebView 的代理设置（`ProxyController`）是整个 App 共用一份的，没法给某个 WebView 单独设代理。本项目的做法：

1. 所有 WebView 都指向同一个本地 Mihomo 网关（mixed 入站），网关要求代理认证。
2. 每个账号的 WebView 在收到 407 时用自己的用户名（`a<账号ID>`）和随机密码应答。WebView 的认证缓存按 Profile 隔离，所以各账号的凭证互不串用。
3. Mihomo 按 `IN-USER` 规则把每个用户送到该账号的出站（节点 / 手动代理 / DIRECT），其余一律 `REJECT`。
4. 账号的路由变化时热重载核心，并关闭该账号在网关上的旧连接，长连接不会停留在旧节点上。

相关代码：`ProxyRoutes`（路由表）、`MihomoCoreManager`（核心与配置）、`ProxyRoutingController`（与界面的衔接）、`ProxyHelper`（WebView 全局代理）。

## 从源码构建

需要 JDK 17 和 Android SDK（platform 34、build-tools 34）。

```bash
# 1. 拉取内置 Mihomo 核心（arm64-v8a 与 x86_64，写入 app/src/main/jniLibs/，不进仓库）
bash scripts/fetch-mihomo.sh

# 2. 单元测试（设置 MIHOMO_TEST_BIN 指向本机 mihomo 时，会用真实核心校验生成的配置）
./gradlew testDebugUnitTest

# 3. 构建
./gradlew assembleDebug     # 调试包，包名 com.jianghe.ailauncher.dev，可与正式版共存
./gradlew assembleRelease   # 正式包，产物在 app/build/outputs/apk/release/
```

**正式签名**：签名配置不进仓库。在 `local.properties` 写 `aml.signing.properties=<签名配置文件路径>`，或设置环境变量 `AML_SIGNING_PROPERTIES`，文件内容为 `storeFile / storePassword / keyAlias / keyPassword`。找不到时 release 退回 debug 签名（仅供自用）。

**Windows 注意**：项目路径与 SDK 路径不能含中文，否则 AGP 拒绝构建、单元测试找不到类、aapt2 找不到 `android.jar`。

**设备测试**：`./gradlew connectedDebugAndroidTest`。其中 `ProxyRoutingE2ETest` 需要宿主机在 `127.0.0.1:27990` 运行一个上游代理（模拟器内通过 `10.0.2.2` 访问），未运行时自动跳过。

## 持续集成与发布

`.github/workflows/android.yml`：
- 推送 / PR：拉取核心 → 单元测试（含真实 Mihomo 配置校验）→ 构建调试包并上传为构件。
- 推送 `v*` 标签：构建正式包，核对签名证书指纹后发布到 GitHub Releases（应用内更新会从这里检查新版本）。签名来自仓库 Secrets：`AML_KEYSTORE_BASE64`、`AML_STORE_PASSWORD`、`AML_KEY_ALIAS`、`AML_KEY_PASSWORD`。缺少 Secrets 时跳过 CI 发布，指纹不符时中止，都不会发出签名不一致、无法覆盖升级的安装包；此时用本地正式密钥构建后手动发布。
- 在 Actions 页手动运行（workflow_dispatch）：试运行，只构建正式包并核对签名证书，不发布。

## 系统要求

- Android 10（API 29）及以上
- Android System WebView 115 及以上（多 Profile 隔离依赖它）

## 致谢与协议

- 上游项目：[jianghe-wanli/ai-multi-launcher](https://github.com/jianghe-wanli/ai-multi-launcher)、[seekstars306/muse-launcher](https://github.com/seekstars306/muse-launcher)
- 代理核心：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- 本项目沿用 **MIT License**，详见 [LICENSE](LICENSE)。
