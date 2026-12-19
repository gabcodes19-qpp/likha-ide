# Likha architecture

Likha is a multi-module Android project (AGP 8.7.3, Kotlin 2.0.21, JDK 17, compile/target SDK 35,
minSdk 24). UI code depends on narrow interfaces in feature modules so the Lua engine, storage
backend, sync layer and plugin runtime can evolve independently.

## Modules

| Module | Type | Responsibility |
|---|---|---|
| `:app` | Android app (`dev.likha.ide`) | Material 3 shell, workspace dashboard, multi-tab editor, terminal, AI/MCP controls, settings, crash reporter, build dialog, in-app release updates |
| `:core-lua` | Library + NDK | `LuaEngine` boundary, Lua 5.3.3 / LuaJava JNI engine, prelude, layout-table renderer, canvas preview view |
| `:core-editor` | Library | `CodeEditorView` (gutter, bracket matching, regex highlighting, undo/redo, autocomplete), lint helpers, snippets |
| `:core-terminal` | Library | Lua REPL session, `/system/bin/sh` session, logcat reader/filter, ANSI parser, one-shot shell executor |
| `:core-workspace` | Library | `WorkspaceStore` (`LocalWorkspaceStore`, `SafWorkspaceStore`), path guards, projects/templates, zip import/export, snapshots, plugin manifests, sync boundaries, locale wrapping |
| `:core-builder` | Library | On-device `ApkBuilder`: clones the bundled runner APK, injects `project.zip` + `project.json`, signs with apksig and the community keystore |
| `:core-mcp` | Library | Foreground service, HTTP/SSE server, JSON-RPC endpoint, bearer auth, 13-tool router, audit log, settings |
| `:runner` | Android app (`dev.likha.runner`) | Standalone host for built projects; bundled into `:app` assets as `runner/likha-runner.apk` |

## System overview

```mermaid
flowchart TB
    subgraph UI[":app · Likha IDE (dev.likha.ide)"]
        MA[MainActivity<br/>Workspace · Editor · Terminal · AI/MCP]
        SET[SettingsActivity<br/>language · theme · updates · root]
        UPD[UpdatePrompt / UpdateDialog<br/>animated release sheet]
        CRASH[CrashHandler → CrashActivity<br/>Copy · Jump-to-Line]
    end

    subgraph CORE[Feature modules]
        LUA[":core-lua<br/>LuaEngine → Lua53Engine<br/>LayoutRenderer · LikhaCanvasView"]
        ED[":core-editor<br/>CodeEditorView · Snippets · Lint"]
        TERM[":core-terminal<br/>LuaReplSession · ShellSession<br/>LogcatSession · ShellExecutor"]
        WS[":core-workspace<br/>WorkspaceStore · ProjectRepository<br/>SnapshotManager · PluginRegistry<br/>SyncProviders · LikhaLocale"]
        BUILD[":core-builder<br/>ApkBuilder<br/>clone → inject → apksig"]
        MCP[":core-mcp<br/>McpService · McpHttpServer<br/>McpEndpoint · McpToolRouter"]
    end

    RUN[":runner · Likha Runner APK<br/>assets/likha/project.zip"]
    FS[("Workspace<br/>app-private files or SAF tree")]
    SNAP[("App-private snapshots<br/>files/snapshots/")]
    GH[("GitHub Releases API<br/>latest release + APK asset")]
    AGENT[("LAN MCP clients<br/>AI agents")]

    MA --> WS & ED & LUA & TERM & MCP & BUILD
    MA --> UPD
    SET --> UPD
    ED --> LUA & WS
    TERM --> LUA & WS
    MCP --> WS & LUA & TERM & BUILD
    BUILD --> WS
    BUILD -->|"clone host + inject project"| RUN
    WS --> FS
    WS --> SNAP
    UPD --> GH
    AGENT -->|"Streamable HTTP + SSE<br/>0.0.0.0:8765/mcp"| MCP
```

## MCP request flow

```mermaid
sequenceDiagram
    autonumber
    participant A as AI agent (LAN)
    participant H as McpHttpServer (:8765/mcp)
    participant E as McpEndpoint
    participant R as McpToolRouter
    participant W as WorkspaceStore + SnapshotManager
    participant L as Audit log

    A->>H: POST /mcp · JSON-RPC 2.0 · Authorization: Bearer token
    H->>H: enforce 32 KB headers / 2 MB body / 15s read timeout
    H->>E: isAuthorized(header)
    E->>E: constant-time token compare
    alt not authorized
        H-->>A: 401 Unauthorized
    else JSON-RPC request
        E->>E: validate JSON-RPC 2.0 envelope
        alt tools/call
            E->>R: execute(toolName, arguments)
            R->>R: mode gate (READ_ONLY < READ_WRITE < FULL)
            R->>R: normalize + confine path to allowed root
            alt destructive write
                R->>W: snapshot top-level scope first
            end
            R->>W: perform read / write / exec / build
            W-->>R: result or error
            R-->>E: (ok, text)
            E->>L: record tool, mode, ok, summary, duration
            E-->>H: MCP result (isError when failed)
        end
        H-->>A: application/json or SSE event: message
    end
```

The foreground service (`McpService`) starts `McpRuntime`, which owns the `McpHttpServer`
instance. On Android 14+ the service declares the `specialUse` foreground service type and posts an
ongoing notification with a Stop action.

## On-device APK build flow

```mermaid
flowchart LR
    P["Workspace project<br/>project.json + main.lua + assets"] --> Z["project.zip + project.json<br/>(≤80 MB, ≤4000 files)"]
    H["Bundled host<br/>assets/runner/likha-runner.apk"] --> C["ApkBuilder.cloneAndInject<br/>strip old META-INF signatures"]
    Z --> C
    C --> U["unsigned APK"]
    K["Community keystore<br/>assets/keystore/likha-community.p12"] --> S["apksig signer<br/>v1 + v2 + v3"]
    U --> S
    S --> A["build/<project>-<stamp>.apk<br/>+ cache/apk copy"]
    A --> I["Install via FileProvider<br/>or share sheet"]
    A --> R["Likha Runner at launch<br/>extract payload → Lua 5.3.3 → setContentView/setCanvas"]
```

- The runner asset is produced by `:runner:assembleDebug` and copied into the app's generated assets
  by the `bundleRunnerApk` Gradle task before `preBuild`.
- Built APKs are wrapped in the runner host (`dev.likha.runner`); the project's `package` field is
  kept in `project.json` metadata and `BuildResult.projectPackageName`.
- Release APKs of Likha itself are signed with the same public community key so in-app updates can
  install over the previous release.

## In-app update flow

```mermaid
sequenceDiagram
    participant M as MainActivity / Settings
    participant U as UpdatePrompt
    participant G as GitHub Releases API
    participant D as UpdateDialog + UpdateHeroView
    participant DM as Android DownloadManager

    M->>U: autoCheck (max once / 12h) or checkNow (manual)
    U->>G: GET /repos/gabcodes19-qpp/likha-ide/releases/latest
    G-->>U: tag_name · body · assets[]
    U->>U: numeric version compare (BuildConfig.VERSION_NAME)
    alt newer release available
        U->>D: show animated sheet with parsed notes
        alt Download update
            D->>DM: enqueue release APK (never *-debug.apk)
            DM-->>D: notification opens package installer
        else Open release / Later / Skip version
            D->>D: open browser or remember skipped version
        end
    else up to date or failure
        U-->>M: silent when automatic · toast when manual
    end
```

## Storage and safety boundaries

- **Workspace root** is chosen in Settings: app-private `files/workspace` by default, or a
  user-picked SAF tree persisted by `WorkspaceManager`. No legacy storage permissions are used.
- **Path guard** — `WorkspacePaths.normalize` rejects `..`, absolute paths and drive prefixes;
  `LocalWorkspaceStore` re-checks canonical paths; `SafWorkspaceStore` resolves segment by segment.
- **Snapshots** — `SnapshotManager` stores project-scoped zips in app-private storage with a
  rolling window of 8 per scope and safe restore (zip entries must stay under the scope).
- **Zip import/export** — `WorkspaceZip` validates every entry and wraps path violations in
  `WorkspaceException` (zip-slip hardening covered by tests).
- **Editor saves** and **MCP destructive tools** snapshot before overwriting. Restoring takes a
  `pre-restore` safety snapshot first.
- **Plugins** — `PluginRegistry` validates `plugins/<id>/plugin.json` without executing code.

## Extensibility

| Boundary | Where | Notes |
|---|---|---|
| Lua engine | `core-lua/.../LuaEngine.kt` | `Lua53Engine` ships; add Lua 5.4/5.5/LuaJIT by implementing `LuaEngine` and registering a factory with `LuaEngines.installFactory` |
| Storage | `core-workspace/.../WorkspaceStore.kt` | Local + SAF implementations; new backends implement the same methods |
| Sync | `core-workspace/.../SyncProviders.kt` | `RemoteSyncProvider`, `GitSyncProvider`, `WebDavProvider` contracts, empty registry for now |
| Plugins | `core-workspace/.../PluginRegistry.kt` + [PLUGINS.md](PLUGINS.md) | Manifest validation/discovery shipped; activation hooks on roadmap |
| MCP tools | `core-mcp/.../McpToolCatalog.kt`, `McpToolRouter.kt` | Add catalog entry, schema, router handler, mode gate and tests |
| Updates | `app/.../UpdateChecker.kt`, `UpdatePrompt.kt`, `UpdateDialog.kt` | GitHub Releases source; `docs/release-notes/<tag>.md` feeds the animated sheet |

## Localization & theming

- Tagalog is the default resource set (`values/strings.xml`); English lives in `values-en/strings.xml`.
  `LikhaLocale.wrap` forces the chosen locale on every activity/context, so Tagalog wins even on
  non-Tagalog devices. A JVM unit test asserts key parity, placeholder parity and absence of CJK text
  across `:app`, `:runner` and `:core-mcp`.
- Material 3 `Theme.Material3.DayNight.NoActionBar` with brand palette fallback, optional
  `DynamicColors` on Android 12+, AMOLED pitch-black overlay, and edge-to-edge insets handled in
  `BaseActivity`.
