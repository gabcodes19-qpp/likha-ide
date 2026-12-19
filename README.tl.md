<p align="center">
  <img src="docs/assets/banner.svg" alt="Likha — Lua, built on device. Material 3 na Lua IDE para sa Android na may on-device APK builder, terminal at LAN MCP server." width="100%">
</p>

<p align="center">
  <a href="https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/gabcodes19-qpp/likha-ide/android-ci.yml?branch=main&style=flat-square&label=Android%20CI&logo=github" alt="Android CI"></a>
  <a href="https://github.com/gabcodes19-qpp/likha-ide/releases/latest"><img src="https://img.shields.io/github/v/release/gabcodes19-qpp/likha-ide?style=flat-square&label=release&color=006B57" alt="Pinakabagong release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/gabcodes19-qpp/likha-ide?style=flat-square&color=006B57" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024%2B)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+ (API 24+)">
  <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.0.21">
  <img src="https://img.shields.io/badge/Material%203-Material%20You-006B57?style=flat-square" alt="Material 3 / Material You">
  <img src="https://img.shields.io/badge/MCP-Streamable%20HTTP%20%2B%20SSE-FFC857?style=flat-square" alt="MCP Streamable HTTP + SSE">
  <img src="https://img.shields.io/badge/UI-Tagalog%20%2F%20English-5CE1B9?style=flat-square" alt="Tagalog at English UI">
  <a href="https://github.com/gabcodes19-qpp/likha-ide/issues"><img src="https://img.shields.io/github/issues/gabcodes19-qpp/likha-ide?style=flat-square" alt="Issues"></a>
  <img src="https://img.shields.io/badge/PRs-welcome-006B57?style=flat-square" alt="Malugod na tinatanggap ang PRs">
</p>

<p align="center">
  <strong>Tagalog</strong> · <a href="README.md">Read in English</a>
</p>

---

Ang **Likha** (Tagalog para sa *to create* o *lumikha*) ay isang **Material 3 at AI-ready na Lua IDE para sa
Android**. Gagawin nito ang buong loop sa loob ng phone: magsulat ng Lua / `.aly` / XML / JSON,
i-preview nang live ang layout, gumamit ng totoong terminal at logcat, ikonekta ang AI agent sa
parehong LAN via MCP, at bumuo, mag-sign at mag-share ng installable na APK — walang kailangang
desktop SDK.

> **Lua, built on device.**

## Mga tampok

- **Material 3 / Material You** — dynamic color sa Android 12+, light / dark / AMOLED black na tema,
  edge-to-edge na layout, animated na dialog at adaptive vector launcher icon.
- **Tagalog ang default** — natural na Tagalog sa lahat ng device; isang tap lang sa Settings para
  sa English. Walang Chinese na UI string.
- **Workspace dashboard** — recent projects, search, **Blank / Material3 / Canvas / Service**
  templates, zip at `.alp` import/export, at workspace root switcher (app-private storage o
  user-picked na SAF folder).
- **Multi-tab editor** — highlighting para sa Lua, `.aly`, XML at JSON, line-number gutter,
  bracket matching, undo/redo, find & replace, mobile symbol bar, LuaJava/Android autocomplete,
  inline lint errors at setting para sa font size.
- **Live preview na may error recovery** — patakbuhin ang `.aly` table at Lua script sa Lua 5.3.3
  at kunin agad ang `setContentView{...}` / `setCanvas{...}` / `loadlayout{...}` output.
- **One-tap on-device APK builder** — project settings, progress dialog, share sheet at installer
  flow. Ang built APK ay naka-wrap sa bundled na *Likha Runner* host at naka-sign on device gamit
  ang apksig.
- **Integrated terminal** — persistent na Lua REPL, embedded `/system/bin/sh` (ANSI colors,
  history, cwd, stop, at `Ctrl-C`/`ESC`/`TAB`/arrows/`CLEAR` key bar) at live logcat na may PID,
  tag, minimum-level at text filters.
- **LAN MCP server para sa AI agents** — foreground service sa `0.0.0.0:8765`, Streamable HTTP +
  SSE, QR connect, regenerable na bearer token, **Read-only / Read+write / Full** modes, audit log
  at 13 tools, may traversal protection at allowed-root confinement.
- **Safety nets** — automatic rollback snapshot bago ang destructive edits, rollback UI, anim na
  Material snippet, at readable na crash reporter na may **Copy** at **Jump-to-Line**.
- **In-app updates** — nagche-check ang Likha sa GitHub Releases, nagpapakita ng animated na
  **Ano ang bago** sheet kasama ang release notes (mga bagong tampok at fixes), at nagda-download
  ng release-signed APK para sa malinis na upgrade. May auto-check toggle at manual check sa
  Settings.

## I-download at i-install

Kunin ang pinakabagong **release APK** sa
[**GitHub Releases**](https://github.com/gabcodes19-qpp/likha-ide/releases/latest):

| Asset | Gamit |
|---|---|
| `Likha-vX.Y.Z.apk` | **Inirerekomenda.** Release-signed gamit ang Likha community key; sumusuporta sa in-app updates at nag-i-install sa ibabaw ng lumang release. |
| `Likha-vX.Y.Z-debug.apk` | Debug build para sa testing; magkahiwalay na install at hindi inaalok ng updater. |
| `SHA256SUMS.txt` | Checksums ng dalawang APK. |

- **Kailangan:** Android 7.0+ (API 24+). `compileSdk`/`targetSdk` 35. Native Lua 5.3.3
  libraries para sa `arm64-v8a` (64-bit, 16 KB page aligned) at `armeabi-v7a`.
- Payagan ang *Install unknown apps* para sa browser/files app kapag hiniling ng Android.
- Bawat APK ay ginawa ng
  [Android CI workflow](https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml)
  mula sa naka-tag na commit.

### In-app updates

1. Sa pag-launch (max isang beses kada 12 oras) o sa **Settings → Mga update → Hanapin ang update**,
   tatawagin ng Likha ang public GitHub Releases API para sa pinakabagong release.
2. Kung mas bago ang bersyon, magbubukas ang animated update sheet: orbit/spark hero mark, petsa ng
   release at laki ng APK, at naka-format na release notes na may mga bagong tampok, fixes at notes.
3. Ang **I-download ang update** ay ipapasa sa Android `DownloadManager` ang release APK URL; kapag
   tapos na, ang notification ay magbubukas ng package installer. Dahil pareho ang Likha community
   signing key sa lahat ng release, mag-i-install ito nang tuloy-tuloy sa ibabaw ng lumang Likha.
4. **Buksan ang release** ay magbubukas ng GitHub Release page; **Mamaya** ay magsasara; **Huwag
   ipaalala ang bersyong ito** ay lalaktawan ang bersyon hanggang sa manual check.

> Ang release builds ay naka-sign gamit ang **public na Likha community key**
> (`likha-community.p12`, bundled din para sa on-device builds). Iyan ang dahilan kung bakit
> posible ang seamless self-update; huwag itong gamitin bilang private signing identity o para sa
> Play Store. Hindi kailanman iniaalok ng updater ang debug builds.

## Legacy vs. Likha

Ang AndroLua+ / AndroLua_pro ni [nirenr](https://github.com/nirenr) ang nagpasimula ng praktikal na
on-device Lua IDEs sa Android, at mula sa MIT-licensed na ideya at Lua/LuaJava sources nito naging
posible ang Likha. Ang Likha ay independent at modernisadong codebase na may bagong pangalan,
package at UI — hindi lang ito bagong balat.

| | Legacy AndroLua+ / AndroLua_pro (as inherited) | **Likha** |
|---|---|---|
| Identity | Legacy Android Lua IDE lineage | Bagong brand, package `dev.likha.ide`, adaptive vector icon, `README.tl.md` |
| UI system | Legacy Android UI stack | **Material 3 / Material You**, dynamic color, light/dark/AMOLED, edge-to-edge, expressive motion |
| Wika | Legacy mixed-language resources | **Tagalog default** + English, natural na strings, in-app switcher, parity tests |
| Codebase | Monolithic app, Java-heavy | Kotlin-first multi-module Gradle build (`:core-lua`, `:core-editor`, `:core-terminal`, `:core-workspace`, `:core-builder`, `:core-mcp`, `:app`, `:runner`) |
| Lua runtime | Embedded Lua/LuaJava mula sa AndroLua_pro | Swappable `LuaEngine` boundary + Lua 5.3.3 / LuaJava JNI na may 64-bit native build |
| Editor | Basic Lua editor | Multi-tab Lua / `.aly` / XML / JSON editor na may lint, autocomplete, find & replace, symbol bar at live preview |
| Terminal at logs | Hindi first-class | Lua REPL + embedded `/system/bin/sh` na may ANSI colors + PID/tag/level-filtered logcat |
| Build on device | Wala | One-tap **on-device APK builder** (runner host clone → inject → apksig v1+v2+v3) na may install/share flow |
| AI integration | Wala | **LAN MCP server** na may 13 tools, 3 access modes, SSE, QR, audit log, snapshots |
| Storage | Legacy storage model | App-private default o SAF tree, scoped-storage friendly, path guards at zip-slip protection |
| Destructive edits | Halos walang recovery | Automatic snapshots + rollback UI, safety snapshot bago mag-restore |
| Crashes | Raw crash | Readable crash report na may **Copy** at **Jump-to-Line** papunta sa workspace |
| Updates | Manual na palit ng APK | **In-app GitHub Releases updater** na may animated release-notes sheet at release-signed APK download |
| Quality gates | Manual na build | GitHub Actions CI: lint, JVM tests, debug + signed release APKs, artifacts, tagged Releases |
| Dokumentasyon | Kaunti | Hero banner, badges, architecture at MCP flow diagrams, MCP/plugin/build guides, Tagalog README, MIT `LICENSE` + preserved upstream notices |

## Arkitektura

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
    FS[("Workspace<br/>local o SAF")]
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
    W-->>R: resulta
    R-->>E: ok + text
    E->>E: audit log
    E-->>H: MCP result (isError kapag failed)
    H-->>A: JSON o SSE event: message
```

Buong paliwanag, module table at build/update flows: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## MCP quick connect

Buksan ang **Likha → AI/MCP**, i-tap ang **Start**, pumili ng mode, at kopyahin ang URL/token o
i-scan ang QR. Default endpoint: `http://<phone-lan-ip>:8765/mcp`.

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

**stdio-only clients (Claude Desktop, atbp.) via `mcp-remote`:**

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

| Tool | Mode | Arguments | Gamit |
|---|---|---|---|
| `workspace_list` | Read | `path?`, `recursive?` | Ililista ang files/folders sa allowed root |
| `file_read` | Read | `path`, `startLine?`, `endLine?` | Magbabasa ng text file o line range |
| `file_write` | Write | `path`, `content` | Gagawa/o-overwrite ng file (may snapshot bago mag-overwrite) |
| `file_patch` | Write | `path`, `oldText`, `newText`, `replaceAll?` | Exact-snippet replacement na may ambiguity check |
| `file_delete` | Write | `path`, `recursive?` | Magbubura ng file/folder pagkatapos mag-snapshot |
| `file_move` | Write | `from`, `to` | Maglilipat/mag-rerename sa loob ng workspace |
| `dir_create` | Write | `path` | Gagawa ng folder at parents |
| `project_create` | Write | `name`, `template?`, `package?` | Gagawa ng Blank / Material3 / Canvas / Service project |
| `search_files` | Read | `query`, `path?`, `regex?`, `caseSensitive?`, `maxResults?` | Maghahanap sa text files, `path:line: text` ang sagot |
| `terminal_exec` | Full | `command`, `cwd?`, `timeoutMs?` | One-shot `/system/bin/sh -c` sa workspace |
| `lua_eval` | Full | `code` | Mag-e-evaluate ng Lua 5.3 sa bagong embedded engine |
| `logcat_read` | Read | `pid?`, `tag?`, `minLevel?`, `search?`, `regex?`, `limit?` | Magbabasa ng filtered na logcat |
| `project_build` | Full | `projectId` | Bubuo ng project sa signed APK on device |

Modes: **Read-only** (read tools), **Read + write** (dagdag ang file/folder tools), **Full** (dagdag
ang `terminal_exec`, `lua_eval`, `project_build`). Detalye, protocol notes at security model:
[`docs/MCP.md`](docs/MCP.md).

## Plugins

Maglagay ng folder sa `plugins/<id>/` sa workspace na may `plugin.json`:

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

Natutuklasan at navavalida na ngayon ang manifests (kailangang tugma ang `id` sa folder,
`apiVersion` ay `1`, at safe relative path ang `entry`); ang runtime activation ng contributions ay
nasa roadmap pa. Spec, validation rules at sample:
[`docs/PLUGINS.md`](docs/PLUGINS.md) ·
[`docs/examples/plugins/hello-plugin/`](docs/examples/plugins/hello-plugin).

Mga extensible boundary na nasa code na: `LuaEngine` (palitan ang Lua engine), `WorkspaceStore`
(local/SAF), `PluginRegistry`, `RemoteSyncProvider` / `GitSyncProvider` / `WebDavProvider` (Git at
WebDAV interfaces para sa susunod na release), `McpToolCatalog` + `McpToolRouter`.

## Build at setup

- **Cloud CI (source of truth):** bawat push/PR ay nagpapatakbo ng lint, JVM unit tests, debug APK
  assembly at nag-a-upload ng artifacts. Tingnan ang
  [`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml) at ang
  [pinakabagong workflow run](https://github.com/gabcodes19-qpp/likha-ide/actions/workflows/android-ci.yml).
- **Artifacts kada run:** `app-debug-apk` (APK + metadata), `ci-reports` (lint, tests, logs); sa
  tags, dagdag ang `app-release-apk` at GitHub Release.
- **Toolchain:** JDK 17, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`), NDK
  `27.2.12479018`, CMake `3.22.1`, Gradle 8.11.1 wrapper, AGP 8.7.3, Kotlin 2.0.21.
- **Local commands** (kung may SDK ka): `./gradlew lintDebug testDebugUnitTest assembleDebug`; sa
  tag builds, `./gradlew :app:assembleRelease`.
- **Release flow:** i-bump ang `versionCode`/`versionName`, gumawa ng
  `docs/release-notes/vX.Y.Z.md`, i-push, tapos i-tag ang `vX.Y.Z` at i-push ang tag. Tinatanggihan
  ng CI ang tag na hindi tugma sa `v<versionName>`, binubuo ang community-signed release APK,
  isinasama ang dalawang APK at `SHA256SUMS.txt`, at ang release body ang pinapakain sa in-app
  update sheet.

Buong gabay (signing, tests, troubleshooting, release checklist): [`docs/BUILDING.md`](docs/BUILDING.md).

## Struktura ng project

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

- [x] Bagong Likha identity, adaptive vector launcher icon, SVG logo + banner
- [x] Material 3 / Material You, light / dark / AMOLED, edge-to-edge
- [x] Tagalog-default + English UI na may switcher at parity tests
- [x] Workspace dashboard, templates, zip / `.alp` import-export, SAF + internal root
- [x] Multi-tab editor na may highlighting, lint, autocomplete, find/replace, snippets
- [x] `.aly` / Lua live preview na may error recovery
- [x] Lua 5.3 REPL, embedded `/system/bin/sh`, filtered logcat at extra keys
- [x] On-device APK builder na may runner host, community signing, share at install
- [x] LAN MCP server: Streamable HTTP + SSE, bearer token, QR, modes, audit, 13 tools
- [x] Snapshots + rollback, crash reporter na may Copy / Jump-to-Line
- [x] GitHub Actions CI, release APK, tagged GitHub Releases
- [x] In-app update checker na may animated release-notes sheet at APK download
- [x] Plugin manifest spec + validated sample, Git/WebDAV sync contracts
- [ ] Lua 5.4 / 5.5 / LuaJIT engines sa likod ng `LuaEngine`
- [ ] Plugin activation hooks para sa snippets, commands at MCP tools
- [ ] Git at WebDAV sync provider implementations
- [ ] Native per-project APK packaging (sariling `applicationId` at resources)
- [ ] Instrumented UI tests at screenshot suite sa CI
- [ ] Opsyonal na TLS / pairing flow para sa MCP clients
- [ ] Localized release notes ayon sa wika ng app
- [ ] Google Play (AAB) track na may private signing key

## Pag-contribute at security

Malugod na tinatanggap ang issues at pull requests. Patakbuhin (o hayaang CI ang magpatakbo) ng
`lintDebug` at `testDebugUnitTest` kasama ang changes mo, panatilihin ang user-visible strings sa
dalawang `values/strings.xml` (Tagalog) at `values-en/strings.xml` (English), at huwag hinaan ang
path guards, snapshot checks o MCP auth. Ang MCP server ay **LAN-only at walang encryption** —
gamitin lang sa network na pinagkakatiwalaan mo, manatili sa **Read-only** maliban kung kailangan
ng higit pa, at mag-regenerate ng token kung na-leak ito.

## Attribution

Ang Likha ay modernisado at re-branded na proyekto na inspirado ng
[**nirenr/AndroLua_pro**](https://github.com/nirenr/AndroLua_pro) (AndroLua ni Michal Kottman at
AndroLua+ / AndroLua_pro ni Nirenr). Maraming salamat sa mga author na iyon at sa Lua at LuaJava
communities. Nasa [`licenses/AndroLua-Pro-LICENSE.txt`](licenses/AndroLua-Pro-LICENSE.txt),
[`licenses/Lua-LICENSE.txt`](licenses/Lua-LICENSE.txt) at
[`licenses/LuaJava-LICENSE.txt`](licenses/LuaJava-LICENSE.txt) ang orihinal na MIT notices.

- **Lua 5.3.3** — © Lua.org, PUC-Rio (MIT)
- **LuaJava** — © Kepler Project (MIT)
- **AndroidX, Material Components for Android, apksig, ZXing, Gradle** — Apache License 2.0 /
  kani-kanilang lisensya

Ang sariling code ng Likha ay nasa ilalim ng [MIT License](LICENSE). Hindi kaugnay o
inendorso ng mga author ng AndroLua+ / AndroLua_pro ang Likha.

<p align="center"><sub>Likha — <strong>Lua, built on device.</strong> · <a href="README.md">English README</a> · <a href="https://github.com/gabcodes19-qpp/likha-ide/releases">Releases</a></sub></p>
