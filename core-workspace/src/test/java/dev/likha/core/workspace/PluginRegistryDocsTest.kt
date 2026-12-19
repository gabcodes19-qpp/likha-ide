package dev.likha.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Keeps the documented sample plugin in `docs/examples/plugins/hello-plugin` valid and scannable. */
class PluginRegistryDocsTest {

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: error("Could not locate repository root")
        }
    }

    @Test
    fun docsExamplePluginMatchesSpecAndScansCleanly() {
        val root = repoRoot()
        val folder = File(root, "docs/examples/plugins/hello-plugin")
        val manifestFile = File(folder, "plugin.json")
        assertTrue("Missing ${manifestFile.path}", manifestFile.isFile)
        assertTrue("Missing entry script declared by the manifest", File(folder, "plugin.lua").isFile)

        val manifest = PluginRegistry.parseManifest(manifestFile.readText(), "docs/examples/plugins/hello-plugin/plugin.json")
        assertEquals("hello-plugin", manifest.id)
        assertEquals("Hello Plugin", manifest.name)
        assertEquals("1.0.0", manifest.version)
        assertEquals(1, manifest.apiVersion)
        assertEquals("plugin.lua", manifest.entry)
        assertEquals(listOf("toast-demo"), manifest.contributes.snippets)
        assertEquals(listOf("hello.say"), manifest.contributes.commands)
        assertEquals(listOf("hello_status"), manifest.contributes.mcpTools)

        val workspace = Files.createTempDirectory("likha-plugin-docs").toFile()
        try {
            val store = LocalWorkspaceStore(File(workspace, "ws"))
            store.writeText("plugins/hello-plugin/plugin.json", manifestFile.readText())
            store.writeText("plugins/hello-plugin/plugin.lua", File(folder, "plugin.lua").readText())
            val scan = PluginRegistry.scan(store)
            assertTrue("Unexpected plugin errors: ${scan.errors}", scan.errors.isEmpty())
            assertEquals(1, scan.plugins.size)
            assertEquals("hello-plugin", scan.plugins.first().id)

            // A folder/id mismatch must be reported instead of silently loaded.
            store.writeText("plugins/renamed/plugin.json", manifestFile.readText())
            val mismatch = PluginRegistry.scan(store)
            assertEquals(1, mismatch.plugins.size)
            assertTrue(mismatch.errors.any { it.contains("must match folder name") })
        } finally {
            workspace.deleteRecursively()
        }
    }
}
