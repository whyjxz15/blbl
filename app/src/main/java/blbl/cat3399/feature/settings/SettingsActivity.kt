package blbl.cat3399.feature.settings

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.core.io.DocumentPickerContract
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.ui.BaseActivity
import blbl.cat3399.core.ui.FocusTreeUtils
import blbl.cat3399.core.ui.cloneInUserScale
import blbl.cat3399.core.ui.Immersive
import blbl.cat3399.core.ui.popup.PopupHost
import blbl.cat3399.databinding.ActivitySettingsBinding

class SettingsActivity : BaseActivity() {
    private lateinit var binding: ActivitySettingsBinding
    private val state = SettingsState()
    private lateinit var leftAdapter: SettingsLeftAdapter
    private lateinit var rightAdapter: SettingsEntryAdapter
    private lateinit var renderer: SettingsRenderer
    private lateinit var interactionHandler: SettingsInteractionHandler
    private val focusKeyState = SettingsFocusKeyState()

    private val gaiaVgateLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (!this::interactionHandler.isInitialized) return@registerForActivityResult
            interactionHandler.onGaiaVgateResult(result)
        }

    private val exportDocumentLauncher =
        registerForActivityResult(DocumentPickerContract()) { result ->
            if (!this::interactionHandler.isInitialized) return@registerForActivityResult
            interactionHandler.onExportDocumentSelected(result)
        }

    private val importConfigLauncher =
        registerForActivityResult(DocumentPickerContract()) { result ->
            if (!this::interactionHandler.isInitialized) return@registerForActivityResult
            interactionHandler.onImportConfigSelected(result)
        }

    private val sections =
        listOf(
            "通用设置",
            "页面设置",
            "播放设置",
            "弹幕设置",
            "其他设置",
            "设备信息",
            "关于应用",
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater.cloneInUserScale(this))
        setContentView(binding.root)
        Immersive.apply(this, BiliClient.prefs.fullscreenEnabled)

        interactionHandler =
            SettingsInteractionHandler(
                activity = this,
                state = state,
                gaiaVgateLauncher = gaiaVgateLauncher,
                exportDocumentLauncher = exportDocumentLauncher,
                importConfigLauncher = importConfigLauncher,
            )

        binding.btnBack.setOnClickListener { finish() }

        leftAdapter = SettingsLeftAdapter { index -> renderer.showSection(index, keepScroll = false) }
        binding.recyclerLeft.layoutManager = LinearLayoutManager(this)
        binding.recyclerLeft.itemAnimator = null
        binding.recyclerLeft.adapter = leftAdapter
        leftAdapter.submit(sections, selected = 0)
        installResponsiveSidebar()

        binding.recyclerRight.layoutManager = LinearLayoutManager(this)
        binding.recyclerRight.itemAnimator = null
        rightAdapter = SettingsEntryAdapter { entry -> interactionHandler.onEntryClicked(entry) }
        binding.recyclerRight.adapter = rightAdapter

        renderer =
            SettingsRenderer(
                activity = this,
                binding = binding,
                state = state,
                sections = sections,
                leftAdapter = leftAdapter,
                rightAdapter = rightAdapter,
                onSectionShown = { sectionName -> interactionHandler.onSectionShown(sectionName) },
            )
        interactionHandler.renderer = renderer

        renderer.installFocusListener()
        renderer.showSection(0)
    }

    private fun installResponsiveSidebar() {
        // Measure the actual section labels using the same themed/scaled TextView as the rows.
        // Include row padding, card stroke and margins; allow for the focus animation's 1.04 scale.
        val sample = blbl.cat3399.databinding.ItemSettingsLeftBinding.inflate(
            layoutInflater.cloneInUserScale(this), binding.recyclerLeft, false,
        )
        val title = sample.tvTitle
        val longest = sections.maxOfOrNull { title.paint.measureText(it) } ?: 0f
        val card = sample.root
        val margins = card.layoutParams as android.view.ViewGroup.MarginLayoutParams
        val contentWidth = longest + title.paddingLeft + title.paddingRight + 2 * card.strokeWidth
        val minWidth = kotlin.math.ceil(contentWidth * 1.04f + margins.leftMargin + margins.rightMargin).toInt()
        val preferredMax = (252f * title.resources.displayMetrics.density + 0.5f).toInt()
        binding.root.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val available = right - left
            if (available <= 0) return@addOnLayoutChangeListener
            val desired = maxOf(minWidth, minOf(preferredMax, available / 4))
            val params = binding.recyclerLeft.layoutParams
            if (params.width != desired) {
                params.width = desired
                binding.recyclerLeft.layoutParams = params
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderer.ensureInitialFocus()
    }

    override fun onDestroy() {
        renderer.uninstallFocusListener()
        if (this::interactionHandler.isInitialized) interactionHandler.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Immersive.apply(this, BiliClient.prefs.fullscreenEnabled)
        if (hasFocus) renderer.restorePendingFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!this::renderer.isInitialized || !this::binding.isInitialized) return super.dispatchKeyEvent(event)

        val popupHost = PopupHost.peek(this)
        if (popupHost != null && popupHost.consumeBackLikeKeyEventIfNeeded(event)) {
            return true
        }

        val keyCode = event.keyCode
        if (handleExplicitFocusKey(event)) return true
        if (isBackLikeKey(keyCode)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val focused = currentFocus
                val focusInContent = focused != null && FocusTreeUtils.isDescendantOf(focused, binding.recyclerRight)
                if (focusInContent) {
                    renderer.focusActiveSectionTab()
                } else {
                    finish()
                }
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN && currentFocus == null && renderer.isNavKey(keyCode)) {
            renderer.ensureInitialFocus()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleExplicitFocusKey(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val isDpadDirection =
            keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (!isDpadDirection) return false

        return when (event.action) {
            KeyEvent.ACTION_DOWN ->
                focusKeyState.onDown(keyCode, event.repeatCount) {
                    if (event.isCanceled) return@onDown false
                    handleFocusKeyDown(keyCode)
                }

            KeyEvent.ACTION_UP -> focusKeyState.onUp(keyCode)
            else -> false
        }
    }

    private fun handleFocusKeyDown(keyCode: Int): Boolean {
        val focused = currentFocus ?: return false
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && focused == binding.btnBack) {
            return renderer.focusLastSectionTab()
        }

        if (FocusTreeUtils.isDescendantOf(focused, binding.recyclerLeft)) {
            val leftPosition = focusedAdapterPosition(binding.recyclerLeft, focused)
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    when (leftPosition) {
                        RecyclerView.NO_POSITION -> true
                        0 -> binding.btnBack.requestFocus()
                        else -> false
                    }
                }

                KeyEvent.KEYCODE_DPAD_DOWN ->
                    shouldStopSettingsVerticalFocus(
                        position = leftPosition,
                        itemCount = leftAdapter.itemCount,
                        direction = SettingsVerticalDirection.Down,
                    )

                KeyEvent.KEYCODE_DPAD_RIGHT -> renderer.focusActiveSectionContent()
                else -> false
            }
        }

        if (FocusTreeUtils.isDescendantOf(focused, binding.recyclerRight)) {
            val rightPosition = focusedAdapterPosition(binding.recyclerRight, focused)
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP ->
                    shouldStopSettingsVerticalFocus(
                        position = rightPosition,
                        itemCount = rightAdapter.itemCount,
                        direction = SettingsVerticalDirection.Up,
                    )

                KeyEvent.KEYCODE_DPAD_DOWN ->
                    shouldStopSettingsVerticalFocus(
                        position = rightPosition,
                        itemCount = rightAdapter.itemCount,
                        direction = SettingsVerticalDirection.Down,
                    )

                KeyEvent.KEYCODE_DPAD_LEFT -> renderer.focusActiveSectionTab()
                else -> false
            }
        }

        return false
    }

    private fun focusedAdapterPosition(recyclerView: RecyclerView, focused: View): Int {
        return recyclerView.findContainingViewHolder(focused)?.bindingAdapterPosition
            ?: RecyclerView.NO_POSITION
    }

    private fun isBackLikeKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_BACK ||
            keyCode == KeyEvent.KEYCODE_ESCAPE ||
            keyCode == KeyEvent.KEYCODE_BUTTON_B
    }
}
