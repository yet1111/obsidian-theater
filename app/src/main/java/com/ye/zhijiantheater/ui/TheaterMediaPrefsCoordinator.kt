package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.util.TheaterLog
import com.ye.zhijiantheater.ui.components.TypographyStylePreset
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.graphics.Bitmap
import com.ye.zhijiantheater.ZhijianApp
import com.ye.zhijiantheater.util.*
internal class TheaterMediaPrefsCoordinator(private val host: TheaterCoordinatorHost, private val repo: TheaterRepository, private val app: ZhijianApp) : TheaterCoordinatorHost by host {
    private val gateway = app.gatewayClient
    private val prefs = app.prefs
    private val anchorJobs = mutableMapOf<String, Job>()
    private val activePrefWrites = mutableSetOf<Job>()
    suspend fun finishPendingWrites() {
        (anchorJobs.values + activePrefWrites).toList().joinAll()
    }
    fun clearGatewayPreferences() {
        anchorJobs.clear()
        highlightRevisions.clear()
    }
    private val highlightRevisions = mutableMapOf<String, Long>()
    private fun resolveImageUrl(path: String) = if (state.value.connection.isLocalWorkspace) path else gateway.resolveImageUrl(path)
    fun addCustomActionPhrase(phrase: String) {
        val clean = CustomActionPhrases.sanitize(phrase)
        if (clean.isBlank()) return
        updateCustomActionPhrases { current -> CustomActionPhrases.normalize(current + clean) }
    }
    fun removeCustomActionPhrase(phrase: String) {
        val clean = CustomActionPhrases.sanitize(phrase)
        updateCustomActionPhrases { current -> current.filterNot { it == clean } }
    }
    fun updateCustomActionPhrases(transform: (List<String>) -> List<String>) {
        scope.launch {
            try {
                localWrite {
                    val current = repo.getCustomActionPhrases()
                    val updated = CustomActionPhrases.withDefaults(transform(current))
                    if (updated != current) repo.saveCustomActionPhrases(updated)
                    state.update { it.copy(reader = it.reader.copy(customActionPhrases = updated)) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("动作短语保存失败：${failure.message}") }
        }
    }
    fun deleteVolumeColophon(colophonId: String) {
        val pid = state.value.session.theater?.project?.id ?: return
        scope.launch {
            try {
                localWrite {
                    val remaining = repo.getVolumeColophons(pid).filterNot { it.id == colophonId }
                    repo.saveVolumeColophons(pid, remaining)
                    if (activeProjectId == pid) state.update { it.copy(session = it.session.copy(volumeColophons = remaining)) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("卷尾页删除失败：${failure.message}") }
        }
    }
    fun exportQuotePostcardToAlbum(highlight: HighlightItem, sceneImageUrl: String?) {
        val theater = state.value.session.theater ?: return
        val rawPath = sceneImageUrl?.takeIf(String::isNotBlank) ?: theater.bgImageUrl
        exportKeepsake("quote_${highlight.id}_${System.currentTimeMillis()}", "已保存高清金句明信片至相册/指尖剧场") {
            KeepsakeRenderer.renderQuotePostcard(gateway.httpClient, theater.project.title.ifBlank { theater.project.name },
                theater.heroineName, highlight.time.ifBlank { theater.moment?.storyDate.orEmpty().ifBlank { theater.project.storyDate } },
                highlight.speaker.ifBlank { if (highlight.role == "user") theater.playerName else theater.heroineName },
                highlight.text, resolveKeepsakeArtwork(rawPath), repo.vault?.resolveLocalBlobForImagePath(rawPath))
        }
    }
    fun exportColophonToAlbum(colophon: VolumeColophonCard) {
        exportKeepsake("colophon_${colophon.id}_${System.currentTimeMillis()}", "已保存卷尾纪念长图至相册/指尖剧场") {
            KeepsakeRenderer.renderVolumeColophon(gateway.httpClient, colophon, resolveKeepsakeArtwork(colophon.coverImageUrl),
                repo.vault?.resolveLocalBlobForImagePath(colophon.coverImageUrl))
        }
    }
    fun resolveKeepsakeArtwork(url: String?): String? =
        url?.takeIf { it.isNotBlank() && !state.value.connection.isLocalWorkspace }?.let { runCatching { gateway.resolveImageUrl(it) }.getOrNull() }
    fun exportKeepsake(name: String, successMessage: String, render: suspend () -> Bitmap) {
        if (state.value.reader.renderingKeepsake) return
        state.update { it.copy(reader = it.reader.copy(renderingKeepsake = true)) }
        scope.launch {
            var bitmap: Bitmap? = null
            try {
                bitmap = render()
                GallerySaver.saveBitmapToAlbum(app, bitmap, name).getOrThrow()
                showToast(successMessage)
            } catch (ce: CancellationException) { throw ce }
            catch (_: OutOfMemoryError) { showToast("内存不足，收藏图生成失败") }
            catch (failure: Exception) { showToast("收藏图保存失败：${failure.message ?: "请稍后重试"}") }
            finally {
                bitmap?.recycle()
                state.update { it.copy(reader = it.reader.copy(renderingKeepsake = false)) }
            }
        }
    }
    private var persistedAtmosphere = TheaterAtmosphere.PURE_LIGHT.id
    private var pendingAtmosphere: TheaterAtmosphere? = null
    private var atmosphereWrite: Job? = null

    fun onConfigChanged(config: ConnectionConfig) {
        persistedAtmosphere = config.atmosphereId
        if (pendingAtmosphere?.id == config.atmosphereId && atmosphereWrite?.isActive != true) {
            pendingAtmosphere = null
        }
        val visible = pendingAtmosphere?.let { config.copy(atmosphereId = it.id) } ?: config
        state.update { it.copy(connection = it.connection.copy(config = visible)) }
    }

    fun setAtmosphere(atmosphere: TheaterAtmosphere) {
        if (state.value.connection.config.atmosphereId == atmosphere.id) return
        pendingAtmosphere = atmosphere
        updateAtmosphereId(atmosphere.id)
        atmosphereWrite?.cancel()
        atmosphereWrite = scope.launch {
            try {
                prefsMutex.withLock { prefs.setAtmosphereId(atmosphere.id) }
                if (persistedAtmosphere == atmosphere.id) pendingAtmosphere = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                TheaterLog.w("TheaterMediaPrefsCoordinator", "atmosphere_write_failed", err)
                pendingAtmosphere = null
                updateAtmosphereId(persistedAtmosphere)
                showToast("氛围色盘保存失败")
            }
        }
    }

    private fun updateAtmosphereId(id: String) {
        state.update { it.copy(connection = it.connection.copy(config = it.connection.config.copy(atmosphereId = id))) }
    }

    fun toggleStoryTimeTint(enabled: Boolean) {
        scope.launch {
            try {
                prefsMutex.withLock {
                    prefs.setStoryTimeTintEnabled(enabled)
                    state.update { it.copy( connection = it.connection.copy(config = it.connection.config.copy(storyTimeTintEnabled = enabled)), ) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("故事时段染色设置失败：${failure.message}") }
        }
    }
    fun toggleTypingToolbar(enabled: Boolean) {
        scope.launch {
            try {
                prefsMutex.withLock {
                    prefs.setShowTypingToolbar(enabled)
                    state.update { it.copy(connection = it.connection.copy(config = it.connection.config.copy(showTypingToolbar = enabled))) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("快捷动作条设置失败：${failure.message}") }
        }
    }
    fun toggleActionMotion(enabled: Boolean) {
        scope.launch {
            try {
                prefsMutex.withLock {
                    prefs.setActionMotionEnabled(enabled)
                    state.update { it.copy(connection = it.connection.copy(config = it.connection.config.copy(actionMotionEnabled = enabled))) }
                }
            } catch (ce: CancellationException) { throw ce }
            catch (failure: Exception) { showToast("动作微光动效设置失败：${failure.message}") }
        }
    }
    override fun openLightbox(imageUrl: String, title: String, sceneId: String?, galleryFile: String?) {
        openLightboxList(listOf(LightboxItem(imageUrl, title, sceneId, galleryFile)), 0)
    }
    fun openLightboxList(items: List<LightboxItem>, initialIndex: Int) {
        val resolved = items.map { it.copy(fullUrl = resolveImageUrl(it.fullUrl)) }
        state.update { it.copy( reader = it.reader.copy( lightboxItems = resolved, lightboxIndex = if (resolved.isEmpty()) 0 else initialIndex.coerceIn(resolved.indices), ), ) }
    }
    fun onLightboxPageChanged(index: Int) {
        state.update { it.copy( reader = it.reader.copy( lightboxIndex = if (it.reader.lightboxItems.isEmpty()) 0 else index.coerceIn(it.reader.lightboxItems.indices), ), ) }
    }
    fun closeLightbox() { state.update { it.copy( reader = it.reader.copy(lightboxItems = emptyList(), lightboxIndex = 0), ) } }
    override fun removeLightboxItems(cur: TheaterUiState, predicate: (LightboxItem) -> Boolean): TheaterUiState {
        val retained = cur.reader.lightboxItems.filterNot(predicate)
        val before = cur.reader.lightboxItems.take(cur.reader.lightboxIndex).count(predicate)
        val index = if (retained.isEmpty()) 0 else (cur.reader.lightboxIndex - before).coerceIn(retained.indices)
        return cur.copy(reader = cur.reader.copy(lightboxItems = retained, lightboxIndex = index))
    }
    fun applyTheaterPref(change: TheaterPrefChange) {
        if (!scope.isActive) return
        if (change is TheaterPrefChange.Size) updateLocalTypographyStyle { it.copy(fontSizeOverrideSp = null) }
        val th = state.value.session.theater ?: return
        val pid = th.project.id
        state.update { cur ->
            val current = cur.session.theater
            if (current?.project?.id != pid) cur else {
                val updated = change.applyTo(current.prefs)
                val bg = updated.mobileBgImage.ifBlank { updated.bgImage }.ifBlank { current.bgImageFile }
                cur.copy( session = cur.session.copy( theater = current.copy(prefs = updated, bgEnabled = updated.bgEnabled, bgImageFile = bg, bgImageUrl = if (bg.isBlank()) "" else
                        TheaterImagePaths.imagePath(pid, bg)), ), )
            }
        }
        recomputeSearch()
        val job = scope.launch(start = CoroutineStart.LAZY) { syncPrefChange(pid, change) }
        activePrefWrites += job
        job.invokeOnCompletion { activePrefWrites -= job }
        job.start()
    }

    private suspend fun syncPrefChange(pid: String, change: TheaterPrefChange) {
        prefsMutex.withLock {
            try {
                val res = repo.updateTheaterPref(pid, change)
                if (!res.ok) showToast(res.error ?: "偏好保存被拒绝")
            } catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("偏好同步失败：${t.message}") }
        }
    }

    fun setBackdropImage(filename: String) {
        applyTheaterPref(TheaterPrefChange.BackdropImage(filename))
        showToast("已设为手机剧场底图")
    }
    fun setRoleAvatar(filename: String, isHeroine: Boolean) {
        val th = state.value.session.theater ?: return
        val targetProjectId = th.project.id
        val thumbUrl = TheaterImagePaths.imagePath(targetProjectId, filename, thumb = true)
        state.update { cur ->
            val curTh = cur.session.theater
            if (curTh?.project?.id != targetProjectId) return@update cur
            cur.copy(
                session = cur.session.copy(
                    theater = if (isHeroine) {
                        curTh.copy(heroineAvatarFile = filename, heroineAvatarUrl = thumbUrl)
                    } else {
                        curTh.copy(playerAvatarFile = filename, playerAvatarUrl = thumbUrl)
                    },
                ),
            )
        }
        scope.launch {
            prefsMutex.withLock {
                try {
                    val res = repo.updateRoleAvatar(targetProjectId, filename, isHeroine)
                    if (!res.ok) showToast(res.error ?: "头像保存失败")
                    else showToast(if (isHeroine) "已设为女主头像" else "已设为我的头像")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    showToast("头像同步失败：${err.message}")
                }
            }
        }
    }
    fun saveLightboxToAlbum(targetItem: LightboxItem?) {
        val item = targetItem ?: state.value.reader.currentLightboxItem ?: return
        val url = item.fullUrl
        val name = item.title.ifBlank { "zhijian_scene" }
        scope.launch {
            state.update { it.copy(reader = it.reader.copy(savingImage = true)) }
            val result = try {
                if (state.value.connection.isLocalWorkspace) {
                    val file = requireNotNull(repo.vault?.resolveLocalBlobForImagePath(url)) { "本机找不到这张图片" }
                    GallerySaver.saveLocalImageToAlbum(app, file, name)
                } else GallerySaver.saveImageToAlbum(app, gateway.httpClient, url, name)
            } catch (ce: CancellationException) { throw ce }
            catch (error: Exception) { Result.failure(error) }
            finally { state.update { it.copy(reader = it.reader.copy(savingImage = false)) } }
            result.onSuccess { fileName ->
                showToast("已保存到系统相册 · Pictures/指尖剧场/$fileName")
            }.onFailure { err ->
                showToast("保存失败：${err.message}")
            }
        }
    }
    fun fillFromMacClipboard() {
        if (state.value.connection.isLocalWorkspace) return showToast("此操作需要连接桌面剧场")
        val nav = navigationId
        val pid = activeProjectId
        scope.launch {
            try {
                val res = repo.readMacClipboard()
                if (navigationId != nav || activeProjectId != pid) return@launch
                if (!res.ok || res.text.isBlank()) {
                    showToast(res.error ?: "Mac 剪贴板目前是空的")
                    return@launch
                }
                val prefix = if (composerText.value.isBlank()) "" else "${composerText.value}\n"
                updateComposerText(prefix + res.text)
                state.update { it.copy(reader = it.reader.let(SheetStackLogic::dismiss)) }
                persistVisibleProject()
                showToast("已从 Mac 剪贴板填入")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message ?: "读取 Mac 剪贴板失败")
            }
        }
    }
    fun toggleMacCaffeinate() {
        if (state.value.connection.isLocalWorkspace) return showToast("此操作需要连接桌面剧场")
        scope.launch {
            val nextMin = if (state.value.connection.caffeinate.active) 0 else 60
            try {
                val st = repo.setCaffeinate(nextMin)
                state.update { it.copy(connection = it.connection.copy(caffeinate = st)) }
                showToast(if (st.active) "已开启 Mac 防休眠 1 小时" else "已关闭 Mac 防休眠")
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                showToast(err.message ?: "设置 Mac 防休眠失败")
            }
        }
    }
    fun cycleEyecare() {
        scope.launch {
            val next = prefs.cycleEyecare()
            showToast(if (next == 0) "已关闭暖色护眼" else "暖色护眼：$next%")
        }
    }
    fun toggleWakeLock() {
        scope.launch {
            val next = !state.value.connection.config.wakeLock
            prefs.setWakeLock(next)
            showToast(if (next) "已开启阅读常亮" else "已恢复自动息屏")
        }
    }
    fun toggleVibrateDone() {
        scope.launch {
            val next = !state.value.connection.config.vibrateDone
            prefs.setVibrateDone(next)
            showToast(if (next) "写完后将轻震提醒" else "已关闭写完轻震")
        }
    }
    fun saveReadingAnchor(firstVisibleIndex: Int, firstVisibleOffset: Int, anchorMsgId: String) {
        val th = state.value.session.theater ?: return
        val key = "${th.project.id}:${th.activeSessionId}"
        val anchor = ReadingAnchor( firstVisibleIndex = firstVisibleIndex.coerceAtLeast(0), firstVisibleOffset = firstVisibleOffset.coerceAtLeast(0), updatedAt = System.currentTimeMillis(), anchorMsgId = anchorMsgId, )
        state.update { it.copy(reader = it.reader.copy(savedReadingAnchor = anchor, readingAnchorSessionKey = key)) }
        anchorJobs.remove(key)?.cancel()
        anchorJobs[key] = scope.launch {
            delay(400)
            try { localWrite { repo.saveReadingAnchor(th.project.id, th.activeSessionId, anchor) } }
            catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("续读位置保存失败：${t.message}") }
        }
    }
    fun openSearch() { state.update { it.copy(reader = it.reader.copy(isSearchActive = true)) }; recomputeSearch(latest = true) }
    fun closeSearch() { state.update { it.copy( reader = it.reader.copy( isSearchActive = false, searchQuery = "", searchMatchMsgIds = emptyList(), pendingJumpMsgId = null, ), ) } }
    fun updateSearchQuery(query: String) { state.update { it.copy(reader = it.reader.copy(searchQuery = query)) }; recomputeSearch(latest = true) }
    override fun recomputeSearch(latest: Boolean) {
        state.update { cur ->
            val th = cur.session.theater
            val matches = SearchMatcher.match(th?.messages.orEmpty(), cur.reader.searchQuery, th?.prefs?.showOoc ?: false)
            val selected = cur.reader.searchMatchMsgIds.getOrNull(cur.reader.searchMatchCursor)
            val cursor = if (latest) matches.lastIndex.coerceAtLeast(0)
                else matches.indexOf(selected).takeIf { it >= 0 } ?: matches.lastIndex.coerceAtLeast(0)
            cur.copy( reader = cur.reader.copy( searchMatchMsgIds = matches, searchMatchCursor = cursor, pendingJumpMsgId = if (latest) matches.getOrNull(cursor) else cur.reader.pendingJumpMsgId, ), )
        }
    }
    fun nextSearchMatch() { moveSearch(1) }
    fun prevSearchMatch() { moveSearch(-1) }
    fun moveSearch(direction: Int) {
        state.update { cur ->
            if (cur.reader.searchMatchMsgIds.isEmpty()) cur else {
                val index = SearchMatcher.move(cur.reader.searchMatchCursor, direction, cur.reader.searchMatchMsgIds.size)
                cur.copy( reader = cur.reader.copy(searchMatchCursor = index, pendingJumpMsgId = cur.reader.searchMatchMsgIds[index]), )
            }
        }
    }
    fun jumpToMessage(msgId: String) {
        val th = state.value.session.theater ?: return
        val message = th.messages.firstOrNull { it.id == msgId } ?: run { showToast("请先展开更早历史再定位此段落"); return }
        if (message.isOoc && !th.prefs.showOoc) {
            applyTheaterPref(TheaterPrefChange.Ooc(true))
        }
        state.update { it.copy(reader = SheetStackLogic.dismiss(it.reader).copy(pendingJumpMsgId = msgId)) }
    }
    fun consumeJumpTarget() { state.update { it.copy(reader = it.reader.copy(pendingJumpMsgId = null)) } }
    fun verifyMessageContext(th: TheaterResponse): Boolean {
        if (longPressProjectId.isNotBlank() && longPressProjectId != th.project.id) {
            state.update { it.copy(reader = it.reader.copy(longPressedMessage = null, textSelectorMessage = null)) }
            return false
        }
        if (longPressSessionId.isNotBlank() && longPressSessionId != th.activeSessionId) {
            state.update { it.copy(reader = it.reader.copy(longPressedMessage = null, textSelectorMessage = null)) }
            return false
        }
        return true
    }
    fun reuseMessageToComposer(msg: TheaterMessage) {
        val th = state.value.session.theater ?: return
        if (!verifyMessageContext(th)) return
        updateComposerText(msg.text)
        setLongPressedMessage(null)
    }
    fun toggleHighlight(msg: TheaterMessage) {
        val th = state.value.session.theater ?: return
        if (!verifyMessageContext(th)) return
        val existing = BookInteractionLogic.savedExcerpt(th, msg)
        if (existing != null) { removeHighlight(existing.id); return }
        val item = BookInteractionLogic.postcard(msg, th).copy(
            id = "hl_${java.util.UUID.randomUUID()}", savedAt = System.currentTimeMillis())
        changeHighlight(th.project.id, item, add = true)
    }
    fun removeHighlight(highlightId: String) {
        val th = state.value.session.theater ?: return
        val item = th.highlights.firstOrNull { it.id == highlightId } ?: return
        changeHighlight(th.project.id, item, add = false)
    }
    fun changeHighlight(pid: String, item: HighlightItem, add: Boolean) {
        val revKey = "$pid:${item.id}"
        val revision = (highlightRevisions[revKey] ?: 0) + 1
        highlightRevisions[revKey] = revision
        state.update { cur ->
            val th = cur.session.theater
            if (th?.project?.id != pid) cur else cur.copy( session = cur.session.copy( theater = th.copy(highlights =
                th.highlights.filterNot { it.id == item.id } + if (add) listOf(item) else emptyList()), ), reader = cur.reader.copy(longPressedMessage = null), )
        }
        scope.launch {
            try {
                prefsMutex.withLock {
                    val response = repo.updateHighlight(pid, item, add)
                    if (!response.ok) throw IOException(response.error ?: "高光同步失败")
                }
            } catch (ce: CancellationException) { throw ce }
            catch (t: Exception) {
                if (highlightRevisions[revKey] == revision) state.update { cur ->
                    val th = cur.session.theater
                    if (th?.project?.id != pid) cur else cur.copy( session = cur.session.copy( theater = th.copy(highlights =
                        th.highlights.filterNot { it.id == item.id } + if (add) emptyList() else listOf(item)), ), )
                }
                showToast("高光同步失败：${t.message}")
            }
        }
    }
    fun updateLocalTypography(lineHeightMultiplier: Float?, paragraphSpacingDp: Float?) =
        updateLocalTypographyStyle {
            it.copy(lineHeightMultiplier = lineHeightMultiplier ?: it.lineHeightMultiplier,
                paragraphSpacingDp = paragraphSpacingDp ?: it.paragraphSpacingDp)
        }

    fun updateLocalTypographyStyle(transform: (LocalTypographyStyle) -> LocalTypographyStyle) {
        val pid = activeProjectId
        if (pid.isBlank() || pid != loadedLocalProject) return
        val current = state.value.reader.localTypography
        val style = LocalTypography.clamp(transform(current))
        if (style == current) return
        state.update { it.copy(reader = it.reader.copy(localTypography = style)) }
        scope.launch {
            try { localWrite { repo.saveLocalTypography(pid, style) } }
            catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("排版保存失败：${t.message}") }
        }
    }
    fun applyTypographyPreset(preset: TypographyStylePreset) {
        if (activeProjectId.isBlank() || loadedLocalProject != activeProjectId) return
        updateLocalTypographyStyle { preset.localStyle }
        if (state.value.session.theater?.prefs != null) {
            applyTheaterPref(TheaterPrefChange.Typography(preset.layoutMode, preset.fontFamily))
        }
    }

    fun resetLocalTypography() = updateLocalTypographyStyle { LocalTypographyStyle() }

    fun exportCurrentSessionManuscript(format: String, shareAfter: Boolean) {
        val st = state.value
        val th = st.session.theater.takeIf { st.route == AppRoute.THEATER }
        val shelfBook = st.lastReadNovel?.id.takeIf { st.connection.isLocalWorkspace && st.route == AppRoute.BOOKSHELF }
        if (th == null && shelfBook == null) return showToast("请先打开要导出的章节")
        if (st.session.exportingManuscript) return
        state.update { it.copy(session = it.session.copy(exportingManuscript = true)) }
        scope.launch {
            try {
                val snapshot = if (th == null) repo.loadTheater(requireNotNull(shelfBook), limit = 500).data
                else if (th.hasMore && th.messages.size < 500) {
                    val loaded = repo.loadTheater(th.project.id, th.activeSessionId, th.activeSource, 500)
                    if (!loaded.data.ok) throw IOException(loaded.data.error ?: "无法载入完整章节")
                    loaded.data
                } else th
                val result = ManuscriptExporter.exportToDocuments(app, snapshot, format)
                result.onSuccess { exported ->
                    showToast("已保存到 Documents/指尖剧场/${exported.fileName}")
                    if (shareAfter) ManuscriptExporter.shareManuscript(app, exported)
                }.onFailure { showToast("手抄本导出失败：${it.message}") }
            } catch (ce: CancellationException) { throw ce }
            catch (t: Exception) { showToast("无法分享手抄本：${t.message}") }
            finally { state.update { it.copy(session = it.session.copy(exportingManuscript = false)) } }
        }
    }
    fun toggleActionDock() { state.update { it.copy(reader = it.reader.copy(showActionDock = !it.reader.showActionDock)) } }
    fun closeActionDock() { state.update { it.copy(reader = it.reader.copy(showActionDock = false)) } }
    fun dismissWaterlineHint() {
        state.update { current ->
            val theater = current.session.theater ?: return@update current
            current.copy( session = current.session.copy( waterlineHintDismissedKey = "${theater.project.id}:${theater.activeSessionId}:${current.contextWaterline.turns / 5}", ), )
        }
    }
    fun dismissReturnRecap() { state.update { it.copy(session = it.session.copy(returnRecap = null)) } }
    fun togglePeekMode(enable: Boolean?) {
        state.update {
            val next = enable ?: !it.reader.isPeekMode
            it.copy(reader = SheetStackLogic.dismiss(it.reader).copy(isPeekMode = next, showActionDock = false))
        }
    }
    fun toggleDisguise(enable: Boolean?) {
        state.update {
            val next = enable ?: !it.reader.isDisguised
            it.copy(reader = SheetStackLogic.dismiss(it.reader).copy(isDisguised = next, showActionDock = false,
                longPressedMessage = null, textSelectorMessage = null))
        }
    }
    fun setLongPressedMessage(msg: TheaterMessage?) {
        if (msg != null) {
            val th = state.value.session.theater
            longPressProjectId = th?.project?.id.orEmpty()
            longPressSessionId = th?.activeSessionId.orEmpty()
        } else {
            longPressProjectId = ""
            longPressSessionId = ""
        }
        state.update { it.copy(reader = it.reader.copy(longPressedMessage = msg)) }
    }
    fun openTextSelector(msg: TheaterMessage) {
        val th = state.value.session.theater
        longPressProjectId = th?.project?.id.orEmpty()
        longPressSessionId = th?.activeSessionId.orEmpty()
        state.update { it.copy(reader = it.reader.copy(textSelectorMessage = msg, longPressedMessage = null)) }
    }
    fun closeTextSelector() {
        longPressProjectId = ""
        longPressSessionId = ""
        state.update { it.copy(reader = it.reader.copy(textSelectorMessage = null)) }
    }
    fun toggleFocusMode(enable: Boolean?) {
        state.update {
            val reader = SheetStackLogic.dismiss(it.reader)
            it.copy(reader = reader.copy(isFocusMode = enable ?: !reader.isFocusMode, showActionDock = false))
        }
    }
    override fun triggerLightHaptic() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vib.vibrate(VibrationEffect.createOneShot(26L, 145))
        }
    }
}
