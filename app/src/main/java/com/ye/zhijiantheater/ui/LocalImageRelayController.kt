package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.TheaterRepository
import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.relay.DirectRelayTestResult
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.ui.components.ImageRelayDraft
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class LocalImageRelayController internal constructor(
    private val repo: TheaterRepository,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TheaterUiState>,
    private val showToast: (String) -> Unit,
    private val launchScoped: (suspend CoroutineScope.() -> Unit) -> Unit = { block -> scope.launch(block = block) },
) {
    private val _status = MutableStateFlow(ImageRelayStatus())
    val status: StateFlow<ImageRelayStatus> = _status.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _testState = MutableStateFlow<Async<DirectRelayTestResult>>(Async.Idle)
    val testState: StateFlow<Async<DirectRelayTestResult>> = _testState.asStateFlow()

    private val testSeq = AtomicLong(0L)

    private fun isSameWorkspace(origin: Workspace): Boolean = state.value.connection.workspace == origin

    fun refresh() {
        val origin = state.value.connection.workspace as? Workspace.Local ?: return
        val vault = repo.vault ?: return
        launchScoped {
            try {
                val loaded = vault.getLocalImageRelayStatusForOwner(origin.ownerKey)
                if (!isSameWorkspace(origin)) return@launchScoped
                _status.value = loaded
                syncIntoTheater(origin, loaded)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ignored: Exception) {
                // Non-fatal metadata load
            }
        }
    }

    fun save(draft: ImageRelayDraft, onSaved: () -> Unit = {}) {
        val origin = state.value.connection.workspace as? Workspace.Local
        if (origin == null) {
            showToast("当前工作区不支持本机生图直连配置")
            return
        }
        val vault = repo.vault ?: return
        if (_saving.value) return
        testSeq.incrementAndGet()
        _saving.value = true
        state.update {
            it.copy(
                director = it.director.copy(
                    sceneState = if (it.director.sceneState is Async.Error<*>) Async.Idle else it.director.sceneState,
                    imageRelayState = it.director.imageRelayState.toLoading(),
                ),
            )
        }
        launchScoped {
            try {
                val res = vault.saveLocalImageRelayForOwner(
                    ownerKey = origin.ownerKey,
                    protocol = draft.protocol,
                    baseUrl = draft.baseUrl,
                    apiKey = draft.apiKey,
                    model = draft.model,
                )
                if (!res.ok || res.imageRelay == null) {
                    throw IllegalStateException(res.error ?: "保存生图渠道失败")
                }
                if (!isSameWorkspace(origin)) return@launchScoped
                val updated = res.imageRelay
                _status.value = updated
                syncIntoTheater(origin, updated)
                state.update {
                    it.copy(director = it.director.copy(imageRelayState = Async.Success(Unit)))
                }
                showToast("生图接口已保存：${updated.model}")
                onSaved()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                val msg = err.message ?: "保存生图渠道失败"
                if (isSameWorkspace(origin)) {
                    state.update {
                        it.copy(director = it.director.copy(imageRelayState = it.director.imageRelayState.toError(msg)))
                    }
                    showToast(msg)
                }
            } finally {
                _saving.value = false
            }
        }
    }

    fun test(draft: ImageRelayDraft) {
        val origin = state.value.connection.workspace as? Workspace.Local ?: return
        val vault = repo.vault ?: return
        val mySeq = testSeq.incrementAndGet()
        _testState.value = Async.Loading()
        launchScoped {
            try {
                val res = vault.testLocalImageRelayForOwner(origin.ownerKey, draft.protocol, draft.baseUrl, draft.apiKey)
                if (testSeq.get() != mySeq || !isSameWorkspace(origin)) return@launchScoped
                _testState.value = if (res.ok) Async.Success(res) else Async.Error(
                    res.errorMessage.ifBlank { "生图接口连接失败" },
                    res,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (testSeq.get() == mySeq && isSameWorkspace(origin)) {
                    _testState.value = Async.Error(err.message ?: "生图接口连接失败")
                }
            }
        }
    }

    fun clear(onCleared: () -> Unit = {}) {
        val origin = state.value.connection.workspace as? Workspace.Local ?: return
        val vault = repo.vault ?: return
        if (_saving.value) return
        testSeq.incrementAndGet()
        _saving.value = true
        launchScoped {
            try {
                val cleared = vault.clearLocalImageRelayForOwner(origin.ownerKey)
                if (!isSameWorkspace(origin)) return@launchScoped
                _status.value = cleared
                _testState.value = Async.Idle
                syncIntoTheater(origin, cleared)
                state.update {
                    it.copy(director = it.director.copy(imageRelayState = Async.Idle))
                }
                showToast("已清除生图接口配置")
                onCleared()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                if (isSameWorkspace(origin)) showToast(err.message ?: "清除生图配置失败")
            } finally {
                _saving.value = false
            }
        }
    }

    fun clearTest() {
        testSeq.incrementAndGet()
        _testState.value = Async.Idle
    }

    private fun syncIntoTheater(origin: Workspace, updated: ImageRelayStatus) {
        state.update { cur ->
            if (cur.connection.workspace != origin) cur
            else cur.copy(
                session = cur.session.copy(
                    theater = cur.session.theater?.copy(imageRelay = updated),
                ),
            )
        }
    }
}
