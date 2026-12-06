package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.vault.VaultRepository

internal class StandaloneSendGateway(
    localState: SendGatewayPort,
    private val vault: VaultRepository,
    private val activeProjectId: () -> String,
) : SendGatewayPort by localState {
    constructor(repo: TheaterRepository, vault: VaultRepository, activeProjectId: () -> String) :
        this(RepositorySendGateway(repo), vault, activeProjectId)

    override suspend fun createSession(projectId: String, title: String?, model: String?, recapText: String?, sourceHint: String) =
        vault.createLocalSession(projectId, title.orEmpty(), model.orEmpty(), recapText.orEmpty())

    override suspend fun updateSession(sessionId: String, source: String, title: String?, archived: Boolean?, model: String?) =
        if (source == "local" || sessionId.startsWith("local_")) vault.updateLocalSession(activeProjectId(), sessionId, title, archived, model)
        else GenericOkResponse(false, "手机独立模式仅可修改本机章节")

    override fun streamChat(projectId: String, sessionId: String?, message: String, model: String?, requestId: String?,
        directorNotes: List<String>, mode: String, targetMsgId: String?, targetUserMsgId: String?) =
        vault.streamLocalTurn(projectId, sessionId.orEmpty(), message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId)

    override suspend fun cancelChat(sessionId: String) = vault.cancelLocalStream(sessionId)

    override suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) =
        vault.selectLocalSwipeVariant(activeProjectId(), sessionId, msgId, variantId)

    override suspend fun getRequestStatus(sessionId: String, requestId: String) =
        vault.localRequestStatus(activeProjectId(), sessionId, requestId)
}

internal class RoutingSendGateway(
    private val online: SendGatewayPort,
    private val standalone: SendGatewayPort,
    private val isStandalone: () -> Boolean,
) : SendGatewayPort {
    private fun route(sessionId: String = "", source: String = "") =
        if (isStandalone() || sessionId.startsWith("local_") || source == "local") standalone else online


    override suspend fun saveSendDirectorNotes(projectId: String, requestId: String, notes: List<String>) =
        route().saveSendDirectorNotes(projectId, requestId, notes)

    override suspend fun getSendDirectorNotes(
        projectId: String,
        requestId: String,
    ) =
        route().getSendDirectorNotes(projectId, requestId)

    override suspend fun deleteSendDirectorNotes(
        projectId: String,
        requestId: String,
    ) =
        route().deleteSendDirectorNotes(projectId, requestId)

    override suspend fun saveSendOptions(projectId: String, requestId: String, options: StreamSendOptions) =
        route().saveSendOptions(projectId, requestId, options)

    override suspend fun getSendOptions(projectId: String, requestId: String) =
        route().getSendOptions(projectId, requestId)

    override suspend fun deleteSendOptions(
        projectId: String,
        requestId: String,
    ) =
        route().deleteSendOptions(projectId, requestId)

    override suspend fun savePendingReceipts(
        projectId: String,
        list: List<SendReceipt>,
    ) =
        route().savePendingReceipts(projectId, list)

    override suspend fun createSession(projectId: String, title: String?, model: String?, recapText: String?, sourceHint: String) =
        route(source = sourceHint).createSession(projectId, title, model, recapText, sourceHint)

    override suspend fun updateSession(
        sessionId: String,
        source: String,
        title: String?,
        archived: Boolean?,
        model: String?,
    ) =
        route(sessionId, source).updateSession(sessionId, source, title, archived, model)

    override fun streamChat(
        projectId: String,
        sessionId: String?,
        message: String,
        model: String?,
        requestId: String?,
        directorNotes: List<String>,
        mode: String,
        targetMsgId: String?,
        targetUserMsgId: String?,
    ) =
        route(sessionId.orEmpty()).streamChat(projectId, sessionId, message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId)

    override suspend fun cancelChat(sessionId: String) =
        route(sessionId).cancelChat(sessionId)

    override suspend fun getRequestStatus(
        sessionId: String,
        requestId: String,
    ) =
        route(sessionId).getRequestStatus(sessionId, requestId)

    override suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) =
        route(sessionId).selectSwipeVariant(sessionId, msgId, variantId)

    override suspend fun getVolumeColophons(projectId: String) =
        route().getVolumeColophons(projectId)

    override suspend fun saveVolumeColophons(
        projectId: String,
        cards: List<VolumeColophonCard>,
    ) =
        route().saveVolumeColophons(projectId, cards)
}
