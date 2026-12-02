package blbl.cat3399.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkUpdaterReleaseTest {
    @Test
    fun parseReleases_uses_latest_stable_release_and_preserves_stable_history() {
        val update =
            ApkUpdater.parseReleases(
                """
                [
                  ${release("v0.3.0", prerelease = false)},
                  ${release("v0.4.0-beta", prerelease = true)},
                  ${release("v0.2.0", prerelease = false)}
                ]
                """.trimIndent(),
                isDebugBuild = false,
            )

        assertEquals("0.3.0", update.versionName)
        assertTrue(update.changelog.contains("notes for v0.3.0"))
        assertEquals(listOf("0.3.0", "0.2.0"), update.versions.map { it.versionName })
    }

    @Test
    fun parseReleases_requires_the_apk_for_the_installed_build_type() {
        val releaseWithBothApks = "[${release("v0.3.0", prerelease = false)}]"
        val releaseWithReleaseApkOnly =
            "[${release("v0.3.0", prerelease = false, includeDebugApk = false)}]"

        assertEquals(
            "0.3.0",
            ApkUpdater.parseReleases(releaseWithBothApks, isDebugBuild = true).versionName,
        )
        assertEquals(
            "0.3.0",
            ApkUpdater.parseReleases(releaseWithReleaseApkOnly, isDebugBuild = false).versionName,
        )
        assertThrows(IllegalStateException::class.java) {
            ApkUpdater.parseReleases(releaseWithReleaseApkOnly, isDebugBuild = true)
        }
    }

    @Test
    fun parseReleases_reports_when_no_stable_release_is_available() {
        val error =
            assertThrows(IllegalStateException::class.java) {
                ApkUpdater.parseReleases("[]", isDebugBuild = false)
            }

        assertEquals("暂无可用版本", error.message)
    }

    @Test
    fun apkAssetNameFor_selects_debug_or_release_asset() {
        assertEquals(
            "blbl-0.3.0-debug.apk",
            ApkUpdater.apkAssetNameFor("v0.3.0", isDebugBuild = true, isCloneBuild = false),
        )
        assertEquals(
            "blbl-0.3.0-release.apk",
            ApkUpdater.apkAssetNameFor("v0.3.0", isDebugBuild = false, isCloneBuild = false),
        )
    }

    @Test
    fun apkAssetNameFor_puts_clone_in_the_middle_for_clone_builds() {
        assertEquals(
            "blbl-0.1.29-merge.15-clone-release.apk",
            ApkUpdater.apkAssetNameFor("v0.1.29-merge.15", isDebugBuild = false, isCloneBuild = true),
        )
        assertEquals(
            "blbl-0.1.29-merge.15-clone-debug.apk",
            ApkUpdater.apkAssetNameFor("0.1.29-merge.15", isDebugBuild = true, isCloneBuild = true),
        )
    }

    @Test
    fun parseReleases_clone_build_requires_the_clone_apk() {
        val withoutClone = "[${release("v0.3.0", prerelease = false)}]"
        val withClone = "[${release("v0.3.0", prerelease = false, includeCloneApks = true)}]"

        assertThrows(IllegalStateException::class.java) {
            ApkUpdater.parseReleases(withoutClone, isDebugBuild = false, isCloneBuild = true)
        }
        assertEquals(
            "0.3.0",
            ApkUpdater.parseReleases(withClone, isDebugBuild = false, isCloneBuild = true).versionName,
        )
    }

    @Test
    fun isRemoteNewer_compares_merge_build_numbers() {
        assertTrue(ApkUpdater.isRemoteNewer("0.1.29-merge.16", "0.1.29-merge.15"))
        assertTrue(ApkUpdater.isRemoteNewer("0.1.29-merge.10", "0.1.29-merge.9"))
        assertFalse(ApkUpdater.isRemoteNewer("0.1.29-merge.9", "0.1.29-merge.10"))
        assertFalse(ApkUpdater.isRemoteNewer("0.1.29-merge.15", "0.1.29-merge.15"))
        assertTrue(ApkUpdater.isRemoteNewer("0.1.29-merge.1", "0.1.29"))
        assertFalse(ApkUpdater.isRemoteNewer("0.1.29", "0.1.29-merge.1"))
        assertTrue(ApkUpdater.isRemoteNewer("v0.1.30-merge.1", "0.1.29-merge.99"))
    }

    @Test
    fun apkUrlFor_uses_this_repository_release_asset() {
        assertTrue(
            ApkUpdater.apkUrlFor("v0.3.0")
                .startsWith("https://github.com/whyjxz15/blbl/releases/download/v0.3.0/"),
        )
        // 单元测试跑的是 debug、非 clone 版
        assertTrue(ApkUpdater.apkUrlFor("0.3.0").endsWith("/blbl-0.3.0-debug.apk"))
    }

    private fun release(
        tagName: String,
        prerelease: Boolean,
        includeDebugApk: Boolean = true,
        includeCloneApks: Boolean = false,
    ): String {
        val version = tagName.removePrefix("v")
        val debugAsset =
            if (includeDebugApk) {
                """{"name":"blbl-$version-debug.apk"},"""
            } else {
                ""
            }
        val cloneAssets =
            if (includeCloneApks) {
                """{"name":"blbl-$version-clone-debug.apk"},{"name":"blbl-$version-clone-release.apk"},"""
            } else {
                ""
            }
        return """
            {
              "tag_name": "$tagName",
              "body": "notes for $tagName",
              "draft": false,
              "prerelease": $prerelease,
              "assets": [
                $debugAsset
                $cloneAssets
                {"name":"blbl-$version-release.apk"}
              ]
            }
        """.trimIndent()
    }
}
