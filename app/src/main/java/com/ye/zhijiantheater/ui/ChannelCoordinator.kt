package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.GatewayAuthException
import com.ye.zhijiantheater.data.relay.DirectSystemPromptMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import java.io.IOException
import kotlinx.coroutines.sync.withLock

object NovelModelResolver {
    fun isValid(model: String, availableModels: List<ModelOption>, relays: List<RelayProfile>): Boolean {
        if (model.isBlank()) return false
        if (model.startsWith("relay:")) {
            val parts = model.split(':', limit = 3)
            return parts.size == 3 && parts[2].isNotBlank() && relays.any { it.id == parts[1] && it.enabled }
        }
        return availableModels.any { it.id == model } || (availableModels.isEmpty() && model == ModelDefaults.FALLBACK_MODEL_ID)
    }

    fun resolve(savedNovelModel: String, sessionModel: String, globalModel: String,
        availableModels: List<ModelOption>, relays: List<RelayProfile>): String =
        listOf(savedNovelModel, sessionModel, globalModel).firstOrNull { isValid(it, availableModels, relays) }
            ?: availableModels.firstOrNull { !it.id.startsWith("relay:") }?.id
            ?: relays.firstOrNull { it.enabled && it.defaultModel.isNotBlank() }?.let { "relay:${it.id}:${it.defaultModel}" }
            ?: ModelDefaults.FALLBACK_MODEL_ID
}

/** Owns channel requests; independent generations prevent old responses replacing a newer selection. */
internal class ChannelCoordinator(
    private val repo: TheaterRepository,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<TheaterUiState>,
    private val showToast: (String) -> Unit,
    private val selectModel: (ModelOption) -> Unit,
    private val applyFallbackModel: (ModelOption) -> Unit = selectModel,
    private val cacheDiagnostics: RelayCacheDiagnosticsCoordinator,
) {
    private var relayTestJob: Job? = null
    private val relayTestSeq = AtomicLong(0)
    private val relayRefreshSeq = AtomicLong(0)
    private val relayMutationSeq = AtomicLong(0)
    private val ccsSeq = AtomicLong(0)
    private val deepSeq = AtomicLong(0)
    private val ledgerSeq = AtomicLong(0)
    private fun TheaterUiState.withProfiles(updated: RelayState): TheaterUiState {
        val progress = session.prologueStatus ?: return copy(relay = updated)
        return copy(relay = updated, session = session.copy(prologueStatus =
            progress.copy(hasUsableModel = standaloneModel("", updated.relays) != null)))
    }

    fun refreshRelays() {
        if (_state.value.relay.busy || _state.value.relay.ccsImporting) return
        val revision = relayMutationSeq.get()
        val seq = relayRefreshSeq.incrementAndGet()
        scope.launch {
            try {
                val standalone = _state.value.connection.standaloneMode
                val res = if (_state.value.connection.isLocalWorkspace) RelayListResponse(true, repo.vault?.listLocalRelays().orEmpty())
                    else if (standalone) RelayListResponse(true, repo.vault?.listUsableRelays().orEmpty()) else repo.loadRelays()
                if (standalone != _state.value.connection.standaloneMode) return@launch
                if (seq != relayRefreshSeq.get() || revision != relayMutationSeq.get()) return@launch
                if (res.ok) {
                    _state.update { it.withProfiles(it.relay.copy(relays = res.relays, actionError = null)) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (seq == relayRefreshSeq.get() && revision == relayMutationSeq.get()) _state.update { it.copy(
                    relay = it.relay.copy(actionError = err.message),
                ) }
            }
        }
    }

    fun saveRelayProfile(
        id: String?,
        name: String,
        protocol: String,
        baseUrl: String,
        apiKey: String?,
        defaultModel: String,
        models: List<String>,
        reasoningEffort: String,
        temperature: Double?,
        maxTokens: Int?,
        enabled: Boolean,
        systemPromptMode: String = "system",
        onSaved: () -> Unit = {},
    ) {
        if (_state.value.relay.busy || _state.value.relay.ccsImporting) return
        id?.let(cacheDiagnostics::suspendProfile)
        relayMutationSeq.incrementAndGet()
        relayRefreshSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.copy(busy = true)) }
        scope.launch {
            _state.update { it.copy(relay = it.relay.copy(busy = true, actionError = null)) }
            try {
                val res = repo.upsertRelay(
                    id, name, protocol, baseUrl, apiKey, defaultModel, models, reasoningEffort,
                    temperature, maxTokens, enabled, systemPromptMode,
                )
                if (!res.ok) throw IllegalStateException(res.error ?: "保存中转站配置失败")
                _state.update { it.withProfiles(it.relay.copy(relays = res.relays, busy = false, actionError = null, testState = Async.Idle)) }
                showToast("已保存中转站「${res.relay?.name ?: name}」")
                onSaved()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                _state.update { it.copy(relay = it.relay.copy(busy = false, actionError = err.message ?: "保存失败")) }
                showToast(err.message ?: "保存中转站配置失败")
            } finally {
                id?.let(cacheDiagnostics::resumeProfile)
            }
        }
    }

    fun updateRelayEffort(profile: RelayProfile, effort: String) {
        if (profile.id.isBlank() || profile.reasoningEffort == effort || _state.value.relay.busy || _state.value.relay.ccsImporting) return
        relayMutationSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.copy(busy = true)) }
        // Optimistic UI update so pill switch feels instant
        _state.update { cur ->
            cur.copy(
                relay = cur.relay.copy(
                    relays = cur.relay.relays.map { if (it.id == profile.id) it.copy(reasoningEffort = effort) else it },
                ),
            )
        }
        scope.launch {
            try {
                val res = repo.patchRelayEffort(profile.id, effort)
                if (!res.ok) throw IllegalStateException(res.error ?: "思考强度保存失败")
                _state.update { it.withProfiles(it.relay.copy(relays = res.relays, busy = false)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                _state.update { it.copy(relay = it.relay.copy(busy = false)) }
                refreshRelays()
                showToast(err.message ?: "思考强度同步失败")
            }
        }
    }

    fun updateRelayProtocol(profile: RelayProfile, protocol: String) {
        val clean = protocol.trim().lowercase()
        if (profile.id.isBlank() || profile.protocol.lowercase() == clean || _state.value.relay.busy || _state.value.relay.ccsImporting) return
        cacheDiagnostics.suspendProfile(profile.id)
        relayMutationSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.copy(busy = true)) }
        _state.update { cur ->
            cur.copy(
                relay = cur.relay.copy(
                    relays = cur.relay.relays.map { if (it.id == profile.id) it.copy(protocol = clean) else it },
                ),
            )
        }
        scope.launch {
            try {
                val res = repo.patchRelayProtocol(profile.id, clean)
                if (!res.ok) throw IllegalStateException(res.error ?: "接入协议切换失败")
                _state.update { it.withProfiles(it.relay.copy(relays = res.relays, busy = false)) }
                val label = when (clean) {
                    "anthropic" -> "Anthropic"
                    "gemini" -> "Gemini 原生"
                    else -> "OpenAI 兼容"
                }
                showToast("「${profile.name}」已切换为 $label")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                _state.update { it.copy(relay = it.relay.copy(busy = false)) }
                refreshRelays()
                showToast(err.message ?: "接入协议同步失败")
            } finally {
                cacheDiagnostics.resumeProfile(profile.id)
            }
        }
    }

    fun updateRelaySystemPromptMode(profile: RelayProfile, mode: String) {
        val relay = _state.value.relay
        if (profile.id.isBlank() || relay.busy || relay.ccsImporting) return
        val previous = relay.relays.firstOrNull { it.id == profile.id } ?: return
        val clean = DirectSystemPromptMode.fromWireOrDefault(mode).wire
        if (previous.systemPromptMode == clean) return
        relayMutationSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.withSystemPromptMode(profile.id, clean, busy = true)) }
        scope.launch {
            try {
                val res = repo.patchRelaySystemPromptMode(profile.id, clean)
                _state.update { it.withProfiles(it.relay.confirmSystemPromptMode(profile.id, clean, res)) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                _state.update { it.copy(relay = it.relay.withSystemPromptMode(profile.id, previous.systemPromptMode, busy = false)) }
                refreshRelays()
                showToast(err.message ?: "人设提示位置同步失败")
            }
        }
    }

    fun deleteRelayProfile(id: String) {
        if (_state.value.relay.busy || _state.value.relay.ccsImporting) return
        cacheDiagnostics.suspendProfile(id)
        relayMutationSeq.incrementAndGet()
        relayRefreshSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.copy(busy = true)) }
        scope.launch {
            _state.update { it.copy(relay = it.relay.copy(busy = true, actionError = null)) }
            try {
                val res = repo.deleteRelay(id)
                if (!res.ok) throw IllegalStateException(res.error ?: "删除中转站失败")
                val cur = _state.value
                val effectiveModel = cur.connection.config.selectedModel.ifBlank { cur.session.theater?.activeModel.orEmpty() }
                val fallbackNeeded = effectiveModel.startsWith("relay:$id:") ||
                    cur.session.theater?.activeModel?.startsWith("relay:$id:") == true
                _state.update { it.withProfiles(it.relay.copy(relays = res.relays, busy = false)) }
                if (fallbackNeeded) {
                    val fallback = if (cur.connection.isLocalWorkspace) {
                        val nextModel = standaloneModel("", res.relays).orEmpty()
                        ModelOption(nextModel, nextModel.ifBlank { "接入模型" })
                    } else _state.value.connection.models.firstOrNull { it.id == ModelDefaults.FALLBACK_MODEL_ID }
                        ?: _state.value.connection.models.firstOrNull()
                        ?: ModelOption(ModelDefaults.FALLBACK_MODEL_ID, ModelDefaults.FALLBACK_MODEL_LABEL)
                    applyFallbackModel(fallback)
                }
                showToast("已删除中转站配置")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                _state.update { it.copy(relay = it.relay.copy(busy = false, actionError = err.message)) }
                showToast(err.message ?: "删除失败")
            } finally {
                cacheDiagnostics.resumeProfile(id)
            }
        }
    }

    fun testRelayProfile(id: String?, protocol: String, baseUrl: String, apiKey: String?) {
        if (_state.value.relay.busy || _state.value.relay.ccsImporting) return
        val revision = relayMutationSeq.get()
        val seq = relayTestSeq.incrementAndGet()
        relayTestJob?.cancel()
        relayTestJob = scope.launch {
            _state.update { it.copy(relay = it.relay.copy(actionError = null, testState = Async.Loading())) }
            try {
                val res = repo.testRelay(id, protocol, baseUrl, apiKey)
                if (seq != relayTestSeq.get()) return@launch
                if (!res.ok) throw IllegalStateException(res.error ?: "测速失败")
                _state.update {
                    it.copy(
                        relay = it.relay.copy(
                            relays = if (res.relays.isNotEmpty() && revision == relayMutationSeq.get()) res.relays else it.relay.relays,
                            actionError = null,
                            testState = Async.Success(res),
                        ),
                    )
                }
                showToast(res.note.ifBlank { "中转站连通成功（${res.latencyMs}ms）" })
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (seq != relayTestSeq.get()) return@launch
                _state.update { it.copy(
                    relay = it.relay.copy(actionError = null, testState = it.relay.testState.toError(err.message ?: "测速失败")),
                ) }
                showToast(err.message ?: "连接测试失败")
            }
        }
    }

    fun clearRelayTestState() {
        relayTestSeq.incrementAndGet()
        relayTestJob?.cancel()
        relayTestJob = null
        _state.update { it.copy(relay = it.relay.copy(actionError = null, testState = Async.Idle)) }
    }

    fun selectRelayModel(profile: RelayProfile, upstreamModelId: String) {
        val cleanModel = upstreamModelId.trim()
        if (profile.id.isBlank() || cleanModel.isEmpty() || _state.value.relay.relays.none { it.id == profile.id && it.enabled }) return
        selectModel(ModelOption(id = "relay:${profile.id}:$cleanModel", label = "${profile.name} · $cleanModel"))
    }


    fun refreshCcsChannels() {
        if (_state.value.connection.isLocalWorkspace || _state.value.connection.standaloneMode) return
        val seq = ccsSeq.incrementAndGet()
        _state.update { it.copy(relay = it.relay.copy(ccsState = it.relay.ccsState.toLoading())) }
        scope.launch {
            try {
                val result = repo.ccsChannels()
                if (seq != ccsSeq.get()) return@launch
                if (!result.ok) error(result.error ?: "读取 CC-Switch 频道失败")
                _state.update { it.copy(
                    relay = it.relay.copy(ccsAvailable = result.available, ccsState = Async.Success(result.channels)),
                ) }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) {
                if (seq == ccsSeq.get()) _state.update { it.copy(
                    relay = it.relay.copy(ccsState = it.relay.ccsState.toError(failure.message ?: "读取或导入频道失败")),
                ) }
            }
        }
    }

    fun importCcsChannels(ccsRefs: List<String>) {
        if (_state.value.connection.isLocalWorkspace) return
        if (_state.value.relay.ccsImporting || _state.value.relay.busy || ccsRefs.isEmpty()) return
        relayMutationSeq.incrementAndGet()
        _state.update { it.copy(
            relay = it.relay.copy(
                ccsImporting = true,
                ccsState = it.relay.ccsState.dataOrNull?.let { Async.Success(it) } ?: Async.Idle,
            ),
        ) }
        ccsSeq.incrementAndGet()
        relayRefreshSeq.incrementAndGet()
        scope.launch {
            try {
                val result = repo.importCcsChannels(ccsRefs.distinct())
                if (!result.ok) error(result.error ?: "导入频道失败")
                _state.update { it.copy(relay = it.relay.copy(relays = result.relays, ccsImporting = false)) }
                refreshCcsChannels()
                showToast("已导入 ${result.importedCount} 个频道，更新 ${result.updatedCount} 个")
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { _state.update { it.copy(
                relay = it.relay.copy(ccsImporting = false, ccsState = it.relay.ccsState.toError(failure.message ?: "读取或导入频道失败")),
            ) } }
        }
    }

    fun deepTestRelayProfile(profile: RelayProfile, modelOverride: String? = null) {
        if (_state.value.connection.isLocalWorkspace) return testRelayProfile(profile.id, profile.protocol, profile.baseUrl, null)
        if (_state.value.relay.busy || _state.value.relay.ccsImporting) return
        val seq = deepSeq.incrementAndGet()
        val relayRevision = relayMutationSeq.get()
        _state.update { it.copy(relay = it.relay.copy(deepTestingId = profile.id, deepTestResult = null, actionError = null)) }
        scope.launch {
            try {
                val result = repo.deepTestRelay(profile.id, modelOverride)
                if (seq != deepSeq.get()) return@launch
                _state.update { it.copy(
                    relay = it.relay.copy(
                        deepTestingId = null,
                        deepTestResult = result,
                        relays = if (result.relays.isNotEmpty() && relayRevision == relayMutationSeq.get()) result.relays else it.relay.relays,
                        actionError = if (result.ok) null else result.error ?: result.detail,
                    ),
                ) }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) {
                if (seq == deepSeq.get()) _state.update { it.copy(
                    relay = it.relay.copy(deepTestingId = null, actionError = failure.message),
                ) }
            }
        }
    }

    fun refreshUsageLedger() {
        if (_state.value.connection.standaloneMode && !_state.value.connection.isLocalWorkspace) return
        val seq = ledgerSeq.incrementAndGet()
        val theater = _state.value.session.theater.takeIf { _state.value.route == AppRoute.THEATER }
        val project = theater?.project?.id.orEmpty()
        val session = theater?.activeSessionId.orEmpty()
        val route = _state.value.route
        fun current() = seq == ledgerSeq.get() && _state.value.route == route && (route != AppRoute.THEATER ||
            _state.value.session.theater?.let { it.project.id == project && it.activeSessionId == session } == true)
        _state.update { it.copy(relay = it.relay.copy(usageLedgerState = it.relay.usageLedgerState.toLoading())) }
        scope.launch {
            try {
                val result = repo.loadUsageLedger(project, session)
                if (!result.ok) error(result.error ?: "读取用量记录失败")
                if (current()) _state.update { it.copy(relay = it.relay.copy(usageLedgerState = Async.Success(result))) }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) {
                if (current()) _state.update {
                    it.copy(
                        relay = it.relay.copy(usageLedgerState = it.relay.usageLedgerState.toError(failure.message ?: "读取用量记录失败")),
                    )
                }
            }
        }
    }
    private var quotaJob: Job? = null
    fun refreshQuota(force: Boolean) {
        if (_state.value.connection.isLocalWorkspace || _state.value.connection.standaloneMode) return
        val cur = _state.value
        if (cur.connection.quotaState.isLoading && !force) return
        val now = System.currentTimeMillis()
        val quota = cur.connection.quotaState.dataOrNull
        if (!force && quota != null && !quota.stale && now - quota.fetchedAtMs < 55_000L) return
        quotaJob?.cancel()
        quotaJob = scope.launch {
            _state.update { it.copy(
                connection = it.connection.copy(quotaState = Async.Loading(it.connection.quotaState.dataOrNull)),
            ) }
            try {
                val res = repo.loadQuota(force = force)
                _state.update {
                    it.copy(
                        connection = it.connection.copy(
                            quotaState = (res.offlineError ?: res.data.error)?.let { message -> Async.Error(message, res.data) } ?: Async.Success(res.data),
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: GatewayAuthException) {
                _state.update {
                    it.copy(
                        route = if (force) AppRoute.PAIRING else it.route,
                        pairingReturnRoute = if (force) null else it.pairingReturnRoute,
                        errorMessage = if (force) auth.message else it.errorMessage,
                        connection = it.connection.copy(
                            quotaState = Async.Error(auth.message ?: "连接验证失败", it.connection.quotaState.dataOrNull?.copy(stale = true)),
                        ),
                    )
                }
            } catch (err: Exception) {
                _state.update {
                    it.copy(
                        connection = it.connection.copy(
                            quotaState = Async.Error(err.message ?: "读取模型额度失败", it.connection.quotaState.dataOrNull?.copy(stale = true)),
                        ),
                    )
                }
            }
        }
    }

    internal suspend fun bindModel(host: TheaterCoordinatorHost, prefs: com.ye.zhijiantheater.data.local.AppPreferences, projectId: String, sessionId: String, modelId: String) {
        val standalone = _state.value.connection.standaloneMode
        if (standalone && standaloneModel(modelId, _state.value.relay.relays).orEmpty() != modelId) {
            throw IOException("请选择本机密钥库中已启用的中转模型")
        }
        if (projectId.isNotBlank()) repo.saveNovelModel(projectId, modelId)
        if (projectId.isBlank() || host.activeProjectId == projectId) {
            prefs.setSelectedModel(modelId)
            _state.update { it.copy(connection = it.connection.copy(config = it.connection.config.copy(selectedModel = modelId))) }
        }
        if (sessionId.isNotBlank()) {
            val result = if (standalone || sessionId.startsWith("local_")) {
                repo.vault?.updateLocalSession(projectId, sessionId, null, null, modelId) ?: throw IOException("未配置本地金库")
            } else repo.updateSession(sessionId, "app", model = modelId)
            if (!result.ok) throw IOException(result.error ?: "模型同步到会话失败")
        }
        _state.update { cur -> cur.copy( session = cur.session.copy( theater = cur.session.theater?.let {
            if (it.project.id == projectId && it.activeSessionId == sessionId) it.copy(activeModel = modelId) else it
        }, ), ) }
    }
    internal fun applyModelInternal(host: TheaterCoordinatorHost, prefs: com.ye.zhijiantheater.data.local.AppPreferences, model: ModelOption) {
        val th = _state.value.session.theater.takeIf { _state.value.route == AppRoute.THEATER }
        val project = host.activeProjectId
        _state.update { it.copy(reader = it.reader.let(SheetStackLogic::dismiss)) }
        scope.launch {
            try {
                host.prefsMutex.withLock {
                    val session = th?.takeIf { it.activeSource == "local" ||
                        it.activeSource == "app" && !_state.value.connection.standaloneMode }
                    bindModel(host, prefs, project, session?.activeSessionId.orEmpty(), model.id)
                }
                showToast("已切换模型：${model.label}")
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("模型同步失败：${failure.message}") }
        }
    }
    fun openModelsSheet(relayTab: Boolean, closeLoreEntryDetail: () -> Unit) {
        if (_state.value.reader.sheet is SheetState.BookDossier) closeLoreEntryDetail()
        _state.update {
            val tab = if (relayTab || it.connection.standaloneMode) ModelsTab.RELAY else ModelsTab.OFFICIAL
            it.copy(reader = SheetStackLogic.open(it.reader, SheetState.Models(tab)))
        }
        if (_state.value.connection.isLocalWorkspace) refreshUsageLedger()
        if (_state.value.connection.standaloneMode) return refreshRelays()
        refreshQuota(force = false)
        refreshRelays()
        refreshUsageLedger()
        refreshCcsChannels()
    }
    fun selectModelForRetry(model: ModelOption, retry: (String, String) -> Unit) {
        val state = _state.value
        if (state.connection.standaloneMode && standaloneModel(model.id, state.relay.relays) != model.id) {
            return showToast("请选择本机密钥库中已启用的中转模型")
        }
        val currentModel = state.connection.config.selectedModel.ifBlank { state.session.theater?.activeModel.orEmpty() }
        if (currentModel != model.id) {
            listOf(currentModel, model.id).mapNotNull { com.ye.zhijiantheater.data.relay.parseRelayModelId(it)?.first }
                .distinct().forEach(cacheDiagnostics::invalidate)
        }
        val retryReqId = (_state.value.reader.sheet as? SheetState.Models)?.retryRequestId
        if (retryReqId != null) {
            _state.update { it.copy(reader = it.reader.let(SheetStackLogic::dismiss)) }
            retry(retryReqId, model.id)
            return
        }
        applyFallbackModel(model)
    }
}
