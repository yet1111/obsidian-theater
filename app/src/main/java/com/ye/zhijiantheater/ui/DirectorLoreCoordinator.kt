package com.ye.zhijiantheater.ui
import com.ye.zhijiantheater.data.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
internal class DirectorLoreCoordinator(private val host: TheaterCoordinatorHost, private val repo: TheaterRepository, private val receipts: ReceiptSyncCoordinator, private val verifyMessageContext: (TheaterResponse) -> Boolean) : TheaterCoordinatorHost by host {
    private val loreDetailSeq = AtomicLong(0)
    private val sceneGenSeq = AtomicLong(0)
    private var loreDetailProjectId = ""
    private val noteJobs = mutableMapOf<String, Job>()
    private val noteVersions = mutableMapOf<String, Long>()
    private val noteValues = mutableMapOf<String, String>()
    fun triggerAiDirectContinue() {
        if (state.value.connection.isLocalWorkspace) return showToast("此功能需要连接桌面剧场")
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        val targetSessionId = th.activeSessionId
        val navAtStart = navigationId
        val draftVerAtStart = draftVersion
        val draftBefore = composerText.value
        scope.launch {
            state.update { it.copy( reader = it.reader.copy(showActionDock = false), director = it.director.copy(suggestState = it.director.suggestState.toLoading()), ) }
            showToast("正在结合当下剧情生成直续草稿…")
            try {
                val activeModel = state.value.connection.config.selectedModel.ifBlank { th.activeModel }
                val res = repo.suggest( projectId = targetProjectId, sessionId = targetSessionId, mode = "single", format = th.prefs.suggestFormat, modelTier = th.prefs.suggestModel, draftHint = draftBefore.trim(), model = activeModel, )
                val first = res.resolvedItems.firstOrNull()?.text.orEmpty()
                if (!res.ok || first.isBlank()) {
                    throw IllegalStateException(res.error ?: "未能生成直续草稿")
                }
                val cur = state.value
                val stillExactSame = navAtStart == navigationId &&
                    cur.session.theater?.project?.id == targetProjectId &&
                    cur.session.theater.activeSessionId == targetSessionId
                if (stillExactSame && draftVersion == draftVerAtStart && composerText.value == draftBefore) {
                    updateComposerText(first)
                    state.update { it.copy(director = it.director.copy(suggestState = Async.Success(res.resolvedItems))) }
                    persistVisibleProject()
                    showToast("已填入输入框，可修改后发送")
                } else if (stillExactSame) {
                    state.update { it.copy(director = it.director.copy(suggestState = Async.Success(res.resolvedItems))) }
                    showToast("检测到你已修改草稿，直续结果已放入灵感建议面板")
                } else {
                    state.update { it.copy( director = it.director.copy( suggestState = it.director.suggestState.dataOrNull?.let { Async.Success(it) } ?: Async.Idle, ), ) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                state.update { it.copy( director = it.director.copy(suggestState = it.director.suggestState.toError(err.message ?: "直续生成失败")), ) }
                showToast(err.message ?: "直续生成失败")
            }
        }
    }
    fun openSuggestSheet(refresh: Boolean) {
        if (state.value.connection.isLocalWorkspace) return showToast("此功能需要连接桌面剧场")
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        val avoid = if (refresh) state.value.director.suggestState.dataOrNull.orEmpty().map { it.text.take(80) } else emptyList()
        state.update {
            it.copy( reader = it.reader.copy(sheet = SheetState.Suggest, showActionDock = false), director = it.director.copy(suggestState = it.director.suggestState.toLoading()), )
        }
        scope.launch {
            try {
                val activeModel = state.value.connection.config.selectedModel.ifBlank { th.activeModel }
                val res = repo.suggest( projectId = targetProjectId, sessionId = th.activeSessionId, mode = "options", format = th.prefs.suggestFormat, modelTier = th.prefs.suggestModel, draftHint = composerText.value.trim(), avoidTexts = avoid, model = activeModel, )
                if (state.value.session.theater?.project?.id != targetProjectId) return@launch
                if (!res.ok || res.resolvedItems.isEmpty()) {
                    throw IllegalStateException(res.error ?: "未能生成建议选项")
                }
                state.update { it.copy(director = it.director.copy(suggestState = Async.Success(res.resolvedItems))) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                state.update { it.copy( director = it.director.copy(suggestState = it.director.suggestState.toError(err.message ?: "生成建议失败")), ) }
            }
        }
    }
    fun openRehearseSheet() {
        if (state.value.connection.isLocalWorkspace) return showToast("此功能需要连接桌面剧场")
        val draft = composerText.value.trim()
        state.update {
            it.copy( reader = it.reader.copy(sheet = SheetState.Rehearse, showActionDock = false), director = it.director.copy( rehearseState = it.director.rehearseState.dataOrNull?.let { Async.Success(it) } ?: Async.Idle, ), )
        }
        if (draft.isNotBlank()) {
            runRehearse(draft)
        }
    }
    fun runRehearse(draft: String) {
        if (state.value.connection.isLocalWorkspace) return showToast("此功能需要连接桌面剧场")
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        val clean = draft.trim()
        if (clean.isBlank()) {
            state.update { it.copy( director = it.director.copy(rehearseState = it.director.rehearseState.toError("请先写一句你想试探的话或动作")), ) }
            return
        }
        state.update { it.copy(director = it.director.copy(rehearseState = Async.Loading())) }
        scope.launch {
            try {
                val activeModel = state.value.connection.config.selectedModel.ifBlank { th.activeModel }
                val res = repo.rehearse(targetProjectId, th.activeSessionId, clean, th.prefs.suggestModel, model = activeModel)
                if (state.value.session.theater?.project?.id != targetProjectId) return@launch
                if (!res.ok) throw IllegalStateException(res.error ?: "演前试走失败")
                state.update { it.copy(director = it.director.copy(rehearseState = Async.Success(res))) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                state.update { it.copy( director = it.director.copy(rehearseState = it.director.rehearseState.toError(err.message ?: "演前试走失败")), ) }
            }
        }
    }
    fun openSceneStudio(targetMsgId: String) {
        if (state.value.isOfflineReadOnly) return showToast("离线只读模式暂不支持生成剧照")
        state.update {
            it.copy(
                reader = it.reader.copy(sheet = SheetState.SceneStudio(targetMsgId), showActionDock = false),
                director = it.director.copy(
                    sceneState = if (it.director.sceneState is Async.Error<*>) Async.Idle else it.director.sceneState,
                    imageRelayState = if (it.director.imageRelayState is Async.Error<*>) Async.Idle else it.director.imageRelayState,
                ),
            )
        }
    }
    fun updateSceneCustomNote(note: String) {
        state.update { it.copy(director = it.director.copy(sceneCustomNote = note)) }
    }
    fun generateScene(regenerateOfSceneId: String) {
        if (state.value.isOfflineReadOnly) return showToast("离线只读模式暂不支持生成剧照")
        val st = state.value
        val th = st.session.theater ?: return
        val origin = st.connection.workspace
        val targetProjectId = th.project.id
        val targetSessionId = th.activeSessionId
        val targetMsgId = (st.reader.sheet as? SheetState.SceneStudio)?.targetMsgId.orEmpty()
        val targetNav = navigationId
        if (st.director.sceneState.isLoading) return
        val genSeq = sceneGenSeq.incrementAndGet()
        state.update {
            it.copy(
                director = it.director.copy(
                    sceneState = it.director.sceneState.toLoading(),
                    imageRelayState = if (it.director.imageRelayState is Async.Error<*>) Async.Idle else it.director.imageRelayState,
                ),
            )
        }
        scope.launch {
            try {
                val normalizedStyle = when (th.prefs.sceneStyle) {
                    "anime" -> "illustration"
                    "soft" -> "film"
                    else -> th.prefs.sceneStyle
                }
                val normalizedFraming = when (th.prefs.sceneFraming) {
                    "solo" -> "heroine"
                    "ambient" -> "scenery"
                    else -> th.prefs.sceneFraming
                }
                val res = repo.generateScene(
                    projectId = targetProjectId,
                    sessionId = th.activeSessionId,
                    msgId = targetMsgId,
                    regenerateOfSceneId = regenerateOfSceneId,
                    style = normalizedStyle,
                    framing = normalizedFraming,
                    aspect = th.prefs.sceneAspect,
                    customNote = st.director.sceneCustomNote.trim(),
                )
                if (!res.ok || res.scene == null) {
                    throw IllegalStateException(res.error ?: "剧照生成失败")
                }
                val newScene = res.scene
                val evictedSet = res.evictedSceneIds.toSet()
                var shouldOpenLightbox = false
                state.update { cur ->
                    val sameWs = cur.connection.workspace == origin
                    val sameProj = sameWs && cur.session.theater?.project?.id == targetProjectId
                    val sameContext = sameProj && cur.session.theater?.activeSessionId == targetSessionId && navigationId == targetNav
                    val matchingStudio = sameContext && cur.reader.sheet == SheetState.SceneStudio(targetMsgId)
                    shouldOpenLightbox = sameContext
                    val cleaned = if (sameProj && evictedSet.isNotEmpty()) {
                        removeLightboxItems(cur) { it.sceneId != null && it.sceneId in evictedSet }
                    } else cur
                    cleaned.copy(
                        reader = if (matchingStudio) cleaned.reader.let(SheetStackLogic::dismiss) else cleaned.reader,
                        director = cleaned.director.copy(
                            sceneCustomNote = if (matchingStudio) "" else cleaned.director.sceneCustomNote,
                            sceneState = if (sceneGenSeq.get() == genSeq) Async.Success(Unit) else cleaned.director.sceneState,
                        ),
                        session = cleaned.session.copy(
                            theater = if (sameProj) {
                                cleaned.session.theater?.copy(
                                    scenes = listOf(newScene) + cleaned.session.theater.scenes.filterNot { s ->
                                        s.id == newScene.id || s.id in evictedSet
                                    },
                                )
                            } else cleaned.session.theater,
                        ),
                    )
                }
                if (shouldOpenLightbox) {
                    openLightbox(newScene.fullUrl, newScene.caption.ifBlank { "剧照" }, sceneId = newScene.id)
                    showToast("剧照已生成")
                } else {
                    showToast("剧照已生成，可在「珍藏 → 剧照」查看")
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                TheaterLog.w("SceneStudio", "generate_failed", err)
                val msg = err.message ?: "剧照生成失败"
                var notifyByToast = false
                state.update { cur ->
                    val sameWs = cur.connection.workspace == origin
                    val sameProj = sameWs && cur.session.theater?.project?.id == targetProjectId
                    val activeReq = sceneGenSeq.get() == genSeq
                    notifyByToast = activeReq
                    val nextSceneState = when {
                        !activeReq -> cur.director.sceneState
                        sameProj -> cur.director.sceneState.toError(msg)
                        else -> Async.Idle
                    }
                    cur.copy(director = cur.director.copy(sceneState = nextSceneState))
                }
                if (notifyByToast) showToast(msg)
            }
        }
    }
    fun saveImageRelay(baseUrl: String, apiKey: String, model: String, onSaved: () -> Unit, protocol: String = "openai_images") {
        if (state.value.isOfflineReadOnly) return showToast("离线只读模式暂不支持修改生图配置")
        if (state.value.director.imageRelayState.isLoading) return
        val origin = state.value.connection.workspace
        state.update {
            it.copy(
                director = it.director.copy(
                    sceneState = if (it.director.sceneState is Async.Error<*>) Async.Idle else it.director.sceneState,
                    imageRelayState = it.director.imageRelayState.toLoading(),
                ),
            )
        }
        scope.launch {
            try {
                val res = repo.saveImageRelay(baseUrl, apiKey, model, protocol)
                if (!res.ok || res.imageRelay == null) {
                    throw IllegalStateException(res.error ?: "保存生图渠道失败")
                }
                val updated = res.imageRelay
                state.update { cur ->
                    if (cur.connection.workspace != origin) cur else cur.copy(
                        session = cur.session.copy(theater = cur.session.theater?.copy(imageRelay = updated)),
                        director = cur.director.copy(imageRelayState = Async.Success(Unit)),
                    )
                }
                showToast("生图渠道已保存：${updated.model}")
                onSaved()
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                state.update {
                    it.copy(
                        director = it.director.copy(
                            imageRelayState = it.director.imageRelayState.toError(err.message ?: "保存生图渠道失败"),
                        ),
                    )
                }
            }
        }
    }
    fun deleteScene(sceneId: String) {
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        scope.launch {
            try {
                val res = repo.deleteScene(targetProjectId, sceneId)
                if (!res.ok) throw IllegalStateException(res.error ?: "删除剧照失败")
                val ref = "scene:$sceneId"
                state.update { cur ->
                    val sameProj = cur.session.theater?.project?.id == targetProjectId
                    val updated = if (sameProj) removeLightboxItems(cur) { it.sceneId == sceneId } else cur
                    val curTh = updated.session.theater
                    val nextTh = if (sameProj && curTh != null) {
                        val clearBg = curTh.bgImageFile == ref
                        curTh.copy(
                            scenes = curTh.scenes.filterNot { it.id == sceneId },
                            bgEnabled = if (clearBg) false else curTh.bgEnabled,
                            bgImageFile = if (clearBg) "" else curTh.bgImageFile,
                            bgImageUrl = if (clearBg) "" else curTh.bgImageUrl,
                            heroineAvatarFile = if (curTh.heroineAvatarFile == ref) "" else curTh.heroineAvatarFile,
                            heroineAvatarUrl = if (curTh.heroineAvatarFile == ref) "" else curTh.heroineAvatarUrl,
                            playerAvatarFile = if (curTh.playerAvatarFile == ref) "" else curTh.playerAvatarFile,
                            playerAvatarUrl = if (curTh.playerAvatarFile == ref) "" else curTh.playerAvatarUrl,
                        )
                    } else curTh
                    updated.copy(session = updated.session.copy(theater = nextTh))
                }
                showToast("已删除剧照")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message ?: "删除失败")
            }
        }
    }
    fun deleteGalleryFile(filename: String) {
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        scope.launch {
            try {
                val res = repo.deleteGallery(targetProjectId, filename)
                if (!res.ok) throw IllegalStateException(res.error ?: "删除图库图片失败")
                state.update { cur ->
                    val sameProj = cur.session.theater?.project?.id == targetProjectId
                    val updated = if (sameProj) removeLightboxItems(cur) { it.galleryFile == filename } else cur
                    val curTh = updated.session.theater
                    val nextTh = if (sameProj && curTh != null) {
                        val clearBg = curTh.bgImageFile == filename
                        curTh.copy(
                            gallery = curTh.gallery.filterNot { it.filename == filename },
                            bgEnabled = if (clearBg) false else curTh.bgEnabled,
                            bgImageFile = if (clearBg) "" else curTh.bgImageFile,
                            bgImageUrl = if (clearBg) "" else curTh.bgImageUrl,
                            heroineAvatarFile = if (curTh.heroineAvatarFile == filename) "" else curTh.heroineAvatarFile,
                            heroineAvatarUrl = if (curTh.heroineAvatarFile == filename) "" else curTh.heroineAvatarUrl,
                            playerAvatarFile = if (curTh.playerAvatarFile == filename) "" else curTh.playerAvatarFile,
                            playerAvatarUrl = if (curTh.playerAvatarFile == filename) "" else curTh.playerAvatarUrl,
                        )
                    } else curTh
                    updated.copy(session = updated.session.copy(theater = nextTh))
                }
                showToast("已删除图库图片")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message ?: "删除失败")
            }
        }
    }
    fun openLorebook() {
        if (state.value.director.selectedLoreCardId != null && loreDetailProjectId != activeProjectId) {
            closeLoreEntryDetail()
        }
        state.update { it.copy(reader = SheetStackLogic.open(it.reader, SheetState.BookDossier(DossierTab.LORE))) }
    }
    fun updateLoreSearchQuery(query: String) {
        state.update { it.copy(director = it.director.copy(loreSearchQuery = query)) }
    }
    fun setLoreFilter(filter: String) {
        state.update { it.copy(director = it.director.copy(loreFilter = filter)) }
    }
    fun openLoreEntryDetail(card: LoreCardItem) {
        val pid = activeProjectId.takeIf { it.isNotBlank() && state.value.session.theater?.project?.id == it } ?: return
        val seq = loreDetailSeq.incrementAndGet()
        val nav = navigationId
        loreDetailProjectId = pid
        state.update { it.copy(director = it.director.copy(selectedLoreCardId = card.id, loreDetailState = Async.Loading())) }
        fun isCurrent(): Boolean = seq == loreDetailSeq.get() && nav == navigationId &&
            activeProjectId == pid && state.value.director.selectedLoreCardId == card.id
        scope.launch {
            try {
                val result = repo.loadLoreEntryDetail(pid, card.id)
                if (!isCurrent()) return@launch
                val detail = result.data
                if (!detail.ok) throw IOException(detail.error ?: "世界书详情载入失败")
                if (detail.projectId != pid || detail.id != card.id) throw IOException("世界书详情与当前条目不匹配")
                state.update { it.copy(director = it.director.copy(loreDetailState = Async.Success(detail))) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (auth: GatewayAuthException) {
                if (isCurrent()) state.update { it.copy( route = AppRoute.PAIRING, pairingReturnRoute = null, errorMessage = auth.message, director = it.director.copy(loreDetailState = it.director.loreDetailState.toError(auth.message ?: "连接验证失败")), ) }
            } catch (t: Exception) {
                if (isCurrent()) state.update { it.copy( director = it.director.copy(loreDetailState = it.director.loreDetailState.toError(t.message ?: "世界书详情载入失败")), ) }
            }
        }
    }
    fun closeLoreEntryDetail() {
        loreDetailSeq.incrementAndGet()
        loreDetailProjectId = ""
        state.update { it.copy(director = it.director.copy(selectedLoreCardId = null, loreDetailState = Async.Idle)) }
    }
    fun togglePinNativeLoreForNextTurn(card: LoreCardItem) {
        val st = state.value
        if (activeProjectId.isBlank() || st.session.theater?.project?.id != activeProjectId ||
            st.session.theater.lore?.cards.orEmpty().none { it.id == card.id }) return
        val removing = card.id in st.director.pinnedLoreCardIds
        if (!removing && st.director.pinnedLoreCardIds.size >= 3) {
            showToast("每轮最多点名 3 张世界书卡，可先取消一张")
            return
        }
        state.update { it.copy( director = it.director.copy( pinnedLoreCardIds = if (removing) it.director.pinnedLoreCardIds - card.id else it.director.pinnedLoreCardIds + card.id, ), ) }
        showToast(if (removing) "已取消下轮点名" else "已加入下轮点名参考")
    }
    fun addLocalLoreEntry(title: String, keywordsRaw: String, content: String, alwaysActive: Boolean) {
        val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
        val clean = content.trim().take(800)
        if (clean.isBlank()) { showToast("请先填写世界书内容"); return }
        val entries = state.value.director.localLoreEntries
        if (entries.size >= 40) { showToast("每本小说最多保存 40 条自定义世界书，请先删减旧条目"); return }
        val entry = LocalLoreEntry(id = UUID.randomUUID().toString(), title = title.trim().take(40), keywords = LorebookLogic.parseKeywords(keywordsRaw), content = clean, alwaysActive = alwaysActive, updatedAt = System.currentTimeMillis())
        saveLocalLoreEntries(pid, entries + entry)
        showToast("已添加自定义世界书")
    }
    fun updateLocalLoreEntry(id: String, title: String, keywordsRaw: String, content: String, alwaysActive: Boolean) {
        val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
        val clean = content.trim().take(800)
        if (clean.isBlank()) { showToast("请先填写世界书内容"); return }
        val entries = state.value.director.localLoreEntries
        if (entries.none { it.id == id }) return
        saveLocalLoreEntries(pid, entries.map { entry ->
            if (entry.id == id) entry.copy(title = title.trim().take(40), keywords = LorebookLogic.parseKeywords(keywordsRaw), content = clean, alwaysActive = alwaysActive, updatedAt = System.currentTimeMillis()) else entry
        })
        showToast("已更新自定义世界书")
    }
    fun toggleLocalLoreEntry(id: String) {
        val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
        val entries = state.value.director.localLoreEntries
        if (entries.none { it.id == id }) return
        saveLocalLoreEntries(pid, entries.map { entry ->
            if (entry.id == id) entry.copy(enabled = !entry.enabled, updatedAt = System.currentTimeMillis()) else entry
        })
    }
    fun deleteLocalLoreEntry(id: String) {
        val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
        val entries = state.value.director.localLoreEntries
        if (entries.none { it.id == id }) return
        saveLocalLoreEntries(pid, entries.filterNot { it.id == id })
        showToast("已删除自定义世界书")
    }
    fun saveLocalLoreEntries(pid: String, entries: List<LocalLoreEntry>) {
        state.update { it.copy(director = it.director.copy(localLoreEntries = entries)) }
        scope.launch {
            try { localWrite { repo.saveLocalLoreEntries(pid, entries) } }
            catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("自定义世界书保存失败：${t.message}") }
        }
    }
    fun updateOneShotDirectorNote(text: String) {
        if (activeProjectId.isBlank() || activeProjectId != loadedLocalProject) return
        noteVersions[activeProjectId] = (noteVersions[activeProjectId] ?: 0L) + 1L
        noteValues[activeProjectId] = text
        state.update { it.copy(director = it.director.copy(oneShotDirectorNote = text)) }
        persistNotes()
    }
    fun addMemoryPin(text: String) {
        if (activeProjectId.isBlank() || activeProjectId != loadedLocalProject) return
        val clean = text.trim().take(200)
        if (clean.isBlank()) return
        val pins = state.value.director.memoryPins
        if (pins.any { it.text == clean }) return
        if (pins.size >= DirectorNoteComposer.MAX_PINS) {
            showToast("每本小说最多保存 ${DirectorNoteComposer.MAX_PINS} 条记忆钉，请先删减旧条目")
            return
        }
        state.update { it.copy( director = it.director.copy( memoryPins = pins + MemoryPinItem("pin_${UUID.randomUUID()}", clean, true, System.currentTimeMillis()), ), ) }
        persistNotes()
    }
    fun toggleMemoryPin(pinId: String) {
        state.update { it.copy( director = it.director.copy( memoryPins = it.director.memoryPins.map { pin -> if (pin.id == pinId) pin.copy(enabled = !pin.enabled) else pin }, ), ) }
        persistNotes()
    }
    fun deleteMemoryPin(pinId: String) {
        state.update { it.copy( director = it.director.copy( memoryPins = it.director.memoryPins.filterNot { pin -> pin.id == pinId }, ), ) }
        persistNotes()
    }
    fun pinTextAsMemory(text: String) {
        val th = state.value.session.theater ?: return
        if (!verifyMessageContext(th)) return
        addMemoryPin(text)
        longPressProjectId = ""
        longPressSessionId = ""
        state.update { it.copy(reader = it.reader.copy(longPressedMessage = null, textSelectorMessage = null)) }
    }
    fun clearAllDirectorNotes() {
        if (activeProjectId.isBlank() || activeProjectId != loadedLocalProject) return
        noteVersions[activeProjectId] = (noteVersions[activeProjectId] ?: 0L) + 1L
        noteValues[activeProjectId] = ""
        state.update { it.copy(director = it.director.copy(memoryPins = emptyList(), oneShotDirectorNote = "")) }
        persistNotes()
    }
    fun persistNotes() {
        val pid = activeProjectId.takeIf { it.isNotBlank() && it == loadedLocalProject } ?: return
        val snapshot = state.value
        noteJobs.remove(pid)?.cancel()
        noteJobs[pid] = scope.launch {
            delay(200)
            try { localWrite { repo.saveOneShotNote(pid, snapshot.director.oneShotDirectorNote); repo.saveMemoryPins(pid, snapshot.director.memoryPins) } }
            catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("导演便笺保存失败：${t.message}") }
        }
    }
    override suspend fun consumeOneShot(receipt: SendReceipt): SendReceipt {
        var result = receipt
        localWrite {
            val latest = state.value.session.pendingReceipts[receipt.requestId] ?: return@localWrite
            result = latest.copy(attachedOneShotNote = "")
            if (latest.attachedOneShotNote.isBlank()) return@localWrite
            val sameRevision = receipts.receiptNoteVersions[latest.requestId]?.let { it == (noteVersions[latest.projectId] ?: 0L) } ?: true
            if (activeProjectId == latest.projectId && loadedLocalProject == latest.projectId) {
                if (sameRevision && state.value.director.oneShotDirectorNote == latest.attachedOneShotNote) {
                    noteJobs.remove(latest.projectId)?.cancel()
                    val pins = state.value.director.memoryPins
                    noteVersions[latest.projectId] = (noteVersions[latest.projectId] ?: 0L) + 1L
                    noteValues[latest.projectId] = ""
                    state.update { it.copy(director = it.director.copy(oneShotDirectorNote = "")) }
                    repo.saveOneShotNote(latest.projectId, "")
                    repo.saveMemoryPins(latest.projectId, pins)
                }
            } else if (sameRevision && repo.getOneShotNote(latest.projectId) == latest.attachedOneShotNote) {
                noteVersions[latest.projectId] = (noteVersions[latest.projectId] ?: 0L) + 1L
                noteValues[latest.projectId] = ""
                repo.saveOneShotNote(latest.projectId, "")
            }
            state.update { it.copy( session = it.session.copy(pendingReceipts = it.session.pendingReceipts + (result.requestId to result)), ) }
            repo.savePendingReceipts(result.projectId, state.value.session.pendingReceipts.values.filter { it.projectId == result.projectId })
        }
        return result
    }
    override fun noteVersionFor(projectId: String): Long = noteVersions[projectId] ?: 0L
    fun cancelNoteJob(projectId: String) { noteJobs.remove(projectId)?.cancel() }
    fun clearGatewayNotes() {
        noteJobs.clear()
        noteVersions.clear()
        noteValues.clear()
        onProjectLocalLoaded()
    }
    fun onProjectLocalLoaded() { loreDetailSeq.incrementAndGet(); loreDetailProjectId = "" }
    fun onProjectNotesLoaded(projectId: String, note: String, version: Long): String {
        if (noteVersionFor(projectId) != version) return noteValues[projectId].orEmpty()
        noteValues[projectId] = note
        return note
    }
    fun snapshotNoteForPersist(projectId: String, version: Long, current: String): String =
        if (noteVersionFor(projectId) == version) current else noteValues[projectId].orEmpty()
    suspend fun persistNotesForProject(projectId: String, version: Long, current: TheaterUiState) {
        repo.saveOneShotNote(projectId, snapshotNoteForPersist(projectId, version, current.director.oneShotDirectorNote))
        repo.saveMemoryPins(projectId, current.director.memoryPins)
    }
    fun persistVisibleSnapshot(pid: String, snapshot: TheaterUiState, draftSnapshot: ComposerDraftSnapshot?, noteVersion: Long) {
        scope.launch {
            try { localWrite {
                val visible = activeProjectId == pid && loadedLocalProject == pid
                val current = if (visible) state.value else snapshot
                host.saveDirtyDraft(pid, repo::saveDraft, if (visible) host.dirtyDraftSnapshot() else draftSnapshot)
                repo.saveLocalTypography(pid, current.reader.localTypography)
                persistNotesForProject(pid, noteVersion, current)
            } } catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("本地阅读状态保存失败：${t.message}") }
        }
    }
}
