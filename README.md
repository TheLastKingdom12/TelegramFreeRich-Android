<p align="center">
  <img src="telegram.svg" width="96" alt="TelegramFreeRich Android">
</p>

<h1 align="center">TelegramFreeRich — Android</h1>

<p align="center"><strong>Telegram's rich text editor for Android — for everyone, without Premium.</strong></p>

<p align="center">
  <a href="README_fa.md">🇮🇷 فارسی</a> &nbsp;•&nbsp;
  <a href="#features">Features</a> &nbsp;•&nbsp;
  <a href="#quick-start">Quick Start</a> &nbsp;•&nbsp;
  <a href="#build-from-source">Build from Source</a> &nbsp;•&nbsp;
  <a href="#architecture">Architecture</a>
</p>

---

Android port of [Aporis3674/TelegramFreeRich](https://github.com/Aporis3674/TelegramFreeRich).
Write rich-formatted Telegram messages (headings, quotes, tables, code blocks, spoilers, checklists, collapsibles, formulas) and send them directly via Telegram Bot API 10.5 — no Telegram Premium required.

---

<a id="features"></a>
## ✨ Features

- **Full Rich Text Editor (TipTap 2 + React 19)** adapted for mobile touchscreens
- **Bot API 10.5 Support**: headings, blockquotes, collapsibles, tables, code blocks, spoilers, marked text, sub/superscript, checklists, media galleries, `BotFullInfo` (`getMe`), and native **local photo/video/audio attachments** via `InputRichMessage.media` (`attach://` multipart upload directly to Telegram — no third-party image host needed!)
- **Live Telegram Preview**: full-screen mobile preview bubble before sending
- **Bilingual UI**: English & Persian (`fa` with full RTL support)
- **Dark & Light Themes**: Telegram Night & Day palettes
- **Proxy Support**: `system` (works with system VPN), `direct`, or `manual` SOCKS5/HTTP (e.g. v2rayNG on `127.0.0.1:10808`)
- **Zero External Android Dependencies**: lightweight WebView + native Java bridge (~250 KB APK)

---

<a id="quick-start"></a>
## 🚀 Quick Start

1. **Create a Bot**: Message [@BotFather](https://t.me/BotFather), send `/newbot`, and copy your bot token. Add the bot as an administrator to your channel/group.
2. **Install the APK**: Download from **Releases** (or build it yourself below).
3. **Configure**: Tap the ⚙ gear icon, enter your Bot Token and Chat ID (`@channel` or numeric ID), tap **Test connection**, then **Save**.

---

<a id="build-from-source"></a>
## 🛠 Build from Source

### Prerequisites
- Node.js 18+
- Java JDK 17+
- Android SDK Build-Tools (`aapt2`, `d8`, `apksigner`) and Android API 34 platform (`android.jar`)

### 1. Install dependencies & run tests
```bash
npm install --ignore-scripts
npm test
```

### 2. Build the APK (CLI)
```bash
chmod +x android/build-apk.sh
bash android/build-apk.sh
```
This builds the Vite bundle (`npm run build:web`), compiles Android resources & Java sources, packages `classes.dex`, and signs `TelegramFreeRich-android.apk`.

### 3. Or open in Android Studio
1. Run `npm run build:web` first.
2. Open the `android/` folder in Android Studio.
3. Build & Run on your device or emulator.

### 4. GitHub Actions CI
This repository includes `.github/workflows/android-apk.yml` which automatically runs tests and builds `TelegramFreeRich-android.apk` on every push and pull request.

---

<a id="architecture"></a>
## 🧱 Architecture

- `src/renderer/` — React 19 + TipTap 2 editor UI, mobile-responsive CSS, and `lib/android-bridge.js` (`window.app` bridge)
- `src/shared/` — Block parser, HTML serializer, and Telegram Bot API payload builders
- `android/app/src/main/java/com/aporis/telegramfreerich/MainActivity.java` — Native Android `WebView` host, `appassets.androidplatform.net` asset loader, `SharedPreferences` storage, and `HttpURLConnection` Telegram API client with proxy support

---

## 📄 License

MIT License — see [LICENSE](LICENSE). Based on [TelegramFreeRich](https://github.com/Aporis3674/TelegramFreeRich) by Aporis3674.
