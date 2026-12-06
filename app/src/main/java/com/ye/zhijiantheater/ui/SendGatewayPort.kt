package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import kotlinx.coroutines.flow.Flow

internal interface SendGatewayPort {
    suspend fun saveSendDirectorNotes(projectId: String, requestId: String, notes: List<String>)
    suspend fun getSendDirectorNotes(projectId: String, requestId: String): List<String>
    suspend fun deleteSendDirectorNotes(projectId: String, requestId: String)
    suspend fun saveSendOptions(projectId: String, requestId: String, options: StreamSendOptions)
    suspend fun getSendOptions(projectId: String, requestId: String): StreamSendOptions
    suspend fun deleteSendOptions(projectId: String, requestId: String)
    suspend fun savePendingReceipts(projectId: String, list: List<SendReceipt>)
    suspend fun createSession(
        projectId: String,
        title: String? = null,
        model: String? = null,
        recapText: String? = null,
        sourceHint: String = "",
    ): CreateSessionResponse
    suspend fun updateSession(
        sessionId: String,
        source: String,
        title: String? = null,
        archived: Boolean? = null,
        model: String? = null,
    ): GenericOkResponse
    fun streamChat(
        projectId: String,
        sessionId: String?,
        message: String,
        model: String?,
        requestId: String? = null,
        directorNotes: List<String> = emptyList(),
        mode: String = "normal",
        targetMsgId: String? = null,
        targetUserMsgId: String? = null,
    ): Flow<ChatStreamEvent>
    suspend fun cancelChat(sessionId: String): GenericOkResponse
    suspend fun getRequestStatus(sessionId: String, requestId: String): RequestStatusResponse
    suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String): SwipeSelectResponse
    suspend fun getVolumeColophons(projectId: String): List<VolumeColophonCard>
    suspend fun saveVolumeColophons(projectId: String, cards: List<VolumeColophonCard>)
}

internal class RepositorySendGateway(private val repo: TheaterRepository) : SendGatewayPort {

    override suspend fun saveSendDirectorNotes(projectId: String, requestId: String, notes: List<String>) =
        repo.saveSendDirectorNotes(projectId, requestId, notes)

    override suspend fun getSendDirectorNotes(
        projectId: String,
        requestId: String,
    ) =
        repo.getSendDirectorNotes(projectId, requestId)

    override suspend fun deleteSendDirectorNotes(
        projectId: String,
        requestId: String,
    ) =
        repo.deleteSendDirectorNotes(projectId, requestId)

    override suspend fun saveSendOptions(projectId: String, requestId: String, options: StreamSendOptions) =
        repo.saveSendOptions(projectId, requestId, options)

    override suspend fun getSendOptions(projectId: String, requestId: String) =
        repo.getSendOptions(projectId, requestId)

    override suspend fun deleteSendOptions(
        projectId: String,
        requestId: String,
    ) =
        repo.deleteSendOptions(projectId, requestId)

    override suspend fun savePendingReceipts(
        projectId: String,
        list: List<SendReceipt>,
    ) =
        repo.savePendingReceipts(projectId, list)

    override suspend fun createSession(projectId: String, title: String?, model: String?, recapText: String?, sourceHint: String) =
        repo.createSession(projectId, title, model, recapText)

    override suspend fun updateSession(
        sessionId: String,
        source: String,
        title: String?,
        archived: Boolean?,
        model: String?,
    ) =
        repo.updateSession(sessionId, source, title, archived, model)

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
        repo.streamChat(projectId, sessionId, message, model, requestId, directorNotes, mode, targetMsgId, targetUserMsgId)

    override suspend fun cancelChat(sessionId: String) =
        repo.cancelChat(sessionId)

    override suspend fun getRequestStatus(
        sessionId: String,
        requestId: String,
    ) =
        repo.getRequestStatus(sessionId, requestId)

    override suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) =
        repo.selectSwipeVariant(sessionId, msgId, variantId)

    override suspend fun getVolumeColophons(projectId: String) =
        repo.getVolumeColophons(projectId)

    override suspend fun saveVolumeColophons(
        projectId: String,
        cards: List<VolumeColophonCard>,
    ) =
        repo.saveVolumeColophons(projectId, cards)
}
