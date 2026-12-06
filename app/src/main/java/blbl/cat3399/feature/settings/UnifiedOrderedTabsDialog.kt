package blbl.cat3399.feature.settings

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.core.ui.ThemeColor
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupAction
import blbl.cat3399.core.ui.popup.PopupActionRole
import blbl.cat3399.core.ui.requestFocusAdapterPositionReliable

internal fun canHideShownRow(shownCount: Int, minShown: Int): Boolean = shownCount > minShown
internal fun canShowHiddenRow(shownCount: Int, maxShown: Int): Boolean = shownCount < maxShown
internal fun orderedShownKeys(order: List<String>, shown: Collection<String>): List<String> =
    order.filter { it in shown }

/**
 * 85 号：六处「显示与排序」统一的弹窗列表，形态完全沿用蓝本「分类页显示与排序」
 * （SettingsInteractionHandler.showCategoryTabsManager）：
 *
 * - 行 = item_popup_choice；点按切换显隐（隐藏行显示「xx（已隐藏）」）；
 *   长按进入/退出调整模式（上/下键移动，左/右键换行焦点，返回键退出，行文字变强调色）。
 * - 长按进入调整模式时 Toast 提示「调整模式：上/下键移动，左/右键换一项，返回键退出」；
 *   调整模式下点行也弹这条。
 * - 底部「重置」（恢复默认顺序与显隐）+「关闭」；调用方可追加自己的按钮（如自定义页的「清空」「添加」）。
 * - 显隐行数下限保护：至少保留一个显示中的行。
 *
 * 顺序与显隐的存储交给调用方的 onSave/onReset（本组件不直接碰 prefs）。
 */
internal object UnifiedOrderedTabsDialog {
    class Row(
        val key: String,
        val label: String,
    )

    /** 行为开关：普通页面（三显示页面/控制栏/长按菜单）用默认；自定义页内容关掉显隐、点行改为删除。 */
    class Options(
        val title: String,
        val rows: List<Row>,
        /** 初始顺序；空 = 默认顺序。 */
        val initialOrder: List<String>,
        /** 初始显示集合；[allShownWhenEmpty]=true 时空集合表示全显示。 */
        val initialShown: List<String>,
        val allShownWhenEmpty: Boolean,
        /** 是否支持点行显隐。 */
        val allowToggle: Boolean = true,
        /** 至少保留的显示行数（allowToggle=false 时忽略）。 */
        val minShown: Int = 1,
        /** 启用行数上限；达到上限时未启用行仍可点击并提示。 */
        val maxShown: Int = Int.MAX_VALUE,
        /** 顺序持久化；列表 = 完整行顺序（含隐藏行）。 */
        val onSaveOrder: (List<String>) -> Unit,
        /** 显隐持久化；列表 = 显示中的 key（按行顺序）。allowToggle=false 时不回调。 */
        val onSaveShown: (List<String>) -> Unit,
        /** 重置：清存储并返回默认行集；null = 不显示「重置」按钮。 */
        val onReset: (() -> List<Row>)? = null,
        /** 重置后的显示集合；null = 全显示。OSD/长按菜单用它回默认组合。 */
        val onResetShown: (() -> List<String>)? = null,
        /** 点行回调；设置后替代显隐切换（自定义页用它做删除）。allowToggle=false 时才生效。 */
        val onRowClick: ((Row) -> Unit)? = null,
        /** 追加按钮（排在「重置」之后、「关闭」之前）。 */
        val extraActions: List<PopupAction> = emptyList(),
        val onToast: (String) -> Unit,
        val onDismiss: () -> Unit,
    )

    private const val ADJUST_MODE_HINT = "调整模式：上/下键移动，左/右键换一项，返回键退出"

    fun show(
        activity: android.app.Activity,
        options: Options,
        focusIndex: Int = 0,
    ) {
        class RowVh(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val tvLabel: TextView = itemView.findViewById(R.id.tv_label)
            val tvCheck: TextView = itemView.findViewById(R.id.tv_check)
            val adjustTextColor: Int = ThemeColor.resolve(itemView.context, R.attr.blblAccent, R.color.blbl_purple)
        }

        class RowAdapter(
            private val rows: MutableList<Row>,
            private val shownKeys: MutableSet<String>,
            private val options: Options,
            private val recyclerProvider: () -> RecyclerView?,
        ) : RecyclerView.Adapter<RowVh>() {
            var adjustMode: Boolean = false
                private set
            private var normalTextColor: Int = -1

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RowVh {
                val view = LayoutInflater.from(parent.context).inflate(R.layout.item_popup_choice, parent, false)
                return RowVh(view)
            }

            override fun onBindViewHolder(holder: RowVh, position: Int) {
                val row = rows.getOrNull(position) ?: return
                if (normalTextColor == -1) normalTextColor = holder.tvLabel.currentTextColor
                val shown = !options.allowToggle || row.key in shownKeys
                val restricted = options.allowToggle && !adjustMode &&
                    ((shown && !canHideShownRow(shownKeys.size, options.minShown)) ||
                        (!shown && !canShowHiddenRow(shownKeys.size, options.maxShown)))
                holder.tvLabel.alpha = if (restricted) 0.4f else 1f
                holder.tvCheck.alpha = if (restricted) 0.4f else 1f
                holder.tvLabel.text = if (shown) row.label else "${row.label}（已隐藏）"
                holder.tvLabel.setTextColor(if (adjustMode) holder.adjustTextColor else normalTextColor)
                holder.tvCheck.visibility = if (shown) View.VISIBLE else View.GONE
                holder.itemView.setOnClickListener {
                    if (adjustMode) {
                        options.onToast(ADJUST_MODE_HINT)
                    } else if (options.allowToggle) {
                        toggleVisibilityAt(holder.bindingAdapterPosition)
                    } else {
                        options.onRowClick?.invoke(row)
                    }
                }
                holder.itemView.setOnLongClickListener {
                    if (options.allowToggle) toggleAdjustMode()
                    true
                }
                holder.itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    if (!adjustMode) {
                        // 浏览态：吞掉左/右键，焦点留在列表内（蓝本同款）。
                        keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    } else {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                moveRowAt(holder.bindingAdapterPosition, -1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                moveRowAt(holder.bindingAdapterPosition, 1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                focusSiblingRow(holder.bindingAdapterPosition, -1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                focusSiblingRow(holder.bindingAdapterPosition, 1)
                                true
                            }
                            else -> false
                        }
                    }
                }
            }

            override fun getItemCount(): Int = rows.size

            fun toggleAdjustMode() {
                adjustMode = !adjustMode
                notifyItemRangeChanged(0, itemCount)
                if (adjustMode) options.onToast(ADJUST_MODE_HINT)
            }

            fun exitAdjustMode() {
                if (!adjustMode) return
                adjustMode = false
                notifyItemRangeChanged(0, itemCount)
            }

            fun resetToDefault(
                nextRows: List<Row>,
                nextShownKeys: Set<String>,
            ) {
                rows.clear()
                rows.addAll(nextRows)
                if (options.allowToggle) {
                    shownKeys.clear()
                    shownKeys.addAll(nextShownKeys)
                }
                notifyItemRangeChanged(0, itemCount)
            }

            private fun toggleVisibilityAt(position: Int) {
                val row = rows.getOrNull(position) ?: return
                val key = row.key
                if (key in shownKeys) {
                    if (!canHideShownRow(shownKeys.size, options.minShown)) {
                        options.onToast("至少保留一个显示中的行")
                        return
                    }
                    shownKeys.remove(key)
                } else {
                    if (!canShowHiddenRow(shownKeys.size, options.maxShown)) {
                        options.onToast("最多选择${options.maxShown}项")
                        return
                    }
                    shownKeys.add(key)
                }
                notifyItemRangeChanged(0, itemCount)
                options.onSaveShown(orderedShownKeys(rows.map { it.key }, shownKeys))
            }

            private fun moveRowAt(
                position: Int,
                delta: Int,
            ) {
                val target = position + delta
                if (position !in rows.indices || target !in rows.indices) {
                    options.onToast(if (delta < 0) "已经在最前" else "已经在最后")
                    return
                }
                rows.add(target, rows.removeAt(position))
                notifyItemMoved(position, target)
                options.onSaveOrder(rows.map { it.key })
            }

            private fun focusSiblingRow(
                position: Int,
                delta: Int,
            ) {
                val target = position + delta
                if (target !in rows.indices) return
                val recycler = recyclerProvider() ?: return
                recycler.requestFocusAdapterPositionReliable(
                    position = target,
                    smoothScroll = false,
                    isAlive = { recycler.isAttachedToWindow },
                    onFocused = {},
                )
            }
        }

        var adapterRef: RowAdapter? = null
        var recyclerRef: RecyclerView? = null

        val actions = buildList {
            if (options.onReset != null) {
                add(
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "重置",
                        dismissOnClick = false,
                    ) {
                        val nextRows = options.onReset.invoke()
                        val nextShown = options.onResetShown?.invoke() ?: nextRows.map { it.key }
                        adapterRef?.resetToDefault(nextRows, nextShown.toSet())
                        options.onToast("已恢复默认顺序")
                    },
                )
            }
            addAll(options.extraActions)
            add(PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"))
        }

        AppPopup.custom(
            context = activity,
            title = options.title,
            cancelable = true,
            actions = actions,
            preferredActionRole = PopupActionRole.NEGATIVE,
            autoFocus = true,
            onModalAttached = { modalRoot ->
                recyclerRef?.let { recycler ->
                    AppPopup.applyManagedListLayout(
                        modalRoot = modalRoot,
                        recycler = recycler,
                        itemCount = adapterRef?.itemCount ?: 0,
                        focusIndex = focusIndex,
                    )
                }
            },
            onDismiss = options.onDismiss,
            onBackPressed = {
                val adapter = adapterRef
                if (adapter != null && adapter.adjustMode) {
                    adapter.exitAdjustMode()
                    true
                } else {
                    false
                }
            },
        ) { dialogContext ->
            val rows = options.rows.toMutableList()
            val shownKeys: MutableSet<String> =
                when {
                    !options.allowToggle -> HashSet()
                    options.initialShown.isEmpty() && options.allShownWhenEmpty -> rows.mapTo(HashSet()) { it.key }
                    else -> options.initialShown.toMutableSet()
                }

            val recycler =
                LayoutInflater.from(dialogContext).inflate(R.layout.view_popup_choice_list, null, false) as RecyclerView
            recycler.layoutManager = LinearLayoutManager(dialogContext)
            recycler.itemAnimator = null
            recyclerRef = recycler
            val adapter =
                RowAdapter(
                    rows = rows,
                    shownKeys = shownKeys,
                    options = options,
                    recyclerProvider = { recyclerRef },
                )
            adapterRef = adapter
            recycler.adapter = adapter

            recycler.post {
                val holder = recycler.findViewHolderForAdapterPosition(focusIndex)
                (holder?.itemView ?: recycler.getChildAt(0))?.requestFocus()
            }
            recycler
        }
    }
}
