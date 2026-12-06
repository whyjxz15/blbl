package blbl.cat3399.feature.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import blbl.cat3399.R
import blbl.cat3399.BuildConfig
import blbl.cat3399.core.api.BangumiApi
import blbl.cat3399.core.api.BlacklistCache
import blbl.cat3399.core.api.SponsorBlockApi
import blbl.cat3399.core.api.SponsorBlockCategories
import blbl.cat3399.core.io.DocumentExporter
import blbl.cat3399.core.io.DocumentPickerContract
import blbl.cat3399.core.log.AppLog
import blbl.cat3399.core.log.LogExporter
import blbl.cat3399.core.model.Zone
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.core.net.LanShareServer
import blbl.cat3399.core.prefs.AppConfigBackup
import blbl.cat3399.core.history.PlaybackHistoryMode
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.core.prefs.CustomPageConfig
import blbl.cat3399.core.prefs.CustomPageTabConfig
import blbl.cat3399.core.prefs.PlayerCustomShortcut
import blbl.cat3399.core.prefs.PlayerCustomShortcutAction
import blbl.cat3399.core.prefs.PlayerCustomShortcutTrigger
import blbl.cat3399.core.prefs.PlayerPlaybackModes
import blbl.cat3399.core.prefs.PlayerHoldSpeedModes
import blbl.cat3399.core.prefs.SponsorBlockActionMode
import blbl.cat3399.core.prefs.VideoFillMode
import blbl.cat3399.core.prefs.PlayerCustomShortcutsStore
import blbl.cat3399.core.ui.AppToast
import blbl.cat3399.core.ui.Immersive
import blbl.cat3399.core.ui.QrCodeUtil
import blbl.cat3399.core.ui.ThemeColor
import blbl.cat3399.core.ui.UiScale
import blbl.cat3399.core.ui.VideoCardGridLimits
import blbl.cat3399.core.ui.requestFocusAdapterPositionReliable
import blbl.cat3399.core.ui.popup.AppPopup
import blbl.cat3399.core.ui.popup.PopupAction
import blbl.cat3399.core.ui.popup.PopupHandle
import blbl.cat3399.core.ui.popup.PopupActionRole
import blbl.cat3399.core.update.ApkUpdateFlow
import blbl.cat3399.core.update.ApkUpdater
import blbl.cat3399.feature.player.engine.IjkPlayerPlugin
import blbl.cat3399.feature.player.engine.IjkPlayerPluginUi
import blbl.cat3399.feature.player.AudioBalanceLevel
import blbl.cat3399.feature.player.PlaybackSettingChoices
import blbl.cat3399.feature.player.PlayerCustomShortcutCatalog
import blbl.cat3399.feature.risk.GaiaVgateActivity
import blbl.cat3399.feature.category.CategoryZones
import blbl.cat3399.feature.custom.CustomPageSearchSourceKind
import blbl.cat3399.feature.custom.CustomPageTabRegistry
import blbl.cat3399.feature.home.HomeTabs
import blbl.cat3399.feature.live.LiveFragment
import blbl.cat3399.feature.my.MyTabs
import blbl.cat3399.ui.MainRootNavRegistry
import blbl.cat3399.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import org.json.JSONObject

class SettingsInteractionHandler(
    private val activity: SettingsActivity,
    private val state: SettingsState,
    private val gaiaVgateLauncher: ActivityResultLauncher<Intent>,
    private val exportDocumentLauncher: ActivityResultLauncher<DocumentPickerContract.Request>,
    private val importConfigLauncher: ActivityResultLauncher<DocumentPickerContract.Request>,
) {
    lateinit var renderer: SettingsRenderer

    private data class PreparedLogsExport(
        val fileName: String,
        val nowMs: Long,
    )

    private data class PendingDocumentExport(
        val logTag: String,
        val onUriSelected: (Uri) -> Unit,
    )

    private var testUpdateJob: Job? = null
    private var testUpdateCheckJob: Job? = null
    private var exportLogsJob: Job? = null
    private var clearCacheJob: Job? = null
    private var cacheSizeJob: Job? = null
    private var configTransferJob: Job? = null
    private var pendingDocumentExport: PendingDocumentExport? = null
    private var lanShareJob: Job? = null
    private var lanShareServer: LanShareServer? = null
    private var lanSharePopup: PopupHandle? = null

    fun onSectionShown(sectionName: String) {
        when (sectionName) {
            "通用设置" -> updateCacheSize(force = false)
            "关于应用" -> ensureTestUpdateChecked(force = false, refreshUi = false)
        }
    }

    fun onGaiaVgateResult(result: ActivityResult) {
        if (result.resultCode != Activity.RESULT_OK) return
        val token =
            result.data?.getStringExtra(GaiaVgateActivity.EXTRA_GAIA_VTOKEN)?.trim()?.takeIf { it.isNotBlank() }
                ?: return
        upsertGaiaVtokenCookie(token)
        val prefs = BiliClient.prefs
        prefs.gaiaVgateVVoucher = null
        prefs.gaiaVgateVVoucherSavedAtMs = -1L
        AppToast.show(activity, "验证成功，已写入风控票据")
        renderer.refreshSection(SettingId.GaiaVgate)
    }

    fun onExportDocumentSelected(result: DocumentPickerContract.Result) {
        val export = pendingDocumentExport
        pendingDocumentExport = null
        when (result) {
            DocumentPickerContract.Result.Cancelled -> AppLog.i("Settings", "${export?.logTag ?: "document"} export picker cancelled")
            DocumentPickerContract.Result.MissingUri -> {
                AppLog.w("Settings", "${export?.logTag ?: "document"} export picker returned OK without a single file URI")
                AppToast.showLong(activity, "导出失败：文件选择器未返回保存位置，请重试")
            }
            is DocumentPickerContract.Result.Failed -> {
                AppLog.w("Settings", "${export?.logTag ?: "document"} export picker failed resultCode=${result.resultCode}")
                AppToast.showLong(activity, "导出失败：文件选择器返回异常，请重试")
            }
            is DocumentPickerContract.Result.Selected -> {
                if (export == null) {
                    AppLog.w("Settings", "export picker returned a URI without a pending export")
                    AppToast.showLong(activity, "导出任务已失效，请重新导出")
                    return
                }
                AppLog.i("Settings", "${export.logTag} export selected scheme=${result.uri.scheme} authority=${result.uri.authority}")
                export.onUriSelected(result.uri)
            }
        }
    }

    fun onImportConfigSelected(result: DocumentPickerContract.Result) {
        when (result) {
            DocumentPickerContract.Result.Cancelled -> AppLog.i("Settings", "import config picker cancelled")
            DocumentPickerContract.Result.MissingUri -> {
                AppLog.w("Settings", "import config picker returned OK without a single file URI")
                AppToast.showLong(activity, "文件选择器未返回配置文件，请重新选择")
            }
            is DocumentPickerContract.Result.Failed -> {
                AppLog.w("Settings", "import config picker failed resultCode=${result.resultCode}")
                AppToast.showLong(activity, "文件选择器返回异常，请重新选择")
            }
            is DocumentPickerContract.Result.Selected -> {
                AppLog.i("Settings", "import config selected scheme=${result.uri.scheme} authority=${result.uri.authority}")
                importConfigFromUri(result.uri)
            }
        }
    }

    private fun exportLogsToUri(
        uri: Uri,
        prepared: PreparedLogsExport,
    ) {
        exportLogsJob?.cancel()
        exportLogsJob =
            launchIoJob(
                startToast = "正在导出日志…",
                failureLogMessage = "export logs failed",
                failureToastPrefix = "导出失败",
                work = {
                    LogExporter.exportToUri(
                        context = activity,
                        uri = uri,
                        nowMs = prepared.nowMs,
                        fileNameOverride = prepared.fileName,
                        extras = ::buildLogExportExtras,
                    )
                },
            ) { result ->
                showFileResultPopup(title = "导出成功", fileName = result.fileName, includedFiles = result.includedFiles)
            }
    }

    private fun exportLogsToLocalFile(prepared: PreparedLogsExport) {
        exportLogsJob?.cancel()
        exportLogsJob =
            launchIoJob(
                startToast = "正在导出日志到本地…",
                failureLogMessage = "export logs (local) failed",
                failureToastPrefix = "导出失败",
                work = {
                    try {
                        LogExporter.exportToDownloads(
                            context = activity,
                            nowMs = prepared.nowMs,
                            fileNameOverride = prepared.fileName,
                            extras = ::buildLogExportExtras,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        AppLog.w("Settings", "export logs to public Downloads failed; fallback to app dir", t)
                        LogExporter.exportToLocalFile(
                            context = activity,
                            nowMs = prepared.nowMs,
                            fileNameOverride = prepared.fileName,
                            extras = ::buildLogExportExtras,
                        )
                    }
                },
            ) { result ->
                showFileResultPopup(title = "已导出到本地", fileName = result.fileName, path = result.file.absolutePath, includedFiles = result.includedFiles)
            }
    }

    private fun showConfigTransferDialog() {
        AppPopup.custom(
            context = activity,
            title = "导入/导出配置",
            cancelable = true,
            actions =
                listOf(
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "导出配置",
                    ) {
                        startConfigExport(AppConfigBackup.ExportMode.CONFIG_ONLY)
                    },
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "导出配置与登录状态",
                    ) {
                        startConfigExport(AppConfigBackup.ExportMode.CONFIG_WITH_CREDENTIALS)
                    },
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                    PopupAction(
                        role = PopupActionRole.POSITIVE,
                        text = "导入配置",
                    ) {
                        startImportConfig()
                    },
                ),
            preferredActionRole = PopupActionRole.POSITIVE,
            autoFocus = true,
        ) { dialogContext ->
            val tv =
                LayoutInflater.from(dialogContext)
                    .inflate(R.layout.view_popup_message, null, false) as TextView
            tv.text = "可导出当前配置，也可选包含已保存帐号和登录状态；导入时会按文件内容整包覆盖。"
            tv
        }
    }

    private fun startConfigExport(mode: AppConfigBackup.ExportMode) {
        if (!ensureConfigTransferIdle()) return
        val prepared = prepareConfigExport(mode)
        launchDocumentExport(
            request = DocumentPickerContract.Request.Create(mimeType = AppConfigBackup.JSON_MIME, fileName = prepared.fileName),
            onUriSelected = { uri -> exportConfigToUri(uri = uri, prepared = prepared) },
            onFallbackToLocal = { exportConfigToLocalFile(prepared) },
            logTag = "config",
        )
    }

    private fun exportConfigToUri(
        uri: Uri,
        prepared: AppConfigBackup.PreparedExport,
    ) {
        configTransferJob =
            launchIoJob(
                startToast = exportStartToast(prepared.mode),
                failureLogMessage = "export config failed",
                failureToastPrefix = "导出失败",
                work = {
                    DocumentExporter.exportToUri(
                        context = activity,
                        uri = uri,
                        fileName = prepared.fileName,
                    ) { out ->
                        out.write(prepared.jsonText.toByteArray(Charsets.UTF_8))
                    }
                },
            ) { result ->
                showFileResultPopup(title = "导出成功", fileName = result.fileName)
            }
    }

    private fun exportConfigToLocalFile(prepared: AppConfigBackup.PreparedExport) {
        configTransferJob =
            launchIoJob(
                startToast = "${exportStartToast(prepared.mode)}到本地…",
                failureLogMessage = "export config (local) failed",
                failureToastPrefix = "导出失败",
                work = {
                    DocumentExporter.exportToLocalFile(
                        context = activity,
                        fileName = prepared.fileName,
                        subDir = "exports",
                    ) { out ->
                        out.write(prepared.jsonText.toByteArray(Charsets.UTF_8))
                    }
                },
            ) { result ->
                showFileResultPopup(title = "已导出到本地", fileName = result.fileName, path = result.file.absolutePath)
            }
    }

    private fun startImportConfig() {
        if (!ensureConfigTransferIdle()) return
        for (action in DocumentPickerContract.OpenAction.entries) {
            try {
                importConfigLauncher.launch(
                    DocumentPickerContract.Request.Open(action, listOf(AppConfigBackup.JSON_MIME, "text/plain", "application/octet-stream")),
                )
                AppLog.i("Settings", "import config picker launched action=${action.intentAction}")
                return
            } catch (e: ActivityNotFoundException) {
                AppLog.w("Settings", "import config picker unavailable action=${action.intentAction}", e)
            } catch (t: Throwable) {
                AppLog.w("Settings", "open import config picker failed action=${action.intentAction}", t)
                AppToast.showLong(activity, "打开导入文件失败")
                return
            }
        }
        AppPopup.message(
            context = activity,
            title = "未找到文件选择器",
            message = "请安装支持文件选择的文件管理器（如 Material Files），然后返回此处重新导入配置。",
            positiveText = "关闭",
        )
    }

    private fun importConfigFromUri(uri: Uri) {
        if (!ensureConfigTransferIdle()) return
        configTransferJob =
            launchIoJob(
                startToast = "正在读取配置…",
                failureLogMessage = "import config read failed",
                failureToastPrefix = "读取配置失败",
                work = {
                    activity.contentResolver.openInputStream(uri)?.use(AppConfigBackup::read)
                        ?: error("无法读取配置文件")
                },
            ) { parsed ->
                showImportConfigConfirmDialog(parsed)
            }
    }

    private fun showImportConfigConfirmDialog(parsed: AppConfigBackup.ParsedBackup) {
        val message =
            if (parsed.includesCredentials) {
                "该文件包含登录状态部分。\n导入后将覆盖当前配置、已保存帐号和登录状态，并重启应用。"
            } else {
                "该文件仅包含配置部分。\n导入后只覆盖当前配置，保留当前登录状态，并重启应用。"
            }
        AppPopup.confirm(
            context = activity,
            title = "导入配置",
            message = message,
            positiveText = "导入",
            negativeText = "取消",
            cancelable = true,
            onPositive = {
                applyImportedConfig(parsed)
            },
        )
    }

    private fun applyImportedConfig(parsed: AppConfigBackup.ParsedBackup) {
        if (!ensureConfigTransferIdle()) return
        configTransferJob =
            launchIoJob(
                startToast = if (parsed.includesCredentials) "正在导入配置与登录状态…" else "正在导入配置…",
                failureLogMessage = "apply config failed",
                failureToastPrefix = "导入失败",
                work = {
                    AppConfigBackup.apply(
                        parsed,
                        prefs = BiliClient.prefs,
                        cookies = BiliClient.cookies,
                        accounts = BiliClient.accounts,
                    )
                },
            ) {
                evictNetworkConnections()
                AppToast.showLong(activity, if (parsed.includesCredentials) "已导入配置与登录状态，正在重启…" else "已导入配置，正在重启…")
                restartToMain()
            }
    }

    private fun prepareConfigExport(mode: AppConfigBackup.ExportMode): AppConfigBackup.PreparedExport {
        return AppConfigBackup.prepareExport(
            prefs = BiliClient.prefs,
            cookies = BiliClient.cookies,
            accounts = BiliClient.accounts,
            mode = mode,
        )
    }

    private fun exportStartToast(mode: AppConfigBackup.ExportMode): String {
        return if (mode == AppConfigBackup.ExportMode.CONFIG_WITH_CREDENTIALS) {
            "正在导出配置与登录状态…"
        } else {
            "正在导出配置…"
        }
    }

    private fun showLanConfigTransferDialog() {
        AppPopup.custom(
            context = activity,
            title = "局域网导入/导出配置",
            cancelable = true,
            actions =
                listOf(
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "导出配置",
                    ) {
                        startLanConfigExport(AppConfigBackup.ExportMode.CONFIG_ONLY)
                    },
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "导出配置与登录状态",
                    ) {
                        startLanConfigExport(AppConfigBackup.ExportMode.CONFIG_WITH_CREDENTIALS)
                    },
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                    PopupAction(
                        role = PopupActionRole.POSITIVE,
                        text = "导入配置",
                    ) {
                        startLanImportConfig()
                    },
                ),
            preferredActionRole = PopupActionRole.POSITIVE,
            autoFocus = true,
        ) { dialogContext ->
            val tv =
                LayoutInflater.from(dialogContext)
                    .inflate(R.layout.view_popup_message, null, false) as TextView
            tv.text = "手机或电脑和电视连同一个 WiFi，扫码或在浏览器打开显示的地址：导出时下载配置文件，导入时上传配置文件。导入时会按文件内容整包覆盖。"
            tv
        }
    }

    private fun startLanConfigExport(mode: AppConfigBackup.ExportMode) {
        if (!ensureConfigTransferIdle()) return
        stopLanShareServer()
        configTransferJob =
            launchIoJob(
                startToast = exportStartToast(mode),
                failureLogMessage = "prepare lan config export failed",
                failureToastPrefix = "导出失败",
                work = { prepareConfigExport(mode) },
            ) { prepared ->
                val server =
                    LanShareServer(
                        download =
                            LanShareServer.DownloadResource.ofBytes(
                                bytes = prepared.jsonText.toByteArray(Charsets.UTF_8),
                                fileName = prepared.fileName,
                                contentType = "application/json",
                            ),
                    )
                val urls = server.start()
                if (urls.isEmpty()) {
                    AppLog.w("Settings", "lan share config export start failed")
                    AppToast.showLong(activity, "启动局域网服务失败：设备没有可用网络")
                    return@launchIoJob
                }
                lanShareServer = server
                val withCredentials = mode == AppConfigBackup.ExportMode.CONFIG_WITH_CREDENTIALS
                showLanShareDialog(
                    urls = urls,
                    title = if (withCredentials) "局域网导出配置与登录状态" else "局域网导出配置",
                    hint =
                        "手机/电脑连接同一WiFi，扫码或访问上方地址即可下载配置文件。" +
                            (if (withCredentials) "文件包含登录状态，请妥善保管。" else "") +
                            "关闭此窗口后服务停止。",
                )
            }
    }

    private fun startLanImportConfig() {
        if (!ensureConfigTransferIdle()) return
        stopLanShareServer()
        val server =
            LanShareServer(
                upload =
                    LanShareServer.UploadResource(
                        label = "配置",
                        accept = { body -> handleLanImportUpload(body) },
                    ),
            )
        val urls = server.start()
        if (urls.isEmpty()) {
            AppLog.w("Settings", "lan share config import start failed")
            AppToast.showLong(activity, "启动局域网服务失败：设备没有可用网络")
            return
        }
        lanShareServer = server
        showLanShareDialog(
            urls = urls,
            title = "局域网导入配置",
            hint =
                "手机/电脑连接同一WiFi，扫码或访问上方地址，选择 blbl 配置文件上传。" +
                    "电视端确认后生效并重启。关闭此窗口后服务停止。",
        )
    }

    /** Runs on the share server worker thread: parse and validate the uploaded bytes. */
    private fun handleLanImportUpload(body: ByteArray): LanShareServer.UploadResponse {
        val text = body.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val parsed =
            try {
                AppConfigBackup.parse(text)
            } catch (e: Exception) {
                AppLog.w("Settings", "lan import config rejected", e)
                return LanShareServer.UploadResponse.Rejected(e.message ?: "解析失败")
            }
        activity.runOnUiThread {
            lanSharePopup?.dismiss()
            lanSharePopup = null
            showImportConfigConfirmDialog(parsed)
        }
        return LanShareServer.UploadResponse.Accepted("上传成功，请在电视上确认")
    }

    private fun showLanShareLogsDialog() {
        if (lanShareJob?.isActive == true) {
            AppToast.show(activity, "正在打包…")
            return
        }
        stopLanShareServer()
        lanShareJob =
            launchIoJob(
                startToast = "正在打包日志…",
                failureLogMessage = "lan share logs failed",
                failureToastPrefix = "局域网导出失败",
                work = {
                    LogExporter.exportToLocalFile(
                        context = activity,
                        nowMs = System.currentTimeMillis(),
                        extras = ::buildLogExportExtras,
                    )
                },
            ) { export ->
                val server =
                    LanShareServer(
                        download =
                            LanShareServer.DownloadResource.ofFile(
                                file = export.file,
                                fileName = export.fileName,
                                contentType = "application/zip",
                            ),
                    )
                val urls = server.start()
                if (urls.isEmpty()) {
                    AppLog.w("Settings", "lan share start failed")
                    AppToast.showLong(activity, "启动局域网服务失败：设备没有可用网络")
                    return@launchIoJob
                }
                lanShareServer = server
                showLanShareDialog(
                    urls = urls,
                    title = "局域网导出日志",
                    hint =
                        "手机/电脑连接同一WiFi，扫码或访问上方地址即可下载日志（${SettingsText.formatBytes(export.file.length())}）。" +
                            "关闭此窗口后服务停止。",
                )
            }
    }

    /** 设置页关闭时调用：停掉局域网分享服务，关掉还开着的分享弹窗。 */
    fun release() {
        lanSharePopup?.dismiss()
        lanSharePopup = null
        stopLanShareServer()
    }

    private fun stopLanShareServer() {
        lanShareServer?.stop()
        lanShareServer = null
    }

    private fun showLanShareDialog(urls: List<String>, title: String, hint: String) {
        lanSharePopup =
            AppPopup.custom(
                context = activity,
                title = title,
                cancelable = true,
                actions =
                    listOf(
                        PopupAction(role = PopupActionRole.NEGATIVE, text = "停止") { stopLanShareServer() },
                    ),
                preferredActionRole = PopupActionRole.NEGATIVE,
                onDismiss = {
                    lanSharePopup = null
                    stopLanShareServer()
                },
            ) { ctx ->
                val view = LayoutInflater.from(ctx).inflate(R.layout.view_popup_lan_share, null, false)
                val ivQr = view.findViewById<ImageView>(R.id.iv_qr)
                val tvUrl = view.findViewById<TextView>(R.id.tv_url)
                val tvHint = view.findViewById<TextView>(R.id.tv_hint)
                val sizePx = (220 * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                ivQr.setImageBitmap(QrCodeUtil.themed(ctx, urls.first(), sizePx))
                tvUrl.text = urls.joinToString("\n")
                tvHint.text = hint
                view
            }
    }

    private fun showResetDeviceFingerprintDialog(sectionIndex: Int, focusId: SettingId) {
        AppPopup.confirm(
            context = activity,
            title = "重置设备指纹",
            message = "播放被限速（持续卡顿、网速只有几十 KB）时可重置本机设备指纹，不影响登录状态和其它设置。确定重置吗？",
            positiveText = "确定重置",
            negativeText = "取消",
            cancelable = true,
            onPositive = {
                BiliClient.resetDeviceFingerprint()
                evictNetworkConnections()
                AppToast.show(activity, "设备指纹已重置，重新打开视频生效")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }

    private fun showFileResultPopup(
        title: String,
        fileName: String,
        path: String? = null,
        includedFiles: Int? = null,
    ) {
        val body = buildString {
            append("文件：").append(fileName)
            if (includedFiles != null) append("\n包含 ").append(includedFiles).append(" 个文件")
            if (path != null) append("\n路径：").append(path)
        }
        val copyLabel = if (path == null) "文件名" else "路径"

        AppPopup.custom(
            context = activity,
            title = title,
            cancelable = true,
            actions =
                listOf(
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "复制$copyLabel") {
                        copyToClipboard(label = copyLabel, text = path ?: fileName, toastText = "已复制$copyLabel")
                    },
                ),
            preferredActionRole = PopupActionRole.NEUTRAL,
            onRestoreFocus = renderer::restorePendingFocus,
            content = { dialogContext ->
                val tv =
                    android.view.LayoutInflater.from(dialogContext)
                        .inflate(blbl.cat3399.R.layout.view_popup_message, null, false) as TextView
                tv.text = body
                tv
            },
        )
    }

    private fun formatUploadTimestamp(nowMs: Long): String {
        val sdf = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
        return runCatching { sdf.format(Date(nowMs)) }.getOrNull()?.takeIf { it.isNotBlank() } ?: nowMs.toString()
    }

    private fun buildUploadMetaJson(
        nowMs: Long,
        deviceUuid: String,
    ): String {
        val tzId = runCatching { java.util.TimeZone.getDefault().id }.getOrNull().orEmpty()
        val locale = runCatching { Locale.getDefault() }.getOrNull()
        val localeTag = runCatching { locale?.toLanguageTag() }.getOrNull().orEmpty()
        val prefs = BiliClient.prefs

        val json =
            JSONObject()
                .put("schema", LogExporter.METADATA_SCHEMA)
                .put("device_uuid", deviceUuid)
                .put("export_at_ms", nowMs)
                .put("export_at", formatUploadTimestamp(nowMs))
                .put("time_zone", tzId)
                .put("locale", localeTag)
                .put(
                    "app",
                    JSONObject()
                        .put("package", BuildConfig.APPLICATION_ID)
                        .put("version_name", BuildConfig.VERSION_NAME)
                        .put("version_code", BuildConfig.VERSION_CODE)
                        .put("build_type", BuildConfig.BUILD_TYPE)
                        .put("debug", BuildConfig.DEBUG),
                )
                .put(
                    "device",
                    JSONObject()
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("model", Build.MODEL)
                        .put("sdk_int", Build.VERSION.SDK_INT)
                        .put("release", Build.VERSION.RELEASE)
                        .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                        .put("ram", SettingsText.ramText(activity))
                        .put("hardware_decoder", SettingsText.hardDecoderSupportText()),
                )
                .put(
                    "account",
                    JSONObject()
                        .put("is_logged_in", BiliClient.cookies.hasSessData()),
                )
                .put("screen", buildUploadScreenJson())
                .put("prefs_snapshot", prefs.exportDiagnosticsSnapshotJson())

        return json.toString(2)
    }

    private fun buildUploadScreenJson(): JSONObject {
        val res = activity.resources
        val dm = res.displayMetrics
        val cfg = res.configuration

        val orientation =
            when (cfg.orientation) {
                Configuration.ORIENTATION_PORTRAIT -> "portrait"
                Configuration.ORIENTATION_LANDSCAPE -> "landscape"
                else -> "undefined"
            }
        val nightMode =
            when (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
                Configuration.UI_MODE_NIGHT_YES -> "yes"
                Configuration.UI_MODE_NIGHT_NO -> "no"
                else -> "undefined"
            }

        val sysDm = android.content.res.Resources.getSystem().displayMetrics
        val scaledDensity = dm.density * cfg.fontScale
        val systemScaledDensity = sysDm.density * cfg.fontScale

        return JSONObject()
            .put("width_px", dm.widthPixels)
            .put("height_px", dm.heightPixels)
            .put("density", dm.density)
            .put("scaled_density", scaledDensity)
            .put("density_dpi", dm.densityDpi)
            .put("xdpi", dm.xdpi)
            .put("ydpi", dm.ydpi)
            .put("font_scale", cfg.fontScale)
            .put("screen_width_dp", cfg.screenWidthDp)
            .put("screen_height_dp", cfg.screenHeightDp)
            .put("smallest_screen_width_dp", cfg.smallestScreenWidthDp)
            .put("orientation", orientation)
            .put("night_mode", nightMode)
            .put(
                "system_display_scale",
                JSONObject()
                    .put("density", sysDm.density)
                    .put("scaled_density", systemScaledDensity)
                    .put("density_dpi", sysDm.densityDpi),
            )
    }

    private fun prepareLogsExport(nowMs: Long = System.currentTimeMillis()): PreparedLogsExport {
        return PreparedLogsExport(
            fileName = LogExporter.suggestExportFileName(nowMs = nowMs),
            nowMs = nowMs,
        )
    }

    private fun launchDocumentExport(
        request: DocumentPickerContract.Request.Create,
        onUriSelected: (Uri) -> Unit,
        onFallbackToLocal: () -> Unit,
        logTag: String,
    ) {
        pendingDocumentExport = PendingDocumentExport(logTag, onUriSelected)
        try {
            exportDocumentLauncher.launch(request)
            AppLog.i("Settings", "$logTag export picker launched action=${Intent.ACTION_CREATE_DOCUMENT} mimeType=${request.mimeType}")
        } catch (e: ActivityNotFoundException) {
            pendingDocumentExport = null
            AppLog.w("Settings", "CreateDocument not supported; fallback to local $logTag export", e)
            onFallbackToLocal()
        } catch (t: Throwable) {
            pendingDocumentExport = null
            AppLog.w("Settings", "open $logTag export picker failed; fallback to local export", t)
            onFallbackToLocal()
        }
    }

    private fun ensureConfigTransferIdle(): Boolean {
        if (configTransferJob?.isActive == true) {
            AppToast.show(activity, "正在处理配置…")
            return false
        }
        return true
    }

    private fun buildLogExportExtras(): List<LogExporter.ZipExtra> {
        val metaJson = buildUploadMetaJson(nowMs = System.currentTimeMillis(), deviceUuid = BiliClient.prefs.deviceUuid)
        return listOf(
            LogExporter.ZipExtra(
                path = "meta.json",
                bytes = metaJson.toByteArray(Charsets.UTF_8),
            ),
        )
    }

    private fun <T> launchIoJob(
        startToast: String,
        failureLogMessage: String,
        failureToastPrefix: String,
        work: suspend () -> T,
        onSuccess: (T) -> Unit,
    ): Job {
        return activity.lifecycleScope.launch {
            AppToast.show(activity, startToast)
            runCatching {
                withContext(Dispatchers.IO) { work() }
            }.onSuccess(onSuccess)
                .onFailure { t ->
                    // Ignore a cancelled screen, but report an inner export/snapshot timeout.
                    currentCoroutineContext().ensureActive()
                    AppLog.w("Settings", failureLogMessage, t)
                    AppToast.showLong(activity, "$failureToastPrefix：${throwableMessage(t)}")
                }
        }
    }

    private fun throwableMessage(t: Throwable): String {
        return t.message?.takeIf { it.isNotBlank() } ?: "未知错误"
    }

    fun onEntryClicked(entry: SettingEntry) {
        val prefs = BiliClient.prefs
        state.pendingRestoreRightId = entry.id
        when (entry.id) {
            SettingId.ImageQuality -> {
                val next =
                    when (prefs.imageQuality) {
                        "small" -> "medium"
                        "medium" -> "large"
                        else -> "small"
                    }
                prefs.imageQuality = next
                renderer.refreshSection(entry.id)
            }

            SettingId.ThemePreset -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_DEFAULT to "默认",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_DARK_PINK to "暗夜粉",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_AMBER to "琥珀黄",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_OLED_DARK to "OLED 纯黑",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_OCEAN_BLUE to "深海蓝",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_XMBL_BLUE to "xmbl4399/亮蓝色",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_NEON_PUNCH to "霓虹撞色",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_DEEP_CYAN to "苍青渐变",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_BLACK_GOLD to "黑金",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_TV_PINK to "小电视粉",
                        blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_TV_PINK_ILLUSTRATION to "经典",
                    )
                showChoiceDialog(
                    title = "主题",
                    items = options.map { it.second },
                    current = SettingsText.themePresetText(prefs.themePreset),
                ) { selected ->
                    val key =
                        options.firstOrNull { it.second == selected }?.first
                            ?: blbl.cat3399.core.prefs.AppPrefs.THEME_PRESET_DEFAULT

                    if (prefs.themePreset == key) {
                        return@showChoiceDialog
                    }

                    prefs.themePreset = key
                    restartToMain()
                }
            }

            SettingId.ApiSource -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.API_SOURCE_WEB to "Web",
                        blbl.cat3399.core.prefs.AppPrefs.API_SOURCE_APP to "App",
                    )
                showChoiceDialog(
                    title = "接口类别",
                    items = options.map { it.second },
                    current = SettingsText.apiSourceText(prefs.apiSource),
                ) { selected ->
                    val key = options.firstOrNull { it.second == selected }?.first
                        ?: blbl.cat3399.core.prefs.AppPrefs.API_SOURCE_WEB
                    if (key == blbl.cat3399.core.prefs.AppPrefs.API_SOURCE_APP &&
                        prefs.appAuthSession?.accessKey.isNullOrBlank()
                    ) {
                        AppToast.show(activity, "首次使用 App 接口需要重新登录")
                        return@showChoiceDialog
                    }
                    if (prefs.apiSource == key) {
                        return@showChoiceDialog
                    }
                    prefs.apiSource = key
                    evictNetworkConnections()
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.UserAgent -> showUserAgentDialog(state.currentSectionIndex, entry.id)
            SettingId.Ipv4OnlyEnabled -> {
                prefs.ipv4OnlyEnabled = !prefs.ipv4OnlyEnabled
                evictNetworkConnections()
                renderer.refreshSection(entry.id)
            }
            SettingId.ToastShowAppIcon -> {
                prefs.toastShowAppIcon = !prefs.toastShowAppIcon
                renderer.refreshSection(entry.id)
            }
            SettingId.GaiaVgate -> showGaiaVgateDialog(state.currentSectionIndex, entry.id)
            SettingId.ClearCache -> showClearCacheDialog(state.currentSectionIndex, entry.id)
            SettingId.ConfigTransfer -> showConfigTransferDialog()
            SettingId.LanConfigTransfer -> showLanConfigTransferDialog()
            SettingId.ResetDeviceFingerprint -> showResetDeviceFingerprintDialog(state.currentSectionIndex, entry.id)
            SettingId.LanShareLogs -> showLanShareLogsDialog()
            SettingId.ClearLogin -> showClearLoginDialog(state.currentSectionIndex, entry.id)
            SettingId.GlobalBlacklistEnabled -> {
                prefs.globalBlacklistEnabled = !prefs.globalBlacklistEnabled
                renderer.refreshSection(entry.id)
                if (prefs.globalBlacklistEnabled) {
                    AppToast.show(activity, "加载黑名单中…")
                    activity.lifecycleScope.launch {
                        BlacklistCache.refreshAndAwait()
                        AppToast.show(activity, "全站拉黑：开（已加载）")
                    }
                } else {
                    AppToast.show(activity, "全站拉黑：关")
                }
            }
            SettingId.ContentFilterEnabled -> {
                prefs.contentFilterEnabled = !prefs.contentFilterEnabled
                renderer.refreshSection(entry.id)
            }
            SettingId.ContentFilterKeywords -> {
                AppPopup.input(
                    context = activity,
                    title = "过滤·标题词",
                    initial = prefs.contentFilterKeywords,
                    hint = "每行一个关键词",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.contentFilterKeywords = text
                        renderer.refreshSection(entry.id)
                    },
                )
            }
            SettingId.ContentFilterRegex -> {
                AppPopup.input(
                    context = activity,
                    title = "过滤·正则",
                    initial = prefs.contentFilterRegex,
                    hint = "每行一条正则表达式",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.contentFilterRegex = text
                        renderer.refreshSection(entry.id)
                    },
                )
            }
            SettingId.ContentFilterMinPlayCount -> {
                AppPopup.input(
                    context = activity,
                    title = "过滤·最低播放",
                    initial = prefs.contentFilterMinPlayCount.takeIf { it > 0 }?.toString() ?: "",
                    hint = "播放量数字，0=不限",
                    inputType = InputType.TYPE_CLASS_NUMBER,
                    onPositive = { text ->
                        prefs.contentFilterMinPlayCount = text.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                        renderer.refreshSection(entry.id)
                    },
                )
            }
            SettingId.ContentFilterMinDanmaku -> {
                AppPopup.input(
                    context = activity,
                    title = "过滤·最低弹幕",
                    initial = prefs.contentFilterMinDanmaku.takeIf { it > 0 }?.toString() ?: "",
                    hint = "弹幕数数字，0=不限",
                    inputType = InputType.TYPE_CLASS_NUMBER,
                    onPositive = { text ->
                        prefs.contentFilterMinDanmaku = text.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                        renderer.refreshSection(entry.id)
                    },
                )
            }
            SettingId.SleepTimerMinutes -> {
                val choices = listOf(0, 15, 30, 45, 60, 90, 120)
                val labels = choices.map { if (it == 0) "关" else if (it >= 60 && it % 60 == 0) "${it / 60} 小时" else "$it 分钟" }
                val currentIndex = choices.indexOf(prefs.sleepTimerMinutes).coerceAtLeast(0)
                AppPopup.singleChoice(
                    context = activity,
                    title = "定时关闭",
                    items = labels,
                    checkedIndex = currentIndex,
                ) { which, _ ->
                    prefs.sleepTimerMinutes = choices.getOrNull(which) ?: 0
                    renderer.refreshSection(entry.id)
                }
            }
            SettingId.StartupPassword -> showStartupPasswordDialog(entry.id)
            SettingId.PlayerSpeedFollowUp -> {
                prefs.playerSpeedFollowUp = !prefs.playerSpeedFollowUp
                AppToast.show(activity, "默认倍速：${if (prefs.playerSpeedFollowUp) "按UP推荐" else "手动 ${String.format(java.util.Locale.US, "%.2fx", prefs.playerSpeed)}"}")
                renderer.refreshSection(entry.id)
            }
            SettingId.ScreenOrientationMode -> {
                val options = blbl.cat3399.core.prefs.AppPrefs.SCREEN_ORIENTATION_OPTIONS
                val labels = options.map { it.second }
                val checked = options.indexOfFirst { it.first == prefs.screenOrientationMode }.coerceAtLeast(0)
                AppPopup.singleChoice(context = activity, title = "屏幕方向", items = labels, checkedIndex = checked) { which, _ ->
                    options.getOrNull(which)?.first?.let { prefs.screenOrientationMode = it }
                    renderer.refreshSection(entry.id)
                }
            }
            SettingId.TunnelPlaybackEnabled -> { prefs.tunnelPlaybackEnabled = !prefs.tunnelPlaybackEnabled; renderer.refreshSection(entry.id) }
            SettingId.CustomCdnEnabled -> { prefs.customCdnEnabled = !prefs.customCdnEnabled; evictNetworkConnections(); renderer.refreshSection(entry.id) }
            SettingId.CustomCdnUpos ->
                AppPopup.input(
                    context = activity,
                    title = "固定节点",
                    initial = prefs.customCdnUpos,
                    hint = "域名或完整 URL，留空不替换",
                    onPositive = { text ->
                        prefs.customCdnUpos = text
                        evictNetworkConnections()
                        renderer.refreshSection(entry.id)
                    },
                )
            SettingId.CdnFullOverride -> { prefs.cdnFullOverride = !prefs.cdnFullOverride; evictNetworkConnections(); renderer.refreshSection(entry.id) }
            SettingId.CdnAllowHouse -> { prefs.cdnAllowHouse = !prefs.cdnAllowHouse; evictNetworkConnections(); renderer.refreshSection(entry.id) }
            SettingId.CustomCdnNodes ->
                AppPopup.input(
                    context = activity,
                    title = "自定义节点",
                    initial = prefs.cdnCustomNodes,
                    hint = "每行一个节点",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.cdnCustomNodes = text
                        evictNetworkConnections()
                        renderer.refreshSection(entry.id)
                    },
                )
            SettingId.DanmakuSpeedSyncPlayback -> { prefs.danmakuSpeedSyncPlayback = !prefs.danmakuSpeedSyncPlayback; renderer.refreshSection(entry.id) }
            SettingId.PlayerHighEnergyProgressEnabled -> {
                prefs.playerHighEnergyProgressEnabled = !prefs.playerHighEnergyProgressEnabled
                renderer.refreshSection(entry.id)
            }
            SettingId.PlayerHighEnergyProgressColored -> {
                prefs.playerHighEnergyProgressColored = !prefs.playerHighEnergyProgressColored
                renderer.refreshSection(entry.id)
            }
            SettingId.PlayerSkipOpeningEnding -> {
                prefs.playerSkipOpeningEnding = !prefs.playerSkipOpeningEnding
                renderer.refreshSection(entry.id)
            }
            SettingId.PlayerPerfMonitorEnabled -> {
                prefs.playerPerfMonitorEnabled = !prefs.playerPerfMonitorEnabled
                renderer.refreshSection(entry.id)
            }
            SettingId.InputDiagnosticsEnabled -> {
                prefs.inputDiagnosticsEnabled = !prefs.inputDiagnosticsEnabled
                renderer.refreshSection(entry.id)
            }
            SettingId.ExportLogs -> {
                val prepared = prepareLogsExport()
                launchDocumentExport(
                    request = DocumentPickerContract.Request.Create(mimeType = LogExporter.ZIP_MIME, fileName = prepared.fileName),
                    onUriSelected = { uri -> exportLogsToUri(uri = uri, prepared = prepared) },
                    onFallbackToLocal = { exportLogsToLocalFile(prepared) },
                    logTag = "logs",
                )
            }

            SettingId.AutoUpdateCheckEnabled -> {
                prefs.autoUpdateCheckEnabled = !prefs.autoUpdateCheckEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.FullscreenEnabled -> {
                prefs.fullscreenEnabled = !prefs.fullscreenEnabled
                Immersive.apply(activity, prefs.fullscreenEnabled)
                renderer.refreshSection(entry.id)
            }

            SettingId.AvoidDisplayCutout -> {
                prefs.avoidDisplayCutout = !prefs.avoidDisplayCutout
                activity.reapplyWindowDisplayPolicy()
                renderer.refreshSection(entry.id)
            }

            SettingId.TabSwitchFollowsFocus -> {
                prefs.tabSwitchFollowsFocus = !prefs.tabSwitchFollowsFocus
                renderer.refreshSection(entry.id)
            }

            SettingId.MainAutoHideSidebarOnEnterContent -> {
                prefs.mainAutoHideSidebarOnEnterContent = !prefs.mainAutoHideSidebarOnEnterContent
                renderer.refreshSection(entry.id)
            }

            SettingId.MainBackFocusScheme -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.MAIN_BACK_FOCUS_SCHEME_A to "回到当前所属Tab",
                        blbl.cat3399.core.prefs.AppPrefs.MAIN_BACK_FOCUS_SCHEME_B to "回到Tab0内容区",
                        blbl.cat3399.core.prefs.AppPrefs.MAIN_BACK_FOCUS_SCHEME_C to "回到侧边栏",
                    )
                showChoiceDialog(
                    title = "返回键焦点策略",
                    items = options.map { it.second },
                    current = SettingsText.mainBackFocusSchemeText(prefs.mainBackFocusScheme),
                ) { selected ->
                    val key = options.firstOrNull { it.second == selected }?.first
                        ?: blbl.cat3399.core.prefs.AppPrefs.MAIN_BACK_FOCUS_SCHEME_A
                    prefs.mainBackFocusScheme = key
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.VideoCardLongPressAction -> {
                val options =
                    listOf(
                        AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_MANUAL to "手动选择",
                        AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_WATCH_LATER to "添加到稍后再看",
                        AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_VIDEO_DISLIKE to "对视频不感兴趣",
                        AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_UP_DISLIKE to "对UP主不感兴趣",
                        AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_DISMISS to "不感兴趣",
                    )
                showChoiceDialog(
                    title = "长按视频卡片",
                    items = options.map { it.second },
                    current = SettingsText.videoCardLongPressActionText(prefs.videoCardLongPressAction),
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first ?: AppPrefs.VIDEO_CARD_LONG_PRESS_ACTION_MANUAL
                    prefs.videoCardLongPressAction = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.StartupPage -> {
                val options =
                    MainRootNavRegistry.startupSpecs().map { spec ->
                        (spec.startupPageKey ?: AppPrefs.STARTUP_PAGE_HOME) to activity.getString(spec.titleRes)
                    }
                showChoiceDialog(
                    title = "启动页面",
                    items = options.map { it.second },
                    current = SettingsText.startupPageText(activity, prefs.startupPage),
                ) { selected ->
                    val key =
                        options.firstOrNull { it.second == selected }?.first
                            ?: blbl.cat3399.core.prefs.AppPrefs.STARTUP_PAGE_HOME
                    prefs.startupPage = key
                    AppToast.show(activity, "启动页面：$selected（下次启动生效）")
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.CustomPageEnabled -> {
                val config = prefs.customPageConfig
                prefs.customPageConfig = config.copy(enabled = !config.enabled)
                renderer.refreshSection(entry.id)
            }

            SettingId.CustomPageContent -> showCustomPageContentDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)

            SettingId.FollowingListOrder -> {
                val options =
                    listOf(
                        AppPrefs.FOLLOWING_LIST_ORDER_FOLLOW_TIME to "关注时间",
                        AppPrefs.FOLLOWING_LIST_ORDER_RECENT_VISIT to "最近访问",
                    )
                showChoiceDialog(
                    title = "关注列表排序",
                    items = options.map { it.second },
                    current = SettingsText.followingListOrderText(prefs.followingListOrder),
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first ?: AppPrefs.FOLLOWING_LIST_ORDER_FOLLOW_TIME
                    prefs.followingListOrder = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.MainHomeVisibleTabs -> {
                showOrderedTabsDialog(
                    sectionIndex = state.currentSectionIndex,
                    focusId = entry.id,
                    title = "主页显示页面（长按进入调整模式排序）",
                    rows = HomeTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, activity.getString(it.titleRes)) },
                    initialOrder = prefs.mainHomeTabOrder,
                    initialShown = prefs.mainHomeVisibleTabs,
                    allShownWhenEmpty = true,
                    onSaveOrder = { prefs.mainHomeTabOrder = it },
                    onSaveShown = { prefs.mainHomeVisibleTabs = it },
                    onReset = {
                        prefs.mainHomeTabOrder = emptyList()
                        prefs.mainHomeVisibleTabs = emptyList()
                        HomeTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, activity.getString(it.titleRes)) }
                    },
                )
            }

            SettingId.MainCategoryVisibleTabs -> {
                showCategoryTabsManager(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            }

            SettingId.MainLiveVisibleTabs -> {
                showOrderedTabsDialog(
                    sectionIndex = state.currentSectionIndex,
                    focusId = entry.id,
                    title = "直播页显示页面（长按进入调整模式排序）",
                    rows = LiveFragment.LiveTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, it.title) },
                    initialOrder = prefs.mainLiveTabOrder,
                    initialShown = prefs.mainLiveVisibleTabs,
                    allShownWhenEmpty = true,
                    onSaveOrder = { prefs.mainLiveTabOrder = it },
                    onSaveShown = { prefs.mainLiveVisibleTabs = it },
                    onReset = {
                        prefs.mainLiveTabOrder = emptyList()
                        prefs.mainLiveVisibleTabs = emptyList()
                        LiveFragment.LiveTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, it.title) }
                    },
                )
            }

            SettingId.MainMyVisibleTabs -> {
                showOrderedTabsDialog(
                    sectionIndex = state.currentSectionIndex,
                    focusId = entry.id,
                    title = "我的页显示页面（长按进入调整模式排序）",
                    rows = MyTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, activity.getString(it.titleRes)) },
                    initialOrder = prefs.mainMyTabOrder,
                    initialShown = prefs.mainMyVisibleTabs,
                    allShownWhenEmpty = true,
                    onSaveOrder = { prefs.mainMyTabOrder = it },
                    onSaveShown = { prefs.mainMyVisibleTabs = it },
                    onReset = {
                        prefs.mainMyTabOrder = emptyList()
                        prefs.mainMyVisibleTabs = emptyList()
                        MyTabs.all.map { UnifiedOrderedTabsDialog.Row(it.key, activity.getString(it.titleRes)) }
                    },
                )
            }

            SettingId.HideNoScoreMedia -> {
                prefs.hideNoScoreMedia = !prefs.hideNoScoreMedia
                // 开关变化都强制清空全部页面缓存,保证下次拉取按当前开关过滤
                BangumiApi.clearAllBrowseCache()
                AppToast.show(activity, "隐藏无评分：${if (prefs.hideNoScoreMedia) "开" else "关"}（已清空页面缓存）")
                renderer.refreshSection(entry.id)
            }

            SettingId.UiScaleFactor -> {
                val factors = (70..140 step 5).map { it / 100f }
                val items = factors.map { SettingsText.uiScaleFactorText(it) }
                showChoiceDialog(
                    title = "界面大小",
                    items = items,
                    current = SettingsText.uiScaleFactorText(prefs.uiScaleFactor),
                ) { selected ->
                    val factor = factors.getOrNull(items.indexOf(selected)) ?: prefs.uiScaleFactor
                    prefs.uiScaleFactor = factor
                    // Accept "recreate to apply" to keep UI scale management centralized and reduce per-module sizing code.
                    activity.recreate()
                }
            }

            SettingId.GridSpanCount -> {
                // 以首页侧栏展开时为保守基准；已有配置不因屏幕变化而静默覆盖。
                val metrics = activity.resources.displayMetrics
                val widthPx = activity.window.decorView.width.takeIf { it > 0 } ?: metrics.widthPixels
                val maxColumns = VideoCardGridLimits.maxColumns(widthPx / metrics.density, UiScale.factor(activity))
                val options = (1..6).map { it.toString() }
                AppPopup.singleChoice(
                    context = activity,
                    title = "每行卡片数量",
                    items = options,
                    checkedIndex = options.indexOf(SettingsText.gridSpanText(prefs.gridSpanCount)),
                    allowNoSelection = true,
                    isAvailable = { _, selected -> selected.toInt() <= maxColumns },
                    canPick = { _, selected ->
                        val columns = selected.toInt()
                        if (columns > maxColumns) {
                            val minimumWidth = kotlin.math.ceil(VideoCardGridLimits.minCoverWidthDp(columns).toDouble()).toInt()
                            AppToast.show(activity, "当前宽度不足：每张卡片封面至少需要 ${minimumWidth}dp")
                            false
                        } else {
                            true
                        }
                    },
                ) { _, selected ->
                    prefs.gridSpanCount = selected.toInt()
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DynamicGridSpanCount -> {
                val options = listOf("1", "2", "3", "4", "5", "6")
                showChoiceDialog(
                    title = "动态页每行卡片数量",
                    items = options,
                    current = SettingsText.gridSpanText(prefs.dynamicGridSpanCount),
                ) { selected ->
                    prefs.dynamicGridSpanCount = (selected.toIntOrNull() ?: 3).coerceIn(1, 6)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PgcGridSpanCount -> {
                val options = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9")
                showChoiceDialog(
                    title = "番剧/电视剧每行卡片数量",
                    items = options,
                    current = SettingsText.gridSpanText(prefs.pgcGridSpanCount),
                ) { selected ->
                    prefs.pgcGridSpanCount = (selected.toIntOrNull() ?: 6).coerceIn(1, 9)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuEnabled -> {
                prefs.danmakuEnabled = !prefs.danmakuEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.SubtitleEnabledDefault -> {
                prefs.subtitleEnabledDefault = !prefs.subtitleEnabledDefault
                renderer.refreshSection(entry.id)
            }

            SettingId.SubtitleTextSizeSp -> {
                val options = PlaybackSettingChoices.subtitleTextSizes
                showChoiceDialog(
                    title = "字幕字体大小(sp)",
                    items = options.map { it.toString() },
                    current = prefs.subtitleTextSizeSp.toInt().toString(),
                ) { selected ->
                    prefs.subtitleTextSizeSp = (selected.toIntOrNull() ?: 26).toFloat().coerceIn(10f, 60f)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.SubtitleBottomPaddingFraction -> {
                val options = PlaybackSettingChoices.subtitleBottomPaddingPercents
                val items = options.map { "${it}%" }
                val checked =
                    options.indices.minByOrNull { kotlin.math.abs(options[it] / 100f - prefs.subtitleBottomPaddingFraction) }
                        ?: 0
                showChoiceDialog(
                    title = "字幕底部间距(占屏比%)",
                    items = items,
                    checkedIndex = checked,
                ) { selected ->
                    val percent = selected.removeSuffix("%").toIntOrNull() ?: options.getOrNull(checked) ?: 16
                    prefs.subtitleBottomPaddingFraction = percent / 100f
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.SubtitleBackgroundOpacity -> {
                val ordered = PlaybackSettingChoices.subtitleBackgroundOpacities
                val items = ordered.map(SettingsText::opacityText)
                val checked = ordered.indices.minByOrNull { kotlin.math.abs(ordered[it] - prefs.subtitleBackgroundOpacity) } ?: 0
                AppPopup.singleChoice(
                    context = activity,
                    title = "字幕背景不透明度",
                    items = items,
                    checkedIndex = checked,
                ) { index, _ ->
                    prefs.subtitleBackgroundOpacity = ordered[index]
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuOpacity -> {
                val options = PlaybackSettingChoices.danmakuOpacities
                val checked = options.indices.minByOrNull { kotlin.math.abs(options[it] - prefs.danmakuOpacity) } ?: 0
                AppPopup.singleChoice(
                    context = activity,
                    title = "弹幕不透明度",
                    items = options.map(SettingsText::opacityText),
                    checkedIndex = checked,
                ) { index, _ ->
                    prefs.danmakuOpacity = options[index]
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuTextSizeSp -> {
                val options = PlaybackSettingChoices.danmakuTextSizes
                showChoiceDialog(
                    title = "弹幕字体大小(sp)",
                    items = options.map { it.toString() },
                    current = prefs.danmakuTextSizeSp.toInt().toString(),
                ) { selected ->
                    prefs.danmakuTextSizeSp = (selected.toIntOrNull() ?: 18).toFloat().coerceIn(10f, 60f)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuFontWeight -> {
                val options = PlaybackSettingChoices.danmakuFontWeights
                showChoiceDialog(
                    title = "字体粗细",
                    items = options.map { SettingsText.danmakuFontWeightText(it.prefValue) },
                    current = SettingsText.danmakuFontWeightText(prefs.danmakuFontWeight),
                ) { selected ->
                    val value =
                        options
                            .firstOrNull { SettingsText.danmakuFontWeightText(it.prefValue) == selected }
                            ?.prefValue
                            ?: AppPrefs.DANMAKU_FONT_WEIGHT_BOLD
                    prefs.danmakuFontWeight = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuStrokeWidthPx -> {
                val options = PlaybackSettingChoices.danmakuStrokeWidths
                showChoiceDialog(
                    title = "弹幕文字描边粗细",
                    items = options.map { it.toString() },
                    current = prefs.danmakuStrokeWidthPx.toString(),
                ) { selected ->
                    prefs.danmakuStrokeWidthPx = selected.toIntOrNull() ?: prefs.danmakuStrokeWidthPx
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuArea -> {
                val options = PlaybackSettingChoices.danmakuAreas
                showChoiceDialog(
                    title = "弹幕占屏比",
                    items = options.map { it.second },
                    current = SettingsText.areaText(prefs.danmakuArea),
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first ?: 1.0f
                    prefs.danmakuArea = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuLaneDensity -> {
                val options = PlaybackSettingChoices.danmakuLaneDensities
                showChoiceDialog(
                    title = "轨道密度",
                    items = options.map { SettingsText.danmakuLaneDensityText(it.prefValue) },
                    current = SettingsText.danmakuLaneDensityText(prefs.danmakuLaneDensity),
                ) { selected ->
                    val value =
                        options
                            .firstOrNull { SettingsText.danmakuLaneDensityText(it.prefValue) == selected }
                            ?.prefValue
                            ?: AppPrefs.DANMAKU_LANE_DENSITY_STANDARD
                    prefs.danmakuLaneDensity = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuSpeed -> {
                val options = PlaybackSettingChoices.danmakuSpeeds.map(Int::toString)
                showChoiceDialog(
                    title = "弹幕速度(1~10)",
                    items = options,
                    current = prefs.danmakuSpeed.toString(),
                ) { selected ->
                    prefs.danmakuSpeed = (selected.toIntOrNull() ?: 4).coerceIn(1, 10)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuFollowBiliShield -> {
                prefs.danmakuFollowBiliShield = !prefs.danmakuFollowBiliShield
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuKeywordShieldEnabled -> {
                prefs.danmakuKeywordShieldEnabled = !prefs.danmakuKeywordShieldEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuKeywordInclude -> {
                AppPopup.input(
                    context = activity,
                    title = "屏蔽词·包含",
                    initial = prefs.danmakuKeywordInclude,
                    hint = "每行一个关键词",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.danmakuKeywordInclude = text
                        renderer.refreshSection(entry.id)
                    },
                )
            }

            SettingId.DanmakuKeywordExact -> {
                AppPopup.input(
                    context = activity,
                    title = "屏蔽词·完全匹配",
                    initial = prefs.danmakuKeywordExact,
                    hint = "每行一个关键词",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.danmakuKeywordExact = text
                        renderer.refreshSection(entry.id)
                    },
                )
            }

            SettingId.DanmakuKeywordRegex -> {
                AppPopup.input(
                    context = activity,
                    title = "屏蔽词·正则",
                    initial = prefs.danmakuKeywordRegex,
                    hint = "每行一条正则表达式",
                    minLines = 4,
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    onPositive = { text ->
                        prefs.danmakuKeywordRegex = text
                        renderer.refreshSection(entry.id)
                    },
                )
            }

            SettingId.DanmakuShieldStatsEnabled -> {
                prefs.danmakuShieldStatsEnabled = !prefs.danmakuShieldStatsEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuShowHighLikeIcon -> {
                prefs.danmakuShowHighLikeIcon = !prefs.danmakuShowHighLikeIcon
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuMergeDuplicate -> {
                val options = PlaybackSettingChoices.danmakuMergeWindows
                val seconds = prefs.danmakuMergeWindowSeconds
                showChoiceDialog(
                    title = "合并弹幕",
                    items = options.map { it.second },
                    current = if (seconds <= 0) "关" else "$seconds 秒",
                ) { selected ->
                    val picked = options.firstOrNull { it.second == selected }?.first ?: return@showChoiceDialog
                    prefs.danmakuMergeWindowSeconds = picked
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuAiShieldEnabled -> {
                val options = listOf(0) + PlaybackSettingChoices.aiShieldLevels
                val offLabel = "0（关，跟随下方设置仍生效，等级取更大）"
                showChoiceDialog(
                    title = "智能云屏蔽",
                    items = options.map { if (it == 0) offLabel else "$it" },
                    current = if (prefs.danmakuAiShieldEnabled) "${prefs.danmakuAiShieldLevel.coerceIn(1, 10)}" else offLabel,
                ) { selected ->
                    val v = if (selected == offLabel) 0 else selected.toIntOrNull() ?: 0
                    prefs.danmakuAiShieldEnabled = v > 0
                    if (v > 0) prefs.danmakuAiShieldLevel = v.coerceIn(1, 10)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuAllowScroll -> {
                prefs.danmakuAllowScroll = !prefs.danmakuAllowScroll
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuAllowTop -> {
                prefs.danmakuAllowTop = !prefs.danmakuAllowTop
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuAllowBottom -> {
                prefs.danmakuAllowBottom = !prefs.danmakuAllowBottom
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuAllowColor -> {
                prefs.danmakuAllowColor = !prefs.danmakuAllowColor
                renderer.refreshSection(entry.id)
            }

            SettingId.DanmakuAllowSpecial -> {
                prefs.danmakuAllowSpecial = !prefs.danmakuAllowSpecial
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerPreferredQn -> {
                val options =
                    PlaybackSettingChoices.resolutionQns.map { it to SettingsText.qnText(it) }
                showChoiceDialog(
                    title = "默认画质",
                    items = options.map { it.second },
                    current = SettingsText.qnText(prefs.playerPreferredQn),
                ) { selected ->
                    val qn = options.firstOrNull { it.second == selected }?.first
                    if (qn != null) prefs.playerPreferredQn = qn
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerPreferredQnPgc -> {
                val options =
                    PlaybackSettingChoices.resolutionQns.map { it to SettingsText.qnText(it) }
                showChoiceDialog(
                    title = "番剧/影视默认画质",
                    items = options.map { it.second },
                    current = SettingsText.qnText(prefs.playerPreferredQnPgc),
                ) { selected ->
                    val qn = options.firstOrNull { it.second == selected }?.first
                    if (qn != null) prefs.playerPreferredQnPgc = qn
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerPreferredQnPortrait -> {
                val options =
                    PlaybackSettingChoices.resolutionQns.map { it to SettingsText.qnText(it) }
                showChoiceDialog(
                    title = "默认画质（竖屏）\n部分设备超过 1080P 播放不了",
                    items = options.map { it.second },
                    current = SettingsText.qnText(prefs.playerPreferredQnPortrait),
                ) { selected ->
                    val qn = options.firstOrNull { it.second == selected }?.first
                    if (qn != null) prefs.playerPreferredQnPortrait = qn
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerPreferredAudioId -> {
                val options = PlaybackSettingChoices.audioTrackIds
                val optionLabels = options.map { SettingsText.audioText(it) }
                showChoiceDialog(
                    title = "默认音质",
                    items = optionLabels,
                    current = SettingsText.audioText(prefs.playerPreferredAudioId),
                ) { selected ->
                    val id = options.getOrNull(optionLabels.indexOfFirst { it == selected }.takeIf { it >= 0 } ?: -1)
                    if (id != null) prefs.playerPreferredAudioId = id
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerSeamlessQualitySwitchEnabled -> {
                prefs.playerSeamlessQualitySwitchEnabled = !prefs.playerSeamlessQualitySwitchEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerPreloadNextVideo -> {
                prefs.playerPreloadNextVideo = !prefs.playerPreloadNextVideo
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerCdnPreference -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_CDN_BILIVIDEO to "bilivideo（默认）",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_CDN_MCDN to "mcdn（部分网络更快/更慢）",
                    )
                val checked = options.indexOfFirst { it.first == prefs.playerCdnPreference }.coerceAtLeast(0)
                showChoiceDialog(
                    title = "CDN线路",
                    items = options.map { it.second },
                    checkedIndex = checked,
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first
                        ?: blbl.cat3399.core.prefs.AppPrefs.PLAYER_CDN_BILIVIDEO
                    prefs.playerCdnPreference = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerSpeed -> {
                val options = PlaybackSettingChoices.playbackSpeeds
                showChoiceDialog(
                    title = "默认播放速度",
                    items = options.map { String.format(Locale.US, "%.2fx", it) },
                    current = String.format(Locale.US, "%.2fx", prefs.playerSpeed),
                ) { selected ->
                    val v = selected.removeSuffix("x").toFloatOrNull()
                    if (v != null) prefs.playerSpeed = v.coerceIn(0.25f, 3.0f)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerShortSeekStepSeconds -> {
                showPlayerShortSeekStepDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            }

            SettingId.PlayerHoldSeekSpeed -> {
                val options = listOf(1.5f, 2.0f, 3.0f, 4.0f)
                showChoiceDialog(
                    title = "长按快进倍率",
                    items = options.map { String.format(Locale.US, "%.2fx", it) },
                    current = String.format(Locale.US, "%.2fx", prefs.playerHoldSeekSpeed),
                ) { selected ->
                    val v = selected.removeSuffix("x").toFloatOrNull()
                    if (v != null) prefs.playerHoldSeekSpeed = v.coerceIn(1.5f, 4.0f)
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerHoldSeekMode -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_HOLD_SEEK_MODE_SPEED to "倍率加速",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_HOLD_SEEK_MODE_SCRUB to "拖动进度条",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_HOLD_SEEK_MODE_SCRUB_FIXED_TIME to "固定时间拖动进度条",
                    )
                val labels = options.map { it.second }
                val checked = options.indexOfFirst { it.first == prefs.playerHoldSeekMode }.coerceAtLeast(0)
                AppPopup.singleChoice(
                    context = activity,
                    title = "长按快进模式",
                    items = labels,
                    checkedIndex = checked,
                ) { which, _ ->
                    val value =
                        options.getOrNull(which)?.first
                            ?: blbl.cat3399.core.prefs.AppPrefs.PLAYER_HOLD_SEEK_MODE_SPEED
                    prefs.playerHoldSeekMode = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerHoldSpeedReleaseMode -> {
                val options =
                    listOf(
                        PlayerHoldSpeedModes.RESTORE_ON_RELEASE to activity.getString(R.string.player_hold_speed_release_restore),
                        PlayerHoldSpeedModes.KEEP_UNTIL_LEFT to activity.getString(R.string.player_hold_speed_release_keep),
                    )
                val checked = options.indexOfFirst { it.first == prefs.playerHoldSpeedReleaseMode }.coerceAtLeast(0)
                AppPopup.singleChoice(
                    context = activity,
                    title = activity.getString(R.string.player_hold_speed_release_mode_title),
                    items = options.map { it.second },
                    checkedIndex = checked,
                ) { which, _ ->
                    prefs.playerHoldSpeedReleaseMode =
                        options.getOrNull(which)?.first ?: PlayerHoldSpeedModes.RESTORE_ON_RELEASE
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerHoldScrubTraverseSeconds -> {
                showPlayerHoldScrubTraverseSecondsDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            }

            SettingId.PlayerHoldScrubFixedStepSeconds -> {
                showPlayerHoldScrubFixedStepSecondsDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            }

            SettingId.PlayerAutoResumeEnabled -> {
                prefs.playerAutoResumeEnabled = !prefs.playerAutoResumeEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlaybackHistoryPrivacy -> {
                val modes = PlaybackHistoryMode.entries
                val options = modes.map(SettingsText::playbackHistoryModeText)
                showChoiceDialog(
                    title = "播放记录与隐私",
                    items = options,
                    current = SettingsText.playbackHistoryModeText(prefs.playbackHistoryMode),
                ) { selected ->
                    val selectedIndex = options.indexOf(selected).takeIf { it >= 0 } ?: 0
                    prefs.playbackHistoryMode = modes.getOrElse(selectedIndex) { PlaybackHistoryMode.SERVER }
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerAutoSkipSegmentsEnabled -> {
                prefs.playerAutoSkipSegmentsEnabled = !prefs.playerAutoSkipSegmentsEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerAutoSkipCategoryActions -> {
                showPlayerAutoSkipCategoryActionsDialog(state.currentSectionIndex, entry.id)
            }

            SettingId.PlayerAutoSkipMinSegmentSeconds -> {
                val options = AppPrefs.PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_OPTIONS.toList()
                showChoiceDialog(
                    title = "最短片段时长",
                    items = options.map(SettingsText::playerAutoSkipMinSecondsText),
                    current = SettingsText.playerAutoSkipMinSecondsText(prefs.playerAutoSkipMinSegmentSeconds),
                ) { selected ->
                    val value = options.firstOrNull { SettingsText.playerAutoSkipMinSecondsText(it) == selected }
                        ?: AppPrefs.PLAYER_AUTO_SKIP_MIN_SEGMENT_SECONDS_DEFAULT
                    prefs.playerAutoSkipMinSegmentSeconds = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerAutoSkipSkipHintEnabled -> {
                prefs.playerAutoSkipSkipHintEnabled = !prefs.playerAutoSkipSkipHintEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerAutoSkipReportViewed -> {
                prefs.playerAutoSkipReportViewed = !prefs.playerAutoSkipReportViewed
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerAutoSkipSegmentColors -> {
                showPlayerAutoSkipSegmentColorsDialog(state.currentSectionIndex, entry.id)
            }

            SettingId.PlayerAutoSkipServerBaseUrl -> {
                showPlayerAutoSkipServerBaseUrlDialog(state.currentSectionIndex, entry.id)
            }

            SettingId.SponsorBlockPrivateUserId -> {
                showSponsorBlockPrivateUserIdDialog(state.currentSectionIndex, entry.id)
            }

            SettingId.SponsorBlockYourInfo -> {
                showSponsorBlockYourInfoDialog()
            }

            SettingId.PlayerOpenDetailBeforePlay -> {
                prefs.playerOpenDetailBeforePlay = !prefs.playerOpenDetailBeforePlay
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerPlaybackMode -> {
                val modeCodes = PlayerPlaybackModes.ordered
                val options = modeCodes.map(PlayerPlaybackModes::label)
                showChoiceDialog(
                    title = "播放模式（全局默认）",
                    items = options,
                    current = PlayerPlaybackModes.label(prefs.playerPlaybackMode),
                ) { selected ->
                    val selectedIndex = options.indexOf(selected).takeIf { it >= 0 } ?: 0
                    prefs.playerPlaybackMode = modeCodes.getOrElse(selectedIndex) { AppPrefs.PLAYER_PLAYBACK_MODE_NONE }
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerVideoFillMode -> {
                val options = VideoFillMode.ordered
                showChoiceDialog(
                    title = "默认画面填充",
                    items = options.map { it.label },
                    current = VideoFillMode.fromPrefValue(prefs.playerVideoFillMode).label,
                ) { selected ->
                    val picked = options.firstOrNull { it.label == selected } ?: return@showChoiceDialog
                    prefs.playerVideoFillMode = picked.prefValue
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerSettingsApplyToGlobal -> {
                prefs.playerSettingsApplyToGlobal = !prefs.playerSettingsApplyToGlobal
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerUpQuickCardEnabled -> {
                prefs.playerUpQuickCardEnabled = !prefs.playerUpQuickCardEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.SubtitlePreferredLang -> {
                val options =
                    listOf(
                        "auto" to "自动",
                        "zh-Hans" to "中文(简体)",
                        "zh-Hant" to "中文(繁体)",
                        "en" to "English",
                        "ja" to "日本語",
                        "ko" to "한국어",
                    )
                showChoiceDialog(
                    title = "字幕语言",
                    items = options.map { it.second },
                    current = SettingsText.subtitleLangText(prefs.subtitlePreferredLang),
                ) { selected ->
                    val code = options.firstOrNull { it.second == selected }?.first ?: "auto"
                    prefs.subtitlePreferredLang = code
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerPreferredCodec -> {
                val options = listOf("AVC", "HEVC", "AV1")
                showChoiceDialog(
                    title = "视频编码(偏好)",
                    items = options,
                    current = prefs.playerPreferredCodec,
                ) { selected ->
                    prefs.playerPreferredCodec = selected
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerRenderView -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_SURFACE_VIEW,
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW,
                    )
                showChoiceDialog(
                    title = "渲染视图",
                    items = options.map(SettingsText::renderViewOptionText),
                    current = SettingsText.renderViewOptionText(prefs.playerRenderViewType),
                ) { selected ->
                    prefs.playerRenderViewType =
                        if (selected.startsWith("TextureView")) {
                            blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW
                        } else {
                            blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_SURFACE_VIEW
                        }
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.LiveFollowingOnlyLive -> {
                prefs.liveFollowingOnlyLive = !prefs.liveFollowingOnlyLive
                renderer.refreshSection(entry.id)
            }
            SettingId.PlayerRenderViewLive -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_SURFACE_VIEW,
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW,
                    )
                showChoiceDialog(
                    title = "渲染视图（直播）",
                    items = options.map(SettingsText::renderViewOptionText),
                    current = SettingsText.renderViewOptionText(prefs.playerRenderViewTypeLive),
                ) { selected ->
                    prefs.playerRenderViewTypeLive =
                        if (selected.startsWith("TextureView")) {
                            blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_TEXTURE_VIEW
                        } else {
                            blbl.cat3399.core.prefs.AppPrefs.PLAYER_RENDER_VIEW_SURFACE_VIEW
                        }
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerEngineKind -> {
                val options = listOf("ExoPlayer", "IjkPlayer")
                AppPopup.singleChoice(
                    context = activity,
                    title = "播放器内核",
                    items = options,
                    checkedIndex = options.indexOf(SettingsText.playerEngineText(prefs.playerEngineKind)),
                    isAvailable = { _, label -> label != "IjkPlayer" || IjkPlayerPlugin.deviceAbi() != null },
                    canPick = { _, label ->
                        if (label == "IjkPlayer" && IjkPlayerPlugin.deviceAbi() == null) {
                            AppToast.showLong(activity, "当前设备不支持 IjkPlayer（ABI=${Build.SUPPORTED_ABIS.joinToString()}）")
                            false
                        } else true
                    },
                ) { _, selected ->
                    val value =
                        when (selected) {
                            "IjkPlayer" -> blbl.cat3399.core.prefs.AppPrefs.PLAYER_ENGINE_IJK
                            else -> blbl.cat3399.core.prefs.AppPrefs.PLAYER_ENGINE_EXO
                        }
                    if (prefs.playerEngineKind == value &&
                        (value != AppPrefs.PLAYER_ENGINE_IJK || IjkPlayerPlugin.status(activity) == IjkPlayerPlugin.InstallStatus.Installed)
                    ) return@singleChoice
                    if (value == blbl.cat3399.core.prefs.AppPrefs.PLAYER_ENGINE_IJK) {
                        IjkPlayerPluginUi.ensureInstalled(activity) {
                            prefs.playerEngineKind = value
                            AppToast.show(activity, "播放器内核：$selected（下次播放生效）")
                            renderer.refreshSection(entry.id)
                        }
                        return@singleChoice
                    }

                    prefs.playerEngineKind = value
                    AppToast.show(activity, "播放器内核：$selected（下次播放生效）")
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerAudioBalance -> {
                val options = AudioBalanceLevel.ordered
                val current = AudioBalanceLevel.fromPrefValue(prefs.playerAudioBalanceLevel)
                val checked = options.indexOf(current).takeIf { it >= 0 } ?: 0
                showChoiceDialog(
                    title = "音量均衡",
                    items = options.map { it.label },
                    checkedIndex = checked,
                ) { selected ->
                    val picked = options.firstOrNull { it.label == selected } ?: AudioBalanceLevel.Off
                    prefs.playerAudioBalanceLevel = picked.prefValue
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerOsdButtons -> showPlayerOsdButtonsDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            SettingId.CardLongPressActions -> showCardLongPressActionsDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)
            SettingId.ToViewCardLongPressActions -> showContextCardLongPressActionsDialog(state.currentSectionIndex, entry.id, true)
            SettingId.ListCardLongPressActions -> showContextCardLongPressActionsDialog(state.currentSectionIndex, entry.id, false)

            SettingId.PlayerCustomShortcuts -> showPlayerCustomShortcutsDialog(sectionIndex = state.currentSectionIndex, focusId = entry.id)

            SettingId.LiveHighBitrateEnabled -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.LIVE_STREAM_SIGNED_FLV to "签名 CDN + FLV 优先",
                        blbl.cat3399.core.prefs.AppPrefs.LIVE_STREAM_SIGNED_HLS to "签名 CDN + HLS 优先",
                        blbl.cat3399.core.prefs.AppPrefs.LIVE_STREAM_ORIGIN_FIRST to "源站线路排第一 + HLS 优先",
                    )
                showChoiceDialog(
                    title = "直播流获取方式",
                    items = options.map { it.second },
                    current = SettingsText.liveStreamModeText(prefs.liveStreamMode),
                ) { selected ->
                    val key =
                        options.firstOrNull { it.second == selected }?.first
                            ?: blbl.cat3399.core.prefs.AppPrefs.LIVE_STREAM_SIGNED_FLV

                    if (prefs.liveStreamMode == key) {
                        return@showChoiceDialog
                    }

                    prefs.liveStreamMode = key
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.DanmakuLiveRoomEmotes -> {
                prefs.danmakuLiveRoomEmotes = !prefs.danmakuLiveRoomEmotes
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerDebugEnabled -> {
                prefs.playerDebugEnabled = !prefs.playerDebugEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.DynamicFollowingRecentUpdateDotEnabled -> {
                prefs.dynamicFollowingRecentUpdateDotEnabled = !prefs.dynamicFollowingRecentUpdateDotEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerDoubleBackToExit -> {
                prefs.playerDoubleBackToExit = !prefs.playerDoubleBackToExit
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerDownKeyOsdFocusTarget -> {
                val options =
                    listOf(
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE to "播放/暂停",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_PREV to "上一个",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_NEXT to "下一个",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_SUBTITLE to "字幕",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_DANMAKU to "弹幕",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_COMMENTS to "评论",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_DETAIL to "视频详情页",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_UP to "UP主",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_LIKE to "点赞",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_COIN to "投币",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_FAV to "收藏",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_LIST_PANEL to "列表面板",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_SPONSOR_SUBMIT to "提交空降片段",
                        blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_ADVANCED to "更多设置",
                    )
                showChoiceDialog(
                    title = "下键呼出控制栏后的焦点",
                    items = options.map { it.second },
                    current = SettingsText.downKeyOsdFocusTargetText(prefs.playerDownKeyOsdFocusTarget),
                ) { selected ->
                    val value =
                        options.firstOrNull { it.second == selected }?.first
                            ?: blbl.cat3399.core.prefs.AppPrefs.PLAYER_DOWN_KEY_OSD_FOCUS_PLAY_PAUSE
                    prefs.playerDownKeyOsdFocusTarget = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerTogglePlayStateShowOsd -> {
                prefs.playerTogglePlayStateShowOsd = !prefs.playerTogglePlayStateShowOsd
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerPersistentBottomProgressEnabled -> {
                val options = listOf(0) + AppPrefs.PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_OPTIONS.toList()
                showChoiceDialog(
                    title = "底部常驻进度条",
                    items = options.map { if (it == 0) "关" else "${it}dp" },
                    current = if (prefs.playerPersistentBottomProgressEnabled) "${prefs.playerPersistentBottomProgressHeightDp}dp" else "关",
                ) { selected ->
                    if (selected == "关") {
                        prefs.playerPersistentBottomProgressEnabled = false
                    } else {
                        prefs.playerPersistentBottomProgressEnabled = true
                        prefs.playerPersistentBottomProgressHeightDp =
                            selected.removeSuffix("dp").toIntOrNull()
                                ?: AppPrefs.PLAYER_PERSISTENT_BOTTOM_PROGRESS_HEIGHT_DEFAULT
                    }
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerPersistentClockEnabled -> {
                prefs.playerPersistentClockEnabled = !prefs.playerPersistentClockEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerTouchGesturesEnabled -> {
                prefs.playerTouchGesturesEnabled = !prefs.playerTouchGesturesEnabled
                renderer.refreshSection(entry.id)
            }

            SettingId.PlayerVideoShotPreviewSize -> {
                val options =
                    listOf(
                        AppPrefs.PLAYER_VIDEOSHOT_PREVIEW_SIZE_OFF to "不显示",
                        AppPrefs.PLAYER_VIDEOSHOT_PREVIEW_SIZE_SMALL to "小",
                        AppPrefs.PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM to "中",
                        AppPrefs.PLAYER_VIDEOSHOT_PREVIEW_SIZE_LARGE to "大",
                    )
                val checked = options.indexOfFirst { it.first == prefs.playerVideoShotPreviewSize }.coerceAtLeast(0)
                showChoiceDialog(
                    title = "缩略图显示",
                    items = options.map { it.second },
                    checkedIndex = checked,
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first ?: AppPrefs.PLAYER_VIDEOSHOT_PREVIEW_SIZE_MEDIUM
                    prefs.playerVideoShotPreviewSize = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.PlayerStyle -> {
                val options =
                    listOf(
                        AppPrefs.PLAYER_STYLE_FULLSCREEN to "全屏",
                        AppPrefs.PLAYER_STYLE_HD to "HD",
                    )
                val checked = options.indexOfFirst { it.first == prefs.playerStyle }.coerceAtLeast(0)
                showChoiceDialog(
                    title = SettingsText.playerStyleTitle(),
                    items = options.map { it.second },
                    checkedIndex = checked,
                ) { selected ->
                    val value = options.firstOrNull { it.second == selected }?.first ?: AppPrefs.PLAYER_STYLE_FULLSCREEN
                    prefs.playerStyle = value
                    renderer.refreshSection(entry.id)
                }
            }

            SettingId.ProjectUrl -> showLinkDialog(title = "项目地址", url = SettingsConstants.PROJECT_URL)

            SettingId.IssuesUrl -> showLinkDialog(title = "问题反馈", url = SettingsConstants.ISSUES_URL)

            SettingId.QqGroup -> {
                copyToClipboard(label = "上游QQ交流群", text = SettingsConstants.QQ_GROUP, toastText = "已复制上游交流群群号：${SettingsConstants.QQ_GROUP}")
            }

            SettingId.PlayerKernelCheck -> handlePlayerKernelCheck()

            SettingId.CheckUpdate -> {
                when (val checkState = state.testUpdateCheckState) {
                    TestUpdateCheckState.Checking -> {
                        AppToast.show(activity, "正在检查更新…")
                    }

                    is TestUpdateCheckState.UpdateAvailable -> {
                        ApkUpdateFlow.showUpdatePrompt(activity, checkState.update) { selectedUpdate ->
                            startTestUpdateDownload(selectedUpdate.versionName)
                        }
                    }

                    else -> ensureTestUpdateChecked(force = true, refreshUi = true, promptIfUpdate = true)
                }
            }

            else -> AppLog.i("Settings", "click id=${entry.id.key} title=${entry.title}")
        }
    }

    private fun handlePlayerKernelCheck() {
        when (IjkPlayerPlugin.status(activity)) {
            IjkPlayerPlugin.InstallStatus.Unsupported -> {
                AppToast.showLong(activity, "当前设备不支持 IjkPlayer（ABI=${Build.SUPPORTED_ABIS.joinToString()}）")
            }

            IjkPlayerPlugin.InstallStatus.Installed -> {
                AppToast.show(activity, "播放器内核已是最新")
            }

            IjkPlayerPlugin.InstallStatus.NotInstalled,
            IjkPlayerPlugin.InstallStatus.NeedsUpdate,
            -> {
                IjkPlayerPluginUi.ensureInstalled(activity) {
                    renderer.refreshAboutSectionKeepPosition()
                }
            }
        }
    }

    private fun restartToMain() {
        val intent =
            Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(intent)
    }

    private fun evictNetworkConnections() {
        runCatching { BiliClient.apiOkHttp.connectionPool.evictAll() }
        runCatching { BiliClient.cdnOkHttp.connectionPool.evictAll() }
        runCatching { BiliClient.appCdnOkHttp.connectionPool.evictAll() }
        runCatching { ApkUpdater.evictConnections() }
    }

    private fun showStartupPasswordDialog(focusId: SettingId) {
        val prefs = BiliClient.prefs
        AppPopup.input(
            context = activity,
            title = "开机密码",
            initial = prefs.startupPassword,
            hint = "留空表示不启用密码",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            minLines = 1,
            positiveText = "保存",
            negativeText = "取消",
            neutralText = if (prefs.startupPassword.isBlank()) null else "清除密码",
            onPositive = { text ->
                prefs.startupPassword = text.trim()
                AppToast.show(activity, if (prefs.startupPassword.isBlank()) "已清除开机密码" else "开机密码已设置")
                renderer.refreshSection(focusId)
            },
            onNeutral = {
                prefs.startupPassword = ""
                AppToast.show(activity, "已清除开机密码")
                renderer.refreshSection(focusId)
            },
        )
    }

    private fun showChoiceDialog(title: String, items: List<String>, current: String, onPicked: (String) -> Unit) {
        val checked = items.indexOf(current).takeIf { it >= 0 } ?: 0
        showChoiceDialog(
            title = title,
            items = items,
            checkedIndex = checked,
            onPicked = onPicked,
        )
    }

    private fun showChoiceDialog(title: String, items: List<String>, checkedIndex: Int, onPicked: (String) -> Unit) {
        val checked = checkedIndex.takeIf { it in items.indices } ?: 0
        AppPopup.singleChoice(
            context = activity,
            title = title,
            items = items,
            checkedIndex = checked,
        ) { _, label ->
            onPicked(label)
        }
    }

    /**
     * 85 号：六处统一排序弹窗入口。行顺序 = 存储顺序（空 = 传入顺序），
     * 之后交给 [UnifiedOrderedTabsDialog]（形态同蓝本「分类页显示与排序」）。
     */
    private fun showOrderedTabsDialog(
        sectionIndex: Int,
        focusId: SettingId,
        title: String,
        rows: List<UnifiedOrderedTabsDialog.Row>,
        initialOrder: List<String>,
        initialShown: List<String>,
        allShownWhenEmpty: Boolean,
        onSaveOrder: (List<String>) -> Unit,
        onSaveShown: (List<String>) -> Unit,
        onReset: (() -> List<UnifiedOrderedTabsDialog.Row>)? = null,
        onResetShown: (() -> List<String>)? = null,
        extraActions: List<PopupAction> = emptyList(),
        allowToggle: Boolean = true,
        onRowClick: ((UnifiedOrderedTabsDialog.Row) -> Unit)? = null,
        minShown: Int = 1,
        maxShown: Int = Int.MAX_VALUE,
    ) {
        val orderedRows = blbl.cat3399.core.prefs.AppPrefs.applyOrder(rows, initialOrder) { it.key }
        val focusRow = initialOrder.firstOrNull()?.let { key -> rows.firstOrNull { it.key == key } }
        UnifiedOrderedTabsDialog.show(
            activity = activity,
            focusIndex = focusRow?.let { orderedRows.indexOf(it) }?.takeIf { it >= 0 } ?: 0,
            options =
                UnifiedOrderedTabsDialog.Options(
                    title = title,
                    rows = orderedRows,
                    initialOrder = initialOrder,
                    initialShown = initialShown,
                    allShownWhenEmpty = allShownWhenEmpty,
                    allowToggle = allowToggle,
                    minShown = minShown,
                    maxShown = maxShown,
                    onSaveOrder = onSaveOrder,
                    onSaveShown = onSaveShown,
                    onReset = onReset,
                    onResetShown = onResetShown,
                    onRowClick = onRowClick,
                    extraActions = extraActions,
                    onToast = { AppToast.show(activity, it) },
                    onDismiss = {
                        renderer.showSection(sectionIndex, focusId = focusId)
                    },
                ),
        )
    }

    /**
     * Manager for the 分类页 tabs; the saved key list doubles as the tab order
     * (see [CategoryZones.orderedZones]).
     *
     * Normal mode: OK toggles a zone's visibility, long-press enters the reorder mode.
     * Reorder mode: 遥控器上/下键移动当前分区，左/右键跳到相邻分区，返回键退出。
     *
     * Order changes and visibility toggles are applied in place (no dialog rebuild) so the list does
     * not flicker, and the moved row view stays attached so focus follows the zone.
     */
    private fun showCategoryTabsManager(
        sectionIndex: Int,
        focusId: SettingId,
    ) {
        val adjustModeHint = "调整模式：上/下键移动，左/右键换一项，返回键退出"

        fun keyOf(zone: Zone): String = CategoryZones.stableKeyFor(zone)

        fun persistOrder(keys: List<String>) {
            BiliClient.prefs.mainCategoryTabOrder = keys
        }

        fun persistShown(keys: List<String>) {
            BiliClient.prefs.mainCategoryVisibleTabs = keys
        }

        // The settings row summary is refreshed once on dismiss (below) instead of on every key
        // press: rebuilding the section behind the dialog on each D-pad move causes visible jank.

        class TabRowVh(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvLabel: TextView = itemView.findViewById(R.id.tv_label)
            private val tvCheck: TextView = itemView.findViewById(R.id.tv_check)
            private val normalTextColor: Int = tvLabel.currentTextColor
            private val adjustTextColor: Int = ThemeColor.resolve(itemView.context, R.attr.blblAccent, R.color.blbl_purple)

            fun bind(
                label: String,
                shown: Boolean,
                adjustMode: Boolean,
                restricted: Boolean,
                onClick: () -> Unit,
                onLongClick: () -> Unit,
                onMoveKey: (delta: Int) -> Unit,
                onNavigateKey: (delta: Int) -> Unit,
            ) {
                tvLabel.alpha = if (restricted && !adjustMode) 0.4f else 1f
                tvCheck.alpha = if (restricted && !adjustMode) 0.4f else 1f
                tvLabel.text = if (shown) label else "$label（已隐藏）"
                tvLabel.setTextColor(if (adjustMode) adjustTextColor else normalTextColor)
                tvCheck.visibility = if (shown) View.VISIBLE else View.GONE
                itemView.setOnClickListener { onClick() }
                itemView.setOnLongClickListener {
                    onLongClick()
                    true
                }
                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    if (!adjustMode) {
                        // Browsing: swallow left/right so focus stays inside the list.
                        keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    } else {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                onMoveKey(-1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                onMoveKey(1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                onNavigateKey(-1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                onNavigateKey(1)
                                true
                            }
                            else -> false
                        }
                    }
                }
            }
        }

        class TabRowAdapter(
            private val zones: MutableList<Zone>,
            private val shownKeys: MutableSet<String>,
            private val keyOf: (Zone) -> String,
            private val recyclerProvider: () -> RecyclerView?,
            private val onPersistOrder: (List<String>) -> Unit,
            private val onPersistShown: (List<String>) -> Unit,
            private val hint: String,
            private val onToast: (String) -> Unit,
        ) : RecyclerView.Adapter<TabRowVh>() {
            var adjustMode: Boolean = false
                private set

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabRowVh {
                val view = LayoutInflater.from(parent.context).inflate(R.layout.item_popup_choice, parent, false)
                return TabRowVh(view)
            }

            override fun onBindViewHolder(holder: TabRowVh, position: Int) {
                val zone = zones.getOrNull(position) ?: return
                holder.bind(
                    label = zone.title,
                    shown = keyOf(zone) in shownKeys,
                    adjustMode = adjustMode,
                    restricted = keyOf(zone) in shownKeys && shownKeys.size <= 1,
                    onClick = {
                        if (adjustMode) {
                            onToast(hint)
                        } else {
                            toggleVisibilityAt(holder.bindingAdapterPosition)
                        }
                    },
                    onLongClick = { toggleAdjustMode() },
                    onMoveKey = { delta -> moveZoneAt(holder.bindingAdapterPosition, delta) },
                    onNavigateKey = { delta -> focusSiblingRow(holder.bindingAdapterPosition, delta) },
                )
            }

            override fun getItemCount(): Int = zones.size

            fun toggleAdjustMode() {
                adjustMode = !adjustMode
                // Rebinding every row in place keeps the focused view attached.
                notifyItemRangeChanged(0, itemCount)
                if (adjustMode) onToast(hint)
            }

            fun exitAdjustMode() {
                if (!adjustMode) return
                adjustMode = false
                notifyItemRangeChanged(0, itemCount)
            }

            fun resetToDefault(nextZones: List<Zone>) {
                zones.clear()
                zones.addAll(nextZones)
                shownKeys.clear()
                shownKeys.addAll(zones.map(keyOf))
                notifyItemRangeChanged(0, itemCount)
            }

            private fun toggleVisibilityAt(position: Int) {
                val zone = zones.getOrNull(position) ?: return
                val key = keyOf(zone)
                if (key in shownKeys) {
                    if (shownKeys.size <= 1) {
                        onToast("至少保留一个显示中的分区")
                        return
                    }
                    shownKeys.remove(key)
                } else {
                    shownKeys.add(key)
                }
                notifyItemRangeChanged(0, itemCount)
                onPersistShown(zones.map(keyOf).filter { it in shownKeys })
            }

            private fun moveZoneAt(
                position: Int,
                delta: Int,
            ) {
                val target = position + delta
                if (position !in zones.indices || target !in zones.indices) {
                    onToast(if (delta < 0) "已经在最前" else "已经在最后")
                    return
                }
                zones.add(target, zones.removeAt(position))
                notifyItemMoved(position, target)
                onPersistOrder(zones.map(keyOf))
            }

            private fun focusSiblingRow(
                position: Int,
                delta: Int,
            ) {
                val target = position + delta
                if (target !in zones.indices) return
                val recycler = recyclerProvider() ?: return
                recycler.requestFocusAdapterPositionReliable(
                    position = target,
                    smoothScroll = false,
                    isAlive = { recycler.isAttachedToWindow },
                    onFocused = {},
                )
            }
        }

        var adapterRef: TabRowAdapter? = null
        var recyclerRef: RecyclerView? = null

        AppPopup.custom(
            context = activity,
            title = "分类页显示与排序（长按进入调整模式排序）",
            cancelable = true,
            actions =
                listOf(
                    PopupAction(
                        role = PopupActionRole.NEUTRAL,
                        text = "重置",
                        dismissOnClick = false,
                    ) {
                        BiliClient.prefs.mainCategoryTabOrder = emptyList()
                        BiliClient.prefs.mainCategoryVisibleTabs = emptyList()
                        adapterRef?.resetToDefault(CategoryZones.orderedZones(BiliClient.prefs))
                        AppToast.show(activity, "已恢复默认顺序")
                    },
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                ),
            preferredActionRole = PopupActionRole.NEGATIVE,
            autoFocus = true,
            onModalAttached = { modalRoot ->
                recyclerRef?.let { recycler ->
                    AppPopup.applyManagedListLayout(
                        modalRoot = modalRoot,
                        recycler = recycler,
                        itemCount = adapterRef?.itemCount ?: 0,
                        focusIndex = 0,
                    )
                }
            },
            onDismiss = {
                renderer.showSection(sectionIndex, focusId = focusId)
            },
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
            val zones = CategoryZones.orderedZones(BiliClient.prefs).toMutableList()
            val savedShown = BiliClient.prefs.mainCategoryVisibleTabs
            val shownKeys: MutableSet<String> =
                if (savedShown.isEmpty()) zones.mapTo(HashSet()) { keyOf(it) } else savedShown.toMutableSet()

            val recycler =
                LayoutInflater.from(dialogContext).inflate(R.layout.view_popup_choice_list, null, false) as RecyclerView
            recycler.layoutManager = LinearLayoutManager(dialogContext)
            recycler.itemAnimator = null
            recyclerRef = recycler
            val adapter =
                TabRowAdapter(
                    zones = zones,
                    shownKeys = shownKeys,
                    keyOf = ::keyOf,
                    recyclerProvider = { recyclerRef },
                    onPersistOrder = ::persistOrder,
                    onPersistShown = ::persistShown,
                    hint = adjustModeHint,
                    onToast = { AppToast.show(activity, it) },
                )
            adapterRef = adapter
            recycler.adapter = adapter

            recycler.post {
                val holder = recycler.findViewHolderForAdapterPosition(0)
                (holder?.itemView ?: recycler.getChildAt(0))?.requestFocus()
            }
            recycler
        }
    }

    private fun showPlayerOsdButtonsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val options =
            listOf(
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_PREV to "上一个",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_PLAY_PAUSE to "播放/暂停",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_NEXT to "下一个",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_SUBTITLE to "字幕",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_DANMAKU to "弹幕",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_COMMENTS to "评论",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_DETAIL to "视频详情页",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_UP to "UP主",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_LIKE to "点赞",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_COIN to "投币",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_FAV to "收藏",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_TO_VIEW to "稍后再看",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_LIST_PANEL to "列表",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_SPONSOR_SUBMIT to "提交空降片段",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_SKIP_SEGMENT to "跳过片段",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_VOTE_SEGMENT to "投票空降片段",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_CLOSE_PLAYER to "关闭播放器",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_AUDIO_ONLY to "仅音频",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_INTERACT to "互动",
                blbl.cat3399.core.prefs.AppPrefs.PLAYER_OSD_BTN_ADVANCED to "更多设置",
            )
        // 85 号：升级为统一排序列表（原为勾选弹窗）。playerOsdButtons 语义 = 有序启用集，
        // 顺序即控制栏按钮顺序；「更多设置」锁底由 normalizePlayerOsdButtons 保证。
        showOrderedTabsDialog(
            sectionIndex = sectionIndex,
            focusId = focusId,
            title = "控制栏按钮（长按进入调整模式排序）",
            rows = options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) },
            initialOrder = prefs.playerOsdButtons,
            initialShown = prefs.playerOsdButtons,
            allShownWhenEmpty = false,
            onSaveOrder = { prefs.playerOsdButtons = it },
            onSaveShown = { prefs.playerOsdButtons = it },
            onReset = {
                BiliClient.prefs.resetPlayerOsdButtons()
                options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) }
            },
            onResetShown = { BiliClient.prefs.playerOsdButtons },
        )
    }

    private fun showCardLongPressActionsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val options =
            listOf(
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_WATCH_LATER to "添加到稍后再看",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CONTENT_DISLIKE to "我不想看这个内容",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_UP_DISLIKE to "UP主不感兴趣",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_VISIT_UP to "访问UP主",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_TOO_MUCH to "此类内容过多",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_RECOMMENDED to "推荐过",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_BLOCK_UP to "拉黑UP主",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_INCOGNITO to "无痕模式",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_AI_SUMMARY to "AI总结",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CHANNEL_1 to "频道1",
                blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CHANNEL_2 to "频道2",
            )
        // 85 号：升级为统一排序列表（原为勾选弹窗）。cardLongPressActions 语义 = 有序启用集，顺序即菜单顺序。
        showOrderedTabsDialog(
            sectionIndex = sectionIndex,
            focusId = focusId,
            title = "普通视频卡片长按菜单按钮（长按进入调整模式排序）",
            rows = options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) },
            initialOrder = prefs.cardLongPressOrder,
            initialShown = prefs.cardLongPressActions,
            allShownWhenEmpty = false,
            onSaveOrder = { order ->
                prefs.cardLongPressOrder = order
                prefs.cardLongPressActions = orderedShownKeys(order, prefs.cardLongPressActions)
            },
            onSaveShown = { prefs.cardLongPressActions = it },
            maxShown = 8,
            onReset = {
                BiliClient.prefs.resetCardLongPressActions()
                options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) }
            },
            onResetShown = { BiliClient.prefs.cardLongPressActions },
        )
    }

    private fun showContextCardLongPressActionsDialog(sectionIndex: Int, focusId: SettingId, isToView: Boolean) {
        val prefs = BiliClient.prefs
        val options = buildList {
            if (isToView) add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CLEAR_PROGRESS to "清除观看进度")
            else add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_WATCH_LATER to "添加到稍后再看")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CONTENT_DISLIKE to "我不想看这个内容")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_UP_DISLIKE to "UP主不感兴趣")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_VISIT_UP to "访问UP主")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_TOO_MUCH to "此类内容过多")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_RECOMMENDED to "推荐过")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_BLOCK_UP to "拉黑UP主")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_INCOGNITO to "无痕模式")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_AI_SUMMARY to "AI总结")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CHANNEL_1 to "频道1")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_CHANNEL_2 to "频道2")
            add(blbl.cat3399.core.prefs.AppPrefs.CARD_ACTION_REMOVE to if (isToView) "从稍后再看列表删除" else "删除")
        }
        fun current() = if (isToView) prefs.toViewCardLongPressActions else prefs.listCardLongPressActions
        fun save(keys: List<String>) {
            if (isToView) prefs.toViewCardLongPressActions = keys else prefs.listCardLongPressActions = keys
        }
        showOrderedTabsDialog(
            sectionIndex = sectionIndex, focusId = focusId,
            title = if (isToView) "稍后再看页长按菜单按钮（长按进入调整模式排序）"
                    else "历史收藏播放器长按菜单按钮（长按进入调整模式排序）",
            rows = options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) },
            initialOrder = if (isToView) prefs.toViewCardLongPressOrder else prefs.listCardLongPressOrder,
            initialShown = current(), allShownWhenEmpty = false,
            maxShown = 8,
            onSaveOrder = { order ->
                if (isToView) prefs.toViewCardLongPressOrder = order else prefs.listCardLongPressOrder = order
                save(orderedShownKeys(order, current()))
            },
            onSaveShown = ::save,
            onReset = {
                if (isToView) prefs.resetToViewCardLongPressActions() else prefs.resetListCardLongPressActions()
                options.map { UnifiedOrderedTabsDialog.Row(it.first, it.second) }
            },
            onResetShown = ::current,
        )
    }

    private fun showPlayerCustomShortcutsDialog(sectionIndex: Int, focusId: SettingId) {
        fun keyLabel(keyCode: Int): String {
            val raw = runCatching { KeyEvent.keyCodeToString(keyCode) }.getOrNull()?.trim().orEmpty()
            if (raw.isBlank()) return keyCode.toString()
            val text = raw.removePrefix("KEYCODE_")
            return when {
                text.startsWith("NUMPAD_") && text.length == "NUMPAD_0".length -> "小键盘${text.last()}"
                text.length == 1 && text[0] in '0'..'9' -> text
                else -> text
            }
        }

        fun actionLabel(action: PlayerCustomShortcutAction): String = PlayerCustomShortcutCatalog.actionLabel(action)

        fun triggerLabel(trigger: PlayerCustomShortcutTrigger): String =
            when (trigger) {
                PlayerCustomShortcutTrigger.SHORT_PRESS -> "短按"
                PlayerCustomShortcutTrigger.LONG_PRESS -> "长按"
            }

        fun bindingLabel(binding: PlayerCustomShortcut): String =
            "${keyLabel(binding.keyCode)}（${triggerLabel(binding.trigger)}）→ ${actionLabel(binding.action)}"

        fun loadShortcuts(): List<PlayerCustomShortcut> = BiliClient.prefs.playerCustomShortcuts

        fun upsert(binding: PlayerCustomShortcut) {
            val prefs = BiliClient.prefs
            prefs.playerCustomShortcuts = PlayerCustomShortcutsStore.upsert(prefs.playerCustomShortcuts, binding)
            renderer.refreshSection(SettingId.PlayerCustomShortcuts)
        }

        fun removeBinding(keyCode: Int, trigger: PlayerCustomShortcutTrigger) {
            val prefs = BiliClient.prefs
            prefs.playerCustomShortcuts = PlayerCustomShortcutsStore.remove(prefs.playerCustomShortcuts, keyCode, trigger)
            renderer.refreshSection(SettingId.PlayerCustomShortcuts)
        }

        fun clearAll() {
            BiliClient.prefs.playerCustomShortcuts = PlayerCustomShortcutsStore.clear()
            renderer.refreshSection(SettingId.PlayerCustomShortcuts)
        }

        class ShortcutItemVh(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvLabel: TextView = itemView.findViewById(blbl.cat3399.R.id.tv_label)
            private val tvCheck: TextView = itemView.findViewById(blbl.cat3399.R.id.tv_check)

            fun bind(label: String, onClick: () -> Unit) {
                tvLabel.text = label
                tvCheck.visibility = View.GONE
                itemView.setOnClickListener { onClick() }
                itemView.setOnKeyListener { _, keyCode, event ->
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        ->
                            if (event.action == KeyEvent.ACTION_UP) {
                                onClick()
                                true
                            } else {
                                false
                            }

                        else -> false
                    }
                }
            }
        }

        class ShortcutListAdapter(
            private val list: List<PlayerCustomShortcut>,
            private val onItemClick: (PlayerCustomShortcut) -> Unit,
        ) : RecyclerView.Adapter<ShortcutItemVh>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShortcutItemVh {
                val view = LayoutInflater.from(parent.context).inflate(blbl.cat3399.R.layout.item_popup_choice, parent, false)
                return ShortcutItemVh(view)
            }

            override fun onBindViewHolder(holder: ShortcutItemVh, position: Int) {
                val item = list.getOrNull(position) ?: return
                holder.bind(
                    label = bindingLabel(item),
                    onClick = { onItemClick(item) },
                )
            }

            override fun getItemCount(): Int = list.size
        }

        class Controller {
            fun showManager(
                focusKeyCode: Int? = null,
                focusTrigger: PlayerCustomShortcutTrigger? = null,
            ) {
                var replacing = false
                val items = loadShortcuts()
                var recyclerForLayout: RecyclerView? = null
                val focusIndex =
                    if (items.isNotEmpty()) {
                        focusKeyCode?.let { key ->
                            items.indexOfFirst { it.keyCode == key && (focusTrigger == null || it.trigger == focusTrigger) }.takeIf { it >= 0 }
                        } ?: 0
                    } else {
                        0
                    }

                AppPopup.custom(
                    context = activity,
                    title = "自定义播放快捷键",
                    cancelable = true,
                    actions =
                        listOf(
                            PopupAction(
                                role = PopupActionRole.NEUTRAL,
                                text = "清空",
                                dismissOnClick = false,
                            ) {
                                if (items.isEmpty()) {
                                    AppToast.show(activity, "暂无快捷键")
                                    return@PopupAction
                                }
                                replacing = true
                                showClearConfirm(focusKeyCode = focusKeyCode, focusTrigger = focusTrigger)
                            },
                            PopupAction(
                                role = PopupActionRole.NEUTRAL,
                                text = "删除",
                                dismissOnClick = false,
                            ) {
                                if (items.isEmpty()) {
                                    AppToast.show(activity, "暂无快捷键")
                                    return@PopupAction
                                }
                                replacing = true
                                showDeletePicker(focusKeyCode = focusKeyCode, focusTrigger = focusTrigger)
                            },
                            PopupAction(
                                role = PopupActionRole.NEGATIVE,
                                text = "关闭",
                            ),
                            PopupAction(
                                role = PopupActionRole.POSITIVE,
                                text = "新建",
                                dismissOnClick = false,
                            ) {
                                replacing = true
                                showTriggerPicker()
                            },
                        ),
                    preferredActionRole = PopupActionRole.POSITIVE,
                    autoFocus = true,
                    onModalAttached = { modalRoot ->
                        recyclerForLayout?.let { recycler ->
                            AppPopup.applyManagedListLayout(
                                modalRoot = modalRoot,
                                recycler = recycler,
                                itemCount = items.size,
                                focusIndex = focusIndex,
                            )
                        }
                    },
                    onDismiss = {
                        if (!replacing) renderer.showSection(sectionIndex, focusId = focusId)
                    },
                ) { dialogContext ->
                    val recycler =
                        (LayoutInflater.from(dialogContext).inflate(blbl.cat3399.R.layout.view_popup_choice_list, null, false) as RecyclerView).apply {
                            layoutManager = LinearLayoutManager(dialogContext)
                            itemAnimator = null
                        }
                    recyclerForLayout = recycler

                    recycler.adapter =
                        ShortcutListAdapter(items) { picked ->
                            replacing = true
                            showActionPicker(keyCode = picked.keyCode, trigger = picked.trigger, currentAction = picked.action)
                        }

                    if (items.isNotEmpty()) {
                        recycler.scrollToPosition(focusIndex)
                        recycler.post {
                            val holder = recycler.findViewHolderForAdapterPosition(focusIndex)
                            (holder?.itemView ?: recycler.getChildAt(0))?.requestFocus()
                        }
                    }

                    recycler
                }
            }

            private fun showTriggerPicker() {
                var forward = false
                val triggers = listOf(PlayerCustomShortcutTrigger.SHORT_PRESS, PlayerCustomShortcutTrigger.LONG_PRESS)
                AppPopup.singleChoice(
                    context = activity,
                    title = "选择触发方式",
                    items = triggers.map(::triggerLabel),
                    checkedIndex = 0,
                    onDismiss = {
                        if (!forward) showManager()
                    },
                ) { which, _ ->
                    val trigger = triggers.getOrNull(which) ?: return@singleChoice
                    forward = true
                    showKeyCapture(trigger)
                }
            }

            private fun showKeyCapture(trigger: PlayerCustomShortcutTrigger) {
                var forward = false
                var captureView: TextView? = null
                AppPopup.custom(
                    context = activity,
                    title = "请按下要绑定的按键",
                    cancelable = true,
                    actions = emptyList(),
                    preferredActionRole = null,
                    autoFocus = false,
                    onModalAttached = {
                        captureView?.post { captureView?.requestFocus() }
                    },
                    onDismiss = {
                        if (!forward) showTriggerPicker()
                    },
                ) { dialogContext ->
                    val tv =
                        LayoutInflater.from(dialogContext)
                            .inflate(blbl.cat3399.R.layout.view_player_custom_shortcut_key_capture, null, false) as TextView
                    captureView = tv
                    tv.text = "请按下要绑定的按键\n（返回键取消）"
                    tv.setOnKeyListener { _, keyCode, event ->
                        if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                        if (event.repeatCount > 0) return@setOnKeyListener true

                        // Let the popup host handle these as "cancel/back".
                        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
                            return@setOnKeyListener false
                        }

                        if (keyCode == KeyEvent.KEYCODE_UNKNOWN || keyCode <= 0) return@setOnKeyListener true
                        if (PlayerCustomShortcutsStore.isForbiddenKeyCode(keyCode)) {
                            val msg =
                                when (keyCode) {
                                    KeyEvent.KEYCODE_DPAD_CENTER,
                                    KeyEvent.KEYCODE_ENTER,
                                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                                    -> "确认键不允许绑定，请换用其他按键"
                                    else -> "该按键不允许绑定"
                                }
                            AppToast.show(activity, msg)
                            return@setOnKeyListener true
                        }

                        val existing = loadShortcuts().firstOrNull { it.keyCode == keyCode && it.trigger == trigger }?.action
                        forward = true
                        showActionPicker(keyCode = keyCode, trigger = trigger, currentAction = existing)
                        true
                    }
                    tv
                }
            }

            private fun showActionPicker(
                keyCode: Int,
                trigger: PlayerCustomShortcutTrigger,
                currentAction: PlayerCustomShortcutAction?,
            ) {
                var forward = false
                val options = PlayerCustomShortcutCatalog.actionOptions()

                val checked =
                    options.indexOfFirst { it.type == currentAction?.type }
                        .takeIf { it >= 0 } ?: 0

                AppPopup.singleChoice(
                    context = activity,
                    title = "选择动作（${keyLabel(keyCode)} · ${triggerLabel(trigger)}）",
                    items = options.map { it.label },
                    checkedIndex = checked,
                    onDismiss = {
                        if (!forward) showManager(focusKeyCode = keyCode, focusTrigger = trigger)
                    },
                ) { which, _ ->
                    val picked = options.getOrNull(which) ?: return@singleChoice
                    if (picked.requiresValue) {
                        forward = true
                        showValuePicker(keyCode = keyCode, trigger = trigger, actionType = picked.type, currentAction = currentAction)
                        return@singleChoice
                    }

                    val action = PlayerCustomShortcutCatalog.createAction(picked.type) ?: return@singleChoice

                    forward = true
                    upsert(PlayerCustomShortcut(keyCode = keyCode, trigger = trigger, action = action))
                    showManager(focusKeyCode = keyCode, focusTrigger = trigger)
                }
            }

            private fun showValuePicker(
                keyCode: Int,
                trigger: PlayerCustomShortcutTrigger,
                actionType: String,
                currentAction: PlayerCustomShortcutAction?,
            ) {
                var forward = false
                val title = "${keyLabel(keyCode)}（${triggerLabel(trigger)}）→ ${PlayerCustomShortcutCatalog.actionTitle(actionType)}"

                fun cancelBackToActionPicker() {
                    if (!forward) showActionPicker(keyCode = keyCode, trigger = trigger, currentAction = currentAction)
                }

                val config =
                    PlayerCustomShortcutCatalog.valuePickerConfig(
                        type = actionType,
                        currentAction = currentAction,
                    ) ?: run {
                        AppToast.show(activity, "未知动作：$actionType")
                        showActionPicker(keyCode = keyCode, trigger = trigger, currentAction = currentAction)
                        return
                    }

                AppPopup.singleChoice(
                    context = activity,
                    title = title,
                    items = config.choices.map { it.label },
                    checkedIndex = config.checkedIndex,
                    onDismiss = { cancelBackToActionPicker() },
                ) { which, _ ->
                    val action = config.choices.getOrNull(which)?.action ?: return@singleChoice
                    forward = true
                    upsert(PlayerCustomShortcut(keyCode = keyCode, trigger = trigger, action = action))
                    showManager(focusKeyCode = keyCode, focusTrigger = trigger)
                }
            }

            private fun showDeletePicker(
                focusKeyCode: Int?,
                focusTrigger: PlayerCustomShortcutTrigger?,
            ) {
                var forward = false
                val items = loadShortcuts()
                val labels = items.map { bindingLabel(it) }
                val checked =
                    focusKeyCode?.let { k ->
                        items.indexOfFirst { it.keyCode == k && (focusTrigger == null || it.trigger == focusTrigger) }.takeIf { it >= 0 }
                    } ?: 0
                AppPopup.singleChoice(
                    context = activity,
                    title = "删除快捷键",
                    items = labels.ifEmpty { listOf("暂无快捷键") },
                    checkedIndex = checked,
                    onDismiss = {
                        if (!forward) showManager(focusKeyCode = focusKeyCode, focusTrigger = focusTrigger)
                    },
                ) { which, _ ->
                    val picked = items.getOrNull(which) ?: return@singleChoice
                    forward = true
                    removeBinding(picked.keyCode, picked.trigger)
                    showManager()
                }
            }

            private fun showClearConfirm(
                focusKeyCode: Int?,
                focusTrigger: PlayerCustomShortcutTrigger?,
            ) {
                var forward = false
                AppPopup.confirm(
                    context = activity,
                    title = "清空快捷键",
                    message = "确定清空所有自定义播放快捷键？",
                    positiveText = "清空",
                    negativeText = "取消",
                    cancelable = true,
                    onPositive = {
                        forward = true
                        clearAll()
                        showManager()
                    },
                    onNegative = {
                        forward = true
                        showManager(focusKeyCode = focusKeyCode, focusTrigger = focusTrigger)
                    },
                    onDismiss = {
                        if (!forward) showManager(focusKeyCode = focusKeyCode, focusTrigger = focusTrigger)
                    },
                )
            }
        }

        Controller().showManager()
    }

    private fun showCustomPageContentDialog(sectionIndex: Int, focusId: SettingId) {
        fun loadConfig(): CustomPageConfig = BiliClient.prefs.customPageConfig

        fun saveConfig(config: CustomPageConfig) {
            BiliClient.prefs.customPageConfig = config
            renderer.refreshSection(focusId)
        }

        class TabItemVh(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val tvLabel: TextView = itemView.findViewById(blbl.cat3399.R.id.tv_label)
            private val tvCheck: TextView = itemView.findViewById(blbl.cat3399.R.id.tv_check)
            private val adjustTextColor: Int = ThemeColor.resolve(itemView.context, blbl.cat3399.R.attr.blblAccent, blbl.cat3399.R.color.blbl_purple)
            private var normalTextColor: Int = -1

            fun bind(
                label: String,
                adjustMode: Boolean,
                onClick: () -> Unit,
                onLongClick: () -> Unit,
                onMoveKey: (delta: Int) -> Unit,
                onNavigateKey: (delta: Int) -> Unit,
            ) {
                if (normalTextColor == -1) normalTextColor = tvLabel.currentTextColor
                tvLabel.text = label
                tvLabel.setTextColor(if (adjustMode) adjustTextColor else normalTextColor)
                tvCheck.visibility = View.GONE
                itemView.setOnClickListener { onClick() }
                itemView.setOnLongClickListener {
                    onLongClick()
                    true
                }
                itemView.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_UP &&
                        (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                    ) {
                        onClick()
                        return@setOnKeyListener true
                    }
                    if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    if (!adjustMode) {
                        keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    } else {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                onMoveKey(-1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                onMoveKey(1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                onNavigateKey(-1)
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                onNavigateKey(1)
                                true
                            }
                            else -> false
                        }
                    }
                }
            }
        }

        class TabListAdapter(
            private val list: MutableList<CustomPageTabConfig>,
            private val recyclerProvider: () -> RecyclerView?,
            private val onItemClick: (CustomPageTabConfig) -> Unit,
            private val onMove: (fromIndex: Int, toIndex: Int) -> Unit,
            private val onToast: (String) -> Unit,
            private val hint: String,
        ) : RecyclerView.Adapter<TabItemVh>() {
            var adjustMode: Boolean = false
                private set

            fun toggleAdjustMode(): Boolean {
                adjustMode = !adjustMode
                notifyItemRangeChanged(0, itemCount)
                return adjustMode
            }

            fun exitAdjustMode() {
                if (!adjustMode) return
                adjustMode = false
                notifyItemRangeChanged(0, itemCount)
            }

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TabItemVh {
                val view = LayoutInflater.from(parent.context).inflate(blbl.cat3399.R.layout.item_popup_choice, parent, false)
                return TabItemVh(view)
            }

            override fun onBindViewHolder(holder: TabItemVh, position: Int) {
                val item = list.getOrNull(position) ?: return
                holder.bind(
                    label = CustomPageTabRegistry.settingsLabelForConfig(item),
                    adjustMode = adjustMode,
                    onClick = {
                        if (adjustMode) {
                            onToast(hint)
                        } else {
                            onItemClick(item)
                        }
                    },
                    onLongClick = {
                        if (toggleAdjustMode()) onToast(hint)
                    },
                    onMoveKey = { delta ->
                        val from = holder.bindingAdapterPosition
                        val to = from + delta
                        if (from !in list.indices || to !in list.indices) {
                            onToast(if (delta < 0) "已经在最前" else "已经在最后")
                        } else {
                            onMove(from, to)
                            notifyItemMoved(from, to)
                            // 焦点跟着被移动的行走
                            recyclerProvider()?.let { recycler ->
                                recycler.requestFocusAdapterPositionReliable(
                                    position = to,
                                    smoothScroll = false,
                                    isAlive = { recycler.isAttachedToWindow },
                                    onFocused = {},
                                )
                            }
                        }
                    },
                    onNavigateKey = { delta ->
                        val target = holder.bindingAdapterPosition + delta
                        if (target !in list.indices) return@bind
                        recyclerProvider()?.let { recycler ->
                            recycler.requestFocusAdapterPositionReliable(
                                position = target,
                                smoothScroll = false,
                                isAlive = { recycler.isAttachedToWindow },
                                onFocused = {},
                            )
                        }
                    },
                )
            }

            override fun getItemCount(): Int = list.size
        }

        class Controller {
            fun showManager(focusStableKey: String? = null) {
                var replacing = false
                val config = loadConfig()
                val tabs = config.tabs
                var recyclerForLayout: RecyclerView? = null
                val focusIndex =
                    if (tabs.isNotEmpty()) {
                        focusStableKey?.let { key ->
                            tabs.indexOfFirst { it.stableKey() == key }.takeIf { it >= 0 }
                        } ?: 0
                    } else {
                        0
                    }

                AppPopup.custom(
                    context = activity,
                    title = "自定义页内容（长按进入调整模式排序）",
                    cancelable = true,
                    actions =
                        listOf(
                            PopupAction(
                                role = PopupActionRole.NEUTRAL,
                                text = "清空",
                                dismissOnClick = false,
                            ) {
                                if (tabs.isEmpty()) {
                                    AppToast.show(activity, "暂无内容")
                                    return@PopupAction
                                }
                                replacing = true
                                showClearConfirm(focusStableKey = focusStableKey)
                            },
                            PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                            PopupAction(
                                role = PopupActionRole.POSITIVE,
                                text = "添加",
                                dismissOnClick = false,
                            ) {
                                replacing = true
                                showAddPicker()
                            },
                        ),
                    preferredActionRole = PopupActionRole.POSITIVE,
                    autoFocus = true,
                    onModalAttached = { modalRoot ->
                        recyclerForLayout?.let { recycler ->
                            AppPopup.applyManagedListLayout(
                                modalRoot = modalRoot,
                                recycler = recycler,
                                itemCount = tabs.size,
                                focusIndex = focusIndex,
                            )
                        }
                    },
                    onDismiss = {
                        if (!replacing) renderer.showSection(sectionIndex, focusId = focusId)
                    },
                    onBackPressed = {
                        val adapter = customPageAdjustAdapter
                        if (adapter != null && adapter.adjustMode) {
                            adapter.exitAdjustMode()
                            true
                        } else {
                            false
                        }
                    },
                ) { dialogContext ->
                    if (tabs.isEmpty()) {
                        return@custom (LayoutInflater.from(dialogContext)
                            .inflate(blbl.cat3399.R.layout.view_popup_message, null, false) as TextView).apply {
                            text = "暂无内容，按“添加”选择内容来源。"
                        }
                    }

                    val recycler =
                        (LayoutInflater.from(dialogContext).inflate(blbl.cat3399.R.layout.view_popup_choice_list, null, false) as RecyclerView).apply {
                            layoutManager = LinearLayoutManager(dialogContext)
                            itemAnimator = null
                        }
                    recyclerForLayout = recycler
                    val mutableTabs = tabs.toMutableList()
                    val toast: (String) -> Unit = { AppToast.show(activity, it) }
                    val listAdapter =
                        TabListAdapter(
                            list = mutableTabs,
                            recyclerProvider = { recyclerForLayout },
                            onItemClick = { picked ->
                                replacing = true
                                showDeleteConfirm(picked)
                            },
                            onMove = { fromIndex, toIndex ->
                                val item = mutableTabs.removeAt(fromIndex)
                                mutableTabs.add(toIndex, item)
                                saveConfig(loadConfig().copy(tabs = mutableTabs.toList()))
                            },
                            onToast = toast,
                            hint = "调整模式：上/下键移动，左/右键换一项，返回键退出",
                        )
                    recycler.adapter = listAdapter
                    customPageAdjustAdapter = listAdapter

                    recycler.scrollToPosition(focusIndex)
                    recycler.post {
                        val holder = recycler.findViewHolderForAdapterPosition(focusIndex)
                        (holder?.itemView ?: recycler.getChildAt(0))?.requestFocus()
                    }
                    recycler
                }
            }

            private var customPageAdjustAdapter: TabListAdapter? = null

            /** 85 号：排序挪到长按调整模式后，点行只做删除（原「上移/下移/删除」菜单取消）。 */
            private fun showDeleteConfirm(tab: CustomPageTabConfig) {
                var forward = false
                AppPopup.confirm(
                    context = activity,
                    title = "删除自定义页",
                    message = "确定删除「${CustomPageTabRegistry.settingsLabelForConfig(tab)}」？",
                    positiveText = "删除",
                    negativeText = "取消",
                    cancelable = true,
                    onPositive = {
                        forward = true
                        val current = loadConfig()
                        val nextTabs = current.tabs.filterNot { it.stableKey() == tab.stableKey() }
                        saveConfig(current.copy(tabs = nextTabs))
                        showManager(focusStableKey = nextTabs.firstOrNull()?.stableKey())
                    },
                    onNegative = {
                        forward = true
                        showManager(focusStableKey = tab.stableKey())
                    },
                    onDismiss = {
                        if (!forward) showManager(focusStableKey = tab.stableKey())
                    },
                )
            }

            private fun showAddPicker() {
                var forward = false
                val config = loadConfig()
                val groups = CustomPageTabRegistry.availableAddGroups(config)
                if (groups.isEmpty()) {
                    AppToast.show(activity, "可添加的来源已经用完")
                    showManager()
                    return
                }

                AppPopup.singleChoice(
                    context = activity,
                    title = "添加来源",
                    items = groups.map { it.label },
                    checkedIndex = 0,
                    onDismiss = {
                        if (!forward) showManager()
                    },
                ) { which, _ ->
                    val picked = groups.getOrNull(which) ?: return@singleChoice
                    forward = true
                    val directOption = picked.directOption
                    if (directOption != null) {
                        val current = loadConfig()
                        saveConfig(current.copy(tabs = current.tabs + directOption.config))
                        showManager(focusStableKey = directOption.config.stableKey())
                    } else if (picked.key == CustomPageTabRegistry.GROUP_SEARCH) {
                        showSearchTypePicker()
                    } else {
                        showAddLeafPicker(group = picked)
                    }
                }
            }

            private fun showSearchTypePicker() {
                var forward = false
                val config = loadConfig()
                val kinds = CustomPageTabRegistry.availableSearchSourceKinds(config)
                if (kinds.isEmpty()) {
                    AppToast.show(activity, "暂无可添加的搜索历史")
                    showAddPicker()
                    return
                }

                AppPopup.singleChoice(
                    context = activity,
                    title = "添加搜索页面",
                    items = kinds.map { it.label },
                    checkedIndex = 0,
                    onDismiss = {
                        if (!forward) showAddPicker()
                    },
                ) { which, _ ->
                    val picked = kinds.getOrNull(which) ?: return@singleChoice
                    forward = true
                    showSearchHistoryPicker(kind = picked)
                }
            }

            private fun showSearchHistoryPicker(kind: CustomPageSearchSourceKind) {
                var forward = false
                val config = loadConfig()
                val options = CustomPageTabRegistry.availableSearchHistoryOptions(kind.sourceType, config)
                if (options.isEmpty()) {
                    AppToast.show(activity, "该类别下暂无可添加的搜索历史")
                    showSearchTypePicker()
                    return
                }

                AppPopup.singleChoice(
                    context = activity,
                    title = "添加${kind.label}搜索",
                    items = options.map { it.label },
                    checkedIndex = 0,
                    onDismiss = {
                        if (!forward) showSearchTypePicker()
                    },
                ) { which, _ ->
                    val picked = options.getOrNull(which) ?: return@singleChoice
                    forward = true
                    val current = loadConfig()
                    saveConfig(current.copy(tabs = current.tabs + picked.config))
                    showManager(focusStableKey = picked.config.stableKey())
                }
            }

            private fun showAddLeafPicker(group: blbl.cat3399.feature.custom.CustomPageAddGroup) {
                var forward = false
                val config = loadConfig()
                val options = CustomPageTabRegistry.availableAddOptionsForGroup(group.key, config)
                if (options.isEmpty()) {
                    AppToast.show(activity, "该分类下暂无可添加页面")
                    showAddPicker()
                    return
                }

                AppPopup.singleChoice(
                    context = activity,
                    title = "添加${group.label}页面",
                    items = options.map { it.label },
                    checkedIndex = 0,
                    onDismiss = {
                        if (!forward) showAddPicker()
                    },
                ) { which, _ ->
                    val picked = options.getOrNull(which) ?: return@singleChoice
                    forward = true
                    val current = loadConfig()
                    saveConfig(current.copy(tabs = current.tabs + picked.config))
                    showManager(focusStableKey = picked.config.stableKey())
                }
            }

            private fun showClearConfirm(focusStableKey: String?) {
                var forward = false
                AppPopup.confirm(
                    context = activity,
                    title = "清空自定义页",
                    message = "确定清空所有自定义页内容？",
                    positiveText = "清空",
                    negativeText = "取消",
                    cancelable = true,
                    onPositive = {
                        forward = true
                        val current = loadConfig()
                        saveConfig(current.copy(tabs = emptyList()))
                        showManager()
                    },
                    onNegative = {
                        forward = true
                        showManager(focusStableKey = focusStableKey)
                    },
                    onDismiss = {
                        if (!forward) showManager(focusStableKey = focusStableKey)
                    },
                )
            }
        }

        Controller().showManager()
    }

    private fun showUserAgentDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        AppPopup.input(
            context = activity,
            title = "User-Agent",
            initial = prefs.userAgent,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_NORMAL,
            minLines = 3,
            positiveText = "保存",
            negativeText = "取消",
            neutralText = "恢复默认",
            validate = { text ->
                val ua = text.trim()
                if (ua.isBlank()) {
                    AppToast.show(activity, "User-Agent 不能为空")
                    false
                } else {
                    true
                }
            },
            onPositive = { text ->
                val ua = text.trim()
                prefs.userAgent = ua
                AppToast.show(activity, "已更新 User-Agent")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
            onNeutral = {
                prefs.userAgent = blbl.cat3399.core.prefs.AppPrefs.DEFAULT_UA
                AppToast.show(activity, "User-Agent 已恢复默认")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }

    private fun showPlayerAutoSkipServerBaseUrlDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        AppPopup.input(
            context = activity,
            title = "空降助手服务器地址",
            initial = prefs.playerAutoSkipServerBaseUrl,
            hint = "例如 https://bsbsb.top",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            minLines = 1,
            positiveText = "保存",
            negativeText = "取消",
            neutralText = "恢复默认",
            validate = { text ->
                val normalized = AppPrefs.normalizePlayerAutoSkipServerBaseUrl(text)
                if (normalized == null) {
                    AppToast.show(activity, "请输入有效的 http:// 或 https:// 地址")
                    false
                } else {
                    true
                }
            },
            onPositive = { text ->
                val url = AppPrefs.normalizePlayerAutoSkipServerBaseUrl(text) ?: return@input
                prefs.playerAutoSkipServerBaseUrl = url
                evictNetworkConnections()
                AppToast.show(activity, "已更新空降助手服务器地址")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
            onNeutral = {
                prefs.playerAutoSkipServerBaseUrl = AppPrefs.DEFAULT_PLAYER_AUTO_SKIP_SERVER_BASE_URL
                evictNetworkConnections()
                AppToast.show(activity, "服务器地址已恢复默认")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }

    // 写法参照 PiliPlus 的「用户ID」：显示当前编号，可手动填写（至少 30 位字母或数字），也可一键随机换一个。
    private fun showSponsorBlockPrivateUserIdDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        AppPopup.input(
            context = activity,
            title = "空降助手用户ID",
            initial = prefs.sponsorBlockPrivateUserId,
            hint = "至少 30 位，只能是英文字母和数字",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            minLines = 1,
            positiveText = "保存",
            negativeText = "取消",
            neutralText = "随机",
            validate = { text ->
                if (AppPrefs.isEditableSponsorBlockPrivateUserId(text)) {
                    true
                } else {
                    AppToast.show(activity, "用户ID要求至少 30 位，只能是英文字母和数字")
                    false
                }
            },
            onPositive = { text ->
                prefs.sponsorBlockPrivateUserId = text.trim()
                AppToast.show(activity, "已更新空降助手用户ID")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
            onNeutral = {
                prefs.sponsorBlockPrivateUserId = AppPrefs.newSponsorBlockPrivateUserId()
                AppToast.show(activity, "已换成新的随机用户ID")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }

    private fun showSponsorBlockYourInfoDialog() {
        val userId = BiliClient.prefs.sponsorBlockPrivateUserId
        launchIoJob(
            startToast = "正在查询空降助手…",
            failureLogMessage = "sponsorBlock yourInfo failed",
            failureToastPrefix = "查询失败",
            work = {
                val info = SponsorBlockApi.fetchUserInfo(userId)
                val status = SponsorBlockApi.checkStatus()
                info to status
            },
            onSuccess = { (info, status) ->
                val message =
                    buildString {
                        if (info == null) {
                            append("没有查到您的信息（可能还没有提交记录）")
                        } else {
                            append("您提交了 ${info.segmentCount} 个片段")
                            append("\n您为大家节省了 ${info.viewCount} 次")
                            append("\n大约节省了 ").append(formatSavedMinutes(info.minutesSaved))
                        }
                        append("\n服务器：").append(if (status) "正常" else "异常")
                    }
                AppPopup.message(
                    context = activity,
                    title = "空降助手 · 您的信息",
                    message = message,
                    positiveText = "关闭",
                )
            },
        )
    }

    private fun formatSavedMinutes(minutes: Double): String {
        val total = minutes.toLong().coerceAtLeast(0L)
        return when {
            total >= 1440 -> "${total / 1440} 天 ${(total % 1440) / 60} 小时"
            total >= 60 -> "${total / 60} 小时 ${total % 60} 分"
            else -> "$total 分钟"
        }
    }

    private fun showPlayerAutoSkipCategoryActionsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val options = SettingsText.playerAutoSkipSegmentCategoryOptions
        val actions = prefs.playerAutoSkipCategoryActions
        val items =
            options.map { (key, label) ->
                val mode = actions[key] ?: SponsorBlockActionMode.DISABLED
                "$label（${mode.label}）"
            }

        AppPopup.singleChoice(
            context = activity,
            title = "空降片段处理方式",
            items = items,
            checkedIndex = -1,
        ) { _, selected ->
            val index = items.indexOf(selected).takeIf { it >= 0 } ?: return@singleChoice
            val key = options[index].first
            showPlayerAutoSkipSingleCategoryDialog(
                title = options[index].second,
                current = prefs.playerAutoSkipCategoryActions[key] ?: SponsorBlockActionMode.DISABLED,
            ) { mode ->
                val updated = prefs.playerAutoSkipCategoryActions.toMutableMap()
                updated[key] = mode
                prefs.playerAutoSkipCategoryActions = updated
                renderer.showSection(sectionIndex, focusId = focusId)
            }
        }
    }

    private fun showPlayerAutoSkipSegmentColorsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val options = SettingsText.playerAutoSkipSegmentCategoryOptions
        val overrides = prefs.playerAutoSkipCategoryColors
        val items =
            options.map { (key, label) ->
                val custom = overrides[key]?.let { c -> SponsorBlockCategories.SEGMENT_COLOR_CHOICES.firstOrNull { it.first == c }?.second }
                val shown = custom ?: "默认"
                "$label（$shown）"
            }

        AppPopup.singleChoice(
            context = activity,
            title = "空降片段颜色",
            items = items,
            checkedIndex = -1,
        ) { _, selected ->
            val index = items.indexOf(selected).takeIf { it >= 0 } ?: return@singleChoice
            val key = options[index].first
            showPlayerAutoSkipColorPickDialog(
                title = options[index].second,
                current = overrides[key],
            ) { picked ->
                val updated = prefs.playerAutoSkipCategoryColors.toMutableMap()
                if (picked == null) {
                    updated.remove(key)
                } else {
                    updated[key] = picked
                }
                prefs.playerAutoSkipCategoryColors = updated
                renderer.showSection(sectionIndex, focusId = focusId)
            }
        }
    }

    private fun showPlayerAutoSkipColorPickDialog(
        title: String,
        current: Int?,
        onPicked: (Int?) -> Unit,
    ) {
        val choices = SponsorBlockCategories.SEGMENT_COLOR_CHOICES
        val items = mutableListOf("按类别默认").apply { choices.forEach { add(it.second) } }
        AppPopup.singleChoice(
            context = activity,
            title = title,
            items = items,
            checkedIndex = current?.let { c -> 1 + choices.indexOfFirst { it.first == c } } ?: 0,
        ) { _, selected ->
            val picked =
                when (selected) {
                    "按类别默认" -> null
                    else -> choices.firstOrNull { it.second == selected }?.first
                }
            onPicked(picked)
        }
    }

    private fun showPlayerAutoSkipSingleCategoryDialog(
        title: String,
        current: SponsorBlockActionMode,
        onPicked: (SponsorBlockActionMode) -> Unit,
    ) {
        val modes = SponsorBlockActionMode.ordered
        AppPopup.singleChoice(
            context = activity,
            title = title,
            items = modes.map(SponsorBlockActionMode::label),
            checkedIndex = modes.indexOf(current).takeIf { it >= 0 } ?: 0,
        ) { _, selected ->
            val mode = modes.firstOrNull { it.label == selected } ?: return@singleChoice
            onPicked(mode)
        }
    }

    private fun showPlayerShortSeekStepDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val options = AppPrefs.PLAYER_SHORT_SEEK_STEP_SECONDS_OPTIONS.toList()
        showChoiceDialog(
            title = "点按快进秒数",
            items = options.map(SettingsText::seekStepSecondsText),
            current = SettingsText.seekStepSecondsText(prefs.playerShortSeekStepSeconds),
        ) { selected ->
            val value =
                options.firstOrNull { SettingsText.seekStepSecondsText(it) == selected }
                    ?: AppPrefs.PLAYER_SHORT_SEEK_STEP_SECONDS_DEFAULT
            prefs.playerShortSeekStepSeconds = value
            renderer.showSection(sectionIndex, focusId = focusId)
        }
    }

    private fun showPlayerHoldScrubTraverseSecondsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        showPlayerHoldScrubSecondsDialog(
            title = "拖完整个视频所需时间",
            currentSeconds = prefs.playerHoldScrubTraverseSeconds,
            sectionIndex = sectionIndex,
            focusId = focusId,
        ) { value ->
            prefs.playerHoldScrubTraverseSeconds = value
        }
    }

    private fun showPlayerHoldScrubFixedStepSecondsDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        showPlayerHoldScrubSecondsDialog(
            title = "固定时间拖动进度条间隔",
            currentSeconds = prefs.playerHoldScrubFixedStepSeconds,
            sectionIndex = sectionIndex,
            focusId = focusId,
        ) { value ->
            prefs.playerHoldScrubFixedStepSeconds = value
        }
    }

    private fun showPlayerHoldScrubSecondsDialog(
        title: String,
        currentSeconds: Int,
        sectionIndex: Int,
        focusId: SettingId,
        onSelected: (Int) -> Unit,
    ) {
        val options = AppPrefs.PLAYER_HOLD_SCRUB_SECONDS_OPTIONS.toList()
        showChoiceDialog(
            title = title,
            items = options.map(SettingsText::seekStepSecondsText),
            current = SettingsText.seekStepSecondsText(currentSeconds),
        ) { selected ->
            val value =
                options.firstOrNull { SettingsText.seekStepSecondsText(it) == selected }
                    ?: AppPrefs.PLAYER_HOLD_SCRUB_SECONDS_DEFAULT
            onSelected(value)
            renderer.showSection(sectionIndex, focusId = focusId)
        }
    }

    private fun showClearLoginDialog(sectionIndex: Int, focusId: SettingId) {
        AppPopup.confirm(
            context = activity,
            title = activity.getString(R.string.clear_login_title),
            message = activity.getString(R.string.clear_login_message),
            positiveText = activity.getString(R.string.action_clear_all),
            negativeText = activity.getString(R.string.action_cancel),
            cancelable = true,
            onPositive = {
                BiliClient.accounts.clearAllAccountsAndCurrentSession(
                    appPrefs = BiliClient.prefs,
                    cookies = BiliClient.cookies,
                )
                AppToast.show(activity, "已清除登录状态")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }

    private fun showClearCacheDialog(sectionIndex: Int, focusId: SettingId) {
        if (clearCacheJob?.isActive == true) {
            AppToast.show(activity, "清理中…")
            return
        }
        if (testUpdateJob?.isActive == true) {
            AppToast.show(activity, "下载中，稍后再试")
            return
        }

        AppPopup.confirm(
            context = activity,
            title = "清理缓存",
            message = "确定清理缓存？",
            positiveText = "清理",
            negativeText = "取消",
            cancelable = true,
            onPositive = { startClearCache(sectionIndex, focusId) },
        )
    }

    private fun startClearCache(sectionIndex: Int, focusId: SettingId) {
        cacheSizeJob?.cancel()
        val popup =
            AppPopup.progress(
                context = activity,
                title = "清理中",
                status = "清理中…",
                negativeText = "取消",
                cancelable = false,
                onNegative = { clearCacheJob?.cancel() },
            )

        clearCacheJob =
            activity.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val dirs = listOfNotNull(activity.cacheDir, activity.externalCacheDir)
                        for (dir in dirs) {
                            for (child in (dir.listFiles() ?: emptyArray())) {
                                currentCoroutineContext().ensureActive()
                                runCatching { child.deleteRecursively() }
                            }
                        }
                    }

                    popup?.dismiss()
                    AppToast.show(activity, "已清理缓存")
                    state.cacheSizeBytes = 0L
                    renderer.showSection(sectionIndex, focusId = focusId)
                    updateCacheSize(force = true)
                } catch (_: CancellationException) {
                    popup?.dismiss()
                    AppToast.show(activity, "已取消")
                } catch (t: Throwable) {
                    AppLog.w("Settings", "clear cache failed: ${t.message}", t)
                    popup?.dismiss()
                    AppToast.showLong(activity, "清理失败")
                }
            }
    }

    private fun updateCacheSize(force: Boolean) {
        if (!force && state.cacheSizeBytes != null) return
        if (cacheSizeJob?.isActive == true) return
        cacheSizeJob =
            activity.lifecycleScope.launch {
                val size =
                    withContext(Dispatchers.IO) {
                        val dirs = listOfNotNull(activity.cacheDir, activity.externalCacheDir)
                        dirs.sumOf { dirChildrenSizeBytes(it) }.coerceAtLeast(0L)
                    }
                val old = state.cacheSizeBytes
                state.cacheSizeBytes = size
                if (old != size) {
                    renderer.showSection(state.currentSectionIndex, keepScroll = true)
                }
            }
    }

    private fun dirChildrenSizeBytes(dir: File): Long {
        val children = dir.listFiles() ?: return 0L
        var total = 0L
        val stack = ArrayDeque<File>(children.size)
        for (child in children) stack.add(child)
        while (stack.isNotEmpty()) {
            val file = stack.removeLast()
            if (!file.exists()) continue
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            } else {
                val nested = file.listFiles() ?: continue
                for (n in nested) stack.add(n)
            }
        }
        return total.coerceAtLeast(0L)
    }

    private fun ensureTestUpdateChecked(force: Boolean, refreshUi: Boolean = true, promptIfUpdate: Boolean = false) {
        if (testUpdateJob?.isActive == true) return
        if (testUpdateCheckJob?.isActive == true) return
        if (state.testUpdateCheckState is TestUpdateCheckState.Checking) return

        val now = System.currentTimeMillis()
        val last = state.testUpdateCheckedAtMs
        val hasFreshResult =
            !force &&
                last > 0 &&
                now - last < SettingsConstants.UPDATE_CHECK_TTL_MS &&
                state.testUpdateCheckState !is TestUpdateCheckState.Idle &&
                state.testUpdateCheckState !is TestUpdateCheckState.Checking
        if (hasFreshResult) return

        state.testUpdateCheckState = TestUpdateCheckState.Checking
        if (refreshUi) renderer.refreshAboutSectionKeepPosition()

        testUpdateCheckJob =
            activity.lifecycleScope.launch {
                try {
                    val update = ApkUpdater.fetchLatestUpdate()
                    val latest = update.versionName
                    val current = BuildConfig.VERSION_NAME
                    state.testUpdateCheckState =
                        if (ApkUpdater.isRemoteNewer(latest, current)) {
                            TestUpdateCheckState.UpdateAvailable(update)
                        } else {
                            TestUpdateCheckState.Latest(latest)
                        }
                    state.testUpdateCheckedAtMs = System.currentTimeMillis()
                    if (promptIfUpdate && state.testUpdateCheckState is TestUpdateCheckState.UpdateAvailable) {
                        ApkUpdateFlow.showUpdatePrompt(activity, update) { selectedUpdate ->
                            startTestUpdateDownload(selectedUpdate.versionName)
                        }
                    }
                } catch (_: CancellationException) {
                    return@launch
                } catch (t: Throwable) {
                    state.testUpdateCheckState = TestUpdateCheckState.Error(t.message ?: "检查失败")
                    state.testUpdateCheckedAtMs = System.currentTimeMillis()
                }
                renderer.refreshAboutSectionKeepPosition()
            }
    }

    private fun startTestUpdateDownload(latestVersionHint: String? = null) {
        if (testUpdateJob?.isActive == true) {
            AppToast.show(activity, "正在下载更新…")
            return
        }

        testUpdateJob =
            ApkUpdateFlow.startDownloadAndInstall(
                activity = activity,
                latestVersionHint = latestVersionHint,
                apkUrl = latestVersionHint?.let(ApkUpdater::apkUrlFor),
            ) { latestVersion, isNewer ->
                if (!isNewer && latestVersionHint == null) state.testUpdateCheckState = TestUpdateCheckState.Latest(latestVersion)
                state.testUpdateCheckedAtMs = System.currentTimeMillis()
                renderer.refreshAboutSectionKeepPosition()
            }
                ?: return
    }

    private fun showLinkDialog(title: String, url: String) {
        AppPopup.custom(
            context = activity,
            title = title,
            cancelable = true,
            actions =
                listOf(
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "复制链接") {
                        copyToClipboard(label = title, text = url, toastText = "已复制$title")
                    },
                    PopupAction(role = PopupActionRole.POSITIVE, text = "打开链接") { openUrl(url) },
                ),
            preferredActionRole = PopupActionRole.POSITIVE,
            content = { dialogContext ->
                val tv =
                    android.view.LayoutInflater.from(dialogContext)
                        .inflate(blbl.cat3399.R.layout.view_popup_message, null, false) as TextView
                tv.text = url
                tv
            },
        )
    }

    private fun openUrl(url: String) {
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW).setData(Uri.parse(url)))
        }.onFailure {
            AppToast.show(activity, "无法打开链接")
        }
    }

    private fun copyToClipboard(label: String, text: String, toastText: String? = null) {
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            AppToast.show(activity, "无法访问剪贴板")
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        AppToast.show(activity, toastText ?: "已复制：$text")
    }

    private fun upsertGaiaVtokenCookie(token: String) {
        val expiresAt = System.currentTimeMillis() + 12 * 60 * 60 * 1000L
        val cookie =
            Cookie.Builder()
                .name("x-bili-gaia-vtoken")
                .value(token)
                .domain("bilibili.com")
                .path("/")
                .expiresAt(expiresAt)
                .secure()
                .build()
        BiliClient.cookies.upsert(cookie)
    }

    private fun showGaiaVgateDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        val now = System.currentTimeMillis()
        val tokenCookie = BiliClient.cookies.getCookie("x-bili-gaia-vtoken")
        val tokenOk = tokenCookie != null && tokenCookie.expiresAt > now
        val expiresAt = tokenCookie?.expiresAt ?: -1L

        val vVoucher = prefs.gaiaVgateVVoucher.orEmpty().trim()
        val hasVoucher = vVoucher.isNotBlank()
        val savedAt = prefs.gaiaVgateVVoucherSavedAtMs

        val msg =
            buildString {
                append("用于处理播放接口返回 v_voucher 的人机验证（极验）。")
                append("\n\n")
                append("当前票据：")
                append(if (tokenOk) "有效" else "无/已过期")
                if (tokenOk && expiresAt > 0L) {
                    append("\n")
                    append("过期时间：").append(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", expiresAt))
                }
                append("\n\n")
                append("v_voucher：")
                append(if (hasVoucher) "已记录" else "暂无")
                if (hasVoucher && savedAt > 0L) {
                    append("\n")
                    append("记录时间：").append(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", savedAt))
                }
            }

        AppPopup.custom(
            context = activity,
            title = "风控验证",
            cancelable = true,
            actions =
                listOf(
                    PopupAction(role = PopupActionRole.NEGATIVE, text = "关闭"),
                    PopupAction(role = PopupActionRole.NEUTRAL, text = "编辑 v_voucher") {
                        showGaiaVgateVoucherDialog(sectionIndex, focusId)
                    },
                    PopupAction(role = PopupActionRole.POSITIVE, text = if (hasVoucher) "开始验证" else "粘贴 v_voucher") {
                        if (hasVoucher) {
                            gaiaVgateLauncher.launch(
                                Intent(activity, GaiaVgateActivity::class.java)
                                    .putExtra(GaiaVgateActivity.EXTRA_V_VOUCHER, vVoucher),
                            )
                        } else {
                            showGaiaVgateVoucherDialog(sectionIndex, focusId)
                        }
                    },
                ),
            preferredActionRole = PopupActionRole.POSITIVE,
            content = { dialogContext ->
                val tv =
                    android.view.LayoutInflater.from(dialogContext)
                        .inflate(blbl.cat3399.R.layout.view_popup_message, null, false) as TextView
                tv.text = msg
                tv
            },
        )
    }

    private fun showGaiaVgateVoucherDialog(sectionIndex: Int, focusId: SettingId) {
        val prefs = BiliClient.prefs
        AppPopup.input(
            context = activity,
            title = "编辑 v_voucher",
            initial = prefs.gaiaVgateVVoucher.orEmpty(),
            hint = "粘贴 v_voucher",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL,
            minLines = 1,
            positiveText = "保存",
            negativeText = "取消",
            neutralText = "清除",
            onPositive = { text ->
                val v = text.trim()
                prefs.gaiaVgateVVoucher = v.takeIf { it.isNotBlank() }
                prefs.gaiaVgateVVoucherSavedAtMs = if (v.isNotBlank()) System.currentTimeMillis() else -1L
                AppToast.show(activity, if (v.isNotBlank()) "已保存 v_voucher" else "已清除 v_voucher")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
            onNeutral = {
                prefs.gaiaVgateVVoucher = null
                prefs.gaiaVgateVVoucherSavedAtMs = -1L
                AppToast.show(activity, "已清除 v_voucher")
                renderer.showSection(sectionIndex, focusId = focusId)
            },
        )
    }
}
