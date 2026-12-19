package dev.likha.core.workspace

import org.json.JSONArray
import org.json.JSONObject

/** Declarative plugin manifest (see docs/PLUGINS.md for the versioned specification). */
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val apiVersion: Int,
    val description: String,
    val entry: String,
    val author: String,
    val contributes: PluginContributions,
    val sourcePath: String,
)

data class PluginContributions(
    val snippets: List<String> = emptyList(),
    val commands: List<String> = emptyList(),
    val mcpTools: List<String> = emptyList(),
)

data class PluginScan(
    val plugins: List<PluginManifest>,
    val errors: List<String>,
)

/**
 * Discovers `plugins/<folder>/plugin.json` inside the active workspace and validates each
 * manifest. Runtime execution hooks are intentionally separate from manifest discovery so an
 * invalid plugin can never block the IDE from starting.
 */
object PluginRegistry {

    const val SUPPORTED_API_VERSION = 1
    const val PLUGINS_DIR = "plugins"
    private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9._-]{2,63}$")
    private val VERSION_PATTERN = Regex("^\\d+\\.\\d+\\.\\d+(?:[-+][A-Za-z0-9.-]+)?$")

    fun scan(store: WorkspaceStore): PluginScan {
        val plugins = ArrayList<PluginManifest>()
        val errors = ArrayList<String>()
        val top = try {
            store.list(PLUGINS_DIR)
        } catch (e: Exception) {
            return PluginScan(emptyList(), emptyList())
        }
        for (entry in top) {
            if (!entry.isDirectory) continue
            val folder = WorkspacePaths.fileName(entry.path)
            val manifestPath = "$PLUGINS_DIR/$folder/plugin.json"
            if (!store.exists(manifestPath)) continue
            try {
                val manifest = parseManifest(store.readText(manifestPath), manifestPath)
                if (manifest.id != folder) {
                    errors.add("$folder: id '${manifest.id}' must match folder name '$folder'")
                } else {
                    plugins.add(manifest)
                }
            } catch (e: Exception) {
                errors.add("$folder: ${e.message ?: "invalid manifest"}")
            }
        }
        return PluginScan(plugins.sortedBy { it.name.lowercase() }, errors)
    }

    fun parseManifest(jsonText: String, sourcePath: String = "plugin.json"): PluginManifest {
        val json = JSONObject(jsonText)
        val id = json.optString("id").trim()
        if (!ID_PATTERN.matches(id)) throw IllegalArgumentException("id must match [a-z0-9][a-z0-9._-]{2,63}")
        val name = json.optString("name").trim()
        if (name.isBlank() || name.length > 64) throw IllegalArgumentException("name is required (max 64 chars)")
        val version = json.optString("version").trim()
        if (!VERSION_PATTERN.matches(version)) throw IllegalArgumentException("version must be semver-like, e.g. 1.0.0")
        val apiVersion = when (val raw = json.opt("apiVersion")) {
            is Number -> raw.toInt()
            is String -> raw.toIntOrNull() ?: -1
            else -> -1
        }
        if (apiVersion != SUPPORTED_API_VERSION) throw IllegalArgumentException("apiVersion $apiVersion is not supported (expected $SUPPORTED_API_VERSION)")
        val entry = try {
            WorkspacePaths.normalize(json.optString("entry", "main.lua"))
        } catch (e: Exception) {
            throw IllegalArgumentException("entry is not a safe relative path")
        }
        if (entry.isBlank()) throw IllegalArgumentException("entry is required")
        val contributes = json.optJSONObject("contributes")
        val contributions = PluginContributions(
            snippets = stringList(contributes, "snippets"),
            commands = stringList(contributes, "commands"),
            mcpTools = stringList(contributes, "mcpTools"),
        )
        return PluginManifest(
            id = id,
            name = name,
            version = version,
            apiVersion = apiVersion,
            description = json.optString("description", "").take(240),
            entry = entry,
            author = json.optString("author", "").take(80),
            contributes = contributions,
            sourcePath = sourcePath,
        )
    }

    private fun stringList(parent: JSONObject?, key: String): List<String> {
        val array: JSONArray = parent?.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until minOf(array.length(), 32)) {
            val value = array.optString(i, "").trim()
            if (value.isNotEmpty()) out.add(value.take(80))
        }
        return out
    }

    /** Template used by documentation and the "create example plugin" affordance in Settings. */
    fun exampleManifest(id: String = "hello-plugin", name: String = "Hello Plugin"): String =
        JSONObject()
            .put("schema", 1)
            .put("apiVersion", SUPPORTED_API_VERSION)
            .put("id", id)
            .put("name", name)
            .put("version", "1.0.0")
            .put("description", "Example Likha plugin manifest.")
            .put("author", "Likha community")
            .put("entry", "plugin.lua")
            .put(
                "contributes",
                JSONObject()
                    .put("snippets", JSONArray().put("toast-demo"))
                    .put("commands", JSONArray().put("hello.say"))
                    .put("mcpTools", JSONArray()),
            )
            .toString(2)
}
