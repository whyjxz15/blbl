package blbl.cat3399.feature.player

import androidx.lifecycle.lifecycleScope
import blbl.cat3399.core.api.BiliApi
import blbl.cat3399.core.api.video.InteractChoice
import blbl.cat3399.core.api.video.InteractEdgeInfo
import blbl.cat3399.core.ui.AppToast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 互动视频（stein）：点击「互动」按钮加载当前剧情分支并弹出选项，选择后切换到对应分 P（cid）。
 *
 * 简化实现：不做按时间自动触发 + 倒计时 + 隐藏变量 + 回溯的状态机，
 * 只提供「手动查看分支并跳转」的最小可用链路。互动视频的判定来自 player/wbi/v2 的
 * `interaction.graph_version`（>0 即互动视频）。
 */
internal fun PlayerActivity.openInteractionPanel() {
    val activity = this
    val bvid = currentBvid
    val cid = currentCid
    if (bvid.isBlank() || cid <= 0L) {
        AppToast.show(activity, "当前视频不支持互动")
        return
    }
    AppToast.show(activity, "加载剧情分支…")
    lifecycleScope.launch {
        val result =
            runCatching {
                withContext(Dispatchers.IO) {
                    val info = BiliApi.videoPlayerInfo(bvid, cid)
                    val graphVersion = info.interactionGraphVersion
                    if (graphVersion <= 0L) return@withContext null
                    BiliApi.interactEdgeInfo(bvid = bvid, graphVersion = graphVersion)
                }
            }
        val edge = result.getOrNull()
        if (edge == null) {
            AppToast.show(activity, "非互动视频或剧情加载失败")
            return@launch
        }
        if (edge.isLeaf) {
            AppToast.show(activity, "本分支已结束")
            return@launch
        }
        val question = edge.questions.firstOrNull { it.choices.isNotEmpty() }
        if (question == null) {
            AppToast.show(activity, "本分支暂无选项")
            return@launch
        }
        showInteractionChoices(edge = edge, choices = question.choices, title = question.title)
    }
}

private fun PlayerActivity.showInteractionChoices(
    edge: InteractEdgeInfo,
    choices: List<InteractChoice>,
    title: String,
) {
    val visible = choices.filter { !it.isHidden && it.cid > 0L }
    if (visible.isEmpty()) {
        AppToast.show(this, "本分支暂无可用选项")
        return
    }
    val labels = visible.map { it.option.ifBlank { "继续" } }.toTypedArray()
    val dialogTitle = title.ifBlank { edge.title.ifBlank { "剧情分支" } }
    MaterialAlertDialogBuilder(this)
        .setTitle(dialogTitle)
        .setItems(labels) { _, which ->
            visible.getOrNull(which)?.let { jumpToInteractionChoice(it) }
        }
        .show()
}

private fun PlayerActivity.jumpToInteractionChoice(choice: InteractChoice) {
    startPlayback(
        bvid = currentBvid,
        cidExtra = choice.cid.takeIf { it > 0L },
        epIdExtra = null,
        aidExtra = currentAid,
        seasonIdExtra = null,
        initialTitle = null,
        startedFromList = null,
        showTitleHint = false,
    )
}
