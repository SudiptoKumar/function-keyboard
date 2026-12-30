# Google Play listing and Data safety answers (truthful copy)

For Function Keyboard 1.5.4. Keep in sync with
[privacy-policy.md](privacy-policy.md) and the app code. Privacy
policy URL for Play Console:
https://github.com/SudiptoKumar/function-keyboard/blob/main/docs/privacy-policy.md

## Data safety form

- Does your app collect or share any of the required user data types?
  No. Typing, learned words, clipboard history and settings stay
  on the device. Offline voice audio is processed on-device by
  this app and never stored or transmitted by this app. System
  voice is different: it hands dictation to the voice service the
  user chose on their phone, and that service handles the audio
  under its own privacy policy, which may include sending it to
  its servers; this app does not record or send that audio. Android Auto Backup is off
  (allowBackup=false) and every domain is excluded from both
  cloud backup and device-to-device transfer, so nothing is
  copied automatically. The in-app backup export
  (`backup_io.github.sudiptokumar.functionkeyboard_<version-code>_<timestamp>.zip`,
  timestamp in milliseconds since the epoch; contents are the
  items selected on the backup screen, settings including macros,
  extensions and personal dictionary by default, sensitive
  clipboard items always excluded, file not encrypted) writes
  only where the user chooses, or is shared to an app the user
  chooses.
  EmojiCompat downloadable-font loading is disabled (system emoji font only), so
  no Google font fetch happens.
- Is all user data encrypted in transit? Not applicable (no user data
  is transmitted). The only network traffic is HTTPS downloads of
  voice model files that the user explicitly taps to download; those
  requests contain no personal data beyond the IP address inherent to
  any HTTPS request, which is not collected by the developer.
- Data deletion: all app data is on-device; deleting a voice pack in
  Settings > Voice input removes it, and uninstalling removes
  everything. No account exists.
- Ads: none. In-app purchases: none. Target audience: general.

Note for the reviewer/owner: because the app is a keyboard with
INTERNET (voice model downloads only) and RECORD_AUDIO (opt-in
offline dictation only), expect the standard keyboard/IME review.
The in-app explain dialog, permission timing, password-field refusal
and this policy describe the exact behavior. Do not claim "no
internet" anywhere in the listing; the honest claim is "the app's own
internet use is only downloading a voice language you choose; links
you tap open in your browser". Language count is 38 packs / 73 unique
languages (not 75).

## Listing copy (honest)

Short description (80 chars max):
"Private keyboard: Esc/Ctrl/F-keys, macros, offline voice. No ads."

Full description: see fastlane/metadata/android/en-US/full_description.txt

## Permissions justification

- RECORD_AUDIO: opt-in offline voice dictation, runtime requested
  after an in-app explanation, used only while dictating, on-device.
- INTERNET / ACCESS_NETWORK_STATE: user-tapped voice model downloads
  from allowlisted Hugging Face hosts with SHA-256 verification;
  network state only for the Wi-Fi-only toggle.
- POST_NOTIFICATIONS: crash-report notifications.
- VIBRATE: key haptics.
- No accessibility service, SMS, contacts, location, or storage
  permissions. No ads SDK, no analytics SDK, no IAP.

## Trademark note

TinyASR and Telegram names belong to their respective owners.
Function Keyboard uses the GPL-3.0-or-later TinyASR library and
TelegramMessenger/TinyASR model packs with attribution (NOTICE.md)
and is not affiliated with or endorsed by Telegram or FlorisBoard.
Do not use Telegram/FlorisBoard logos or imply endorsement in store
graphics.
