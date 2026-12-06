package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.local.AppPreferences
import android.content.Context
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.vault.VaultArchiveDocument
import com.ye.zhijiantheater.util.TheaterDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

internal val TheaterUiState.isOfflineReadOnly: Boolean
    get() = connection.isOfflineCache && !connection.standaloneMode && session.theater?.canSend == false

internal class VaultCoordinator(
    private val vault: VaultRepository, private val host: TheaterCoordinatorHost,
    private val saveSelectedModel: suspend (String) -> Unit, private val saveNovelModel: suspend (String, String) -> Unit,
    private val isStreamSlotBusy: () -> Boolean = { false },
    private val shareArchive: suspend (VaultArchiveDocument) -> Unit = { error("文档分享尚未配置") },
    private val refreshBookshelf: () -> Unit = {},
) {
    constructor(vault: VaultRepository, host: TheaterCoordinatorHost, prefs: AppPreferences,
        saveNovelModel: suspend (String, String) -> Unit, isStreamSlotBusy: () -> Boolean,
        context: Context, refreshBookshelf: () -> Unit) :
        this(vault, host, prefs::setSelectedModel, saveNovelModel, isStreamSlotBusy, { archive ->
            val document = withContext(Dispatchers.IO) {
                TheaterDocuments.publish(context, archive.fileName, "text/markdown", archive.content)
            }
            TheaterDocuments.share(context, document, "分享手机分支")
        }, refreshBookshelf)

    private val scope get() = host.scope
    private val state get() = host.state
    private fun showToast(message: String) = host.showToast(message)
    private var transition: Job? = null
    private var operation: Job? = null
    private var refresh: Job? = null

    private fun publish(summary: VaultLocalSummary) {
        state.update { it.copy(connection = it.connection.copy(vaultSummary = summary)) }
    }

    fun withWritableTheater(freeText: Boolean = false, action: () -> Unit) {
        val current = state.value
        when {
            current.connection.standaloneMode && operation?.isActive == true -> return showToast("金库处理中，请稍候")
            transition?.isActive == true -> return showToast("正在切换手机独立模式，请稍候")
            current.session.theater?.activeSource == "local" && !current.connection.standaloneMode &&
                !current.connection.isOfflineCache -> return showToast("本章待回传，请先同步到 Mac 或进入手机独立模式")
            current.isOfflineReadOnly -> return showToast("离线只读剧场，请连接 Mac 或切换手机独立模式后再操作")
        }
        if (!freeText || !current.connection.isLocalWorkspace) return action()
        if (busy()) return
        if (standaloneModel("", current.relay.relays) == null) {
            showToast("先接上一个 AI 模型，就能立即发送这一句")
            host.emitEffect(TheaterEffect.OpenByokWizard)
            return
        }
        val prologue = current.session.prologueStatus?.takeUnless { it.handedOff }
        if (prologue != null && !host.isSessionVisible(prologue.bookId, prologue.sessionId)) return
        action()
        // sendMessage reserves the stream slot synchronously only for an accepted turn.
        if (prologue == null || !isStreamSlotBusy()) return
        state.update { it.copy(session = it.session.copy(prologueStatus = prologue.copy(handedOff = true))) }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                vault.markPrologueHandedOff(prologue.bookId, prologue.sessionId)
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) {
                if (host.isSessionVisible(prologue.bookId, prologue.sessionId)) host.refreshTheater(silent = true)
                showToast(error.message ?: "序章接棒失败")
            }
        }
    }

    private fun busy(): Boolean = state.value.session.busyForModeSwitch(isStreamSlotBusy())

    fun setStandaloneMode(enabled: Boolean) {
        if (state.value.connection.isLocalWorkspace) return
        if (busy()) return showToast("请先等待或停止当前生成")
        if (enabled == state.value.connection.standaloneMode) return
        transition?.cancel()
        val nav = host.navigationId
        val pid = host.activeProjectId
        if (!enabled) {
            state.update { it.copy(connection = it.connection.copy(standaloneMode = false),
                session = it.session.copy(theater = it.session.theater?.copy(canSend = false))) }
            if (state.value.route == AppRoute.THEATER && pid.isNotBlank()) host.refreshTheater(silent = false)
            showToast("已退出手机独立模式")
            return
        }
        transition = scope.launch {
            try {
                val relays = vault.listUsableRelays()
                val summary = vault.getSummary()
                publish(summary)
                if (relays.isEmpty()) return@launch showToast("本机密钥库暂无可用中转配置，请先连接 Mac 导出中转 Key")
                host.prefsMutex.withLock {
                    if (nav != host.navigationId) return@launch
                    if (busy()) return@launch showToast("请先等待或停止当前生成")
                    val picked = standaloneModel(host.effectiveModel(), relays)
                        ?: return@launch showToast("请在 Mac 端为已导出的中转站设置至少一个模型 ID")
                    saveSelectedModel(picked)
                    if (pid.isNotBlank()) saveNovelModel(pid, picked)
                    if (nav != host.navigationId) return@launch
                    if (busy()) return@launch showToast("请先等待或停止当前生成")
                    state.update { it.copy(connection = it.connection.copy(standaloneMode = true, isOfflineCache = true,
                        config = it.connection.config.copy(selectedModel = picked)), relay = it.relay.copy(relays = relays),
                        session = it.session.copy(theater = it.session.theater?.copy(canSend = false))) }
                }
                if (state.value.route == AppRoute.THEATER && pid.isNotBlank()) {
                    host.loadTheaterInternal(pid, host.desiredSessionId, host.desiredSource, silent = false)
                }
                showToast("已进入手机独立模式（本机中转直连）")
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { showToast("切换手机独立模式失败，请检查本地金库") }
        }
    }

    private var lastNotice: VaultConnectionNotice? = null

    fun onGatewayConnected() = refreshSummary(notify = true)

    fun refreshSummary(notify: Boolean = false) {
        refresh?.cancel()
        refresh = scope.launch {
            try {
                val gateway = vault.gatewayId
                val summary = vault.getSummary().copy(syncing = operation?.isActive == true)
                if (gateway != vault.gatewayId) return@launch
                publish(summary)
                val notice = VaultConnectionNotice.from(gateway, summary)
                if (notice == null) lastNotice = null
                if (notify && notice != null && notice != lastNotice) {
                    lastNotice = notice
                    showToast("本地金库待回传 ${summary.pendingPushSessionCount} 章 · ${summary.pendingPushSaveCount} 次存档，${summary.divergedBooks.size} 本分叉")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { showToast("无法读取本地金库摘要") }
        }
    }

    fun syncLocalVault() = runOperation("正在同步本地小说金库") {
        val report = try { vault.syncAll() }
        catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) {
            refreshAfterSync(emptyList())
            throw failure
        }
        refreshAfterSync(report.promotedSessions)
        val forkNotice = if (report.divergedArchiveBooks.isEmpty()) "" else
            "；${report.divergedArchiveBooks.size} 本本地存档已与 Mac 分叉，已保留本机头存档"
        "同步 ${report.syncedBooks} 本，跳过 ${report.skippedBooks} 本，失败 ${report.failedBooks.size} 本；图片失败 ${report.failedAssets} 张$forkNotice"
    }

    internal suspend fun refreshAfterSync(promotions: List<VaultSessionPromotion>) {
        val current = state.value
        if (current.route == AppRoute.BOOKSHELF) return refreshBookshelf()
        if (current.route != AppRoute.THEATER) return
        val target = host.desiredSessionId ?: current.session.theater?.activeSessionId
        val project = host.activeProjectId
        val nav = host.navigationId
        val promoted = promotions.find { it.legacyProjectId == project && it.localSessionId == target }?.remoteSessionId
            ?: target?.takeIf { it.startsWith("local_") }?.let { vault.promotedSessionId(project, it) }
        if (host.navigationId != nav || host.activeProjectId != project || state.value.route != AppRoute.THEATER) return
        if (promoted == null) {
            host.refreshTheater(silent = true)
            return
        }
        if (target != null && current.reader.readingAnchorSessionKey == "$project:$target") {
            current.reader.savedReadingAnchor?.let { vault.savePhoneReadingAnchor(project, target, it) }
        }
        if (host.navigationId != nav || host.activeProjectId != project ||
            (host.desiredSessionId ?: state.value.session.theater?.activeSessionId) != target) return
        host.desiredSessionId = promoted
        host.desiredSource = "app"
        state.update { it.copy(connection = it.connection.copy(standaloneMode = false)) }
        host.loadTheaterInternal(project, promoted, "app", silent = false)
    }

    fun exportDivergedArchive(bookId: String) = runOperation("正在导出手机分支") {
        val document = vault.exportDivergedArchive(bookId)
        shareArchive(document)
        "已保存到 Documents/指尖剧场/${document.fileName}"
    }

    fun adoptMacArchiveHead(bookId: String) = runOperation("正在切回 Mac 存档") {
        if (!vault.adoptMacArchiveHead(bookId)) return@runOperation "Mac 快照尚未就绪，请先同步"
        val online = !state.value.connection.isOfflineCache && !state.value.connection.standaloneMode
        val report = try {
            if (online) vault.refreshBook(bookId) else null
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) {
            refreshAfterSync(emptyList())
            return@runOperation "已保留手机分支并切回 Mac 头，最新元数据待重连同步"
        }
        refreshAfterSync(report?.promotedSessions.orEmpty())
        if (report?.failedBooks?.isNotEmpty() == true) "已切回 Mac 头，部分书目待重新同步" else "已保留手机分支并切回 Mac 头"
    }

    fun exportRelayKeysToVault() = runOperation("正在加密保存中转 Key") {
        "已加密保存 ${vault.exportRelayKeysOnce().count} 个中转 Key"
    }

    private fun runOperation(progress: String, action: suspend () -> String) {
        if (operation?.isActive == true) return
        if (state.value.connection.standaloneMode && busy()) return showToast("请先等待当前本地生成完成")
        operation = scope.launch {
            publish(state.value.connection.vaultSummary.copy(syncing = true))
            showToast(progress)
            try { showToast(action()) }
            catch (cancel: CancellationException) { throw cancel }
            catch (http: GatewayHttpException) { showToast(http.message ?: "金库操作失败，请检查网关连接后重试") }
            catch (error: Exception) { showToast("金库操作失败，请检查网关连接后重试") }
            finally {
                publish(state.value.connection.vaultSummary.copy(syncing = false))
                refreshSummary()
            }
        }
    }
}
