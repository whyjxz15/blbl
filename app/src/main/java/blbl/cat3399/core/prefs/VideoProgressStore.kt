package blbl.cat3399.core.prefs

import android.content.Context
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.model.HistoryEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Video playback progress cache.
 *
 * Flow:
 * 1. PlayerActivity writes progress via [saveProgress] + [persistNow].
 * 2. After list page loads, [fetchProgress] scans History API for needed bvids, populates cache.
 * 3. Adapter reads cache via [getCached] — either during bind or via direct ViewHolder update.
 */
object VideoProgressStore {

    private const val TAG = "VideoProgressStore"
    private const val SP_NAME = "blbl_video_progress"
    private const val KEY_PROGRESS_JSON = "progress_json"
    private const val MAX_HISTORY_PAGES = 10

    private val cache = ConcurrentHashMap<String, ProgressEntry>()

    data class ProgressEntry(
        val progressSec: Long,
        val durationSec: Int,
        val viewAtSec: Long,
    )

    fun init(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PROGRESS_JSON, null) ?: return
        try {
            val obj = JSONObject(raw)
            for (key in obj.keys()) {
                val entry = obj.optJSONObject(key) ?: continue
                cache[key] = ProgressEntry(
                    progressSec = entry.optLong("ps", 0),
                    durationSec = entry.optInt("ds", 0),
                    viewAtSec = entry.optLong("va", 0),
                )
            }
            AppLog.d(TAG, "loaded ${cache.size} cached entries")
        } catch (e: Exception) {
            AppLog.w(TAG, "failed to load cache", e)
        }
    }

    private fun persist(context: Context) {
        val obj = JSONObject()
        for ((bvid, entry) in cache) {
            obj.put(bvid, JSONObject().apply {
                put("ps", entry.progressSec)
                put("ds", entry.durationSec)
                put("va", entry.viewAtSec)
            })
        }
        context.applicationContext
            .getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROGRESS_JSON, obj.toString())
            .apply()
    }

    fun getCached(bvid: String): ProgressEntry? = cache[bvid]

    fun saveProgress(bvid: String, progressSec: Long, durationSec: Int) {
        cache[bvid] = ProgressEntry(
            progressSec = progressSec,
            durationSec = durationSec,
            viewAtSec = System.currentTimeMillis() / 1000,
        )
    }

    fun persistNow(context: Context) {
        persist(context.applicationContext)
    }

    /**
     * Scan History API pages to find progress for [bvids], populate cache.
     * Skips bvids already cached. Cancellable via coroutine cancellation.
     */
    suspend fun fetchProgress(bvids: List<String>, context: Context) {
        val needed = bvids.filter { b -> !cache.containsKey(b) }.toMutableSet()
        if (needed.isEmpty()) return

        AppLog.d(TAG, "fetching progress for ${needed.size} bvids")
        try {
            var max = 0L
            var viewAt = 0L
            for (page in 0 until MAX_HISTORY_PAGES) {
                checkActive()
                val result = BiliApi.historyCursor(max = max, viewAt = viewAt, ps = 30)
                val entries = result.items.filterIsInstance<HistoryEntry.Video>()

                for (entry in entries) {
                    val card = entry.card
                    if (card.bvid in needed) {
                        cache[card.bvid] = ProgressEntry(
                            progressSec = card.progressSec ?: 0L,
                            durationSec = card.durationSec,
                            viewAtSec = System.currentTimeMillis() / 1000,
                        )
                        needed.remove(card.bvid)
                        AppLog.d(TAG, "found ${card.bvid}: ${card.progressSec}s/${card.durationSec}s")
                    }
                }

                if (needed.isEmpty()) break
                val cursor = result.cursor
                if (cursor == null || (cursor.max == 0L && cursor.viewAt == 0L)) break
                max = cursor.max
                viewAt = cursor.viewAt
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "history fetch failed", e)
        }

        withContext(Dispatchers.IO) { persist(context) }
    }

    private suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
    }
}
