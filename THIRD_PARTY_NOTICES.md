# Third-party notices

ERNEYS CODE incorporates [OpenAI Codex](https://github.com/openai/codex) under Apache License 2.0. The original license and notices are preserved in [native/licenses](native/licenses). The exact version and modifications are in [CODEX_UPSTREAM.md](CODEX_UPSTREAM.md) and [ANDROID_PORTING.md](ANDROID_PORTING.md).

The Android app uses AndroidX, Jetpack Compose, Kotlin, Kotlinx Serialization, OkHttp, Room and DataStore under Apache License 2.0. It also uses Eclipse JGit under the Eclipse Distribution License, Sora Editor under LGPL 2.1 and Markwon under Apache License 2.0. No modifications are made to Sora Editor. [Sora source revision](https://github.com/Rosemoe/sora-editor/tree/0.23.6)

V1.1 bundles Inter and JetBrains Mono under the SIL Open Font License 1.1. Their notices are included in the application’s open-source notices screen and under app/src/main/assets/licenses. The Android PDFBox port is distributed under Apache License 2.0.

The local text tokenizer uses [JTokkit 1.1.0](https://github.com/knuddelsgmbh/jtokkit) under the MIT license. It supports OpenAI BPE encodings; unknown providers use an explicitly estimated count.

The local syntax index uses [Android Tree-sitter 4.2.0](https://github.com/AndroidIDEOfficial/android-tree-sitter) and Kotlin, Java and Python grammar bindings (LGPL 2.1; upstream grammar licenses apply). No native parser is downloaded at runtime.
