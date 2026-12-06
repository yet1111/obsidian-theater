package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.DirectRelayTestResult
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.prologue.PrologueStatus
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow

/** Local operations are scoped by the repository's active workspace owner. */
interface WorkspaceVaultPort {
    suspend fun ensureProloguesSeeded()
    suspend fun prologueStatus(projectId: String, sessionId: String, hasUsableModel: Boolean): PrologueStatus?
    fun playPrologueChoice(projectId: String, sessionId: String, choiceId: String, requestId: String): Flow<ChatStreamEvent>
    suspend fun resetPrologueSession(projectId: String): Boolean
    suspend fun markPrologueHandedOff(projectId: String, sessionId: String)
    suspend fun testAdhocRelay(protocol: String, baseUrl: String, apiKey: String): DirectRelayTestResult
    suspend fun readOfflineBootstrap(workspace: Workspace): BootstrapResponse?
    suspend fun readOfflineTheater(projectId: String, sessionId: String?, source: String?, limit: Int): TheaterResponse?
    suspend fun readOfflineLoreEntry(projectId: String, entryId: String): LoreEntryDetailResponse?
    suspend fun resolveLocalBlobForImagePath(urlOrPath: String): File?
    suspend fun savePhoneReadingAnchor(project: String, localId: String, anchor: ReadingAnchor): Boolean
    suspend fun promotedSessionId(projectId: String, localId: String): String?
    suspend fun getSummary(syncing: Boolean = false): VaultLocalSummary
    suspend fun listUsableRelays(): List<RelayProfile>
    suspend fun hasUsableRelays(): Boolean
    suspend fun readStandaloneTheater(projectId: String, sessionId: String?, source: String?, limit: Int): TheaterResponse?
    suspend fun createLocalSession(projectId: String, title: String, model: String, recapText: String): CreateSessionResponse
    suspend fun updateLocalSession(projectId: String, sessionId: String, title: String?, archived: Boolean?, model: String?): GenericOkResponse
    suspend fun selectLocalSwipeVariant(projectId: String, sessionId: String, msgId: String, variantId: String): SwipeSelectResponse
    suspend fun localRequestStatus(projectId: String, sessionId: String, requestId: String): RequestStatusResponse
    fun cancelLocalStream(sessionId: String): GenericOkResponse
    fun streamLocalTurn(projectId: String, sessionId: String, message: String, model: String? = null, requestId: String? = null,
        directorNotes: List<String> = emptyList(), mode: String = "normal", targetMsgId: String? = null,
        targetUserMsgId: String? = null): Flow<ChatStreamEvent>

    suspend fun listLocalRelays(): List<RelayProfile>
    suspend fun upsertLocalRelay(id: String?, name: String, protocol: String, baseUrl: String, apiKey: String?,
        defaultModel: String, models: List<String>, reasoningEffort: String, temperature: Double?, maxTokens: Int?,
        enabled: Boolean, systemPromptMode: String = "system"): RelayProfile
    suspend fun patchLocalRelay(id: String, reasoningEffort: String? = null, protocol: String? = null,
        systemPromptMode: String? = null): RelayProfile?
    suspend fun deleteLocalRelay(id: String)
    suspend fun testLocalRelay(id: String): DirectRelayTestResult
    suspend fun updateLocalTheaterPref(projectId: String, change: TheaterPrefChange): GenericOkResponse
    suspend fun updateLocalHighlight(projectId: String, item: HighlightItem, add: Boolean): GenericOkResponse
    suspend fun importLocalGalleryImage(
        projectId: String,
        openStream: () -> InputStream,
        label: String,
        stagingDir: File,
    ): VaultImportedImageResult
    suspend fun setLocalRoleAvatar(projectId: String, fileOrSceneRef: String, isHeroine: Boolean): VaultMediaUpdateResult
    suspend fun renameLocalGalleryImage(projectId: String, fileOrSceneRef: String, newLabel: String): GenericOkResponse
    suspend fun deleteLocalGalleryImages(projectId: String, targets: List<VaultImageTarget>): VaultDeleteImagesResult
    suspend fun getLocalImageRelayStatus(): ImageRelayStatus
    suspend fun saveLocalImageRelay(protocol: String, baseUrl: String, apiKey: String, model: String): ImageRelaySaveResponse
    suspend fun clearLocalImageRelay(): ImageRelayStatus
    suspend fun testLocalImageRelay(protocol: String, baseUrl: String, apiKey: String): DirectRelayTestResult
    suspend fun generateLocalScene(
        projectId: String,
        sessionId: String = "",
        msgId: String = "",
        regenerateOfSceneId: String = "",
        style: String = "cinematic",
        framing: String = "duo",
        aspect: String = "landscape",
        customNote: String = "",
    ): SceneGenerateResponse
    suspend fun readLocalUsageLedger(projectId: String, activeSessionId: String,
        todayStartMs: Long = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()): UsageLedgerResponse
}

interface MacVaultSyncPort {
    suspend fun syncAll(workspace: Workspace.Mac, downloadAssets: Boolean = true): VaultSyncReport
    suspend fun refreshBook(workspace: Workspace.Mac, bookId: String): VaultSyncReport
    suspend fun exportRelayKeysOnce(workspace: Workspace.Mac, profileIds: List<String>? = null): VaultRelayExportResult
    suspend fun exportDivergedArchive(workspace: Workspace.Mac, id: String): VaultArchiveDocument
    suspend fun adoptMacArchiveHead(workspace: Workspace.Mac, bookId: String): Boolean
}
