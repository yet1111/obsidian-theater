package com.ye.zhijiantheater.ui.screens.reader

enum class ReaderBottomMode { IMMERSIVE, SETTINGS, COMPOSE }

enum class ReaderSettingsTab { TOC, DOSSIER, TYPOGRAPHY, MOOD }

data class RewriteUndoSnapshot(
    val msgId: String,
    val previousVariantId: String,
    val previousText: String,
    val expiresAtMs: Long,
    val requestId: String = "",
    val bookId: String = "",
    val sessionId: String = "",
)

data class ReaderBottomSlotState(
    val mode: ReaderBottomMode = ReaderBottomMode.IMMERSIVE,
    val settingsTab: ReaderSettingsTab? = null,
    val rewriteUndo: RewriteUndoSnapshot? = null,
) {
    val topBarVisible: Boolean get() = mode == ReaderBottomMode.SETTINGS
    val subpanelVisible: Boolean get() = topBarVisible && settingsTab != null
}

sealed interface ReaderBackOutcome {
    data class UpdateSlot(val next: ReaderBottomSlotState) : ReaderBackOutcome
    data object ExitToBookshelf : ReaderBackOutcome
}

object ReaderBottomModeLogic {
    const val REWRITE_UNDO_DURATION_MS = 5_000L
    const val CENTER_ZONE_WIDTH_RATIO = 0.60f
    const val CENTER_ZONE_HEIGHT_RATIO = 0.50f
    const val SIDE_GESTURE_EXCLUSION_DP = 24f

    fun isInCenterTapZone(
        xPx: Float,
        yPx: Float,
        widthPx: Float,
        heightPx: Float,
        edgeExclusionPx: Float,
    ): Boolean {
        if (!widthPx.isFinite() || widthPx <= 0f || !heightPx.isFinite() || heightPx <= 0f) return false
        if (!edgeExclusionPx.isFinite() || edgeExclusionPx < 0f || !xPx.isFinite() || !yPx.isFinite()) return false

        val right = widthPx * (0.5f + CENTER_ZONE_WIDTH_RATIO / 2)
        val bottom = heightPx * (0.5f + CENTER_ZONE_HEIGHT_RATIO / 2)
        return xPx in maxOf(widthPx - right, edgeExclusionPx)..minOf(right, widthPx - edgeExclusionPx) &&
            yPx in (heightPx - bottom)..bottom
    }

    fun onCenterTap(
        current: ReaderBottomSlotState,
        isStreaming: Boolean,
        hasModalOverlay: Boolean,
    ): ReaderBottomSlotState {
        // 仅模态遮罩拦截中央轻点；流式生成期间允许随时唤出/收起顶栏与设置栏。
        if (hasModalOverlay) return current
        val _unusedStreaming = isStreaming
        return when (current.mode) {
            ReaderBottomMode.IMMERSIVE -> current.copy(mode = ReaderBottomMode.SETTINGS, settingsTab = null)
            ReaderBottomMode.SETTINGS, ReaderBottomMode.COMPOSE -> closeToImmersive(current)
        }
    }

    fun openCompose(current: ReaderBottomSlotState) =
        current.copy(mode = ReaderBottomMode.COMPOSE, settingsTab = null)

    fun closeToImmersive(current: ReaderBottomSlotState) =
        current.copy(mode = ReaderBottomMode.IMMERSIVE, settingsTab = null)

    fun toggleSettingsTab(current: ReaderBottomSlotState, tab: ReaderSettingsTab): ReaderBottomSlotState {
        val nextTab = if (current.subpanelVisible && current.settingsTab == tab) null else tab
        return current.copy(mode = ReaderBottomMode.SETTINGS, settingsTab = nextTab)
    }

    fun onBackPressed(current: ReaderBottomSlotState): ReaderBackOutcome = when (current.mode) {
        ReaderBottomMode.IMMERSIVE -> ReaderBackOutcome.ExitToBookshelf
        ReaderBottomMode.COMPOSE -> ReaderBackOutcome.UpdateSlot(closeToImmersive(current))
        ReaderBottomMode.SETTINGS -> {
            val next = if (current.subpanelVisible) current.copy(settingsTab = null) else closeToImmersive(current)
            ReaderBackOutcome.UpdateSlot(next)
        }
    }

    fun armRewriteUndo(
        current: ReaderBottomSlotState,
        msgId: String,
        previousVariantId: String,
        previousText: String,
        nowMs: Long,
        requestId: String = "",
        bookId: String = "",
        sessionId: String = "",
    ): ReaderBottomSlotState {
        val expiresAtMs = nowMs.coerceAtMost(Long.MAX_VALUE - REWRITE_UNDO_DURATION_MS) + REWRITE_UNDO_DURATION_MS
        val snapshot = RewriteUndoSnapshot(msgId, previousVariantId, previousText, expiresAtMs, requestId, bookId, sessionId)
        return current.copy(rewriteUndo = snapshot)
    }

    fun activeRewriteUndo(current: ReaderBottomSlotState, nowMs: Long): RewriteUndoSnapshot? =
        current.rewriteUndo?.takeIf { nowMs < it.expiresAtMs }

    fun expireOrClearRewriteUndo(current: ReaderBottomSlotState, nowMs: Long? = null): ReaderBottomSlotState {
        val undo = current.rewriteUndo ?: return current
        return if (nowMs != null && nowMs < undo.expiresAtMs) current else current.copy(rewriteUndo = null)
    }

    fun resetForBookChange() = ReaderBottomSlotState()

    fun shouldShowReturnRecap(
        hasRecap: Boolean,
        isSearchActive: Boolean,
        isImeVisible: Boolean,
        bottomMode: ReaderBottomMode,
    ): Boolean = hasRecap && !isSearchActive && !isImeVisible && bottomMode != ReaderBottomMode.COMPOSE

    fun shouldShowWaterlineBanner(
        showWaterline: Boolean,
        isSearchActive: Boolean,
        isImeVisible: Boolean,
    ): Boolean = showWaterline && !isSearchActive && !isImeVisible
}
