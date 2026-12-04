package blbl.cat3399.feature.player

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import java.io.RandomAccessFile
import java.util.Locale

/**
 * 左下角性能监控浮层：每秒刷新 CPU% / 内存MB / 网速KB/s。
 *
 * 自己创建 TextView 叠加到 Activity 的 contentView，避免改动庞大的 activity_player.xml。
 * 所有采样都在主线程轻量完成（读 /proc/stat 与系统 API），每秒一次开销可忽略。
 */
internal class PlayerPerfMonitor(private val context: Context) {
    private val overlay =
        TextView(context).apply {
            textSize = 12f
            setTextColor(0xFFE6E6E6.toInt())
            setBackgroundColor(0x99000000.toInt())
            gravity = Gravity.START or Gravity.TOP
            val pad = (context.resources.displayMetrics.density * 8).toInt()
            setPadding(pad, pad, pad, pad)
            isClickable = false
            isFocusable = false
        }

    private val handler = Handler(Looper.getMainLooper())
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val myUid = context.applicationInfo.uid

    private var running = false
    private var lastTotalJiffies: Long = -1L
    private var lastIdleJiffies: Long = -1L
    private var lastRxBytes: Long = -1L
    private var lastTxBytes: Long = -1L

    private val tick =
        object : Runnable {
            override fun run() {
                if (!running) return
                overlay.text = buildText()
                handler.postDelayed(this, 1_000L)
            }
        }

    fun start() {
        if (running) return
        running = true
        sampleCpuBase()
        lastRxBytes = TrafficStats.getUidRxBytes(myUid)
        lastTxBytes = TrafficStats.getUidTxBytes(myUid)
        attachOverlay()
        handler.postDelayed(tick, 1_000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        (overlay.parent as? FrameLayout)?.removeView(overlay)
    }

    private fun attachOverlay() {
        val activity = context as? android.app.Activity ?: return
        val decor = activity.window.decorView
        val root = decor.findViewById<FrameLayout>(android.R.id.content) ?: return
        val lp =
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.BOTTOM,
            )
        val margin = (context.resources.displayMetrics.density * 12).toInt()
        lp.setMargins(margin, margin, margin, margin)
        if (overlay.parent == null) root.addView(overlay, lp)
    }

    private fun buildText(): String {
        val cpu = readCpuUsage()
        val memMb = readUsedMemoryMb()
        val netKbps = readNetworkKBps()
        return String.format(
            Locale.US,
            "CPU %.1f%%\nMEM %dMB\nNET %.1fKB/s",
            cpu,
            memMb,
            netKbps,
        )
    }

    private fun readCpuUsage(): Float {
        val line = readFirstLine("/proc/stat") ?: return 0f
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 5) return 0f
        val values = LongArray(parts.size - 1) { idx -> parts[idx + 1].toLongOrNull() ?: 0L }
        var total = 0L
        for (v in values) total += v
        val idle = values.getOrElse(3) { 0L } + values.getOrElse(4) { 0L }
        val result =
            if (lastTotalJiffies > 0 && total > lastTotalJiffies) {
                val totalDelta = total - lastTotalJiffies
                val idleDelta = (idle - lastIdleJiffies).coerceAtLeast(0L)
                (((totalDelta - idleDelta).toFloat() * 100f) / totalDelta.toFloat()).coerceIn(0f, 100f)
            } else {
                0f
            }
        lastTotalJiffies = total
        lastIdleJiffies = idle
        return result
    }

    private fun sampleCpuBase() {
        lastTotalJiffies = -1L
        readCpuUsage()
    }

    private fun readUsedMemoryMb(): Long {
        val mi = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(mi) ?: return 0L
        val used = (mi.totalMem - mi.availMem).coerceAtLeast(0L)
        return used / (1024L * 1024L)
    }

    private fun readNetworkKBps(): Float {
        val rx = TrafficStats.getUidRxBytes(myUid)
        val tx = TrafficStats.getUidTxBytes(myUid)
        val result =
            if (rx >= 0 && tx >= 0 && lastRxBytes >= 0 && lastTxBytes >= 0) {
                val delta = (rx - lastRxBytes) + (tx - lastTxBytes)
                (delta.coerceAtLeast(0L).toFloat() / 1024f).coerceAtLeast(0f)
            } else {
                0f
            }
        lastRxBytes = rx
        lastTxBytes = tx
        return result
    }

    private fun readFirstLine(path: String): String? =
        try {
            RandomAccessFile(path, "r").use { it.readLine() }
        } catch (t: Throwable) {
            null
        }
}
