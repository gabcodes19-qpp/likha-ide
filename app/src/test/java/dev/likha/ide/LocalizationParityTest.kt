package dev.likha.ide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guards the Tagalog-default and English resource sets across modules: matching keys, matching
 * printf placeholders, and no Chinese (CJK) text in any user-visible string.
 */
class LocalizationParityTest {

    private data class LocalizedSet(val module: String, val defaultFile: File, val englishFile: File)

    private val cjk = Regex("[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]")
    private val placeholder = Regex("%(?:\\d+\\$)?[-+0#]*\\d*(?:\\.\\d+)?[a-zA-Z]")

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: error("Could not locate repository root from ${System.getProperty("user.dir")}")
        }
    }

    private fun stringResources(file: File): Map<String, String> {
        assertTrue("Missing resource file: $file", file.isFile)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            val name = element.getAttribute("name")
            if (name.isNotEmpty()) out[name] = element.textContent.orEmpty()
        }
        return out
    }

    private fun localizedSets(): List<LocalizedSet> {
        val root = repoRoot()
        return listOf(
            LocalizedSet(
                "app",
                File(root, "app/src/main/res/values/strings.xml"),
                File(root, "app/src/main/res/values-en/strings.xml"),
            ),
            LocalizedSet(
                "runner",
                File(root, "runner/src/main/res/values/strings.xml"),
                File(root, "runner/src/main/res/values-en/strings.xml"),
            ),
            LocalizedSet(
                "core-mcp",
                File(root, "core-mcp/src/main/res/values/strings.xml"),
                File(root, "core-mcp/src/main/res/values-en/strings.xml"),
            ),
        )
    }

    @Test
    fun everyModuleHasMatchingTagalogAndEnglishKeys() {
        for (set in localizedSets()) {
            val tl = stringResources(set.defaultFile)
            val en = stringResources(set.englishFile)
            assertTrue("${set.module}: default strings should not be empty", tl.isNotEmpty())
            val missingInEnglish = tl.keys - en.keys
            val missingInTagalog = en.keys - tl.keys
            assertTrue("${set.module}: keys missing from values-en: $missingInEnglish", missingInEnglish.isEmpty())
            assertTrue("${set.module}: keys missing from default values: $missingInTagalog", missingInTagalog.isEmpty())
        }
    }

    @Test
    fun formatPlaceholdersMatchAcrossLanguages() {
        for (set in localizedSets()) {
            val tl = stringResources(set.defaultFile)
            val en = stringResources(set.englishFile)
            for ((key, tlValue) in tl) {
                val enValue = en[key] ?: continue
                val tlArgs = placeholder.findAll(tlValue).map { it.value }.sorted().toList()
                val enArgs = placeholder.findAll(enValue).map { it.value }.sorted().toList()
                assertEquals("${set.module}: placeholders differ for '$key'", tlArgs, enArgs)
            }
        }
    }

    @Test
    fun noChineseTextInAnyUserVisibleString() {
        for (set in localizedSets()) {
            for (file in listOf(set.defaultFile, set.englishFile)) {
                for ((key, value) in stringResources(file)) {
                    assertFalse(
                        "${set.module}: '$key' in ${file.parentFile.name} contains CJK text",
                        cjk.containsMatchIn(value),
                    )
                }
            }
        }
    }

    @Test
    fun updateFeatureStringsExistInBothLanguages() {
        val root = repoRoot()
        val tl = stringResources(File(root, "app/src/main/res/values/strings.xml"))
        val en = stringResources(File(root, "app/src/main/res/values-en/strings.xml"))
        val required = listOf(
            "update_available_kicker",
            "update_title",
            "update_notes_header",
            "update_download",
            "update_release_page",
            "update_later",
            "update_skip",
            "update_checking",
            "update_up_to_date",
            "update_check_failed",
            "update_download_started",
            "settings_updates_auto",
            "settings_check_updates",
        )
        for (key in required) {
            assertTrue("Missing Tagalog update string: $key", tl.containsKey(key))
            assertTrue("Missing English update string: $key", en.containsKey(key))
        }
    }
}
