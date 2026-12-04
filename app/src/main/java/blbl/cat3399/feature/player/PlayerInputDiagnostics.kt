package blbl.cat3399.feature.player

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 输入诊断悬浮窗：显示按键 keycode/action 与摇杆轴值。
 *
 * 不消费任何事件——PlayerActivity 的 dispatchKeyEvent / onGenericMotionEvent
 * 调用 [onKeyEvent] / [onGenericMotionEvent] 后依然按原有链路返回，因此不破坏焦点逻辑。
 */
internal class InputDiagnosticsOverlay(private val context: Context) {
    private val textView =
        TextView(context).apply {
            textSize = 12f
            setTextColor(0xFFE6E6E6.toInt())
            setBackgroundColor(0x99000000.toInt())
            gravity = Gravity.START or Gravity.TOP
            val pad = (context.resources.displayMetrics.density * 8).toInt()
            setPadding(pad, pad, pad, pad)
            isClickable = false
            isFocusable = false
            text = "输入诊断：等待事件…"
        }

    private var attached = false

    fun attach() {
        if (attached) return
        val activity = context as? Activity ?: return
        val root = activity.window.decorView.findViewById<FrameLayout>(android.R.id.content) ?: return
        val lp =
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.TOP,
            )
        val margin = (context.resources.displayMetrics.density * 56).toInt()
        lp.setMargins(margin, margin, 0, 0)
        if (textView.parent == null) root.addView(textView, lp)
        attached = true
    }

    fun detach() {
        (textView.parent as? FrameLayout)?.removeView(textView)
        attached = false
    }

    @Suppress("DEPRECATION")
    fun onKeyEvent(event: KeyEvent) {
        if (!attached) return
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            KeyEvent.ACTION_MULTIPLE -> "MULTI"
            else -> event.action.toString()
        }
        val keyCode = runCatching { KeyEvent.keyCodeToString(event.keyCode) }.getOrDefault("KEY_${event.keyCode}")
        textView.text = "输入诊断\nKEY ${event.keyCode} $keyCode\naction=$action repeat=${event.repeatCount}"
    }

    fun onGenericMotionEvent(event: MotionEvent) {
        if (!attached) return
        val axes =
            buildString {
                // 遍历常见轴（AXIS_X/Y/Z 及摇杆/陀螺仪），getAxisValue 对不存在的轴返回 0
                for (axis in 0 until 16) {
                    val v = event.getAxisValue(axis)
                    if (v != 0f) append("a$axis=${String.format(java.util.Locale.US, "%.2f", v)} ")
                }
            }
        textView.text = "输入诊断\nMOTION action=${event.action} source=${event.source}\n$axes"
    }
}
