package blbl.cat3399.feature.player.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

class IjkPlayerPluginHashTest {
    private fun aarFile(): File =
        listOf(File("libs/ijkplayer-cmake-release.aar"), File("app/libs/ijkplayer-cmake-release.aar"))
            .first { it.isFile }

    @Test
    fun expectedSoSha256_matchesBundledAar() {
        val actual = mutableMapOf<String, String>()
        ZipFile(aarFile()).use { zip ->
            zip.entries().asSequence()
                .filter { it.name.startsWith("jni/") && it.name.endsWith("/libijkplayer.so") }
                .forEach { entry ->
                    val abi = entry.name.removePrefix("jni/").substringBefore('/')
                    val digest = MessageDigest.getInstance("SHA-256")
                    zip.getInputStream(entry).use { input -> digest.update(input.readBytes()) }
                    actual[abi] = digest.digest().joinToString("") { "%02x".format(it) }
                }
        }

        assertEquals(actual, IjkPlayerPlugin.EXPECTED_SO_SHA256)
    }

    @Test
    fun sources_tryThisRepoReleasesThenUpstreamServerThenUpstreamAar() {
        val sources = IjkPlayerPlugin.sources("arm64-v8a", versionName = "0.1.29-merge.20", nowMs = 1L)
        val urls = sources.map { it.url }

        val versioned = "https://github.com/whyjxz15/blbl/releases/download/v0.1.29-merge.20/libijkplayer-arm64-v8a.zip"
        val latest = "https://github.com/whyjxz15/blbl/releases/latest/download/libijkplayer-arm64-v8a.zip"
        val upstream = "https://cat3399.top/blbl/ijkplayer/arm64-v8a/libijkplayer.zip?cb=1"
        val aar = "https://github.com/cat3399/ijkplayer/releases/download/k0.8.9-beta-260719151458/ijkplayer-cmake-release.aar"

        assertTrue(urls.indexOf("https://gh-proxy.com/$versioned") == 0)
        assertTrue(urls.indexOf(versioned) < urls.indexOf("https://gh-proxy.com/$latest"))
        assertTrue(urls.indexOf(latest) < urls.indexOf(upstream))
        assertTrue(urls.indexOf(upstream) < urls.indexOf("https://gh-proxy.com/$aar"))
        assertEquals(aar, urls.last())
        assertTrue(sources.filter { it.url.endsWith(".aar") }.all { it.soEntry == "jni/arm64-v8a/libijkplayer.so" })
        assertTrue(sources.filterNot { it.url.endsWith(".aar") }.all { it.soEntry == null })
        assertTrue(urls.none { it.contains("bilibili/ijkplayer") })
    }
}
