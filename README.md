# AI Multi Launcher · 多 AI 多账号隔离启动器

<p align="center">
  <img src="https://img.shields.io/badge/Version-v1.5.1--multi4-blue" alt="Version">
  <img src="https://img.shields.io/badge/Android-10%2B-green" alt="Android 10+">
  <img src="https://img.shields.io/badge/System%20WebView-115%2B-orange" alt="System WebView 115+">
  <img src="https://img.shields.io/badge/Proxy%20Core-Mihomo%20v1.19.35-purple" alt="Mihomo Core">
  <img src="https://img.shields.io/badge/License-MIT-lightgrey" alt="MIT License">
</p>

基于 [seekstars306/muse-launcher](https://github.com/seekstars306/muse-launcher)（MIT License）深度魔改的多平台 AI 聚合与多账号隔离 Android 启动器。支持 **Muse、Cue、ChatGPT、Claude、Gemini、DeepSeek** 及任意自定义网址，每个账号拥有完全独立的 WebView Profile 与内置 **Mihomo** 独立代理节点路由。

## 界面预览

| 多平台抽屉与节点状态 | 添加 AI 账号（双列网格） | 内置 Mihomo 代理节点池 | 账号节点策略配置 |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/drawer.png" width="210"> | <img src="docs/screenshots/add_platform.png" width="210"> | <img src="docs/screenshots/node_pool.png" width="210"> | <img src="docs/screenshots/config.png" width="210"> |

## 核心特性

- **多 AI 平台 + 自定义网址**：内置 Muse (`muse.ai`)、Cue (`cue.im`)、ChatGPT、Claude、Gemini、DeepSeek 6 大平台专属矢量图标与快捷入口，支持添加任意 `http/https` 网站。
- **单进程多账号真隔离**：基于 AndroidX WebKit `ProfileStore` + `WebViewCompat.setProfile`，每个账号独立 Cookie / Storage，互不串号；按内存动态 LRU 回收非活跃页面（2–3 个常驻，回收不掉登录）。
- **内置 Mihomo 核心与每号独立节点**：
  - 支持导入机场订阅链接（Clash YAML / Base64，自动处理重定向、gzip、BOM）或单条/多条节点链接（`vless` / `vmess` / `trojan` / `ss` / `hysteria2` / `tuic` / `anytls` / `socks5` / `http`）。
  - 底层为不同节点分配独立本地 `127.0.0.1` 端口，**多账号真正并发走不同出口 IP**，不依赖外部代理 App 也不占系统 VPN。
  - 支持 4 种账号节点模式：**直连/手动代理**、**自动轮询**（按账号分配不同节点防同 IP 关联，自动跳过机场到期/流量信息占位节点）、**自动最快**（8 并发测速选优）、**指定节点**。
  - 热重载前自动执行 `mihomo -t` 校验剔除异常节点，进程异常退出自动重启。
- **高效交互与视觉打磨**：
  - 深浅双色设计系统、分层卡片表面、语义延迟徽章与统一 24dp 矢量图标库。
  - 抽屉平台筛选条、名称/标签/域名搜索、长按账号快捷菜单（快切节点 / 刷新 / 配置 / 复制网址 / 删除）、节点池搜索与一键粘贴。
  - 完整保留原版桌面快捷方式、全屏沉浸、日夜模式同步、媒体下载以及 Muse 专属自动审批与任务面板。

## 从源码构建

1. 克隆仓库并拉取内置 Mihomo Android 二进制（`arm64-v8a` & `x86_64`）：

```bash
chmod +x scripts/fetch-mihomo.sh
./scripts/fetch-mihomo.sh
```

2. 运行单元测试并构建 Release APK：

```bash
./gradlew testDebugUnitTest assembleRelease
```

生成的分架构 APK 位于 `app/build/outputs/apk/release/`：
- `app-arm64-v8a-release.apk`（主流安卓真机）
- `app-x86_64-release.apk`（模拟器 / x86 平板）

## 系统要求

- Android 10（API 29）及以上
- Android System WebView ≥ 115（用于 Multi-Profile 多账号隔离）

## 致谢与协议

- 上游项目：[seekstars306/muse-launcher](https://github.com/seekstars306/muse-launcher)
- 代理核心：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- 本项目沿用 **MIT License**，详见 [LICENSE](LICENSE)。
