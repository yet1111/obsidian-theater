<p align="center">
  <img src="docs/assets/hero-banner.png" alt="Obsidian Theater" width="100%" />
</p>

<h1 align="center">Obsidian Theater (指尖剧场)</h1>

<p align="center">
  <strong>A Pure Native Android AI Interactive Fiction & SillyTavern Card Reader with Dark Liquid Glass UI</strong><br />
  Kotlin · Jetpack Compose · Material 3 · Offline Room Vault · Local Lorebook · Tri-Protocol BYOK · GPL-3.0
</p>

<p align="center">
  <a href="README.md">简体中文</a> · <strong>English</strong>
</p>

<p align="center">
  <a href="https://github.com/yet1111/obsidian-theater/releases/latest"><img src="https://img.shields.io/github/v/release/yet1111/obsidian-theater?style=flat-square&color=F6D89B&label=Release" alt="Release" /></a>
  <a href="https://github.com/yet1111/obsidian-theater/releases"><img src="https://img.shields.io/github/downloads/yet1111/obsidian-theater/total?style=flat-square&color=E6B97A&label=Downloads" alt="Downloads" /></a>
  <a href="https://github.com/yet1111/obsidian-theater/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/yet1111/obsidian-theater/ci.yml?style=flat-square&label=Android%20CI" alt="Android CI" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" alt="License: GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-30D158?style=flat-square" alt="Android 10+" />
</p>

Skip Termux setups and sluggish browser wrappers on mobile. **Obsidian Theater** is a pure native Android reader engineered for AI roleplay and interactive fiction — **no backend server, no account system, and zero telemetry**. Bring Your Own API Key (**BYOK**) and enjoy crisp full-bleed 2K backgrounds, optical dark liquid-glass typography, a native Lorebook engine, SillyTavern V2/V3 card import/export, player personas, and encrypted offline vaults right on your phone.

> **Blank-Shell Open-Source Notice**: This repository is the standalone public open-source edition (**blank reader shell**). It ships with **no bundled stories, character art, or API keys**. Import your own character cards and connect any compatible HTTPS endpoint to get started.

---

## Download APK (No Build Required)

Want to try it on your Android device right away without setting up Android Studio?

- **Download the latest signed release APK**: 👉 [**Latest GitHub Release**](https://github.com/yet1111/obsidian-theater/releases/latest)
- **Requirements & Integrity**:
  - **Android 10+ (API 29+)**, application ID `com.ye.zhijiantheater.reader`, ~**10.7 MB** signed R8 release APK;
  - Every release includes a verified `SHA256SUMS.txt` checksum;
  - **Auto-Updates via Obtainium**: Add `https://github.com/yet1111/obsidian-theater` to [Obtainium](https://github.com/ImranR98/Obtainium) to track and install future releases automatically.

---

## 3-Minute Quick Start

1. **Connect a Model Provider (BYOK)**:
   - Open the primary model setup on the home screen;
   - Built-in presets for **OpenRouter, Google Gemini (AI Studio), Anthropic Claude, OpenAI, DeepSeek, SiliconFlow**, plus **Custom OpenAI-Compatible / OneAPI / NewAPI** endpoints — pasting common key prefixes automatically detects the matching provider, tests connectivity, and fetches models;
   - All upstream connections enforce **HTTPS-Only** to protect your keys in transit.
2. **Import Character Cards or Forge One**:
   - Import standard **SillyTavern V2 / V3 character cards (`PNG` / `JSON`)** directly from your bookshelf — avatars, covers, alternate greetings, and embedded lorebooks are parsed automatically;
   - Or use the built-in **Card Forge** assistant to draft a character card locally.
3. **Read & Roleplay Offline-First**:
   - Start streaming right away, attach multiple **Player Personas**, inspect live Lorebook trigger hits, swipe/regenerate branches, edit & resend turns, export manuscripts, or create an encrypted `.zjvault` backup anytime.

---

## Visual Showcase & Architecture

<p align="center">
  <img src="docs/assets/reader-showcase.png" alt="Dark liquid glass reader, native Lorebook engine, and tri-protocol BYOK vault" width="100%" />
</p>

<p align="center">
  <img src="docs/assets/architecture-privacy.png" alt="Pure native Kotlin architecture and zero-telemetry privacy design" width="100%" />
</p>

## Key Features

- **Dark Liquid Glass Reading Experience**: Built with Jetpack Compose, Material 3, and Haze optical glass surfaces; supports crisp full-screen 2K adaptive backgrounds (no muddy full-screen blur), curated dark ambiance palettes, layered dialogue/narration bubbles, smooth streaming reveal, 120Hz scroll handling with gesture arbitration, and IME cursor stability.
- **Tri-Protocol Direct BYOK (Zero Official Backend)**:
  - Native SSE streaming clients for **OpenAI-compatible**, **Anthropic**, and **Google Gemini native** APIs;
  - Multi-profile routing, latency probing, automatic model discovery, per-book default models, and reasoning/thinking effort mapping;
  - Multi-branch **Swipe / Regenerate**, edit-and-resend, rehearsal sandbox, inspiration prompts, and out-of-character director notes / memory pins.
- **Native Local Lorebook Engine**:
  - Full support for primary keywords, regex matching, exclusion regex, secondary logic (`AND_ANY` / `AND_ALL` / `NOT_ANY` / `NOT_ALL`), constant entries, stage windows (`minStage`..`maxStage`), cooldown turns, and recursive scanning;
  - Static regex safety validation plus nanosecond-budget timeout circuit breaking to prevent ReDoS UI freezes.
- **SillyTavern Card Ecosystem & Player Personas**:
  - Import & export **SillyTavern V2 / V3 (`PNG` & `JSON`)** cards with embedded lorebooks and alternate greetings;
  - Built-in **Card Forge** creator and multi-profile **Player Personas** mountable per story.
- **Local Scene Illustration & Gallery**: Connect a direct image generation endpoint to generate in-scene illustrations and set them as covers or reader backdrops.
- **Hardware-Backed Privacy & Encrypted Backups**:
  - Offline-first Room vault with API keys encrypted via **Android Keystore AES-GCM**;
  - Full `.zjvault` archive export/restore protected with passphrase-derived **Argon2id + AES-GCM**;
  - Strictly **HTTPS-Only** (`cleartextTrafficPermitted="false"`, system root CAs only) and **zero** analytics, ads, or crash-reporting SDKs.

---

## Build from Source (Developers)

### Prerequisites
- **JDK**: 17 (Temurin / JetBrains Runtime 17 recommended)
- **Android SDK**: API 35 (`compileSdk = 35`, `minSdk = 29` / Android 10+)
- **Gradle**: Bundled Gradle Wrapper `8.10.2`

### Quick Build (Zero Config)

```bash
git clone https://github.com/yet1111/obsidian-theater.git
cd obsidian-theater

# Ensure ANDROID_HOME is set (or copy local.properties.example to local.properties and set sdk.dir)
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`

### Signed Release R8 Build (Optional)

Provide your own signing credentials via environment variables (never commit keystores or secrets):

```bash
export ZHIJIAN_RELEASE_STORE_FILE=/path/to/your-release.jks
export ZHIJIAN_RELEASE_STORE_PASSWORD=your-store-password
export ZHIJIAN_RELEASE_KEY_ALIAS=your-key-alias
export ZHIJIAN_RELEASE_KEY_PASSWORD=your-key-password

./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

> **Architecture Note**: `data/network/` retains optional companion-gateway abstractions in source, which are locked off at compile time in the open-source edition (`BuildConfig.ALLOW_MAC_GATEWAY = false`, `BuildConfig.PUBLIC_EDITION = true`), ensuring runtime traffic stays 100% local Room vault + direct HTTPS BYOK.

---

## Privacy & Security

See [PRIVACY.md](PRIVACY.md). Obsidian Theater collects no chat logs, character data, or API keys. Everything stays on your device, and network requests go directly to the HTTPS endpoints you configure.

## Contributing & Community

- Bug reports and PRs are welcome via [Issues](https://github.com/yet1111/obsidian-theater/issues) — see [CONTRIBUTING.md](CONTRIBUTING.md) for code guidelines and architecture ratchets.
- Join [Discussions](https://github.com/yet1111/obsidian-theater/discussions) for setup tips, Lorebook workflows, and feature ideas.

## License

Licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE).
You are free to study, modify, and redistribute this software, provided derivative distributions remain licensed under GPL-3.0 with original copyright notices preserved.
