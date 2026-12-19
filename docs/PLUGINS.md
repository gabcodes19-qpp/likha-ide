# Likha plugin manifest specification

Likha plugins are declarative workspace folders discovered from `plugins/<id>/plugin.json`.
Manifest discovery and validation are implemented today in
[`PluginRegistry.kt`](../core-workspace/src/main/java/dev/likha/core/workspace/PluginRegistry.kt);
runtime activation of contributed snippets/commands/MCP tools is tracked on the roadmap, and this
document is the versioned contract those hooks will consume.

## Folder layout

```text
<workspace>/
└── plugins/
    └── hello-plugin/
        ├── plugin.json   # required manifest (must live directly in plugins/<id>/)
        └── plugin.lua    # entry file declared by the manifest
```

A copy-ready sample lives in
[`docs/examples/plugins/hello-plugin/`](examples/plugins/hello-plugin).

## Manifest fields

```json
{
  "schema": 1,
  "apiVersion": 1,
  "id": "hello-plugin",
  "name": "Hello Plugin",
  "version": "1.0.0",
  "description": "Minimal Likha plugin manifest example with one snippet, one command and one MCP tool contribution.",
  "author": "Likha community",
  "entry": "plugin.lua",
  "contributes": {
    "snippets": ["toast-demo"],
    "commands": ["hello.say"],
    "mcpTools": ["hello_status"]
  }
}
```

| Field | Type | Required | Rules |
|---|---|---|---|
| `schema` | integer | recommended | Reserved for future structural migrations; current manifests use `1`. Unknown fields are ignored. |
| `apiVersion` | integer | ✅ | Must equal `1` (`PluginRegistry.SUPPORTED_API_VERSION`). A number or numeric string is accepted. |
| `id` | string | ✅ | `^[a-z0-9][a-z0-9._-]{2,63}$`; **must match the folder name** under `plugins/`. |
| `name` | string | ✅ | 1–64 characters, shown in plugin listings. |
| `version` | string | ✅ | Semver-like: `^\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.-]+)?$` (e.g. `1.0.0`, `2.1.0-beta.1`). |
| `description` | string | optional | Free text, truncated to 240 characters. |
| `author` | string | optional | Free text, truncated to 80 characters. |
| `entry` | string | optional | Safe workspace-relative Lua path, default `main.lua` (the bundled sample sets `plugin.lua`). Absolute paths, drive prefixes, and `..` are rejected; an empty result is invalid. |
| `contributes` | object | optional | Declarative contribution lists. Each list keeps at most 32 non-blank strings (each ≤80 chars). |
| `contributes.snippets` | string[] | optional | Snippet ids the plugin expects to contribute. |
| `contributes.commands` | string[] | optional | Command ids the plugin expects to contribute. |
| `contributes.mcpTools` | string[] | optional | MCP tool names the plugin expects to contribute. |

## Validation and discovery behaviour

- `PluginRegistry.scan(store)` lists the workspace's `plugins/` folder (missing folder = no plugins,
  no errors) and inspects every direct subfolder that contains `plugin.json`.
- Invalid manifests are reported as human-readable errors (`<folder>: <reason>`) and skipped; one bad
  plugin never blocks the IDE or other plugins.
- A valid manifest whose `id` differs from its folder name is rejected with
  `"<folder>: id '<id>' must match folder name '<folder>'"`.
- Valid plugins are returned sorted by display name (case-insensitive).
- Parsing is pure JSON validation — it never executes plugin code, resolves `entry` contents, or
  touches the network.
- Entries are normalized with the same `WorkspacePaths.normalize` guard as the editor and MCP tools.
- The workspace `plugins/` folder is reserved: projects cannot be created there.

## Installing a plugin (current workflow)

1. Copy or import the plugin folder into your workspace under `plugins/<id>/` (for example with zip
   import or MCP `dir_create` + `file_write`).
2. Make sure `plugin.json` sits directly inside that folder and its `id` matches the folder name.
3. Keep `version` in sync with your plugin's own releases; `apiVersion` tracks this manifest spec.

## Versioning policy

- `apiVersion` is an integer that increments only on breaking manifest changes. Likha rejects
  manifests with any other value.
- Adding optional fields or new `contributes` categories keeps `apiVersion` at `1`.
- `schema` is reserved for future structural migrations; today it is informational and defaults to
  `1` in examples.

## Extensibility boundaries

| Boundary | Interface | Status |
|---|---|---|
| Lua engine | `LuaEngine` / `Lua53Engine` | Lua 5.3.3 + LuaJava JNI shipped; Lua 5.4/5.5/LuaJIT are separate implementations planned |
| Storage | `WorkspaceStore` (`LocalWorkspaceStore`, `SafWorkspaceStore`) | Shipped |
| Sync | `RemoteSyncProvider`, `GitSyncProvider`, `WebDavProvider` in [`SyncProviders.kt`](../core-workspace/src/main/java/dev/likha/core/workspace/SyncProviders.kt) | Contracts only; implementations on the roadmap |
| Plugins | `PluginRegistry`, `PluginManifest`, `PluginContributions` | Manifest discovery/validation shipped; activation hooks planned |
| MCP tools | `McpToolCatalog` + `McpToolRouter` | 13 built-in tools shipped |

## Verification

- [`WorkspaceCoreTest.kt`](../core-workspace/src/test/java/dev/likha/core/workspace/WorkspaceCoreTest.kt)
  checks validation and scanning (valid manifest, broken manifest).
- [`PluginRegistryDocsTest.kt`](../core-workspace/src/test/java/dev/likha/core/workspace/PluginRegistryDocsTest.kt)
  keeps the sample in `docs/examples/plugins/hello-plugin` parseable, scan-clean and checks the
  folder/id mismatch error.
