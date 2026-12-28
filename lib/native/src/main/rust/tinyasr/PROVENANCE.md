# TinyASR vendored source provenance

- Upstream: https://github.com/dkaraush/tinyasr
- Pinned commit: 39021c5372df3d311c9968583c60331e03ab097b (2026-12-23)
- License: GPL-3.0-or-later (see LICENSE in this folder)
- Vendored files: Cargo.toml, LICENSE, README.md, include/, src/
  (model files and web assets from upstream are NOT vendored; models
  download in-app from TelegramMessenger/TinyASR on Hugging Face at
  pinned revision 7a22af6ecb5b28aab96afb92be6b528b079a4d7d)
- Local changes: none to upstream files. The Function Keyboard JNI
  bridge is our own code in ../src/tinyasr_jni.c.
