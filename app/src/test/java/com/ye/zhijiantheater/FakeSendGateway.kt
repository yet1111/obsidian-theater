package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.StreamSendOptions
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import com.ye.zhijiantheater.ui.SendGatewayPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

internal class FakeSendGateway : SendGatewayPort {
    val notes = mutableMapOf<String, List<String>>()
    val options = mutableMapOf<String, StreamSendOptions>()
    val disk = mutableMapOf<String, List<SendReceipt>>()
    val persisted = mutableListOf<SendReceipt>()
    val calls = mutableListOf<String>()
    var cards = emptyList<VolumeColophonCard>()
    var source: Flow<ChatStreamEvent> = emptyFlow()
    var create: suspend () -> CreateSessionResponse = {
        CreateSessionResponse(ok = true, session = UnifiedSession(id = "new", source = "app"))
    }
    var onArchive: suspend () -> Unit = {}
    var onSaveReceipts: suspend () -> Unit = {}
    var verify: suspend (String) -> RequestStatusResponse = { RequestStatusResponse(ok = true, requestId = it) }

    override suspend fun saveSendDirectorNotes(projectId: String, requestId: String, notes: List<String>) {
        calls += "notes"
        this.notes[requestId] = notes
    }

    override suspend fun getSendDirectorNotes(projectId: String, requestId: String) = notes[requestId].orEmpty()

    override suspend fun deleteSendDirectorNotes(projectId: String, requestId: String) {
        notes.remove(requestId)
        calls += "deleteNotes"
    }

    override suspend fun saveSendOptions(projectId: String, requestId: String, options: StreamSendOptions) {
        calls += "options"
        this.options[requestId] = options
    }

    override suspend fun getSendOptions(projectId: String, requestId: String) = options[requestId] ?: StreamSendOptions()

    override suspend fun deleteSendOptions(projectId: String, requestId: String) {
        options.remove(requestId)
        calls += "deleteOptions"
    }

    override suspend fun savePendingReceipts(projectId: String, list: List<SendReceipt>) {
        onSaveReceipts()
        disk[projectId] = list.toList()
        persisted += list
    }

    override suspend fun createSession(projectId: String, title: String?, model: String?, recapText: String?, sourceHint: String): CreateSessionResponse {
        calls += "create:${recapText.orEmpty()}"
        return create()
    }

    override suspend fun updateSession(
        sessionId: String, source: String, title: String?, archived: Boolean?, model: String?,
    ): GenericOkResponse {
        calls += "archive:$sessionId:$archived"
        onArchive()
        return GenericOkResponse(ok = true)
    }

    override fun streamChat(projectId: String, sessionId: String?, message: String, model: String?, requestId: String?,
        directorNotes: List<String>, mode: String, targetMsgId: String?, targetUserMsgId: String?): Flow<ChatStreamEvent> {
        calls += "stream:$message:$mode"
        return source
    }

    override suspend fun cancelChat(sessionId: String) = GenericOkResponse(ok = true)

    override suspend fun getRequestStatus(sessionId: String, requestId: String): RequestStatusResponse {
        calls += "verify"
        return verify(requestId)
    }

    override suspend fun selectSwipeVariant(sessionId: String, msgId: String, variantId: String) = SwipeSelectResponse(ok = true)

    override suspend fun getVolumeColophons(projectId: String) = cards

    override suspend fun saveVolumeColophons(projectId: String, cards: List<VolumeColophonCard>) {
        calls += "colophon"
        this.cards = cards
    }
}
