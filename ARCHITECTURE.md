# Architecture

- Compose renders IDE screens. Sora Editor hosts editable documents. IdeModel coordinates filesystem, Git and HTTPS work off the UI thread.
- Workspace constrains paths to app-owned projects, rejects symbolic links on selected paths and manages atomic writes, ZIP import/export, drafts and checkpoints. LocalGit uses JGit.
- Room stores conversations and usage. DataStore stores metadata and profile settings. Android Keystore protects separately encrypted credentials and custom header values.
- Inference translates chat requests and parses SSE and AWS EventStream. CodexRuntime starts the Bionic App Server executable and exchanges newline-delimited JSON-RPC over private stdio. Rust owns the agent loop and rollout files. Kotlin validates and executes Android-brokered workspace tools and stages changes for review.
- GitHub REST handles accounts, repositories, issues, pull requests, workflows and artifacts. Signed download redirects do not receive the GitHub token.

## V1.1 presentation and persistence

The app shell owns five primary destinations and the navigation drawer. Compose state is saved per destination. Dashboard, project/editor, AI, provider, GitHub and activity screens share explicit typography and dark surface tokens. Work and current conversation state remain in IdeModel while screens change.

The AI workspace uses a common Room conversation with mode and attachment metadata on messages. Ask uses the provider stream client. Other modes use the original Codex process with a session scoped to the conversation, project, profile and endpoint. The Codex timeline presents real runtime events and applies proposed changes through the existing checkpoint approval workflow. No background task survives Android process termination.

Room schema 3 adds conversation pinning, message bookmarks, attachment metadata and execution mode without rewriting existing rows. Imported URI content is copied to app-private files. Text, PDF and image size are bounded. Existing encrypted credentials, projects and settings retain their prior storage location.
