<div align="center">

<img src="docs/icon.png" width="120" height="120" alt="Function Keyboard app icon">

# Function Keyboard

**Esc, Tab, Ctrl, Alt and F1–F12 — a full function row for every text field.**

[![Latest release](https://img.shields.io/github/v/release/SudiptoKumar/function-keyboard?label=release&color=blue)](https://github.com/SudiptoKumar/function-keyboard/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-green.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-brightgreen.svg)](#requirements)
[![Typing never sent](https://img.shields.io/badge/typing-never%20sent%20%7C%20no%20ads-orange.svg)](#privacy)

### [Download the latest APK](https://github.com/SudiptoKumar/function-keyboard/releases/tag/v1.5.0)

Free and open source · No ads · No account · Typing never sent

</div>

## Screenshots

| Function row (light) | Dark theme + number row | Home / End / F-keys | Symbols layout |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/keyboard-light.png" width="220" alt="Function Keyboard light theme with Esc Tab Ctrl Alt row"> | <img src="docs/screenshots/keyboard-dark.png" width="220" alt="Function Keyboard dark theme with number row"> | <img src="docs/screenshots/function-row-fkeys.png" width="220" alt="Function row scrolled to Home End PgUp PgDn Ins Del F1"> | <img src="docs/screenshots/symbols-layout.png" width="220" alt="Symbols layout with function row"> |
| Esc · Tab · Ctrl · Alt · Shift · Meta | Day / night themes, optional number row | Scroll the row for F1–F12 | Coding symbols one tap away |


| Function row settings | Languages | Theme |
| :---: | :---: | :---: |
| <img src="docs/screenshots/function-row-settings.png" width="220" alt="Function row settings with per-key toggles"> | <img src="docs/screenshots/languages.png" width="220" alt="Languages and layouts settings"> | <img src="docs/screenshots/theme.png" width="220" alt="Theme settings day night accent"> |
| Show, hide and reorder every key | Add languages in one tap | Day, night and accent color |


## About this app

> **Short description:** A private Android keyboard with Esc, Ctrl, Alt, F1–F12, macros and autocorrect.

Phone keyboards are missing the keys a computer keyboard has. There is no
Esc to leave insert mode in Vim, no Ctrl+C to stop a process in Termux, no
Tab for shell completion, no arrow keys for fixing one letter in the middle
of a word. Function Keyboard adds a scrollable function row above a full
daily-typing keyboard, so the same keyboard works for chat, code editors,
SSH sessions and terminals.

> **Your typing is never sent anywhere.** No ads, no analytics, no
> account. Internet is used only to download a voice language you choose —
> tap Download, that model file comes from Hugging Face. Hugging Face
> sees your IP address and which model file you requested, like any
> download; nothing about your typing or dictation is ever sent. After download, voice works fully offline,
> even in airplane mode. The only way your settings and personal
> dictionary move to another phone is Android's direct device-to-device
> transfer when you set up a new phone (phone-to-phone, never cloud
> backup), or a backup file you export yourself.

Suggestions, autocorrection and word learning all happen on your device.

## Features

### Function row
- ✔ Esc, Tab, Ctrl, Alt, Shift, Meta, arrow keys, Home, End, PgUp, PgDn,
  Ins, Del and F1–F12 in one scrollable row above the keyboard
- ✔ Sticky modifiers: tap Ctrl once to apply it to the next key,
  double-tap to lock it, tap again to turn it off
- ✔ Real key events with modifier flags for Termux, SSH clients and code
  editors; cut / copy / paste / select-all in normal text fields
- ✔ Show, hide and reorder every key; turn the whole row off if you want
- Note: some apps ignore hardware-style key events, so Ctrl shortcuts
  cannot work literally everywhere (see FAQ)

### Custom macros and preset packs
- ✔ Build your own keys: insert any text, or send a key combo with
  Ctrl / Alt / Shift / Meta (up to 8 steps, up to 50 macros)
- ✔ Dynamic templates in insert-text macros: `{clipboard}`,
  `{selection}`, `{date}`, `{time}`, `{uuid}` and `{|}` cursor position
- ✔ One-tap preset packs: **Git** (`git status`, `git add`, `git commit`,
  `git push`), **Terminal** (Ctrl+C, `clear`, `ls`, `cd ..`),
  **Markdown** (`**`, `##`, `- [ ]`) and **Coding** (`|`, `{}`, `[]`,
  `=>`, `!=`)

### Typing
- ✔ Gboard-sized keys: key width, height, spacing, margins and corner
  radius matched to Gboard measurements (v1.4.2), design unchanged
- ✔ Word suggestions and next-word prediction in a stable 3-slot strip
- ✔ Autocorrection with keyboard-distance ranking — 95.9% correct on a
  271-case typo test suite that runs in CI (`teh` → `the`,
  `suport` → `support`, `dont` → `don't`, `im` → `I'm`)
- ✔ Personal dictionary: words you keep are learned on-device and never
  corrected again; view, add and delete learned words in settings
- ✔ **Learn from typing** switch: off stops recording *and* using
  learned words; **Forget learned words** deletes them all
- ✔ Terminal-aware mode: in Termux, SSH and code editors autocorrect,
  suggestions, learning and glide stay off so commands stay exact
- ✔ Auto-capitalization at sentence start, standalone `i` → `I`
- ✔ Glide typing (beta, off by default — enable in Gestures settings;
  geometric decoder with DTW path alignment and bigram rescoring)
- ✔ Auto-correction, suggestions and spell check each have an on/off switch

### Gestures
- ✔ Slide on the spacebar to move the cursor character by character
- ✔ Long-press the top row (q–p) to type 1–0, Gboard-style, with number hints on each key
- ✔ Complete Gboard-style symbols pages (?123 and =\<): • √ π ÷ × § ∆, £ ¢ € ¥, © ® ™ ✓ and more
  (default, like Gboard), with a small vibration tick per step
- ✔ Or set spacebar hold to change language instead
- ✔ Long-press **V** to paste
- ✔ Hold backspace and slide to select text, release to delete it
- ✔ Globe key: tap to change language, long-press to change keyboard app
- ✔ Configurable spacebar long-press action and swipe gestures

### Languages
- ✔ 51 languages with easy add: search, tap **+**, done — including
  Bangla (Bangladesh) Unijoy
- Honest limit: word suggestions and autocorrection are English-only for
  now; other layouts type normally (see Roadmap)

### Everyday tools
- ✔ Clipboard history with pin, search, inline edit and tags with
  tag filtering
- ✔ Clipboard privacy guards: sensitive and password-manager clips stay
  out of history (default on), optional auto-expire for unpinned items,
  clear-system-clipboard action
- ✔ Emoji panel with search
- ✔ Voice typing your way: **System voice** (default, your phone's voice
  service) or **Offline voice** — download a voice pack in
  **Settings → Voice input** and dictate on-device, even in airplane
  mode, no Google app needed. 38 TinyASR packs covering 73 languages
  (below), all streaming with punctuation

#### Offline voice languages (TinyASR)

Download only the packs you choose (about 30–40 MB each; shared helper
models about 6.5 MB download once with the first pack). Every pack
streams words live while you speak, with punctuation and
capitalization. Bangla and English are listed first; multi-language
packs detect the spoken language on your phone.

- Recommended first: **English + Bangla + Hindi** as one download
  (99.9 MB with helpers installed), also speaking Spanish, Italian,
  Portuguese, Marathi and Urdu; dictation detects the spoken
  language again for every sentence, so switching languages
  mid-session works. Words appear live in the field and each
  sentence inserts itself after a short pause. Voice stops by
  itself after 10 minutes, with a warning one minute before
- Also: Arabic, Hindi + Marathi + Urdu, Tamil + Telugu + Kannada +
  Malayalam, Gujarati + Bangla + Punjabi + Sinhala + Odia + Assamese,
  French + German, Russian/Ukrainian, Mandarin Chinese, Cantonese,
  Japanese, Korean, Turkish + Azerbaijani, Indonesian + Malay,
  Vietnamese, Thai + Lao, Persian, Hebrew, Greek, and more — 38 packs,
  73 languages in total, searchable in the app
- Quality varies by language; known author word-error rates are shown
  in the app list (for example Bangla 14.4 FLEURS / 9.9 Common Voice)
- ✔ Quick-action bar: clipboard, emoji, select all, copy, paste, cut,
  settings, switch language, one-handed, floating, undo, redo, incognito
  and more, in your own order
- ✔ Optional number row, one-handed mode, floating mode, resize
- ✔ Incognito mode: no clipboard capture, no word learning
- ✔ Backup and restore settings, macros and personal dictionary to a file
- ✔ Key sound off and haptic feedback on by default; both adjustable

### Appearance
- ✔ Day and night themes that follow your system, with accent color
- ✔ Simple theme screen: mode, day theme, night theme, accent — nothing else

## How it works

1. **Install** the APK from GitHub Releases and enable Function Keyboard in Android settings.
2. **Type anywhere** — chat, code editors, SSH and Termux — with the function row on top.
3. **Tap a modifier** like Ctrl, then the next key; double-tap to lock it.
4. **Make it yours** — reorder function keys, add macro packs, pick theme and languages.

## Tech stack

- **Platform** — Android 8.0+ (64-bit arm64/x86_64)
- **Language** — Kotlin
- **Privacy** — Typing/audio never sent, no ads, no analytics; internet only for voice model downloads you tap
- **Distribution** — GitHub Releases APK/AAB, GPL-3.0-or-later


## Project structure

```text
app/    Android keyboard app source
docs/   Icon and screenshots
```

## Author

**Sudipto Kumar (Karn)**

[Portfolio](https://sudiptokumar.vercel.app) · [GitHub](https://github.com/SudiptoKumar) · [LinkedIn](https://www.linkedin.com/in/sudipto-kumar) · [Support](https://buymeacoffee.com/sudiptokumar)

## Privacy

**Your typing is never sent anywhere.** No ads, no analytics, no
account. Internet is used only to download a voice language you choose —
tap Download, that model file comes from Hugging Face. Hugging Face
sees your IP address and which model file you requested, like any
download; nothing about your typing or dictation is ever sent. After download, voice works fully offline,
even in airplane mode. The only way your settings (including
macros) and personal dictionary move to another phone is Android's
direct device-to-device transfer when you set up a new phone
(phone-to-phone, never cloud backup), or a backup file you export
yourself.

Permissions, complete list:

- **`VIBRATE`** — Haptic feedback on key presses
- **`POST_NOTIFICATIONS`** — Crash-report notifications
- **`RECORD_AUDIO`** — Only if you turn on Offline voice; asked at that
  moment, used only while you dictate, audio never stored or sent
- **`INTERNET` + `ACCESS_NETWORK_STATE`** — Only to download a voice
  language model when you tap Download (allowlisted hosts, SHA-256
  verified, Wi-Fi-only option). No other network use exists in the app

Learned words, clipboard history, macros, voice models and settings stay
in app storage on your phone. Links in the About screen (GitHub, X,
portfolio, Buy Me a Coffee) only open when you tap them, in your browser.

## Install

1. Download the APK from the
   [latest release](https://github.com/SudiptoKumar/function-keyboard/releases/tag/v1.5.0).
2. Open the APK and allow installation from your browser/files app if
   Android asks.
3. Open Function Keyboard and follow the setup: enable the keyboard, then
   select it as your input method.
4. Optional: open **Languages & layouts** and add your languages.

## Requirements

- Android 8.0 or newer (API 26+), 64-bit device (arm64 or x86_64)
- Package: `io.github.sudiptokumar.functionkeyboard`

## FAQ

**Why doesn't Ctrl+C work in some app?**
Function Keyboard sends real key events. Terminals, SSH clients and code
editors understand them; some regular apps ignore hardware-style key
events entirely. In normal text fields, Ctrl+X / C / V / A are handled
through the standard cut/copy/paste/select-all actions instead.

**Are Bangla suggestions available?**
Not yet. The Bangla Unijoy layout works fully for typing, but suggestions
and autocorrection currently use an English dictionary. A freely licensed
Bangla wordlist is on the roadmap.

**Is glide typing finished?**
It works, but it is still labelled beta and off by default while it gets
more real-device testing. Turn it on in **Gestures and glide typing**.

**Does it need internet or an account?**
No account, no ads, no in-app purchases. Internet is used only if you tap
Download on an offline voice language; typing and dictation work fully
offline, even in airplane mode.

**Is it on the Google Play Store?**
Not yet — for now it is distributed as a signed APK/AAB through GitHub
releases. Play Store release is on the roadmap.

## Roadmap

- Bangla suggestions and autocorrection
- Glide typing out of beta
- Google Play Store release

## Build from source

```bash
git clone https://github.com/SudiptoKumar/function-keyboard.git
cd function-keyboard
./gradlew assembleDebug        # debug APK (needs Rust toolchain for TinyASR)
./gradlew testDebugUnitTest    # unit tests, incl. the autocorrect typo suite
```

Requires JDK 17, the Android SDK (compile SDK 37) and a Rust toolchain (rustup) for the vendored TinyASR native library. Issues and pull
requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits

Function Keyboard is a rebranded fork of
[FlorisBoard](https://github.com/florisboard/florisboard) (0.6.0-alpha02),
used under the Apache License 2.0. All credit for the keyboard engine,
layouts, themes and translations goes to The FlorisBoard Contributors and
the layout/theme authors credited inside the app (Settings → About →
Third-party licenses). Copyright headers and license notices from upstream
are kept throughout the source. Function Keyboard is not affiliated with
or endorsed by the FlorisBoard project; please report Function Keyboard
issues in this repository, not upstream.

Offline voice uses [TinyASR](https://github.com/dkaraush/tinyasr)
(GPL-3.0-or-later, vendored pinned source) with model packs from
[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR)
(GPL-3.0-or-later) and Silero VAD, downloaded from Hugging Face only
when you tap Download. See [NOTICE.md](NOTICE.md) for full credits.
Function Keyboard is not affiliated with or endorsed by Telegram.

Made by [Sudipto Kumar (Karn)](https://sudiptokumar.vercel.app):

- X: [@SudiptoKarn](https://x.com/SudiptoKarn)
- GitHub: [github.com/SudiptoKumar](https://github.com/SudiptoKumar)
- Portfolio: [sudiptokumar.vercel.app](https://sudiptokumar.vercel.app)
- Support: [buymeacoffee.com/sudiptokumar](https://buymeacoffee.com/sudiptokumar)

## License

GNU General Public License v3.0 or later (GPL-3.0-or-later) — see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md). FlorisBoard parts remain Apache-2.0 with attribution.
