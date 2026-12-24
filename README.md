# Cardly by Alex

[![Latest Release](https://img.shields.io/github/v/release/poluno4eff-sketch/Cardly?label=Release&color=2ea44f)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Wear OS](https://img.shields.io/badge/Wear%20OS-3.0%2B-4285F4?logo=wearos&logoColor=white)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Offline](https://img.shields.io/badge/Internet-Zero%20Permissions-informational)](#key-principles)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Get it on Obtainium](https://img.shields.io/badge/Get%20it%20on-Obtainium-6750A4)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22ru.cardly.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fpoluno4eff-sketch%2FCardly%22%2C%22author%22%3A%22poluno4eff-sketch%22%2C%22name%22%3A%22Cardly%22%7D)
[![Support](https://img.shields.io/badge/Support-USDT%20(TRC--20)-26A17B)](#support)

**[Русская версия README →](README.ru.md)**

**Cardly** is an open-source, **100% offline** loyalty cards & business cards wallet for **Android** and **Wear OS** (Galaxy Watch, Pixel Watch, TicWatch, etc.) — built as a clean, privacy-friendly **Stocard alternative** with **no accounts, no ads, and zero internet permissions**.

---

## Screenshots

### Phone (Android)

<p align="center">
  <img src="docs/screenshots/phone-cards.png" width="240" alt="Loyalty cards list" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/phone-barcode.png" width="240" alt="Card barcode screen" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/phone-contacts.png" width="240" alt="Business cards list" />
</p>

### Watch (Wear OS / Galaxy Watch)

<p align="center">
  <img src="docs/screenshots/watch-cards.png" width="210" alt="Wear OS cards list" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/watch-barcode.png" width="210" alt="Wear OS barcode screen" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/watch-pay.png" width="210" alt="Wear OS payment screen" />
</p>

---

## Download & Install

- **[Download latest APK from GitHub Releases](https://github.com/poluno4eff-sketch/Cardly/releases/latest)**
- **[One-tap install & updates via Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22ru.cardly.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fpoluno4eff-sketch%2FCardly%22%2C%22author%22%3A%22poluno4eff-sketch%22%2C%22name%22%3A%22Cardly%22%7D)**
- Languages: **English** and **Russian** (switched automatically based on your phone & watch system language).

### Installing on Wear OS
The Wear OS companion APK is **embedded directly inside the phone app**:
1. Install Cardly on your Android phone.
2. Open **Settings → Wear OS Watch → Save watch APK** — it saves `Cardly-0.4.4-watch.apk` to your phone's **Downloads** folder.
3. Sideload it to your watch using your preferred tool (WearLoad, Bugjaeger, Wear Installer, ADB, etc.).
4. Tap **Sync watch** in Cardly Settings — your loyalty cards sync automatically over Wear OS Data Layer (no cloud or internet needed).

---

## Features (v0.4.4)

### Phone (Android 8.0+, arm64-v8a)
- **Loyalty & membership cards:** fast camera barcode/QR scanner, extract codes from photos/screenshots, manual entry, custom card covers with built-in perspective crop, front & back card photos, custom manual sort order, instant search, max brightness & optional NFC protection while scanning.
- **Business cards:** store front & back photos (tap to flip), offline on-device OCR (English + Russian), vCard QR import & export, one-tap call, email, website, WhatsApp, Telegram, and save to phone contacts.
- **Local backups & themes:** manual JSON backup/restore + scheduled auto-backups, Light / Dark / pure black AMOLED themes.

### Watch (Wear OS 3.0+)
- **Cards on your wrist:** smooth bezel/crown scrolling, crisp 1D/2D barcodes (EAN-13, Code 128, QR, PDF417, Aztec, Data Matrix) at maximum brightness, optional barcode auto-close timer.
- **Wear OS Tile & Complication:** quick-launch favorite cards right from your watch face carousel.
- **Cards-only mode or Payment screen:** toggle the optional payment screen with countdown timer & haptics, choose your start screen, or hide it completely to keep only loyalty cards.
- **Direct local sync:** syncs cards and AMOLED theme directly from your phone via official Wear OS Data Layer.

---

## Support

Cardly is completely free, open-source (GPL-3.0), and ad-free. If it saves you time at checkout and you'd like to buy the author a coffee:

- **USDT (TRC-20 / Tron network):**
  ```text
  TVPQiBg6y6hu8hYAScKifCxzUHHzq4d5K2
  ```

---

## Key Principles

- **100% Offline:** `INTERNET` permission is completely removed from release builds — your cards never leave your devices.
- **Open Source:** GNU GPL v3 ([`LICENSE`](LICENSE), [`NOTICE.md`](NOTICE.md)).
- Inspired by [Catima](https://github.com/CatimaLoyalty/Android); optional watch payment screen & card designs based on Mir Pay Wallet (`the-dise`, GPL-3.0).
- Discussion & Russian community thread: [4PDA](https://4pda.to/forum/index.php?showtopic=1128694). Contact: `poluno4eff@gmail.com`.

---

## Modules

- `mobile` — Android phone & tablet app (Android 8.0+, `arm64-v8a`).
- `wear` — Wear OS companion app (Wear OS 3.0+).
- `core:model` — domain models.
- `core:data` — local Room database & repositories.
- `core:sync` — phone ↔ watch Wear OS Data Layer sync.
- `core:barcode` — barcode decoding & rendering.

## Third-Party Components

- Tesseract / Tesseract4Android, Leptonica — Apache 2.0 (offline business card OCR), `tessdata_fast` eng/rus models — Apache 2.0.
- Pirata One logo font — SIL Open Font License 1.1.
- ZXing — Apache 2.0. Google ML Kit / Play Services code & document scanners — Google terms.

## License

GNU GPL v3 with permission to link against Google Play services — see [`LICENSE`](LICENSE) and [`NOTICE.md`](NOTICE.md).
