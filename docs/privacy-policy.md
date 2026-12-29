# Function Keyboard Privacy Policy

Last updated: 2026-12-29. Applies to Function Keyboard 1.5.0 and later.
Public URL: https://github.com/SudiptoKumar/function-keyboard/blob/main/docs/privacy-policy.md

Function Keyboard is a free, open-source Android keyboard by Sudipto
Kumar (Karn). Source code: https://github.com/SudiptoKumar/function-keyboard

## Short version

Your typing is never sent anywhere. No ads, no analytics, no
tracking, no account. The app collects no personal data and shares no
personal data with anyone. The only way your settings (including
macros) and personal dictionary move to another phone is Android's
direct device-to-device transfer when you set up a new phone
(phone-to-phone, never cloud backup), or a backup file you
export yourself, as described below.

## What the app stores, on your phone only

- Settings, themes, layouts, macros and personal dictionary.
- Learned words (only if "Learn from typing" is on; you can turn it
  off and forget learned words in settings). Incognito mode and
  password fields never learn.
- Clipboard history, only if you enable it, with privacy guards for
  sensitive clips. Clipboard content is never sent anywhere.
- Downloaded offline voice model packs, in app-private storage.

None of this is uploaded by the app, and Android cloud backup is
excluded for this app, so learned words, macros and settings are not
copied to Google cloud backup. Two user-controlled exceptions:

- In-app backup/restore: when you tap Back up, the app creates a
  backup file named
  `backup_io.github.sudiptokumar.functionkeyboard_<version-code>_<timestamp>.zip`
  (the timestamp is milliseconds since the epoch) and writes it
  only where you choose, or shares it to an app you choose. It
  contains only the items you select on the backup screen
  (settings including macros, extensions and personal dictionary
  by default; clipboard history only if you select it), so keep
  it somewhere private.
- Android direct device-to-device transfer: when you set up a new
  phone on Android 12 or later, settings (including macros),
  learned words and your personal dictionary can move
  phone-to-phone. Extensions, clipboard history and downloaded
  voice models do not transfer, and on older Android versions
  nothing is transferred or backed up automatically.

## Microphone and voice

Offline voice is opt-in. The microphone permission is requested only
when you turn on Offline voice in Settings > Voice input, and the
microphone is used only while you dictate. Audio is processed on your
phone by the TinyASR speech models, never stored, and never sent.
Voice input is refused in password fields. If you instead use System
voice (the default), your phone's own voice service handles it under
that provider's policy; Function Keyboard receives only the resulting
text.

## Internet use

The app's own internet use is one thing: downloading an offline
voice model pack when you tap Download in Settings > Voice input. Files come only from Hugging Face
(TelegramMessenger/TinyASR model packs and shared helper models),
over HTTPS, from an allowlist of Hugging Face hosts, and every file
is verified against a pinned SHA-256 checksum. The request sends no
cookies, no account data, and nothing about you or your typing; like
any download, Hugging Face sees your IP address and the file
requested. After download, voice dictation works fully offline,
including in airplane mode. There is no update check, no analytics,
and no other network path in the app itself: the emoji panel uses
your phone's system emoji font and does not download a font. Links
anywhere in the app (About, Setup, extension pages, crash dialog)
open in your browser or mail app only when you tap them; those sites
then see your visit under their own policies.

## Permissions

- VIBRATE: key press haptic feedback.
- POST_NOTIFICATIONS: crash-report notifications on Android 13+.
- RECORD_AUDIO: only for opt-in offline voice dictation, as above.
- INTERNET and ACCESS_NETWORK_STATE: only for the voice model
  downloads described above (network state is used for the Wi-Fi-only
  download option).

The app has no ads, no in-app purchases, no accessibility service, and
does not request SMS, contacts, location, or storage permissions.

## Children

The app is a general-purpose keyboard, not directed at children, and
collects no data from anyone.

## Changes and contact

Policy changes will be published at the URL above with a new date.
Questions: GitHub issues at
https://github.com/SudiptoKumar/function-keyboard/issues or
https://x.com/SudiptoKarn
