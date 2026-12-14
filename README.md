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

## V1.2 project automation

**Auto** is the default AI mode. It resolves common requests locally, including explicit GitHub imports, greetings and continuation. Unclear project requests use the selected model to classify an intent after authorization. Manual mode selection overrides Auto. Plan, Review and project-aware Ask are read-only at the broker.

Use the permissions control in the AI workspace to save Manual, Trusted or Autonomous policy. Trusted mode applies authorized file changes and records checkpoints. Autonomous Git mutation is scoped to the selected GitHub account, origin and branch. Commit and push are separate permissions. Push rejects default or protected branches and a remote tip that differs from the expected task baseline. Source files and log contents cannot change permission settings.

GitHub import lists accessible repositories and shallow-clones the selected branch. Existing matching workspaces are opened in place. Folder traversal and file reads return continuation offsets. Git LFS files stay as pointers. Enable the project CI permission before giving the provider workflow logs. The broker can wait for a commit’s workflow with bounded polls and can push corrections within the saved push budget.

Groq’s documented context and output limits for GPT OSS models are available in Auto capacity mode. Other models use discovered limits or the user’s explicit settings. The app reserves output capacity before adding older chat context. [Groq model documentation](https://console.groq.com/docs/model/openai/gpt-oss-120b)

### Permanent signing and upgrading

The APK publication job requires a persistent keystore, passwords, alias and pinned SHA-256 signing certificate. It rejects missing secrets or a certificate mismatch. Supply the original keystore if you already own the certificate used on your device. Otherwise, an authorized repository owner can run the provisioner below once. This requires GitHub repository Actions Secrets write access and private durable storage outside the checkout.

    ./scripts/provision-signing.sh /absolute/path/to/private-signing-backup

The provisioner preflights Secrets access before creating the keystore. It stores the PKCS#12 and password file in that directory, and publishes only their encrypted GitHub Secrets values. Retain an offline encrypted backup. It refuses to replace a previously configured certificate. CI derives the version code from the workflow run number with a fixed offset.

If the original V1.1 signing key is unavailable, there is no Android in-place update across the certificate change. Before replacing V1.1, export each important conversation as JSON and each local project as ZIP. Clone or push current Git branches where applicable, and separately copy project memory and configuration details that matter to you. Download original attachments separately when available. Confirm that the exported files open, keep them encrypted, and record your provider and GitHub settings. Install the newly signed app after removing V1.1 only once those backups are secured. Import the JSON and ZIP exports and re-enter provider and GitHub credentials. Android Keystore credentials, native task state and attachment binaries are not carried over by the V1.1 exports. Subsequent builds with the same signing identity use in-place upgrades.

## V1.3 model catalog and provider limits

Save a provider key to discover the models reported by its API. Settings and the chat model picker share a saved catalog; refresh to update it. Recognizable key formats suggest a provider, but generic keys require an explicit choice. Listed model capabilities are metadata, not verified live access. Unknown capabilities remain unknown.

GPT OSS on Groq has a free-quota-friendly mode by default. It uses a smaller working context and output allowance while preserving the documented maximum in the catalog. Turn it off in advanced provider settings when your actual rate limit supports larger requests. A 429 is never treated as a successful task. The Android native transport retries a bounded pre-stream 429 only once when no explicit spending cap is configured. Native binary cache keys change with the new patch; the permanent APK signature and version-code policy remain unchanged.
