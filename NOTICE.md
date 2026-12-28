# Notices and credits

Function Keyboard is free software licensed under the GNU General
Public License, version 3 or (at your option) any later version
(GPL-3.0-or-later). See [LICENSE](LICENSE). Source code:
https://github.com/SudiptoKumar/function-keyboard

## FlorisBoard (Apache-2.0)

Function Keyboard is a rebranded fork of
[FlorisBoard](https://github.com/florisboard/florisboard), used under
the Apache License 2.0 (full text in
[LICENSES/Apache-2.0.txt](LICENSES/Apache-2.0.txt)). Copyright The
FlorisBoard Contributors and the layout/theme/translation authors
credited in the app (Settings > About > Third-party licenses).
Apache-2.0 code may be included in a GPL-3.0 work; upstream copyright
headers and license notices are kept throughout the source. Function
Keyboard is not affiliated with or endorsed by the FlorisBoard
project.

## TinyASR (GPL-3.0-or-later)

Offline voice recognition uses
[TinyASR](https://github.com/dkaraush/tinyasr) by Dmitry Karaush,
vendored at pinned commit
39021c5372df3d311c9968583c60331e03ab097b under
`lib/native/src/main/rust/tinyasr/` (see PROVENANCE.md there), and
voice model packs published by
[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR)
on Hugging Face at pinned revision
7a22af6ecb5b28aab96afb92be6b528b079a4d7d, downloaded in-app only when
the user taps Download. TinyASR code and models are GPL-3.0-or-later.
TinyASR is a trademark/name of its respective owners; Function
Keyboard is not affiliated with or endorsed by Telegram.

## Silero VAD

Voice activity detection uses the Silero VAD model
(silero_vad.onnx, distributed with the TinyASR model packs above),
read by TinyASR itself. Silero VAD is by the Silero Team
(https://github.com/snakers4/silero-vad), MIT licensed upstream.

## Other third-party libraries

See Settings > About > Third-party licenses in the app, generated
from the dependency list, plus `app/src/main/config/` for manually
credited components.
