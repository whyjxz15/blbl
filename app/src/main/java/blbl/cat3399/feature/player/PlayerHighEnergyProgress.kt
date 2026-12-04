package blbl.cat3399.feature.player

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import blbl.cat3399.core.model.Danmaku
import kotlin.math.roundToInt

/**
 * 高能进度条：按弹幕出现时间分桶统计密度，绘制成进度条上的标记条。
 *
 * 独立 View 叠加到播放器底部，不修改 activity_player.xml；
 * 只在设置开启时 attach，关闭时 detach。
 */
internal class PlayerHighEnergyProgress(
    private val context: Context,
    private val colored: Boolean,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bucketCounts = IntArray(BUCKET_COUNT)
    private var maxCount = 0

    private val palette =
        intArrayOf(
            Color.parseColor("#43A047"),
            Color.parseColor("#8BC34A"),
            Color.parseColor("#FFEB3B"),
            Color.parseColor("#FF9800"),
            Color.parseColor("#E53935"),
        )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || maxCount <= 0) return
        for (i in 0 until BUCKET_COUNT) {
            val count = bucketCounts[i]
            if (count <= 0) continue
            val ratio = (count.toFloat() / maxCount.toFloat()).coerceIn(0f, 1f)
            val barH = (h * ratio).coerceAtLeast(h * 0.08f)
            paint.color =
                if (colored) {
                    val idx = ((ratio * (palette.size - 1)).roundToInt()).coerceIn(0, palette.size - 1)
                    palette[idx]
                } else {
                    Color.parseColor("#FFFFFF")
                }
            paint.alpha = (120 + 135 * ratio).roundToInt().coerceIn(0, 255)
            val left = w * i / BUCKET_COUNT
            val right = w * (i + 1) / BUCKET_COUNT
            canvas.drawRect(left + 1f, h - barH, right - 1f, h, paint)
        }
    }

    fun setDanmakus(list: List<Danmaku>, durationMs: Long) {
        bucketCounts.fill(0)
        val duration = durationMs.takeIf { it > 0 } ?: DEFAULT_DURATION_MS
        for (d in list) {
            val t = d.timeMs.coerceAtLeast(0).toLong()
            val idx = ((t.toDouble() / duration.toDouble()) * BUCKET_COUNT).toInt().coerceIn(0, BUCKET_COUNT - 1)
            bucketCounts[idx]++
        }
        maxCount = bucketCounts.maxOrNull() ?: 0
        invalidate()
    }

    fun attach() {
        val activity = context as? Activity ?: return
        val root = activity.window.decorView.findViewById<FrameLayout>(android.R.id.content) ?: return
        val density = context.resources.displayMetrics.density
        // 厚度随屏宽相对缩放：小屏（≤640dp 宽）维持 12dp 不变，电视等大屏按比例加厚，最多 24dp
        val widthDp = resources.configuration.screenWidthDp.coerceAtLeast(1)
        val scale = (widthDp / 640f).coerceIn(1f, 2f)
        val h = (density * 12 * scale).roundToInt().coerceAtLeast(1)
        val lp =
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                h,
                Gravity.BOTTOM or Gravity.FILL_HORIZONTAL,
            )
        lp.bottomMargin = (density * 6).toInt()
        if (parent == null) root.addView(this, lp)
    }

    fun detach() {
        (parent as? FrameLayout)?.removeView(this)
    }

    private companion object {
        const val BUCKET_COUNT = 60
        const val DEFAULT_DURATION_MS = 6 * 60 * 1000L
    }
}
