package blbl.cat3399.feature.player

import android.os.CountDownTimer

/**
 * 定时关闭：到点后回调 [onTimeout]（由播放器负责停止播放并退出）。
 * 使用 CountDownTimer 精确计时，仅生效一次；提前取消不会再次触发。
 */
internal class PlayerSleepTimer(
    private val onTimeout: () -> Unit,
    private val onTick: ((remainingSeconds: Long) -> Unit)? = null,
) {
    private var timer: CountDownTimer? = null

    val isRunning: Boolean
        get() = timer != null

    fun start(minutes: Int) {
        cancel()
        if (minutes <= 0) return
        val durationMs = minutes * 60_000L
        timer =
            object : CountDownTimer(durationMs, 1_000L) {
                override fun onTick(millisUntilFinished: Long) {
                    val seconds = (millisUntilFinished + 999) / 1_000
                    if (seconds <= 10L || seconds % 30L == 0L) {
                        onTick?.invoke(seconds)
                    }
                }

                override fun onFinish() {
                    timer = null
                    onTimeout()
                }
            }.start()
    }

    fun cancel() {
        timer?.cancel()
        timer = null
    }
}
