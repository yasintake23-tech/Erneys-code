# Architecture

- Compose renders IDE screens. Sora Editor hosts editable documents. IdeModel coordinates filesystem, Git and HTTPS work off the UI thread.
- Workspace constrains paths to app-owned projects, rejects symbolic links on selected paths and manages atomic writes, ZIP import/export, drafts and checkpoints. LocalGit uses JGit.
- Room stores conversations and usage. DataStore stores metadata and profile settings. Android Keystore protects separately encrypted credentials and custom header values.
- Inference translates chat requests and parses SSE and AWS EventStream. CodexRuntime starts the Bionic App Server executable and exchanges newline-delimited JSON-RPC over private stdio. Rust owns the agent loop and rollout files. Kotlin validates and executes Android-brokered workspace tools and stages changes for review.
- GitHub REST handles accounts, repositories, issues, pull requests, workflows and artifacts. Signed download redirects do not receive the GitHub token.
