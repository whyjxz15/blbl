package blbl.cat3399.core.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.net.await
import blbl.cat3399.core.net.ipv4OnlyDns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

object ApkUpdater {
    private const val UPDATE_REPO = "whyjxz15/blbl"
    private const val LATEST_RELEASES_URL =
        "https://api.github.com/repos/$UPDATE_REPO/releases?per_page=100"
    private const val GITHUB_BASE = "https://github.com"
    private const val RELEASE_DOWNLOAD_URL =
        "$GITHUB_BASE/$UPDATE_REPO/releases/download"

    /**
     * CI 每次发正式版时附带的版本清单（和 GitHub 接口返回的格式相同，只留用得到的字段）。
     * 国内镜像只转发 github.com 上的文件、不转发 api.github.com，所以接口连不上时靠它经镜像检查更新。
     */
    private const val RELEASES_JSON_URL =
        "$GITHUB_BASE/$UPDATE_REPO/releases/latest/download/releases.json"

    /**
     * 国内镜像（第 60 项，移植自 bswy311 提交 7490189）：前缀形式，直接拼在完整 github.com 地址前面；空串＝直连 GitHub。
     * 这里的顺序只是兜底优先级，下载前会并发测速，按实测速度排序。
     */
    private val GITHUB_MIRROR_PREFIXES = listOf("https://gh-proxy.com/", "https://hk.gh-proxy.com/", "https://ghfast.top/", "")

    /** 测速时每个源最多读这么多字节（越小越快挑完，越大越准）。 */
    private const val PROBE_BYTES = 160 * 1024

    private const val PROBE_TIME_BUDGET_MS = 3_000L

    /** 分段并发下载的段数：实测同一镜像 4 连接合计约为单连接的 3~5 倍。 */
    private const val DOWNLOAD_SEGMENTS = 4

    private const val TAG = "Update"

    private const val COOLDOWN_MS = 5_000L

    @Volatile
    private var lastStartedAtMs: Long = 0L

    private val okHttpLazy: Lazy<OkHttpClient> =
        lazy {
            OkHttpClient.Builder()
                .dns(ipv4OnlyDns { BiliClient.prefs.ipv4OnlyEnabled })
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()
        }

    private val okHttp: OkHttpClient
        get() = okHttpLazy.value

    // 下载用短一点的超时：镜像卡住时要尽快换源，而不是等满 60 秒。
    private val downloadClientLazy: Lazy<OkHttpClient> =
        lazy {
            okHttp
                .newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .build()
        }

    private val downloadClient: OkHttpClient
        get() = downloadClientLazy.value

    // 测速要快：连不上、不吐数据的镜像尽快判死，别拖着整个下载。
    private val probeClientLazy: Lazy<OkHttpClient> =
        lazy {
            downloadClient
                .newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()
        }

    private val probeClient: OkHttpClient
        get() = probeClientLazy.value

    fun evictConnections() {
        if (okHttpLazy.isInitialized()) okHttp.connectionPool.evictAll()
    }

    sealed class Progress {
        data object Connecting : Progress()

        data class Downloading(
            val downloadedBytes: Long,
            val totalBytes: Long?,
            val bytesPerSecond: Long,
        ) : Progress() {
            val percent: Int? =
                totalBytes?.takeIf { it > 0 }?.let { total ->
                    ((downloadedBytes.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                }

            val hint: String =
                buildString {
                    if (totalBytes != null && totalBytes > 0) {
                        append("${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}")
                    } else {
                        append(formatBytes(downloadedBytes))
                    }
                    if (bytesPerSecond > 0) append("（${formatBytes(bytesPerSecond)}/s）")
                }
        }
    }

    data class RemoteUpdate(
        val versionName: String,
        val changelog: String,
        val versions: List<RemoteUpdate> = emptyList(),
    ) {
        val displayChangelog: String
            get() = changelog.ifBlank { "暂无更新日志" }
    }

    fun markStarted(nowMs: Long = System.currentTimeMillis()) {
        lastStartedAtMs = nowMs
    }

    fun cooldownLeftMs(nowMs: Long = System.currentTimeMillis()): Long {
        val last = lastStartedAtMs
        val left = (last + COOLDOWN_MS) - nowMs
        return left.coerceAtLeast(0)
    }

    /**
     * 检查更新：GitHub 接口和各镜像上的版本清单同时请求，谁先成功用谁。
     *
     * @param url 传具体地址时只查这一个（接口地址或版本清单地址都行）。
     */
    suspend fun fetchLatestUpdate(url: String? = null): RemoteUpdate {
        val sources = if (url.isNullOrBlank()) defaultUpdateSources() else listOf(url.trim())
        return withContext(Dispatchers.IO) {
            var lastError: Throwable? = null
            val maxAttempts = 2
            for (attempt in 1..maxAttempts) {
                ensureActive()
                try {
                    return@withContext fetchFirstSuccessful(sources)
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    lastError = t
                    if (t.message == NO_RELEASE_MESSAGE) throw t
                    if (attempt < maxAttempts) delay(400L * attempt)
                }
            }
            throw lastError ?: IllegalStateException("fetch latest version failed")
        }
    }

    private const val NO_RELEASE_MESSAGE = "暂无可用版本"

    internal fun defaultUpdateSources(): List<String> = listOf(LATEST_RELEASES_URL) + mirrorCandidates(RELEASES_JSON_URL)

    private suspend fun fetchFirstSuccessful(urls: List<String>): RemoteUpdate =
        coroutineScope {
            val results = Channel<Pair<String, Result<RemoteUpdate>>>(urls.size)
            val jobs = urls.map { url -> launch { results.send(url to runCatching { fetchLatestUpdateOnce(url) }) } }
            try {
                var firstError: Throwable? = null
                repeat(urls.size) {
                    val (url, result) = results.receive()
                    result.getOrNull()?.let { return@coroutineScope it }
                    val error = result.exceptionOrNull()
                    AppLog.w(TAG, "update source failed $url: ${error?.message}")
                    // 「暂无可用版本」是确定的结论，比网络错误更有用
                    if (firstError == null || error?.message == NO_RELEASE_MESSAGE) firstError = error
                }
                throw firstError ?: IllegalStateException("no update source available")
            } finally {
                jobs.forEach { it.cancel() }
            }
        }

    private suspend fun fetchLatestUpdateOnce(url: String): RemoteUpdate {
        val req =
            Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "blbl-android")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
        val res = okHttp.newCall(req).await()
        res.use { r ->
            if (r.code == 404 && url == LATEST_RELEASES_URL) error(NO_RELEASE_MESSAGE)
            check(r.isSuccessful) { "HTTP ${r.code} ${r.message}" }
            val body = r.body ?: error("empty body")
            val text = withContext(Dispatchers.IO) { body.string() }
            return parseReleases(text)
        }
    }

    internal fun parseReleases(
        raw: String,
        isDebugBuild: Boolean = BuildConfig.DEBUG,
        isCloneBuild: Boolean = BuildConfig.IS_CLONE,
    ): RemoteUpdate {
        val releases = JSONArray(raw)
        check(releases.length() > 0) { NO_RELEASE_MESSAGE }

        val stableReleases =
            (0 until releases.length())
                .map { index ->
                    releases.optJSONObject(index) ?: error("Release 数据格式无效")
                }
                .filterNot { release ->
                    release.optBoolean("draft") || release.optBoolean("prerelease")
                }
        check(stableReleases.isNotEmpty()) { NO_RELEASE_MESSAGE }

        val latestRelease = stableReleases.first()
        val latest =
            parseRelease(latestRelease, isDebugBuild, isCloneBuild)
                ?: error(
                    "稳定版 Release 缺少 APK：${
                        apkAssetNameFor(latestRelease.optString("tag_name"), isDebugBuild, isCloneBuild)
                    }",
                )
        val versions =
            buildList {
                add(latest)
                stableReleases.drop(1).forEach { release ->
                    parseRelease(release, isDebugBuild, isCloneBuild)?.let(::add)
                }
            }
        return latest.copy(versions = versions)
    }

    private fun parseRelease(
        release: JSONObject,
        isDebugBuild: Boolean,
        isCloneBuild: Boolean,
    ): RemoteUpdate? {
        val versionName = release.optString("tag_name").trim().removePrefix("v")
        check(versionName.isNotBlank()) { "Release 缺少版本标签" }

        val assetName = apkAssetNameFor(versionName, isDebugBuild, isCloneBuild)
        val assets = release.optJSONArray("assets") ?: JSONArray()
        val hasMatchingAsset =
            (0 until assets.length()).any { index ->
                val asset = assets.optJSONObject(index) ?: error("Release APK 数据格式无效")
                asset.optString("name") == assetName
            }
        if (!hasMatchingAsset) return null

        return RemoteUpdate(
            versionName = versionName,
            changelog = release.optString("body", "").trim(),
        )
    }

    /**
     * Release 里的安装包文件名：blbl-<版本>-[clone-]<debug|release>.apk，
     * 例如 blbl-0.1.29-merge.15-release.apk、blbl-0.1.29-merge.15-clone-debug.apk。
     */
    internal fun apkAssetNameFor(
        versionName: String,
        isDebugBuild: Boolean,
        isCloneBuild: Boolean = BuildConfig.IS_CLONE,
    ): String {
        val cleanVersion = versionName.trim().removePrefix("v")
        require(cleanVersion.isNotBlank()) { "版本号不能为空" }
        val channel = if (isDebugBuild) "debug" else "release"
        val clone = if (isCloneBuild) "clone-" else ""
        return "blbl-$cleanVersion-$clone$channel.apk"
    }

    internal fun parseChangelog(raw: String): RemoteUpdate {
        val versions = parseChangelogVersions(raw)
        return versions.first().copy(versions = versions)
    }

    internal fun parseChangelogVersions(raw: String): List<RemoteUpdate> {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        check(normalized.isNotBlank()) { "更新日志为空" }

        val lines = normalized.lines()
        val allHeadings =
            lines.withIndex()
                .mapNotNull { (index, line) ->
                    parseVersionHeading(line)?.let { heading -> index to heading }
                }
        check(allHeadings.isNotEmpty()) { "未找到版本标题" }

        val versionLevel = allHeadings.first().second.level
        val headings = allHeadings.filter { (_, heading) -> heading.level == versionLevel }
        return headings.mapIndexed { index, (headingIndex, heading) ->
            val nextHeadingIndex = headings.getOrNull(index + 1)?.first ?: lines.size
            val sectionLines =
                lines.subList(headingIndex + 1, nextHeadingIndex)
                    .dropLastWhile { it.isBlank() }
            val changelog =
                sectionLines
                    .joinToString("\n")
                    .trim()

            RemoteUpdate(
                versionName = heading.versionName,
                changelog = changelog,
            )
        }
    }

    /** 返回 GitHub 原始地址；下载时 [downloadApkToCache] 会把它展开成镜像池里的多个候选。 */
    fun apkUrlFor(versionName: String): String {
        val cleanVersion = versionName.trim().removePrefix("v")
        val assetName = apkAssetNameFor(versionName, BuildConfig.DEBUG)
        return "$RELEASE_DOWNLOAD_URL/v$cleanVersion/$assetName"
    }

    /** GitHub 地址展开成「镜像前缀 + 原地址」，直连排最后；非 GitHub 地址原样返回。 */
    internal fun mirrorCandidates(url: String): List<String> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (!trimmed.startsWith("$GITHUB_BASE/")) return listOf(trimmed)
        return GITHUB_MIRROR_PREFIXES.map { prefix -> prefix + trimmed }.distinct()
    }

    private data class VersionHeading(
        val level: Int,
        val versionName: String,
    )

    private fun parseVersionHeading(line: String): VersionHeading? {
        val trimmed = line.trim()
        val match = Regex("""^(#{1,6})\s+\[?v?([0-9]+(?:\.[0-9]+)*(?:[-+][A-Za-z0-9_.-]+)?)\]?(?:\s+.*)?$""").matchEntire(trimmed)
            ?: return null
        val level = match.groupValues[1].length
        val versionName = match.groupValues[2].trim()
        if (parseVersion(versionName) == null) return null
        return VersionHeading(level = level, versionName = versionName)
    }

    fun isRemoteNewer(remoteVersionName: String, currentVersionName: String = BuildConfig.VERSION_NAME): Boolean {
        val remote = parseVersion(remoteVersionName) ?: return false
        val current = parseVersion(currentVersionName) ?: return remoteVersionName.trim() != currentVersionName.trim()
        return compareVersion(remote, current) > 0
    }

    /**
     * 下载部分移植自 bswy311 提交 7490189（第 60 项）。
     *
     * 从镜像池里挑最快的源，再开 [DOWNLOAD_SEGMENTS] 个连接分段并发下载。
     *
     * 单个镜像常有每连接限速（实测 4 连接合计 ≈ 单连接 3~5 倍），分段还能在某个源中途抽风时
     * 自动换下一个源重下该段，不必整包重来。任一源不支持 Range 时退回单连接下载。
     */
    suspend fun downloadApkToCache(
        context: Context,
        url: String,
        onProgress: (Progress) -> Unit,
    ): File {
        onProgress(Progress.Connecting)

        val candidates = mirrorCandidates(url)
        check(candidates.isNotEmpty()) { "empty download url" }

        val dir = File(context.cacheDir, "test_update").apply { mkdirs() }
        val partsDir = File(dir, "parts").apply { mkdirs() }
        partsDir.listFiles()?.forEach { runCatching { it.delete() } }
        val target = File(dir, "update.apk")
        runCatching { target.delete() }
        runCatching { File(dir, "update.apk.part").delete() }

        val ranked = rankMirrors(candidates)
        val ranged = ranked.filter { it.supportsRange && (it.totalBytes ?: 0L) > 0L }
        if (ranged.isEmpty()) {
            val fallback = ranked.firstOrNull { (it.totalBytes ?: 0L) > 0L } ?: ranked.first()
            AppLog.i(TAG, "download single-stream from ${fallback.url}")
            return downloadSingleStream(url = fallback.url, target = target, onProgress = onProgress)
        }

        val total = ranged.first().totalBytes!!
        val segments = planSegments(totalBytes = total, count = DOWNLOAD_SEGMENTS)
        val partFiles = segments.map { File(partsDir, "seg_${it.index}.part") }
        val downloaded = AtomicLong(0L)
        AppLog.i(
            TAG,
            "download segments=${segments.size} total=$total sources=${ranged.map { it.url }}",
        )

        coroutineScope {
            val ticker =
                launch {
                    var lastBytes = 0L
                    var lastAt = System.currentTimeMillis()
                    while (isActive) {
                        delay(200L)
                        val now = System.currentTimeMillis()
                        val bytes = downloaded.get()
                        val elapsedMs = (now - lastAt).coerceAtLeast(1L)
                        val speed = ((bytes - lastBytes) * 1000L / elapsedMs).coerceAtLeast(0L)
                        lastBytes = bytes
                        lastAt = now
                        onProgress(Progress.Downloading(downloadedBytes = bytes, totalBytes = total, bytesPerSecond = speed))
                    }
                }
            try {
                segments
                    .mapIndexed { index, segment ->
                        async(Dispatchers.IO) {
                            downloadSegment(
                                segment = segment,
                                outputFile = partFiles[index],
                                mirrors = ranged,
                                mirrorStart = index % ranged.size,
                                progress = downloaded,
                            )
                        }
                    }.awaitAll()
            } finally {
                ticker.cancel()
            }
        }

        withContext(Dispatchers.IO) {
            mergeSegments(partFiles = partFiles, target = target)
            partFiles.forEach { runCatching { it.delete() } }
            check(target.length() == total) { "下载的文件不完整（${target.length()}/$total）" }
            verifyApk(target)
        }
        onProgress(Progress.Downloading(downloadedBytes = total, totalBytes = total, bytesPerSecond = 0L))
        return target
    }

    private suspend fun downloadSingleStream(
        url: String,
        target: File,
        onProgress: (Progress) -> Unit,
    ): File =
        withContext(Dispatchers.IO) {
            val part = File(target.parentFile, "update.apk.part")
            runCatching { part.delete() }

            val req = Request.Builder().url(url).get().build()
            downloadClient.newCall(req).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code} ${r.message}" }
                val body = r.body ?: error("empty body")
                val total = body.contentLength().takeIf { it > 0 }
                body.byteStream().use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(64 * 1024)
                        var downloaded = 0L
                        var lastEmitAtMs = 0L
                        var speedAtMs = System.currentTimeMillis()
                        var speedBytes = 0L
                        var bytesPerSecond = 0L

                        while (true) {
                            ensureActive()
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read

                            speedBytes += read
                            val nowMs = System.currentTimeMillis()
                            val speedElapsedMs = nowMs - speedAtMs
                            if (speedElapsedMs >= 1_000) {
                                bytesPerSecond = (speedBytes * 1_000L / speedElapsedMs.coerceAtLeast(1)).coerceAtLeast(0)
                                speedBytes = 0L
                                speedAtMs = nowMs
                            }

                            if (nowMs - lastEmitAtMs >= 200) {
                                lastEmitAtMs = nowMs
                                onProgress(Progress.Downloading(downloadedBytes = downloaded, totalBytes = total, bytesPerSecond = bytesPerSecond))
                            }
                        }
                        output.fd.sync()
                    }
                }
            }

            check(part.exists() && part.length() > 0) { "downloaded file is empty" }
            check(part.renameTo(target)) { "rename failed" }
            verifyApk(target)
            target
        }

    private data class Probe(
        val url: String,
        val bytesPerSecond: Double,
        val totalBytes: Long?,
        val supportsRange: Boolean,
    )

    internal data class Segment(
        val index: Int,
        val start: Long,
        val end: Long,
    ) {
        val length: Long
            get() = end - start + 1
    }

    /** 均分成 [count] 段；最后一段吃掉除不尽的零头。 */
    internal fun planSegments(
        totalBytes: Long,
        count: Int,
    ): List<Segment> {
        if (totalBytes <= 0L) return emptyList()
        val safeCount = count.coerceAtLeast(1)
        val per = (totalBytes + safeCount - 1) / safeCount
        val out = ArrayList<Segment>(safeCount)
        var start = 0L
        var index = 0
        while (start < totalBytes) {
            val end = (start + per - 1).coerceAtMost(totalBytes - 1)
            out += Segment(index = index, start = start, end = end)
            start = end + 1
            index++
        }
        return out
    }

    private suspend fun rankMirrors(candidates: List<String>): List<Probe> = coroutineScope {
        val probes =
            candidates
                .map { url -> async(Dispatchers.IO) { probeMirror(url) } }
                .mapNotNull { it.await() }
        check(probes.isNotEmpty()) { "所有下载源都不可用" }
        probes.sortedByDescending { it.bytesPerSecond }
    }

    /** 读一小段测速（也用来拿文件总大小、判断源是否支持 Range）。 */
    private fun probeMirror(url: String): Probe? {
        return try {
            val req =
                Request.Builder()
                    .url(url)
                    .header("Range", "bytes=0-${PROBE_BYTES - 1}")
                    .get()
                    .build()
            probeClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) {
                    AppLog.w(TAG, "probe HTTP ${r.code} $url")
                    return null
                }
                val body = r.body ?: return null
                val total = parseTotalBytes(r)
                val startedAt = System.nanoTime()
                val budgetNanos = PROBE_TIME_BUDGET_MS * 1_000_000L
                var read = 0L
                val buf = ByteArray(32 * 1024)
                body.byteStream().use { input ->
                    while (read < PROBE_BYTES) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        read += n
                        if (System.nanoTime() - startedAt >= budgetNanos) break
                    }
                }
                if (read <= 0L) return null
                val elapsedSec = ((System.nanoTime() - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                Probe(
                    url = url,
                    bytesPerSecond = read / elapsedSec,
                    totalBytes = total,
                    supportsRange = r.code == 206,
                )
            }
        } catch (t: Throwable) {
            AppLog.w(TAG, "probe failed $url: ${t.message}")
            null
        }
    }

    private fun parseTotalBytes(response: okhttp3.Response): Long? {
        response.header("Content-Range")
            ?.substringAfterLast('/', "")
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
            ?.let { return it }
        return response.body?.contentLength()?.takeIf { it > 0L }
    }

    private suspend fun downloadSegment(
        segment: Segment,
        outputFile: File,
        mirrors: List<Probe>,
        mirrorStart: Int,
        progress: AtomicLong,
    ) {
        var lastError: Throwable? = null
        for (attempt in mirrors.indices) {
            val mirror = mirrors[(mirrorStart + attempt) % mirrors.size]
            var written = 0L
            try {
                val req =
                    Request.Builder()
                        .url(mirror.url)
                        .header("Range", "bytes=${segment.start}-${segment.end}")
                        .get()
                        .build()
                val res = downloadClient.newCall(req).await()
                res.use { r ->
                    if (r.code != 206) throw IOException("HTTP ${r.code}")
                    val body = r.body ?: throw IOException("empty body")
                    FileOutputStream(outputFile, false).use { output ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                written += n
                                progress.addAndGet(n.toLong())
                            }
                        }
                        output.fd.sync()
                    }
                }
                if (written != segment.length) throw IOException("分段不完整（$written/${segment.length}）")
                return
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                progress.addAndGet(-written)
                lastError = t
                AppLog.w(TAG, "segment ${segment.index} via ${mirror.url} failed: ${t.message}")
            }
        }
        throw IOException("下载失败：${lastError?.message ?: "未知错误"}", lastError)
    }

    private fun mergeSegments(
        partFiles: List<File>,
        target: File,
    ) {
        target.outputStream().use { out ->
            for (part in partFiles) {
                part.inputStream().use { it.copyTo(out) }
            }
        }
    }

    /** 分段来自不同镜像，拼完确认是完整 APK 再交给安装器。 */
    private fun verifyApk(file: File) {
        try {
            java.util.zip.ZipFile(file).use { zip ->
                check(zip.getEntry("AndroidManifest.xml") != null) { "下载的文件不是有效的 APK" }
            }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("下载的文件不是有效的 APK", e)
        }
    }

    fun installApk(context: Context, apkFile: File) {
        val uri = installUriFor(context, apkFile)
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        grantInstallerReadPermissions(context, intent, uri)
        context.startActivity(intent)
    }

    @SuppressLint("SetWorldReadable")
    private fun installUriFor(context: Context, apkFile: File): Uri {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val authority = "${context.packageName}.fileprovider"
            FileProvider.getUriForFile(context, authority, apkFile)
        } else {
            // 安卓 7 以下只能给安装器 file:// 地址，安装器以别的应用身份读文件：
            // 除了文件本身可读，所在目录也要允许别的应用进入，否则安装器读不到，提示「解析包时出现问题」。
            apkFile.parentFile?.setExecutable(true, false)
            context.cacheDir.setExecutable(true, false)
            apkFile.setReadable(true, false)
            Uri.fromFile(apkFile)
        }
    }

    @Suppress("DEPRECATION")
    private fun grantInstallerReadPermissions(
        context: Context,
        intent: Intent,
        uri: Uri,
    ) {
        if (uri.scheme != "content") return

        val installers =
            context.packageManager.queryIntentActivities(
                intent,
                PackageManager.MATCH_DEFAULT_ONLY,
            )
        for (installer in installers) {
            val packageName = installer.activityInfo?.packageName ?: continue
            context.grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0)
        if (b < 1024) return "${b}B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1fKB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1fMB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2fGB", gb)
    }

    private val MERGE_SUFFIX = Regex("""^-merge\.(\d+)""")

    /**
     * 「0.1.29」→ [0, 1, 29]；合并版「0.1.29-merge.15」→ [0, 1, 29, 15]，
     * 编译次数当作第 4 位参与比较，所以合并版之间能比出新旧，也比同基础版本的上游版本新。
     */
    private fun parseVersion(raw: String): List<Int>? {
        val cleaned = raw.trim().removePrefix("v")
        val digitsOnly =
            cleaned.takeWhile { ch ->
                ch.isDigit() || ch == '.'
            }
        if (digitsOnly.isBlank()) return null
        val parts = digitsOnly.split('.').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        val mergeBuild =
            MERGE_SUFFIX.find(cleaned.substring(digitsOnly.length))
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?: return nums
        return nums + List((3 - nums.size).coerceAtLeast(0)) { 0 } + mergeBuild
    }

    private fun compareVersion(a: List<Int>, b: List<Int>): Int {
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val ai = a.getOrElse(i) { 0 }
            val bi = b.getOrElse(i) { 0 }
            if (ai != bi) return ai.compareTo(bi)
        }
        return 0
    }
}
