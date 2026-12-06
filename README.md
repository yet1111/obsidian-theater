<p align="center">
  <img src="docs/assets/hero-banner.png" alt="指尖剧场 Obsidian Theater" width="100%" />
</p>

<h1 align="center">指尖剧场（Obsidian Theater）</h1>

<p align="center">
  <strong>纯原生 Android 暗黑液态玻璃 AI 互动小说与角色卡阅读器</strong><br />
  Kotlin · Jetpack Compose · Material 3 · Room 离线金库 · 原生世界书 · 三协议 BYOK · GPL-3.0
</p>

<p align="center">
  <a href="https://github.com/weiyewu09-glitch/obsidian-theater/releases"><img src="https://img.shields.io/github/v/release/weiyewu09-glitch/obsidian-theater?style=flat-square&color=F6D89B&label=Release" alt="Release" /></a>
  <a href="https://github.com/weiyewu09-glitch/obsidian-theater/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/weiyewu09-glitch/obsidian-theater/ci.yml?style=flat-square&label=Android%20CI" alt="Android CI" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" alt="License: GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-30D158?style=flat-square" alt="Android 10+" />
</p>

无自建后端、无账号体系、无统计追踪；**自带你的 API Key（BYOK）**，在手机本地享受暗黑光学液态玻璃排版、原生世界书引擎、角色卡导入导出、玩家主控人设与剧照工坊。

> **开源说明**：本仓库为「指尖剧场」公开独立版（**空白壳阅读器**），不包含任何内置剧情、人物图片或第三方 API 密钥。导入你自己的角色卡并配置任意兼容接口即可开始体验。

---

## 界面与核心特性一览

<p align="center">
  <img src="docs/assets/reader-showcase.png" alt="暗黑液态玻璃阅读器、原生世界书与三协议金库展示" width="100%" />
</p>

<p align="center">
  <img src="docs/assets/architecture-privacy.png" alt="纯原生架构与零遥测隐私设计" width="100%" />
</p>

## 核心特性

- **暗黑液态玻璃阅读体验**：基于 Jetpack Compose + Material 3 + Haze 光学材质，支持全屏原图底图（2K 自适应解码，无廉价高斯模糊）、多套暗夜氛围主题、对话/旁白分层晶体气泡、流式揭字、120Hz 高刷适配、防抢滚手势仲裁与中文 IME 防跳光标。
- **三协议直连 BYOK（零官方后端）**：
  - 支持 **OpenAI 兼容**、**Anthropic**、**Google Gemini 原生** 三种上游协议；
  - 支持多线路配置、延迟测试、模型列表拉取、按书目绑定默认模型与思考强度映射；
  - 支持多版本重抽（Swipe）、编辑上一句重发、演前试走、灵感建议与场外导演备忘/记忆钉。
- **原生本地世界书引擎（Local Lorebook）**：
  - 完整支持关键词、正则、排除正则、次级条件（`AND_ANY` / `AND_ALL` / `NOT_ANY` / `NOT_ALL`）、常驻条目（`constant`）、阶段区间（`minStage`..`maxStage`）、冷却轮次与递归触发；
  - 内置安全正则静态校验与纳秒级超时熔断，杜绝恶意正则卡死主线程。
- **角色卡生态与主控人设**：
  - 支持导入 / 导出主流 **SillyTavern V2 / V3 角色卡（PNG / JSON）**，自动解析头像、封面、多开场白与内嵌世界书；
  - 支持 **AI 灵感工坊（Card Forge）** 本地辅助创建人设卡与多套**玩家主控面具**挂载。
- **本地剧照与相册管理**：支持配置直连生图通道，结合当前剧情生成角色剧照并设为书封/底图。
- **硬件级隐私与加密备份**：
  - 全本地 Room 离线金库存储，API Key 经 **Android Keystore AES-GCM** 加密保存；
  - 支持导出 / 恢复 `.zjvault` 全量加密备份（**Argon2id + AES-GCM** 口令加密）；
  - 全程强制 **HTTPS-Only**（`cleartextTrafficPermitted="false"`，仅信任系统根证书），零第三方统计/崩溃上报 SDK。

---

## 环境要求与从源码构建

### 环境要求
- **JDK**：17（推荐 Temurin / JetBrains Runtime 17）
- **Android SDK**：API 35（`compileSdk = 35`，`minSdk = 29` / Android 10+）
- **Gradle**：内置 Gradle Wrapper `8.10.2`

### 快速构建（零配置）

```bash
git clone https://github.com/weiyewu09-glitch/obsidian-theater.git
cd obsidian-theater

# 确保已配置 ANDROID_HOME（或复制 local.properties.example 为 local.properties 填写 sdk.dir）
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

Debug 安装包输出路径：`app/build/outputs/apk/debug/app-debug.apk`

### 构建签名 Release R8 包（可选）

通过环境变量提供你自己的签名证书（切勿将 keystore 或密码提交到 Git）：

```bash
export ZHIJIAN_RELEASE_STORE_FILE=/path/to/your-release.jks
export ZHIJIAN_RELEASE_STORE_PASSWORD=your-store-password
export ZHIJIAN_RELEASE_KEY_ALIAS=your-key-alias
export ZHIJIAN_RELEASE_KEY_PASSWORD=your-key-password

./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

---

## 快速上手（首次打开）

1. **配置模型线路**：在首页点击「配置主力模型」→ 添加你的 OpenAI 兼容 / Anthropic / Gemini 兼容 HTTPS 接口与 API Key → 测试连通并拉取模型。
2. **导入角色卡或共创**：在书架点击「导入角色卡」（支持 PNG / JSON 角色卡）或「AI 创作人设卡」。
3. **开始阅读**：进入书目即可开启本地互动小说，随时可挂载玩家主控人设、查看世界书触发状态、导出手稿或加密备份 `.zjvault`。

> **架构说明**：源码中 `data/network/` 保留了可选的本地伴侣网关抽象接口，但在开源独立版中通过 `BuildConfig.ALLOW_MAC_GATEWAY = false` 与 `BuildConfig.PUBLIC_EDITION = true` 编译期锁定关闭，运行时 100% 走本地离线金库与 HTTPS 直连通道。

---

## 隐私与安全

详见 [PRIVACY.md](PRIVACY.md)。本应用不收集任何聊天记录、角色设定或 API 密钥；所有数据仅保留在你的设备本地，网络请求仅直连你自己配置的 HTTPS 上游服务。

## 参与贡献

欢迎提交 Issue 与 Pull Request，编码规范与源码棘轮门禁详见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 开源协议

本项目基于 **GNU General Public License v3.0（GPL-3.0）** 开源，详见 [LICENSE](LICENSE)。
你可以自由学习、修改和分发本软件，但任何基于本项目的衍生分发版本必须同样以 GPL-3.0 开源并保留原始版权声明。
