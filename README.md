# ERNEYS CODE

ERNEYS CODE is Erneys Studio's independent native Android development workspace. It combines Compose, Material 3, Room, Android Keystore, Sora Editor, JGit and the open-source OpenAI Codex App Server.

## Build

Use JDK 17, Android platform 35, build tools 35.0.0 and NDK 28.2.13676358.

    rustup toolchain install 1.98.0 --profile minimal --target aarch64-linux-android
    export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
    native/build.sh aarch64-linux-android
    ./gradlew testDebugUnitTest lintDebug assembleDebug

A plain Gradle build can exercise the Android application. The Codex screen requires the native output before assembly. CI builds ARM64 and x86-64, verifies both ELFs in the APK and runs the emulator tests before publishing the APK artifact.

## Connect

Create a profile in Settings, select a protocol and enter a documented model ID. Bedrock accepts AWS bearer API keys including ABS keys. Set the AWS region and use the default Runtime base or enter the documented Mantle base. Use Test connection to verify a real text response. For Codex, use a Responses, Anthropic Messages or OpenAI-compatible Chat Completions profile and a model that supports streamed tool calls and results. Prices and starting credit are entered manually. Usage figures are estimates.

Settings accepts a fine-grained GitHub token restricted to selected repositories. Grant Contents read for browsing and cloning, Contents write for push, Pull requests write for pull requests, Issues read for issues and the appropriate Actions permission for logs, artifacts and dispatches. The app can open Android's normal installation screen for a downloaded APK.

See [architecture](ARCHITECTURE.md), [handoff](PROJECT_HANDOFF.md), [upstream record](CODEX_UPSTREAM.md) and [security](SECURITY.md).

## V1.1 mobile workspace

Open **AI** to use Ask, Plan, Agent or Review in the same local conversation. Ask uses the selected provider directly. Plan, Agent and Review use the original Codex App Server with a compatible provider profile and a selected project. The first send or context transfer presents the destination before transmitting. Review proposed changes before applying them to the workspace.

Add text, source files, text PDFs, project paths, code snippets, Git diffs, build logs or photos in the composer. Folder context includes a bounded directory listing. PDFs are limited to 20 unencrypted pages with extractable text. Photos are compressed and sent only in Ask mode after you enable image input on a compatible provider profile. An enabled badge records your setting, while a verified tool-call badge requires a successful Codex probe.

Use **Settings → GitHub** to paste a fine-grained personal access token. An identity check validates the token with GitHub’s authenticated user endpoint. Repository access is scoped separately by token owner, repository selection, permissions and any organization approval. HTTP 401 alone does not identify whether the token was truncated, expired or revoked.

### Installing over V1.0

V1.1 keeps package com.erneys.code, uses version code 2 and migrates the database in place. Android accepts an in-place update only if the signing certificate matches the installed app. GitHub-hosted runners generate fresh debug keys unless a persistent key has been configured. A new persistent key will sign future updates consistently, but cannot replace a different V1.0 signing certificate. Preserve existing conversations and projects before changing signing identities. APK installation must go through Android’s installer.

The CI APK job can use an existing authorized keystore through repository secrets ERNEYS_SIGNING_STORE_BASE64, ERNEYS_SIGNING_STORE_PASSWORD, ERNEYS_SIGNING_KEY_ALIAS and ERNEYS_SIGNING_KEY_PASSWORD. Store certificates and passwords outside the repository. Leave these unset to use the runner-generated debug signature.
