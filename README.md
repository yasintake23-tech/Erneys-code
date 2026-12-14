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
