package dev.likha.ide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateChecker.isNewer("1.0.1", "1.0.0"))
        assertTrue(UpdateChecker.isNewer("v1.1.0", "1.0.9"))
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("2.0", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("1.0.0.1", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("0.9.9", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0-beta.2", "1.0.0"))
        assertFalse(UpdateChecker.isNewer("", "0.0.1"))
    }

    @Test
    fun parsesVersionPartsSafely() {
        assertEquals(listOf(1, 2, 3), UpdateChecker.versionParts("v1.2.3-rc.1+build.5"))
        assertEquals(listOf(0), UpdateChecker.versionParts("nightly"))
        assertEquals(listOf(2, 0), UpdateChecker.versionParts("2.0"))
    }

    @Test
    fun parseChoosesReleaseAssetAndSkipsDebugApk() {
        val json = JSONObject(
            """
            {
              "tag_name": "v1.2.0",
              "name": "Likha v1.2.0",
              "body": "## What's new\n- Animated updates",
              "html_url": "https://github.com/gabcodes19-qpp/likha-ide/releases/tag/v1.2.0",
              "published_at": "2026-12-19T12:00:00Z",
              "prerelease": false,
              "assets": [
                {"name": "Likha-v1.2.0-debug.apk", "browser_download_url": "https://example.com/debug.apk", "size": 10},
                {"name": "SHA256SUMS.txt", "browser_download_url": "https://example.com/sums.txt", "size": 1},
                {"name": "Likha-v1.2.0.apk", "browser_download_url": "https://example.com/release.apk", "size": 42}
              ]
            }
            """.trimIndent(),
        )
        val info = UpdateChecker.parse(json)
        assertEquals("v1.2.0", info.tag)
        assertEquals("1.2.0", info.version)
        assertEquals("https://example.com/release.apk", info.apkUrl)
        assertEquals("Likha-v1.2.0.apk", info.apkName)
        assertEquals(42L, info.apkSize)
        assertTrue(info.notes.contains("Animated updates"))
        assertEquals("2026-12-19T12:00:00Z", info.publishedAt)
        assertTrue(info.releaseUrl.endsWith("/v1.2.0"))
    }

    @Test
    fun parseNeverOffersDebugOnlyApk() {
        val json = JSONObject(
            """
            {
              "tag_name": "v2.0.0",
              "assets": [
                {"name": "Likha-v2.0.0-debug.apk", "browser_download_url": "https://example.com/debug.apk", "size": 10}
              ]
            }
            """.trimIndent(),
        )
        val info = UpdateChecker.parse(json)
        assertNull(info.apkUrl)
        assertNull(info.apkName)
        assertEquals("2.0.0", info.version)
        assertEquals(0L, info.apkSize)
    }

    @Test
    fun parseFallsBackToTagReleaseUrl() {
        val info = UpdateChecker.parse(JSONObject("{\"tag_name\":\"v3.1.0\"}"))
        assertEquals("https://github.com/${UpdateChecker.REPO}/releases/tag/v3.1.0", info.releaseUrl)
        assertEquals("v3.1.0", info.title)
    }
}
