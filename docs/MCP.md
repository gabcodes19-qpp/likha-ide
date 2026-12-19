# Likha MCP server

Likha ships a LAN-only **Model Context Protocol** server so local AI agents (Claude Desktop, Cursor,
Cline, custom clients) can inspect and edit your on-device workspace. It runs inside a foreground
service with a persistent notification and can be started or stopped from **AI/MCP** in the app.

| | |
|---|---|
| Endpoint | `http://<phone-lan-ip>:8765/mcp` (configurable port `1024–65535`) |
| Bind address | `0.0.0.0` (LAN only — never exposed to the internet by Likha) |
| Transport | Streamable HTTP: `POST /mcp` with JSON or SSE replies, `GET /mcp` for a keep-alive SSE stream |
| Protocol | JSON-RPC 2.0, MCP protocol versions `2024-11-05`, `2025-03-26` (preferred), `2025-06-18` |
| Auth | `Authorization: Bearer <token>` on every request (48-hex-char token, regenerable) |
| Audit | Every call is appended to `files/mcp/audit.log` and shown in the AI/MCP tab |
| Source | [`core-mcp/`](../core-mcp) · tests in [`McpServerTest.kt`](../core-mcp/src/test/java/dev/likha/core/mcp/McpServerTest.kt) |

## Quick start

1. Connect the phone and your computer to the **same Wi-Fi/LAN**.
2. Open **Likha → AI/MCP** and tap **Start**. Grant notification permission if Android 13+ asks.
3. Choose an access mode: **Read-only**, **Read + write**, or **Read + write + exec (Full)**.
4. Copy the URL + token, or scan the QR code from the AI/MCP tab. The QR contains the URL; copy the
   token separately with **Copy token**.
5. Test the connection:

```bash
curl -s http://192.168.1.42:8765/mcp \
  -H "Authorization: Bearer $LIKHA_TOKEN" \
  -H "Content-Type: application/json" \
  -H "Accept: application/json, text/event-stream" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

> The phone's IP changes between networks. Likha shows the best current LAN IPv4 address plus any
> alternates on the AI/MCP screen.

## Client configuration

### Streamable HTTP clients

Clients that speak remote MCP over HTTP accept a block like this (exact schema varies by client):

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

### stdio-only clients (bridge with `mcp-remote`)

Clients such as Claude Desktop that only launch stdio servers can bridge to Likha's HTTP endpoint
with [`mcp-remote`](https://www.npmjs.com/package/mcp-remote):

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

Keep the token out of shared config files. Regenerate it from **AI/MCP → New token → Save and
restart** if it leaks.

## Protocol support

| Method | Behaviour |
|---|---|
| `initialize` | Negotiates the requested protocol version when supported, otherwise replies with `2025-03-26`; returns server info `likha-mcp` and `tools` capability |
| `notifications/initialized` | Accepted with `202` and recorded in the audit log |
| `ping` | Returns an empty result |
| `tools/list` | Returns all 13 tools with JSON Schemas and MCP annotations |
| `tools/call` | Runs a tool; failures are returned as `isError: true` content, not transport errors |

Other transport details:

- Batch JSON-RPC arrays are supported.
- `POST` returns `application/json` by default. Send `Accept: text/event-stream` (without
  `application/json`) or `?stream=1` to receive a single SSE `event: message` frame instead.
- `GET /mcp` requires `Accept: text/event-stream` and keeps the connection open with a
  `: keep-alive` comment every 15 seconds — useful for clients that open a server-to-client stream.
- Request bodies are capped at 2 MB, headers at 32 KB, and header/body reads time out after 15s.
- Missing or wrong bearer tokens get `401` with `WWW-Authenticate: Bearer realm="likha-mcp"`.

## Access modes

| Mode | Read tools | Write / edit tools | Execution & build tools |
|---|---|---|---|
| **Read-only** | ✅ | ❌ | ❌ |
| **Read + write** | ✅ | ✅ | ❌ |
| **Full** | ✅ | ✅ | ✅ |

Write tools create a rollback snapshot before changing anything. Execution tools
(`terminal_exec`, `lua_eval`, `project_build`) are only available in **Full** mode.

## Tools

| Tool | Mode | Arguments | What it does |
|---|---|---|---|
| `workspace_list` | Read | `path?`, `recursive?` | Lists files/folders under the allowed root (up to 1500 entries) with type, size and modified time |
| `file_read` | Read | `path`, `startLine?`, `endLine?` | Reads a UTF-8 text file, optionally a 1-based inclusive line range (truncated at 400k chars) |
| `file_write` | Write | `path`, `content` | Creates or overwrites a file; snapshots the top-level scope when overwriting |
| `file_patch` | Write | `path`, `oldText`, `newText`, `replaceAll?` | Exact-snippet replacement; fails if the snippet is missing or ambiguous unless `replaceAll=true`; snapshots first |
| `file_delete` | Write | `path`, `recursive?` | Deletes a file or folder (recursive default `true`) after taking a snapshot |
| `file_move` | Write | `from`, `to` | Moves/renames a file or folder inside the workspace; snapshots source and existing destination |
| `dir_create` | Write | `path` | Creates a folder including missing parents |
| `project_create` | Write | `name`, `template?`, `package?` | Scaffolds a project (`Blank`, `Material3`, `Canvas`, `Service`) in the workspace root; requires the full workspace as allowed root |
| `search_files` | Read | `query`, `path?`, `regex?`, `caseSensitive?`, `maxResults?` | Searches text files and returns `path:line: text` matches; invalid regexes are reported cleanly |
| `terminal_exec` | Full | `command`, `cwd?`, `timeoutMs?` | Runs a one-shot `/system/bin/sh -c` command inside the internal workspace root; timeout 1–60s, output capped at 60k chars |
| `lua_eval` | Full | `code` | Evaluates Lua 5.3 on a fresh embedded engine and returns `print` output, returned values, or the Lua error |
| `logcat_read` | Read | `pid?`, `tag?`, `minLevel?`, `search?`, `regex?`, `limit?` | Reads recent logcat lines filtered by PID, tag substring, minimum level (`V D I W E F A`) and text/regex |
| `project_build` | Full | `projectId` | Builds the project into a signed APK on device and saves it under `build/` in the workspace |

Tools accept paths relative to the configured **allowed root** (default: the whole workspace). Paths
are normalized and re-rooted before storage access:

- `..` traversal, absolute paths and Windows drive prefixes are rejected.
- With an allowed root set, relative paths are confined inside it and `workspace_list` never leaks
  siblings outside the root.
- `project_create` and `project_build` require the full workspace (empty allowed root) or, for
  `project_build`, an allowed root that is the project itself.
- `terminal_exec` needs the internal workspace root; it refuses to run when the workspace is a SAF
  tree because SAF has no shell-accessible path.

## Snapshots & rollback

Before overwriting, patching, moving or deleting files, Likha snapshots the **top-level scope**
(the project folder or top-level file) into app-private storage (`files/snapshots/<scope>/`). The
tool reply includes the snapshot name. Snapshots are capped at 8 per scope, 2500 files and 80 MB,
and can be restored from the app (restoring takes a safety snapshot first).

## Audit log

Each `initialize` and `tools/call` records timestamp, tool name, active mode, success flag, a short
summary and duration. View the latest entries in **AI/MCP → Audit log** or clear them with one tap.
The raw log lives in the app-private file `files/mcp/audit.log`.

## Security model

- **LAN only.** The server binds `0.0.0.0` on the phone so other devices on the same network can
  reach it. There is no TLS — do not use it on public Wi-Fi or forward the port from your router.
- **Bearer token required.** All requests need the current token; comparison is constant-time.
  Regenerate the token if it is ever exposed.
- **Least privilege by default.** The server starts in **Read-only** mode. Switch to Full only when
  an agent genuinely needs shell access or on-device builds.
- **Foreground service.** Android 14+ uses the `specialUse` foreground service type with the
  declared subtype "LAN MCP bridge…"; the ongoing notification has a one-tap **Stop** action.
- **Bounded I/O.** Request size, header size, connection timeouts, shell timeout and output size
  are all capped.

## Verification

`core-mcp` unit tests run in GitHub Actions on every push and cover:

- bearer token rejection and acceptance,
- `initialize` negotiation, `notifications/initialized`, `ping`, `tools/list` (13 tools),
- read-only gating and switching to read-write,
- file write/patch/overwrite snapshots and audit logging,
- traversal and allowed-root confinement,
- project scaffolding, search, move and delete,
- SSE responses and JSON-RPC error codes,
- Full-mode gating for `terminal_exec`, `lua_eval` and `project_build`.
