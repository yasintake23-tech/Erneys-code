# Security and privacy

Use GitHub private vulnerability reporting when enabled or contact the repository owner privately. Do not share credentials, raw workspaces or local databases in public reports.

The application uses HTTPS, app-private workspaces, disabled Android backups and AES-GCM credential storage backed by Android Keystore. Provider profile settings and conversations are separate from credentials. Changing a profile's provider or endpoint clears carried-over credentials. Android applies agent proposals only after review and checkpoint creation. Redaction is best effort. Project files can contain arbitrary secret formats.

The native Codex process uses private stdio and runs under the application UID. It receives the selected provider credential and headers through its process environment, without the GitHub token. Its working directory is separate from the workspace. Android registers brokered tool calls and removes the desktop shell, direct write, network and external MCP tool handlers from the native tool registry. This application boundary does not establish separate operating-system UIDs for Kotlin and Rust.
