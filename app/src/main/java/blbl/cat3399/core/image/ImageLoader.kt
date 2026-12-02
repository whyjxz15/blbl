package blbl.cat3399.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.collection.LruCache
import blbl.cat3399.R
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.net.BiliClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.WeakHashMap

object ImageLoader {
    private const val TAG = "ImageLoader"
    private const val IMAGE_FETCH_ATTEMPTS = 3
    private const val IMAGE_RETRY_DELAY_MILLIS = 300L
    private const val FALLBACK_DECODE_TARGET_WIDTH = 1920
    private const val FALLBACK_DECODE_TARGET_HEIGHT = 1080
    private const val ANIMATED_SNIFF_LIMIT = 64
    private val placeholder = ColorDrawable(0xFF2A2A2A.toInt())
    private val inFlight = WeakHashMap<ImageView, Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // Animated images cannot be cached as Bitmaps (only the first frame would survive), so keep the
    // downloaded bytes instead: reopening the same GIF skips the network round trip.
    private val animatedBytesCache = object : LruCache<String, ByteArray>(maxAnimatedCacheBytes()) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun loadInto(
        view: ImageView,
        url: String?,
        onComplete: ((success: Boolean) -> Unit)? = null,
        allowAnimation: Boolean = false,
    ) {
        val normalized = normalizeImageUrl(url)

        if (normalized == null) {
            view.setTag(R.id.tag_image_loader_url, null)
            inFlight.remove(view)?.cancel()
            releaseAnimatedDrawable(view)
            if (view.drawable !== placeholder) view.setImageDrawable(placeholder)
            onComplete?.invoke(false)
            return
        }

        val lastUrl = view.getTag(R.id.tag_image_loader_url) as? String
        if (lastUrl == normalized) {
            // If we already have a non-placeholder image for the same URL, keep it to prevent
            // flicker on rebind (e.g. switching tabs triggers notifyItemRangeChanged).
            val drawable = view.drawable
            if (drawable != null && drawable !== placeholder) {
                inFlight.remove(view)?.cancel()
                onComplete?.invoke(true)
                return
            }
            // If the same URL is already loading, keep the current placeholder.
            val inFlightJob = inFlight[view]
            if (inFlightJob != null && inFlightJob.isActive) return
        } else {
            view.setTag(R.id.tag_image_loader_url, normalized)
            inFlight.remove(view)?.cancel()
        }

        val cached = cache.get(normalized)
        if (cached != null) {
            releaseAnimatedDrawable(view)
            view.setImageBitmap(cached)
            onComplete?.invoke(true)
            return
        }

        // Stop a running animation before the drawable is replaced, otherwise it keeps decoding
        // frames off-screen until it is garbage collected.
        releaseAnimatedDrawable(view)
        if (view.drawable !== placeholder) view.setImageDrawable(placeholder)
        // RecyclerView items are frequently bound before their ImageView has been measured. Do not
        // treat a zero-sized view as a 1 px target, otherwise valid thumbnails get over-sampled
        // into an effectively invisible bitmap.
        val targetWidth = view.width.takeIf { it > 0 } ?: FALLBACK_DECODE_TARGET_WIDTH
        val targetHeight = view.height.takeIf { it > 0 } ?: FALLBACK_DECODE_TARGET_HEIGHT
        val job = scope.launch {
            try {
                val canAnimate = allowAnimation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                val cachedBytes = if (canAnimate) animatedBytesCache.get(normalized) else null
                val bytes = cachedBytes ?: withContext(Dispatchers.IO) { fetchImageBytes(normalized) }
                // Animated frames never enter the Bitmap cache: the drawable owns its native frames,
                // and a cached Bitmap would only ever hold the first one.
                if (canAnimate && looksAnimated(bytes)) {
                    val animated =
                        withContext(Dispatchers.Default) {
                            decodeAnimatedDrawable(bytes)
                        }
                    if (animated != null) {
                        if (cachedBytes == null) animatedBytesCache.put(normalized, bytes)
                        if ((view.getTag(R.id.tag_image_loader_url) as? String) == normalized) {
                            view.setImageDrawable(animated)
                            animated.start()
                            onComplete?.invoke(true)
                        } else {
                            animated.stop()
                        }
                        return@launch
                    }
                }
                val bmp =
                    withContext(Dispatchers.Default) {
                        decodeSampledBitmap(bytes, targetWidth = targetWidth, targetHeight = targetHeight)
                    }
                if (bmp == null) {
                    AppLog.w(TAG, "decode failed url=$normalized bytes=${bytes.size}")
                    notifyIfCurrent(view, normalized, onComplete, success = false)
                    return@launch
                }
                cache.put(normalized, bmp)
                if ((view.getTag(R.id.tag_image_loader_url) as? String) == normalized) {
                    view.setImageBitmap(bmp)
                    onComplete?.invoke(true)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                AppLog.w(TAG, "load failed url=$normalized", t)
                notifyIfCurrent(view, normalized, onComplete, success = false)
            }
        }
        inFlight[view] = job
    }

    fun peekBitmap(url: String?): Bitmap? {
        val normalized = normalizeImageUrl(url) ?: return null
        return cache.get(normalized)
    }

    /**
     * Bitmap-only variant used for inline emoticon spans, where there is no ImageView to bind to.
     */
    fun loadBitmap(
        url: String?,
        targetWidth: Int,
        targetHeight: Int,
        onReady: (Bitmap?) -> Unit,
    ) {
        val normalized = normalizeImageUrl(url)
        if (normalized == null) {
            onReady(null)
            return
        }
        cache.get(normalized)?.let { cached ->
            onReady(cached)
            return
        }
        scope.launch {
            val bmp =
                try {
                    val bytes = withContext(Dispatchers.IO) { fetchImageBytes(normalized) }
                    withContext(Dispatchers.Default) {
                        decodeSampledBitmap(
                            bytes,
                            targetWidth = targetWidth.coerceAtLeast(1),
                            targetHeight = targetHeight.coerceAtLeast(1),
                        )
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    AppLog.w(TAG, "loadBitmap failed url=$normalized", t)
                    null
                }
            if (bmp != null) cache.put(normalized, bmp)
            onReady(bmp)
        }
    }

    private suspend fun fetchImageBytes(url: String): ByteArray {
        var lastError: Throwable? = null
        repeat(IMAGE_FETCH_ATTEMPTS) { attempt ->
            try {
                return BiliClient.getBytes(url)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                lastError = t
                if (attempt + 1 < IMAGE_FETCH_ATTEMPTS) {
                    delay(IMAGE_RETRY_DELAY_MILLIS * (attempt + 1))
                }
            }
        }
        throw lastError ?: IllegalStateException("Image fetch failed without an error")
    }

    private fun releaseAnimatedDrawable(view: ImageView) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        (view.drawable as? AnimatedImageDrawable)?.stop()
    }

    /**
     * Cheap header sniff so static pictures keep going through [decodeSampledBitmap] (which
     * samples large images) and only real animations pay for an [ImageDecoder] decode.
     */
    private fun looksAnimated(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        if (bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()
        ) {
            return true
        }
        if (isWebp(bytes)) return containsAscii(bytes, "ANIM")
        if (isPng(bytes)) return containsAscii(bytes, "acTL")
        return false
    }

    private fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() &&
            bytes[3] == 'G'.code.toByte()

    private fun containsAscii(bytes: ByteArray, token: String): Boolean {
        val max = minOf(bytes.size - token.length, ANIMATED_SNIFF_LIMIT)
        if (max < 0) return false
        outer@ for (i in 0..max) {
            for (j in token.indices) {
                if (bytes[i + j] != token[j].code.toByte()) continue@outer
            }
            return true
        }
        return false
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeAnimatedDrawable(bytes: ByteArray): AnimatedImageDrawable? {
        return try {
            val drawable =
                ImageDecoder.decodeDrawable(
                    ImageDecoder.createSource(ByteBuffer.wrap(bytes)),
                )
            val animated = drawable as? AnimatedImageDrawable ?: return null
            animated.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
            animated
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            AppLog.w(TAG, "animated decode failed bytes=${bytes.size}", t)
            null
        }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, targetWidth: Int, targetHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options =
            BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds, targetWidth, targetHeight)
            }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun calculateInSampleSize(bounds: BitmapFactory.Options, targetWidth: Int, targetHeight: Int): Int {
        val safeWidth = targetWidth.coerceAtLeast(1)
        val safeHeight = targetHeight.coerceAtLeast(1)
        var sampleSize = 1
        while (
            bounds.outWidth / (sampleSize * 2) >= safeWidth &&
            bounds.outHeight / (sampleSize * 2) >= safeHeight
        ) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun notifyIfCurrent(
        view: ImageView,
        url: String,
        onComplete: ((success: Boolean) -> Unit)?,
        success: Boolean,
    ) {
        if ((view.getTag(R.id.tag_image_loader_url) as? String) == url) {
            onComplete?.invoke(success)
        }
    }

    private fun normalizeImageUrl(url: String?): String? {
        val raw = url?.trim().takeIf { !it.isNullOrBlank() } ?: return null
        if (raw.startsWith("//")) return "https:$raw"
        if (!raw.startsWith("http://")) return raw

        val host = raw.toHttpUrlOrNull()?.host?.lowercase().orEmpty()
        val isBiliCdn =
            host == "hdslb.com" ||
                host.endsWith(".hdslb.com") ||
                host == "bilibili.com" ||
                host.endsWith(".bilibili.com") ||
                host == "bilivideo.com" ||
                host.endsWith(".bilivideo.com") ||
                host == "bilivideo.cn" ||
                host.endsWith(".bilivideo.cn")
        return if (isBiliCdn) raw.replaceFirst("http://", "https://") else raw
    }

    private fun maxCacheBytes(): Int {
        val maxMemory = Runtime.getRuntime().maxMemory().toInt()
        return maxMemory / 16
    }

    private fun maxAnimatedCacheBytes(): Int {
        val maxMemory = Runtime.getRuntime().maxMemory().toInt()
        return (maxMemory / 32).coerceIn(2 * 1024 * 1024, 32 * 1024 * 1024)
    }
}
