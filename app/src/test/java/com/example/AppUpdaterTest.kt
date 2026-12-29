package com.example

import com.example.update.AppUpdater
import com.example.update.UpdateSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdaterTest {

    @Test
    fun resolveCheckTargetSupportsDefaultCustomAndGitHub() {
        val defaultTarget = AppUpdater.resolveCheckTarget("")
        assertEquals(UpdateSourceKind.CUSTOM_SERVER, defaultTarget.kind)
        assertEquals("https://update.9900.fun/omnichat/version.json", defaultTarget.checkUrl)

        val directJson = AppUpdater.resolveCheckTarget("https://example.com/app/latest.json")
        assertEquals(UpdateSourceKind.CUSTOM_SERVER, directJson.kind)
        assertEquals("https://example.com/app/latest.json", directJson.checkUrl)

        val noTrailingSlash = AppUpdater.resolveCheckTarget("https://update.9900.fun/omnichat")
        assertEquals("https://update.9900.fun/omnichat/version.json", noTrailingSlash.checkUrl)

        val ghShort = AppUpdater.resolveCheckTarget("myuser/omnichat")
        assertEquals(UpdateSourceKind.GITHUB_RELEASES, ghShort.kind)
        assertEquals("https://api.github.com/repos/myuser/omnichat/releases/latest", ghShort.checkUrl)

        val ghFull = AppUpdater.resolveCheckTarget("https://github.com/myuser/omnichat/releases")
        assertEquals(UpdateSourceKind.GITHUB_RELEASES, ghFull.kind)
        assertEquals("https://api.github.com/repos/myuser/omnichat/releases/latest", ghFull.checkUrl)
    }

    @Test
    fun parseCustomManifestResolvesRelativeApkUrl() {
        val json = """
            {
              "versionName": "1.3.0",
              "versionCode": 6,
              "apkUrl": "omnichat-1.3.0.apk",
              "changelog": "新增自动更新"
            }
        """.trimIndent()
        val parsed = AppUpdater.parseCustomManifest(json, "https://update.9900.fun/omnichat/version.json")
        assertNotNull(parsed)
        assertEquals("1.3.0", parsed!!.versionName)
        assertEquals(6, parsed.versionCode)
        assertEquals("https://update.9900.fun/omnichat/omnichat-1.3.0.apk", parsed.apkUrl)
        assertEquals("新增自动更新", parsed.changelog)
        assertTrue(AppUpdater.isNewerRelease(parsed, currentVersionCode = 5, currentVersionName = "1.2.0"))
        assertFalse(AppUpdater.isNewerRelease(parsed, currentVersionCode = 6, currentVersionName = "1.3.0"))
    }

    @Test
    fun parseGitHubReleasePicksApkAssetAndVersionCodeHint() {
        val json = """
            {
              "tag_name": "v1.2.5",
              "body": "修复语音问题\nversionCode: 7",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/u/r/releases/download/v1.2.5/checksums.txt"
                },
                {
                  "name": "omnichat-release.apk",
                  "browser_download_url": "https://github.com/u/r/releases/download/v1.2.5/omnichat-release.apk"
                }
              ]
            }
        """.trimIndent()
        val parsed = AppUpdater.parseGitHubRelease(json)
        assertNotNull(parsed)
        assertEquals("1.2.5", parsed!!.versionName)
        assertEquals(7, parsed.versionCode)
        assertEquals(
            "https://github.com/u/r/releases/download/v1.2.5/omnichat-release.apk",
            parsed.apkUrl
        )
        assertEquals(UpdateSourceKind.GITHUB_RELEASES, parsed.sourceKind)
        assertTrue(AppUpdater.isNewerRelease(parsed, currentVersionCode = 5, currentVersionName = "1.2.0"))
        assertFalse(AppUpdater.isNewerRelease(parsed, currentVersionCode = 7, currentVersionName = "1.2.0"))

        val noApkJson = """{"tag_name":"v2.0.0","assets":[]}"""
        assertNull(AppUpdater.parseGitHubRelease(noApkJson))
    }

    @Test
    fun compareSemverHandlesPrefixesAndDifferentLengths() {
        assertTrue(AppUpdater.compareSemver("v1.2.1", "1.2.0") > 0)
        assertTrue(AppUpdater.compareSemver("1.10", "1.2.9") > 0)
        assertEquals(0, AppUpdater.compareSemver("v1.2.0", "1.2"))
        assertTrue(AppUpdater.compareSemver("1.1.9", "1.2.0") < 0)
    }
}
