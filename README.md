# Cardly by Alex

[![Latest Release](https://img.shields.io/github/v/release/poluno4eff-sketch/Cardly?label=Release&color=2ea44f)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Wear OS](https://img.shields.io/badge/Wear%20OS-3.0%2B-4285F4?logo=wearos&logoColor=white)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)
[![Offline](https://img.shields.io/badge/Internet-Not%20Required-informational)](#принципы-проекта)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Support](https://img.shields.io/badge/Support-CloudTips-FFDD2D?logo=buymeacoffee&logoColor=black)](https://pay.cloudtips.ru/p/29909eac)

**Cardly by Alex** — полностью офлайн Android-приложение для хранения скидочных, бонусных, клубных карт и визиток с приложением-компаньоном для часов **Wear OS / Galaxy Watch**. Без аккаунтов, рекламы и доступа в интернет.

> **English:** **Cardly** is an open-source, 100% offline loyalty & business cards wallet for **Android** and **Wear OS** (Galaxy Watch, Pixel Watch, etc.) — a lightweight, privacy-friendly Stocard alternative with no accounts, no ads, and zero internet permissions. Includes an embedded Wear OS companion APK, barcode/QR scanner, Wear OS Tile, watch payment screen with timer, and local backups.

---

## Скриншоты / Screenshots

### Телефон (Android)

<p align="center">
  <img src="docs/screenshots/phone-cards.png" width="240" alt="Список скидочных карт" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/phone-barcode.png" width="240" alt="Экран штрих-кода карты" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/phone-vcards.png" width="240" alt="Визитки" />
</p>

### Часы (Wear OS / Galaxy Watch)

<p align="center">
  <img src="docs/screenshots/watch-payment.png" width="210" alt="Экран оплаты с таймером на часах" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/watch-cards.png" width="210" alt="Список карт на часах" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/watch-barcode.png" width="210" alt="Штрих-код на часах" />
</p>

---

## Скачать / Download

- **[GitHub Releases (актуальный APK)](https://github.com/poluno4eff-sketch/Cardly/releases/latest)** — подходит в том числе для отслеживания обновлений через **Obtainium**.
- **[Тема на 4PDA](https://4pda.to/forum/index.php?showtopic=1128694)** — основная площадка обсуждения, вопросов и отзывов (Issues на GitHub отключены).

**Установка на часы Wear OS:** отдельный файл искать не нужно — `wear` APK уже встроен внутрь телефонного приложения. После установки откройте в Cardly **Настройки → Сохранить APK для часов** (файл сохранится в папку «Загрузки»), после чего установите его на часы любым привычным способом (WearLoad, Bugjaeger, ADB и т.п.).

---

## Что умеет (v0.4.2)

### Телефон (Android 8.0+, arm64-v8a)
- **Скидочные и бонусные карты:** сканирование штрих- и QR-кодов камерой, добавление из фото/галереи и вручную, свои обложки с встроенной обрезкой, заметки, ручная сортировка («Свой порядок»), быстрый поиск и максимальная яркость при показе кода.
- **Визитки:** хранение контактов и фото визитки с двух сторон (лицевая + оборот по свайпу), офлайн-распознавание текста, добавление из QR-кода, быстрый звонок, СМС, почта, сайт и мессенджеры в одно нажатие.
- **Резервные копии и темы:** локальный бэкап и восстановление (включая автокопии по расписанию), светлая, тёмная и чёрная AMOLED-тема.

### Часы (Wear OS 3.0+)
- **Карты на запястье:** быстрый список карт, чёткие штрих- и QR-коды с максимальной яркостью и отдельным таймером показа, прокрутка безелем/колёсиком.
- **Плитка (Wear OS Tile) и компликация:** быстрый доступ к избранным картам прямо с главного экрана и переход к оплате с циферблата.
- **Экран оплаты с таймером:** настройка обложки, длительности и вибрации, выбор стартового экрана (карты или оплата), режим «только карты» и перехват кнопок Google Wallet / Samsung Wallet.
- **Синхронизация:** автоматическая передача карт и темы с телефона по официальному Wear OS Data Layer (без облаков и интернета).

---

## Поддержать проект / Support

Приложение полностью бесплатное, с открытым исходным кодом и без рекламы. Если Cardly экономит время и приносит пользу — можно угостить автора кофе:

- **[Поддержать через CloudTips (СБП / карты РФ)](https://pay.cloudtips.ru/p/29909eac)**

*Cardly is free, open-source, and ad-free. If you find it useful, you can buy the author a coffee via [CloudTips](https://pay.cloudtips.ru/p/29909eac).*

---

## Принципы проекта / Key Principles

- Открытый исходный код (GNU GPL v3) — Open Source.
- Полностью офлайн: без разрешения `INTERNET`, без аккаунтов, аналитики и рекламы.
- Телефон и часы хранят данные локально и синхронизируются напрямую через Wear OS Data Layer.
- [Catima](https://github.com/CatimaLoyalty/Android) — референс функций и UX.
- Экран оплаты на часах основан на Mir Pay Wallet (`the-dise`, GPL-3.0).

---

## Модули / Modules

- `mobile` — приложение для телефона и планшета (Android 8.0+, `arm64-v8a`).
- `wear` — приложение-компаньон для часов Wear OS (Wear OS 3.0+).
- `core:model` — модели предметной области.
- `core:data` — локальное хранилище и репозитории.
- `core:sync` — синхронизация между телефоном и часами.
- `core:barcode` — распознавание и генерация штрих-кодов.

## Сторонние компоненты

- Tesseract / Tesseract4Android, Leptonica — Apache 2.0 (офлайн-распознавание текста визиток), модели `tessdata_fast` rus/eng — Apache 2.0.
- Шрифт логотипа Pirata One — SIL Open Font License 1.1.
- ZXing — Apache 2.0. Сканер кодов и документов Google (ML Kit / Play services) — условия Google.

## Лицензия

GNU GPL v3 с разрешением на использование библиотек Google Play services — подробности в [`LICENSE`](LICENSE) и [`NOTICE.md`](NOTICE.md).
