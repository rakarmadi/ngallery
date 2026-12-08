package dev.raka.ngallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun versionComparisonHandlesSemVerAndPrereleases() {
        assertTrue(Updater.compareVersions("0.1.1-beta", "0.1.0-beta") > 0)
        assertTrue(Updater.compareVersions("0.1.0", "0.1.0-beta") > 0)
        assertTrue(Updater.compareVersions("0.1.0-rc.1", "0.1.0-beta") > 0)
        assertTrue(Updater.compareVersions("0.10.0-beta", "0.2.0-beta") > 0)
        assertEquals(0, Updater.compareVersions("v0.1.0-beta", "0.1.0-beta"))
        assertTrue(Updater.compareVersions("0.1.0-beta", "0.1.0") < 0)
    }

    @Test
    fun trustedGitHubUrlValidation() {
        assertTrue(Updater.isTrustedGitHubHttpsUrl("https://github.com/rakarmadi/ngallery/releases/download/v0.2.0/ngallery.apk"))
        assertTrue(Updater.isTrustedGitHubHttpsUrl("https://objects.githubusercontent.com/some/asset"))
        assertFalse(Updater.isTrustedGitHubHttpsUrl("http://github.com/rakarmadi/ngallery/releases/download/v0.2.0/ngallery.apk"))
        assertFalse(Updater.isTrustedGitHubHttpsUrl("https://evil.example.com/ngallery.apk"))
        assertFalse(Updater.isTrustedGitHubHttpsUrl("https://notgithub.com/ngallery.apk"))
    }

    @Test
    fun parseSha256SidecarAndSafeApkName() {
        val sha = "a".repeat(64)
        assertEquals(sha, Updater.parseSha256Sidecar("$sha  ngallery-0.2.0.apk\n"))
        assertEquals(sha, Updater.parseSha256Sidecar(sha.uppercase()))
        assertNull(Updater.parseSha256Sidecar("not-a-hash"))

        assertEquals("ngallery-0.2.0.apk", Updater.safeApkName("ngallery-0.2.0.apk", "0.2.0"))
        assertEquals("ngallery-0.2.0.apk", Updater.safeApkName("../evil.apk", "0.2.0"))
        assertEquals("ngallery-0.2.0.apk", Updater.safeApkName("not-an-apk.bin", "0.2.0"))
    }

    @Test
    fun parseLatestReleasePicksNewestNonDraftWithTrustedApk() {
        val sha = "0123456789abcdef".repeat(4)
        val json = """
            [
              {
                "draft": true,
                "tag_name": "v0.9.0",
                "name": "Draft",
                "body": "skip me",
                "assets": [
                  {"name": "ngallery-0.9.0.apk", "size": 100, "browser_download_url": "https://github.com/rakarmadi/ngallery/releases/download/v0.9.0/ngallery-0.9.0.apk"}
                ]
              },
              {
                "draft": false,
                "tag_name": "v0.2.0",
                "name": "nGallery 0.2.0",
                "body": "Perbaikan UI\ndan performa",
                "assets": [
                  {
                    "name": "ngallery-0.2.0.apk",
                    "size": 1234567,
                    "digest": "sha256:$sha",
                    "browser_download_url": "https://github.com/rakarmadi/ngallery/releases/download/v0.2.0/ngallery-0.2.0.apk"
                  },
                  {
                    "name": "ngallery-0.2.0.apk.sha256",
                    "size": 80,
                    "browser_download_url": "https://github.com/rakarmadi/ngallery/releases/download/v0.2.0/ngallery-0.2.0.apk.sha256"
                  }
                ]
              },
              {
                "draft": false,
                "tag_name": "v0.3.0",
                "name": "Untrusted",
                "assets": [
                  {"name": "ngallery-0.3.0.apk", "size": 100, "browser_download_url": "https://evil.example.com/ngallery.apk"}
                ]
              }
            ]
        """.trimIndent()

        val rel = Updater.parseLatestRelease(json, "0.1.0-beta")
        assertNotNull(rel)
        assertEquals("0.2.0", rel!!.version)
        assertEquals("nGallery 0.2.0", rel.name)
        assertEquals("Perbaikan UI\ndan performa", rel.notes)
        assertEquals(1234567L, rel.apkSize)
        assertEquals(sha, rel.expectedSha256)
        assertEquals("https://github.com/rakarmadi/ngallery/releases/download/v0.2.0/ngallery-0.2.0.apk.sha256", rel.sha256Url)

        assertNull(Updater.parseLatestRelease(json, "0.2.0"))
    }
}
