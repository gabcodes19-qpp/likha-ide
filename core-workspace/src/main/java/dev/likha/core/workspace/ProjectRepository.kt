package dev.likha.core.workspace

import org.json.JSONObject

data class Project(
    val id: String,
    val name: String,
    val packageName: String,
    val version: String,
    val entry: String,
    val template: String,
    val createdAt: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("package", packageName)
        .put("version", version)
        .put("entry", entry)
        .put("template", template)
        .put("createdAt", createdAt)
        .put("schema", 1)

    fun withId(newId: String): Project = copy(id = newId)
}

enum class ProjectTemplate(val key: String) {
    BLANK("Blank"),
    MATERIAL3("Material3"),
    CANVAS("Canvas"),
    SERVICE("Service");

    companion object {
        fun fromKey(raw: String?): ProjectTemplate = entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: BLANK
    }
}

/**
 * Project metadata and scaffolding. A project is simply a top-level workspace folder containing
 * `project.json`; all code, layouts and assets live next to it as ordinary files.
 */
class ProjectRepository(private val store: WorkspaceStore) {

    companion object {
        const val META_FILE = "project.json"
        const val RESERVED_ERROR = "That project folder name is reserved"
        private val RESERVED = setOf("build", "plugins", "snapshots", "android", "mcp")

        fun projectFilePath(id: String): String = "$id/$META_FILE"
    }

    fun list(): List<Project> {
        val projects = ArrayList<Project>()
        val top = try {
            store.list("")
        } catch (e: Exception) {
            return emptyList()
        }
        for (entry in top) {
            if (!entry.isDirectory) continue
            val id = WorkspacePaths.fileName(entry.path)
            if (id.startsWith(".") || id in RESERVED) continue
            read(id)?.let { projects.add(it) }
        }
        return projects.sortedByDescending { it.createdAt }
    }

    fun read(id: String): Project? {
        return try {
            val safeId = WorkspacePaths.normalize(id)
            if (safeId.isEmpty() || safeId.contains('/') || safeId in RESERVED) return null
            val path = projectFilePath(safeId)
            if (!store.exists(path)) return null
            val json = JSONObject(store.readText(path))
            val name = json.optString("name", safeId).ifBlank { safeId }
            val fallbackPackage = "dev.likha.project.${safeId.replace('-', '_')}"
            Project(
                id = safeId,
                name = name,
                packageName = json.optString("package", fallbackPackage).ifBlank { fallbackPackage },
                version = json.optString("version", "1.0.0").ifBlank { "1.0.0" },
                entry = WorkspacePaths.normalize(json.optString("entry", "main.lua")).ifBlank { "main.lua" },
                template = json.optString("template", ProjectTemplate.BLANK.key),
                createdAt = json.optLong("createdAt", 0L),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun find(id: String): Project? = read(WorkspacePaths.slug(id))

    fun exists(id: String): Boolean = read(id) != null

    fun nextId(base: String): String {
        val slug = WorkspacePaths.slug(base, "project")
        var candidate = if (slug in RESERVED) "$slug-project" else slug
        var counter = 2
        while (store.exists(candidate)) {
            candidate = "$slug-${counter++}"
        }
        return candidate
    }

    fun newProject(name: String, templateKey: String = "Blank", packageName: String? = null): Project {
        val cleanName = name.trim().ifEmpty { "Likha Project" }.take(64)
        val template = ProjectTemplate.fromKey(templateKey)
        val id = nextId(cleanName)
        val pkg = packageName?.trim()?.takeIf { isPackageLike(it) }
            ?: defaultPackage(id)
        val project = Project(
            id = id,
            name = cleanName,
            packageName = pkg,
            version = "1.0.0",
            entry = "main.lua",
            template = template.key,
            createdAt = System.currentTimeMillis(),
        )
        create(project, template)
        return project
    }

    fun create(project: Project, template: ProjectTemplate = ProjectTemplate.fromKey(project.template)) {
        val id = WorkspacePaths.normalize(project.id)
        if (id.isEmpty() || id.contains('/') || id in RESERVED) throw WorkspaceException(RESERVED_ERROR)
        if (store.exists(projectFilePath(id))) throw WorkspaceException("Project already exists: $id")
        store.mkdirs(id)
        val files = ProjectTemplates.filesFor(template, project.name, project.entry)
        for ((relative, content) in files) {
            val target = "$id/$relative"
            val parent = WorkspacePaths.parent(target)
            if (parent.isNotEmpty()) store.mkdirs(parent)
            store.writeText(target, content)
        }
        save(project.copy(id = id, template = template.key))
    }

    fun save(project: Project) {
        val id = WorkspacePaths.normalize(project.id)
        if (id.isEmpty() || id.contains('/') || id in RESERVED) throw WorkspaceException(RESERVED_ERROR)
        val cleanEntry = WorkspacePaths.normalize(project.entry).ifEmpty { "main.lua" }
        val stored = project.copy(
            id = id,
            name = project.name.trim().ifEmpty { id }.take(64),
            packageName = project.packageName.trim().ifEmpty { defaultPackage(id) },
            version = project.version.trim().ifEmpty { "1.0.0" },
            entry = cleanEntry,
        )
        store.writeText(projectFilePath(id), stored.toJson().toString(2))
    }

    fun delete(id: String) {
        val safeId = WorkspacePaths.normalize(id)
        if (safeId.isEmpty() || safeId.contains('/') || safeId in RESERVED) throw WorkspaceException(RESERVED_ERROR)
        if (!store.exists(safeId)) throw WorkspaceException("Project not found: $id")
        store.delete(safeId, recursive = true)
    }

    private fun defaultPackage(id: String): String {
        val segment = id.replace('-', '_').let { if (it.firstOrNull()?.isDigit() == true) "p$it" else it }
        return "dev.likha.project.$segment"
    }

    private fun isPackageLike(value: String): Boolean = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$").matches(value)
}

/** Project scaffolds. All code is original and targets Likha's Lua 5.3 layout bridge. */
object ProjectTemplates {

    private fun luaQuote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(ch)
            }
        }
        append('"')
    }

    fun filesFor(template: ProjectTemplate, projectName: String, entry: String = "main.lua"): Map<String, String> {
        val safeEntry = WorkspacePaths.normalize(entry).ifEmpty { "main.lua" }
        val name = luaQuote(projectName)
        return when (template) {
            ProjectTemplate.BLANK -> mapOf(
                safeEntry to """
                    -- $projectName — blank Likha project (Lua 5.3)
                    -- Edit this file, tap Save, then Preview or Build APK.
                    local appName = $name
                    print("Hello from " .. appName)

                    setContentView{
                      "LinearLayout",
                      layout_width = "match", layout_height = "match",
                      orientation = "vertical", gravity = "center", padding = "24dp",
                      backgroundColor = "#0B1417",
                      { "TextView", text = "Hello, Likha!", textColor = "#F2FBF7", textSize = 30, textStyle = "bold", gravity = "center" },
                      { "TextView", text = appName, textColor = "#9BE7D2", textSize = 16, gravity = "center", layout_marginTop = "8dp" },
                      { "TextView", text = "Lua 5.3.3 · on-device", textColor = "#FFC857", textSize = 13, gravity = "center", layout_marginTop = "18dp" },
                    }
                """.trimIndent() + "\n",
                "notes.md" to "# $projectName\n\nA blank Likha project. The entry file is `$safeEntry`.\n",
            )

            ProjectTemplate.MATERIAL3 -> mapOf(
                safeEntry to """
                    -- $projectName — Material 3 starter (Lua 5.3 + Likha layout bridge)
                    local appName = $name
                    local ids = {}
                    local function greet()
                      local raw = ids.nameInput and ids.nameInput.getText() or ""
                      local who = tostring(raw)
                      if who == "" then who = "Likha" end
                      local message = "Kumusta, " .. who .. "!"
                      ids.greeting.setText(message)
                      toast(message)
                    end

                    local root = loadlayout({
                      "LinearLayout",
                      layout_width = "match", layout_height = "match",
                      orientation = "vertical", padding = "24dp",
                      backgroundColor = "#F5FBF7",
                      { "TextView", text = appName, textColor = "#171D1B", textSize = 28, textStyle = "bold" },
                      { "TextView", text = "Material 3 starter", textColor = "#3F4945", textSize = 15, layout_marginTop = "4dp" },
                      { "MaterialCardView",
                        layout_width = "match", layout_height = "wrap", layout_marginTop = "22dp",
                        cornerRadius = "28dp", cardBackgroundColor = "#FFFFFF",
                        strokeColor = "#DBE5E0", strokeWidth = "1dp", cardElevation = "2dp",
                        { "LinearLayout",
                          layout_width = "match", layout_height = "wrap",
                          orientation = "vertical", padding = "20dp",
                          { "TextInputLayout",
                            layout_width = "match", layout_height = "wrap",
                            hint = "Pangalan mo",
                            { "TextInputEditText",
                              id = "nameInput", layout_width = "match", layout_height = "wrap",
                              hint = "Halimbawa: Maria", inputType = "text", singleLine = true,
                            },
                          },
                          { "MaterialButton",
                            id = "helloButton", layout_width = "match", layout_height = "wrap",
                            layout_marginTop = "16dp", text = "Bumati", allCaps = false,
                            onClick = function() greet() end,
                          },
                          { "TextView",
                            id = "greeting", layout_width = "match", layout_height = "wrap",
                            layout_marginTop = "16dp", text = "Handa akong bumati.", textColor = "#0B6B57",
                            textSize = 16, textStyle = "bold",
                          },
                        },
                      },
                      { "TextView",
                        text = "Palitan ang layout, magdagdag ng button, at i-preview agad.",
                        textColor = "#3F4945", textSize = 14, layout_marginTop = "18dp",
                      },
                    }, ids)
                    setContentView(root)
                    print("Material 3 starter loaded")
                """.trimIndent() + "\n",
                "notes.md" to "# $projectName\n\nMaterial 3 starter project with a card, text field and reactive button built through `loadlayout` + object IDs.\n",
            )

            ProjectTemplate.CANVAS -> mapOf(
                safeEntry to """
                    -- $projectName — animated Canvas starter (Lua 5.3 + Likha custom view)
                    -- setCanvas is provided by Likha's Lua engine and renders a native Canvas view.
                    setCanvas{
                      title = $name,
                      subtitle = "Buhay na guhit, iginuhit sa device mo",
                      accent = "#5CE1B9",
                      secondary = "#FFC857",
                      animate = true,
                    }
                    print("Canvas project loaded")
                """.trimIndent() + "\n",
                "notes.md" to "# $projectName\n\nThe entry script calls `setCanvas{...}`. The view draws orbit rings, code brackets and a terminal cursor with native Canvas APIs.\n",
            )

            ProjectTemplate.SERVICE -> mapOf(
                safeEntry to """
                    -- $projectName — service-style periodic worker starter
                    -- Uses Likha's ui/post helpers to update a native view while it runs.
                    local appName = $name
                    local ids = {}
                    local ticks = 0
                    local function tick()
                      if not activity then return end
                      ticks = ticks + 1
                      local status = ids.status
                      if status then status.setText("Heartbeat: " .. ticks) end
                      if ticks % 5 == 0 then print("worker tick " .. ticks) end
                      if ticks < 120 then post(1000, tick) end
                    end

                    local view = loadlayout({
                      "LinearLayout",
                      layout_width = "match", layout_height = "match",
                      orientation = "vertical", gravity = "center", padding = "24dp",
                      backgroundColor = "#0B1417",
                      { "TextView", text = appName, textColor = "#F2FBF7", textSize = 26, textStyle = "bold", gravity = "center" },
                      { "TextView", text = "Periodic worker starter", textColor = "#9BE7D2", textSize = 15, gravity = "center", layout_marginTop = "6dp" },
                      { "TextView", id = "status", text = "Heartbeat: 0", textColor = "#FFC857", textSize = 18, textStyle = "bold", gravity = "center", layout_marginTop = "22dp" },
                      { "TextView", text = "Bawat segundo, ina-update ng post(1000, tick) ang view na ito.", textColor = "#BEC9C4", textSize = 13, gravity = "center", layout_marginTop = "12dp" },
                    }, ids)
                    setContentView(view)
                    post(1000, tick)
                    print("Service starter loaded")
                """.trimIndent() + "\n",
                "notes.md" to "# $projectName\n\nA periodic worker pattern built on `post(intervalMs, callback)`. Each tick updates the `status` view and logs every fifth heartbeat. For headless Android services, see the roadmap in the Likha docs.\n",
            )
        }
    }
}
