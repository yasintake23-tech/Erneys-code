# ERNEYS CODE development

- Preserve the native Android Compose experience and package name com.erneys.code.
- Run ./gradlew testDebugUnitTest lintDebug for Kotlin changes. Run the pinned native build and instrumentation for App Server changes.
- Keep upstream modifications in native/patches and record source and protocol revisions in CODEX_UPSTREAM.md.
- Keep credentials out of source, URLs, fixtures, prompts and diagnostics. Use synthetic credentials in tests.
- Record live model tool support only after an authorized tool-calling test.
- Keep desktop command and MCP tools disabled until Android can enforce and verify their runtime isolation.
