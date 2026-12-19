<p align="center">
  <img src="docs/assets/banner.svg" alt="Likha — Lua, built on device. Material 3 Lua IDE for Android with an on-device APK builder, terminal and LAN MCP server." width="100%">
</p>

<p align="center">
  <a href="https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/gabcodes19-qpp/likha-ide/android-ci.yml?branch=main&style=flat-square&label=Android%20CI&logo=github" alt="Android CI"></a>
  <a href="https://github.com/gabcodes19-qpp/likha-ide/releases/latest"><img src="https://img.shields.io/github/v/release/gabcodes19-qpp/likha-ide?style=flat-square&label=release&color=006B57" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/gabcodes19-qpp/likha-ide?style=flat-square&color=006B57" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+ (API 24+)">
  <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.0.21">
  <img src="https://img.shields.io/badge/Material%203-Material%20You-006B57?style=flat-square" alt="Material 3 / Material You">
  <img src="https://img.shields.io/badge/MCP-Streamable%20HTTP%20%2B%20SSE-FFC857?style=flat-square" alt="MCP Streamable HTTP + SSE">
  <img src="https://img.shields.io/badge/UI-Tagalog%20%2F%20English-5CE1B9?style=flat-square" alt="Tagalog and English UI">
  <a href="https://github.com/gabcodes19-qpp/likha-ide/issues"><img src="https://img.shields.io/github/issues/gabcodes19-qpp/likha-ide?style=flat-square" alt="Issues"></a>
  <img src="https://img.shields.io/badge/PRs-welcome-006B57?style=flat-square" alt="PRs welcome">
</p>

<p align="center">
  <strong>English</strong> · <a href="README.tl.md">Basahin sa Tagalog 🇵🇭</a>
</p>

---

**Likha** (Tagalog for *to create*) is a Material 3, AI-ready **Lua IDE for Android** that runs the
whole loop on the phone: write Lua / `.aly` / XML / JSON, preview layouts live, use a real terminal
and logcat, connect a LAN AI agent through MCP, and build, sign and share an installable APK
without touching a desktop SDK.

> **Lua, built on device.**

## Highlights

- **Material 3 / Material You** — dynamic color on Android 12+, light / dark / AMOLED black themes,
  edge-to-edge layout, expressive dialog motion and vector adaptive launcher icon.
- **Tagalog-first UI** — natural Tagalog is the default on every device; English is one tap away in
  Settings. No Chinese UI strings.
- **Workspace dashboard** — recent projects, search, **Blank / Material3 / Canvas / Service**
  templates, zip and `.alp` import/export, and a workspace root switcher (app-private storage or a
  user-picked SAF folder).
- **Multi-tab editor** — Lua, `.aly`, XML and JSON highlighting, line-number gutter, bracket
  matching, undo/redo, find & replace, a mobile symbol bar, LuaJava/Android autocomplete, inline
  lint errors and an editor font-size setting.
- **Live preview with error recovery** — run `.aly` tables and Lua scripts against Lua 5.3.3 and
  capture `setContentView{...}` / `setCanvas{...}` / `loadlayout{...}` output on the spot.
- **One-tap on-device APK builder** — project settings, progress dialog, share sheet and installer
  flow. Builds are wrapped in the bundled *Likha Runner* host and signed on device with apksig.
- **Integrated terminal** — persistent Lua REPL, embedded `/system/bin/sh` (ANSI colors, history,
  cwd tracking, stop, Ctrl-C/ESC/TAB/arrows/`CLEAR` key bar) and live logcat with PID, tag,
  minimum-level and text filters.
- **LAN MCP server for AI agents** — foreground service on `0.0.0.0:8765`, Streamable HTTP + SSE,
  QR connect, regenerable bearer token, **Read-only / Read+write / Full** modes, audit log and
  13 tools, with traversal protection and allowed-root confinement.
- **Safety nets** — automatic rollback snapshots before destructive edits, rollback UI, six
  Material snippets, and a readable crash reporter with **Copy** and **Jump-to-Line**.
- **In-app updates** — Likha checks GitHub Releases, shows an animated **What's new** sheet with
  the release notes (what was added, what was fixed), and downloads the release-signed APK for a
  clean upgrade. Auto-check toggle + manual check live in Settings.

## Download & install

Grab the latest **release APK** from
[**GitHub Releases**](https://github.com/gabcodes19-qpp/likha-ide/releases/latest):

| Asset | Use |
|---|---|
| `Likha-vX.Y.Z.apk` | **Recommended.** Release-signed with the Likha community key; supports in-app updates and upgrades over older releases. |
| `Likha-vX.Y.Z-debug.apk` | Debug build for testing; installs side-by-side only after uninstalling the release build. Never offered by the updater. |
| `SHA256SUMS.txt` | Checksums for both APKs. |

- **Requirements:** Android 7.0+ (API 24+). `compileSdk`/`targetSdk` 35. Native Lua 5.3.3
  libraries for `arm64-v8a` (64-bit, 16 KB page aligned) and `armeabi-v7a`.
- Allow *Install unknown apps* for your browser/files app when Android asks.
- Every APK is produced by the
  [Android CI workflow](https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml)
  from the tagged commit.

### In-app updates

1. On launch (at most once every 12 hours) or from **Settings → Updates → Check for updates**,
   Likha calls the public GitHub Releases API for the latest release.
2. If the release version is newer, an animated update sheet opens: an orbit/spark hero mark, the
   release date and APK size, and formatted release notes split into added features, fixes and
   notes.
3. **Download update** hands the release APK URL to Android's `DownloadManager`; the completed
   notification opens the package installer, and because releases share the Likha community signing
   key the update installs straight over the previous release.
4. **Open release** opens the GitHub Release page; **Later** dismisses; **Don't remind me about this
   version** skips that version until you check manually.

> Release builds use the **public Likha community key** (`likha-community.p12`, bundled for
> on-device builds too). That is what makes seamless self-updates possible; do not treat it as a
> private signing identity or use it for a Play Store upload. Debug builds are never offered as
> updates.

## Legacy vs. Likha

AndroLua+ / AndroLua_pro by [nirenr](https://github.com/nirenr) pioneered practical on-device Lua
IDEs on Android, and its MIT-licensed ideas plus Lua/LuaJava sources made Likha possible. Likha is
an independent, modernized codebase with a fresh name, package and UI — not a skin.

| | Legacy AndroLua+ / AndroLua_pro (as inherited) | **Likha** |
|---|---|---|
| Identity | Legacy Android Lua IDE lineage | New brand, package `dev.likha.ide`, adaptive vector icon, `README.tl.md` |
| UI system | Legacy Android UI stack | **Material 3 / Material You**, dynamic color, light/dark/AMOLED, edge-to-edge, expressive motion |
| Language | Legacy mixed-language resources | **Tagalog default** + English, natural strings, in-app switcher, parity tests |
| Codebase | Monolithic app, Java-heavy | Kotlin-first multi-module Gradle build (`:core-lua`, `:core-editor`, `:core-terminal`, `:core-workspace`, `:core-builder`, `:core-mcp`, `:app`, `:runner`) |
| Lua runtime | Embedded Lua/LuaJava from AndroLua_pro | Swappable `LuaEngine` boundary + Lua 5.3.3 / LuaJava JNI with 64-bit native build |
| Editor | Basic Lua editor | Multi-tab Lua / `.aly` / XML / JSON editor with lint, autocomplete, find & replace, symbol bar and live preview |
| Terminal & logs | Not a first-class feature | Lua REPL + embedded `/system/bin/sh` with ANSI colors + PID/tag/level-filtered logcat |
| Build on device | Not provided | One-tap **on-device APK builder** (runner host clone → inject → apksig v1+v2+v3) with install/share flow |
| AI integration | None | **LAN MCP server** with 13 tools, 3 access modes, SSE, QR, audit log, snapshots |
| Storage | Legacy storage model | App-private default or SAF tree, scoped storage friendly, path guards and zip-slip protection |
| Destructive edits | Little or no recovery | Automatic snapshots + rollback UI, safety snapshot on restore |
| Crashes | Raw crash | Readable crash report with **Copy** and **Jump-to-Line** into the workspace |
| Updates | Manual APK replacement | **In-app GitHub Releases updater** with animated release-notes sheet and release-signed APK download |
| Quality gates | Manual builds | GitHub Actions CI: lint, JVM tests, debug + signed release APKs, artifacts, tagged Releases |
| Documentation | Sparse | Hero banner, badges, architecture and MCP flow diagrams, MCP/plugin/build guides, Tagalog README, MIT `LICENSE` + preserved upstream notices |

## Architecture

```mermaid
flowchart LR
    subgraph APP[":app — Likha IDE"]
        UI[Workspace · Editor · Terminal · AI/MCP · Settings · Updates]
    end
    subgraph CORES[Feature modules]
        LUA[":core-lua<br/>LuaEngine → Lua53Engine<br/>LayoutRenderer · Canvas"]
        ED[":core-editor<br/>CodeEditorView · Lint · Snippets"]
        TERM[":core-terminal<br/>REPL · ShellSession · Logcat"]
        WS[":core-workspace<br/>WorkspaceStore (local/SAF)<br/>Projects · Snapshots · Plugins"]
        BUILD[":core-builder<br/>ApkBuilder"]
        MCP[":core-mcp<br/>McpService · HTTP/SSE · Router"]
    end
    RUN[":runner host APK"]
    FS[("Workspace<br/>local or SAF")]
    GH[("GitHub Releases")]
    AGENT[("LAN AI agents")]

    UI --> LUA & ED & TERM & WS & BUILD & MCP
    UI -->|"update check"| GH
    MCP --> WS & LUA & TERM & BUILD
    BUILD --> RUN
    WS --> FS
    AGENT -->|"MCP Streamable HTTP + SSE"| MCP
```

```mermaid
sequenceDiagram
    autonumber
    participant A as AI agent (LAN)
    participant H as McpHttpServer :8765/mcp
    participant E as McpEndpoint
    participant R as McpToolRouter
    participant W as Workspace + Snapshots
    A->>H: POST /mcp + Bearer token
    H->>E: authorize (constant-time)
    E->>R: tools/call(name, arguments)
    R->>R: gate mode · normalize path · confine to allowed root
    R->>W: snapshot scope first (destructive tools)
    W-->>R: result
    R-->>E: ok + text
    E->>E: audit log
    E-->>H: MCP result (isError on failure)
    H-->>A: JSON or SSE event: message
```

Full write-up, module table and build/update flows: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## MCP quick connect

Open **Likha → AI/MCP**, tap **Start**, choose a mode, then copy the URL/token or scan the QR.
Default endpoint: `http://<phone-lan-ip>:8765/mcp`.

**Streamable HTTP clients:**

```json
{
  "mcpServers": {
    "likha": {
      "type": "http",
      "url": "http://192.168.1.42:8765/mcp",
      "headers": {
        "Authorization": "Bearer REPLACE_WITH_LIKHA_TOKEN"
      }
    }
  }
}
```

**stdio-only clients (Claude Desktop, etc.) via `mcp-remote`:**

```json
{
  "mcpServers": {
    "likha": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "http://192.168.1.42:8765/mcp",
        "--header",
        "Authorization: Bearer REPLACE_WITH_LIKHA_TOKEN"
      ]
    }
  }
}
```

| Tool | Mode | Arguments | Purpose |
|---|---|---|---|
| `workspace_list` | Read | `path?`, `recursive?` | List files/folders in the allowed root |
| `file_read` | Read | `path`, `startLine?`, `endLine?` | Read a text file or line range |
| `file_write` | Write | `path`, `content` | Create/overwrite a file (snapshots first when overwriting) |
| `file_patch` | Write | `path`, `oldText`, `newText`, `replaceAll?` | Exact-snippet replacement with ambiguity check |
| `file_delete` | Write | `path`, `recursive?` | Delete a file/folder after snapshotting |
| `file_move` | Write | `from`, `to` | Move/rename inside the workspace |
| `dir_create` | Write | `path` | Create a folder and parents |
| `project_create` | Write | `name`, `template?`, `package?` | Scaffold Blank / Material3 / Canvas / Service project |
| `search_files` | Read | `query`, `path?`, `regex?`, `caseSensitive?`, `maxResults?` | Search text files, returns `path:line: text` |
| `terminal_exec` | Full | `command`, `cwd?`, `timeoutMs?` | One-shot `/system/bin/sh -c` command in the workspace |
| `lua_eval` | Full | `code` | Evaluate Lua 5.3 on a fresh embedded engine |
| `logcat_read` | Read | `pid?`, `tag?`, `minLevel?`, `search?`, `regex?`, `limit?` | Read filtered recent logcat |
| `project_build` | Full | `projectId` | Build the project to a signed APK on device |

Modes: **Read-only** (read tools), **Read + write** (adds file/folder tools), **Full** (adds
`terminal_exec`, `lua_eval`, `project_build`). Details, protocol notes and security model:
[`docs/MCP.md`](docs/MCP.md).

## Plugins

Drop a folder under `plugins/<id>/` in your workspace with a `plugin.json`:

```json
{
  "schema": 1,
  "apiVersion": 1,
  "id": "hello-plugin",
  "name": "Hello Plugin",
  "version": "1.0.0",
  "description": "Minimal Likha plugin manifest example.",
  "author": "Likha community",
  "entry": "plugin.lua",
  "contributes": {
    "snippets": ["toast-demo"],
    "commands": ["hello.say"],
    "mcpTools": ["hello_status"]
  }
}
```

Manifests are discovered and validated today (id must match the folder, `apiVersion` must be `1`,
`entry` must be a safe relative path); runtime activation of contributions is on the roadmap.
Spec, validation rules and a copy-ready sample:
[`docs/PLUGINS.md`](docs/PLUGINS.md) ·
[`docs/examples/plugins/hello-plugin/`](docs/examples/plugins/hello-plugin).

Extensible boundaries already in code: `LuaEngine` (swap Lua engines), `WorkspaceStore` (local/SAF),
`PluginRegistry`, `RemoteSyncProvider` / `GitSyncProvider` / `WebDavProvider` (Git and WebDAV
interfaces for a later release), `McpToolCatalog` + `McpToolRouter`.

## Build & setup

- **Cloud CI (source of truth):** every push/PR runs lint, JVM unit tests, debug APK assembly and
  uploads artifacts. See [`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml) and
  the [latest workflow run](https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml).
- **Artifacts per run:** `app-debug-apk` (APK + metadata), `ci-reports` (lint, tests, logs); tags add
  `app-release-apk` and a GitHub Release.
- **Toolchain:** JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`), NDK
  `27.2.12479018`, CMake `3.22.1`, Gradle 8.11.1 wrapper, AGP 8.7.3, Kotlin 2.0.21.
- **Local commands** (if you have an SDK configured): `./gradlew lintDebug testDebugUnitTest
  assembleDebug`; tag builds run `./gradlew :app:assembleRelease`.
- **Release flow:** bump `versionCode`/`versionName`, add `docs/release-notes/vX.Y.Z.md`, push, then
  tag `vX.Y.Z` and push the tag. CI rejects tags that do not match `v<versionName>`, builds the
  community-signed release APK, attaches both APKs plus `SHA256SUMS.txt`, and the release body feeds
  the in-app update sheet.

Full guide (signing, tests, troubleshooting, release checklist): [`docs/BUILDING.md`](docs/BUILDING.md).

## Project structure

```text
likha-ide/
├── .github/workflows/android-ci.yml   # lint · tests · debug + release APK · tagged Releases
├── app/                               # Likha IDE (dev.likha.ide)
│   └── src/main/
│       ├── java/dev/likha/ide/        # MainActivity, fragments, Crash, Build, Updates
│       ├── res/                       # Material 3 themes, adaptive icons, Tagalog strings
│       └── assets/keystore/           # public community signing key
├── core-lua/                          # LuaEngine, Lua 5.3.3 + LuaJava JNI, layout renderer
├── core-editor/                       # CodeEditorView, lint, snippets
├── core-terminal/                     # REPL, shell, logcat, ANSI parser
├── core-workspace/                    # stores, projects, snapshots, zip, plugins, sync contracts
├── core-builder/                      # on-device ApkBuilder
├── core-mcp/                          # foreground service, HTTP/SSE, MCP router, audit
├── runner/                            # Likha Runner host APK bundled into the builder
├── docs/                              # banner.svg, logo.svg, guides, examples, release notes
├── licenses/                          # AndroLua_pro, Lua, LuaJava notices
├── LICENSE                            # MIT
├── README.md · README.tl.md
└── settings.gradle.kts · build.gradle.kts
```

## Roadmap

- [x] Fresh Likha identity, adaptive vector launcher icon, SVG logo + banner
- [x] Material 3 / Material You, light / dark / AMOLED, edge-to-edge
- [x] Tagalog-default + English UI with switcher and parity tests
- [x] Workspace dashboard, templates, zip / `.alp` import-export, SAF + internal root
- [x] Multi-tab editor with highlighting, lint, autocomplete, find/replace, snippets
- [x] `.aly` / Lua live preview with error recovery
- [x] Lua 5.3 REPL, embedded `/system/bin/sh`, filtered logcat and extra keys
- [x] On-device APK builder with runner host, community signing, share and install
- [x] LAN MCP server: Streamable HTTP + SSE, bearer token, QR, modes, audit, 13 tools
- [x] Snapshots + rollback, crash reporter with Copy / Jump-to-Line
- [x] GitHub Actions CI, release APK, tagged GitHub Releases
- [x] In-app update checker with animated release-notes sheet and APK download
- [x] Plugin manifest spec + validated sample, Git/WebDAV sync contracts
- [ ] Lua 5.4 / 5.5 / LuaJIT engines behind `LuaEngine`
- [ ] Plugin activation hooks for snippets, commands and MCP tools
- [ ] Git and WebDAV sync provider implementations
- [ ] Native per-project APK packaging (independent `applicationId` and resources)
- [ ] Instrumented UI tests and screenshot suite in CI
- [ ] Optional TLS / pairing flow for MCP clients
- [ ] Localized release notes selected by app language
- [ ] Google Play (AAB) track with a private signing key

## Contributing & security

Issues and pull requests are welcome. Please run (or let CI run) `lintDebug` and
`testDebugUnitTest` with your change, keep user-visible strings in both
`values/strings.xml` (Tagalog) and `values-en/strings.xml` (English), and never weaken the path
guards, snapshot checks or MCP auth. The MCP server is **LAN-only and unencrypted** — use it only on
networks you trust, with **Read-only** unless you need more, and regenerate the token if it leaks.

## Attribution

Likha is a modernized, rebranded project inspired by
[**nirenr/AndroLua_pro**](https://github.com/nirenr/AndroLua_pro) (AndroLua by Michal Kottman and
AndroLua+ / AndroLua_pro by Nirenr). Huge thanks to those authors and to the Lua and LuaJava
communities. Upstream MIT notices are preserved verbatim in
[`licenses/AndroLua-Pro-LICENSE.txt`](licenses/AndroLua-Pro-LICENSE.txt),
[`licenses/Lua-LICENSE.txt`](licenses/Lua-LICENSE.txt) and
[`licenses/LuaJava-LICENSE.txt`](licenses/LuaJava-LICENSE.txt).

- **Lua 5.3.3** — © Lua.org, PUC-Rio (MIT)
- **LuaJava** — © Kepler Project (MIT)
- **AndroidX, Material Components for Android, apksig, ZXing, Gradle** — Apache License 2.0 /
  their respective licenses

Likha's own code is released under the [MIT License](LICENSE). Likha is not affiliated with or
endorsed by the AndroLua+ / AndroLua_pro authors.

<p align="center"><sub>Likha — <strong>Lua, built on device.</strong> · <a href="README.tl.md">Tagalog README</a> · <a href="https://github.com/gabcodes19-qpp/likha-ide/releases">Releases</a></sub></p>
