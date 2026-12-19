package dev.likha.core.workspace

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkspaceCoreTest {

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory("likha-$prefix").toFile().also { it.deleteOnExit() }

    // ---- WorkspacePaths ----

    @Test
    fun normalizeAcceptsNestedPathsAndStripsDotSegments() {
        assertEquals("src/main.lua", WorkspacePaths.normalize("./src//main.lua"))
        assertEquals("a/b/c.json", WorkspacePaths.normalize("a\\b\\c.json"))
        assertEquals("", WorkspacePaths.normalize("  "))
    }

    @Test(expected = WorkspacePaths.InvalidPathException::class)
    fun normalizeRejectsTraversal() {
        WorkspacePaths.normalize("src/../../etc/passwd")
    }

    @Test(expected = WorkspacePaths.InvalidPathException::class)
    fun normalizeRejectsAbsolutePaths() {
        WorkspacePaths.normalize("/data/data/secret")
    }

    @Test(expected = WorkspacePaths.InvalidPathException::class)
    fun normalizeRejectsDrivePrefixes() {
        WorkspacePaths.normalize("C:/Windows/system32")
    }

    @Test
    fun isUnderChecksBoundaries() {
        assertTrue(WorkspacePaths.isUnder("demo/main.lua", "demo"))
        assertTrue(WorkspacePaths.isUnder("demo", "demo"))
        assertFalse(WorkspacePaths.isUnder("demo2/main.lua", "demo"))
        assertTrue(WorkspacePaths.isUnder("anything", ""))
    }

    @Test
    fun slugProducesSafeFolderNames() {
        assertEquals("hello-likha", WorkspacePaths.slug("Hello, Likha!"))
        assertEquals("project", WorkspacePaths.slug("!!!", "project"))
    }

    // ---- LocalWorkspaceStore ----

    @Test
    fun localStoreReadsWritesListsMovesAndDeletes() {
        val root = tempDir("store")
        val store = LocalWorkspaceStore(File(root, "ws"))
        store.writeText("demo/main.lua", "print('a')")
        store.mkdirs("demo/lib")
        store.writeText("demo/lib/util.lua", "return 1")
        assertTrue(store.exists("demo/main.lua"))
        assertTrue(store.isDirectory("demo/lib"))
        assertEquals("print('a')", store.readText("demo/main.lua"))
        assertEquals("return 1", store.readText("demo/lib/util.lua", null, null))

        val names = store.list("demo").map { it.path }
        assertTrue(names.contains("demo/main.lua"))
        assertTrue(names.contains("demo/lib"))

        val recursive = store.listRecursive("demo").map { it.path }
        assertTrue(recursive.contains("demo/lib/util.lua"))

        store.move("demo/lib/util.lua", "demo/lib/util2.lua")
        assertFalse(store.exists("demo/lib/util.lua"))
        assertEquals("return 1", store.readText("demo/lib/util2.lua"))

        store.delete("demo/lib", recursive = true)
        assertFalse(store.exists("demo/lib"))
        assertTrue(store.exists("demo/main.lua"))
    }

    @Test(expected = WorkspacePaths.InvalidPathException::class)
    fun localStoreRejectsTraversal() {
        val store = LocalWorkspaceStore(File(tempDir("traversal"), "ws"))
        store.writeText("../outside.txt", "nope")
    }

    @Test
    fun lineRangeReadIsInclusive() {
        val store = LocalWorkspaceStore(File(tempDir("lines"), "ws"))
        store.writeText("a.txt", "one\ntwo\nthree\nfour")
        assertEquals("two\nthree", store.readText("a.txt", 2, 3))
        assertEquals("one\ntwo", store.readText("a.txt", null, 2))
        assertEquals("three\nfour", store.readText("a.txt", 3, null))
    }

    // ---- WorkspaceZip ----

    @Test
    fun zipRoundTripImportsProjectWithMetadata() {
        val store = LocalWorkspaceStore(File(tempDir("zip"), "ws"))
        val repo = ProjectRepository(store)
        val original = repo.newProject("My Zip App", "Blank")

        val bytes = WorkspaceZip.exportProject(store, original.id)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("exported/notes.md"))
            zos.write("# Notes\n".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("exported/project.json"))
            zos.write(JSONObject().put("name", "Imported Notes").put("entry", "notes.md").toString().toByteArray())
            zos.closeEntry()
        }
        val imported = WorkspaceZip.importZip(store, out.toByteArray(), "exported.zip")
        assertEquals("imported-notes", imported.projectId)
        assertEquals("notes.md", imported.project.entry)
        assertEquals("# Notes\n", store.readText("imported-notes/notes.md"))
        assertTrue(bytes.isNotEmpty())
        assertTrue(repo.read(original.id) != null)
    }

    @Test
    fun zipImportRejectsZipSlip() {
        val store = LocalWorkspaceStore(File(tempDir("zipslip"), "ws"))
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("../../escape.txt"))
            zos.write("evil".toByteArray())
            zos.closeEntry()
        }
        var failed = false
        try {
            WorkspaceZip.importZip(store, out.toByteArray(), "evil.zip")
        } catch (e: WorkspaceException) {
            failed = true
            assertTrue(e.message.orEmpty().isNotEmpty())
        }
        assertTrue(failed)
        assertFalse(store.exists("escape.txt"))
    }

    // ---- ProjectRepository ----

    @Test
    fun templatesCreateStarterFilesForEveryKind() {
        val store = LocalWorkspaceStore(File(tempDir("projects"), "ws"))
        val repo = ProjectRepository(store)
        val templates = listOf("Blank", "Material3", "Canvas", "Service")
        val created = templates.mapIndexed { index, template ->
            repo.newProject("Demo $index", template)
        }
        assertEquals(templates, created.map { it.template })
        assertTrue(created.map { it.id }.distinct().size == templates.size)
        for (project in created) {
            assertTrue(store.exists("${project.id}/main.lua"))
            assertTrue(store.exists("${project.id}/project.json"))
            assertTrue(store.readText("${project.id}/main.lua").isNotBlank())
        }
        val material = created[1]
        assertTrue(store.readText("${material.id}/main.lua").contains("loadlayout"))
        assertEquals(material.id, repo.find(material.id)?.id)
    }

    @Test
    fun reservedFolderNamesAndDuplicateIdsAreAvoided() {
        val store = LocalWorkspaceStore(File(tempDir("reserved"), "ws"))
        val repo = ProjectRepository(store)
        val first = repo.newProject("plugins")
        assertEquals("plugins-project", first.id)
        val second = repo.newProject("plugins")
        assertTrue(second.id != first.id)
        assertEquals(listOf(first.id, second.id).size, repo.list().size)
    }

    // ---- SnapshotManager ----

    @Test
    fun snapshotRestoresPreviousProjectState() {
        val root = tempDir("snapshots")
        val store = LocalWorkspaceStore(File(root, "ws"))
        val snapshots = SnapshotManager(File(root, "snaps"), store)
        store.writeText("demo/main.lua", "print('v1')")
        store.writeText("demo/lib.lua", "return 1")

        val snapshot = snapshots.snapshot("demo", "before-edit")
        assertNotNull(snapshot)
        assertEquals(1, snapshots.list("demo").size)

        store.writeText("demo/main.lua", "print('v2')")
        store.delete("demo/lib.lua", recursive = false)

        snapshots.restore("demo", snapshot!!.name)
        assertEquals("print('v1')", store.readText("demo/main.lua"))
        assertEquals("return 1", store.readText("demo/lib.lua"))
        // Restore takes a safety snapshot first, so at least two exist afterwards.
        assertTrue(snapshots.list("demo").size >= 2)
    }

    // ---- PluginRegistry ----

    @Test
    fun pluginManifestValidatesAndScans() {
        val store = LocalWorkspaceStore(File(tempDir("plugins"), "ws"))
        store.writeText("plugins/hello-plugin/plugin.json", PluginRegistry.exampleManifest())
        store.writeText("plugins/broken/plugin.json", "{\"id\":\"broken\"}")
        val scan = PluginRegistry.scan(store)
        assertEquals(1, scan.plugins.size)
        val plugin = scan.plugins.first()
        assertEquals("hello-plugin", plugin.id)
        assertEquals(1, plugin.apiVersion)
        assertEquals("plugin.lua", plugin.entry)
        assertTrue(plugin.contributes.commands.contains("hello.say"))
        assertEquals(1, scan.errors.size)
        assertNull(PluginRegistry.scan(LocalWorkspaceStore(File(tempDir("empty"), "ws"))).plugins.firstOrNull())
    }
}
