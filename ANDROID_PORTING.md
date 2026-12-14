# Android port

The source build targets Android API 29 with the NDK Clang toolchain. The Bionic PIE executable uses the libcodex_app_server.so name for Android native library packaging. Gradle requests extracted native libraries. The app starts the installed library-path executable without copying executables into writable project storage.

The patch series restricts Android App Server to stdio and registers only dynamic Android-brokered tools. Kotlin validates the project path and gates proposals. The provider client disables redirects and applies HTTP request count and output token caps. The Chat Completions and Anthropic Messages translators map Codex function definitions, streamed calls, tool results and token counts while keeping orchestration in Codex Core. Android system roots supply native HTTPS trust.

To update, pin a new official commit and source digest, reapply the patch series, review upstream app-server-protocol definitions, build both ABIs and run local/emulator smoke tests. Verify authorized provider function calls and saved session restoration before promoting the pin.
