package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.network.DuplicateChatRequestException
import com.ye.zhijiantheater.data.network.UnconfirmedSendIOException
import java.util.Locale

internal object DirectorNoteComposer {
    const val MAX_PINS = 10
    const val MAX_NOTE_CHARS = 260
    const val MAX_TOTAL_CHARS = 1400

    fun isOoc(text: String): Boolean = Regex("^\\(\\([\\s\\S]*\\)\\)$").matches(text.trim())

    /**
     * Prioritizes the one-shot director note FIRST so it is NEVER silently dropped by the server's
     * 1400-char budget, then packs active memory pins within the exact same server budget.
     */
    fun compose(text: String, pins: List<MemoryPinItem>, oneShot: String): List<String> {
        if (isOoc(text)) return emptyList()
        val out = mutableListOf<String>()
        var totalChars = 0
        val note = oneShot.replace("\r", "").trim().take(MAX_NOTE_CHARS)
        if (note.isNotEmpty()) {
            out += note
            totalChars += note.length
        }
        val active = pins
            .filter { it.enabled }
            .map { it.text.replace("\r", "").trim().take(MAX_NOTE_CHARS) }
            .filter { it.isNotEmpty() && it != note }
            .distinct()
        for (p in active) {
            if (out.size >= 12) break
            if (totalChars + p.length > MAX_TOTAL_CHARS) continue
            out += p
            totalChars += p.length
        }
        return out
    }
}

internal object SearchMatcher {
    fun match(messages: List<TheaterMessage>, query: String, showOoc: Boolean): List<String> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        return messages.filter { (showOoc || !it.isOoc) && it.text.contains(needle, ignoreCase = true) }
            .map { it.id }.distinct()
    }
    fun move(cursor: Int, direction: Int, count: Int): Int =
        if (count <= 0) 0 else Math.floorMod(cursor.toLong() + direction, count.toLong()).toInt()
}

internal object LocalTypography {
    fun clamp(style: LocalTypographyStyle): LocalTypographyStyle = style.copy(
        lineHeightMultiplier = if (style.lineHeightMultiplier.isFinite()) style.lineHeightMultiplier.coerceIn(1.50f, 2.15f) else LocalTypographyStyle().lineHeightMultiplier,
        paragraphSpacingDp = if (style.paragraphSpacingDp.isFinite()) style.paragraphSpacingDp.coerceIn(6f, 22f) else LocalTypographyStyle().paragraphSpacingDp,
        fontSizeOverrideSp = style.fontSizeOverrideSp?.takeIf(Float::isFinite)?.coerceIn(13f, 22f),
        horizontalPaddingDp = style.horizontalPaddingDp.takeIf(Float::isFinite)?.coerceIn(10f, 28f) ?: 16f,
    )
}

internal object SendReceiptStateMachine {
    fun afterDuplicate(receipt: SendReceipt, duplicate: DuplicateChatRequestException): SendReceipt =
        receipt.copy(sessionId = duplicate.sessionId.ifBlank { receipt.sessionId },
            status = SendReceiptStatus.NEEDS_VERIFICATION, errorDetail = duplicate.message.orEmpty())

    fun afterError(receipt: SendReceipt, error: ChatStreamEvent.Error): SendReceipt =
        receipt.copy(status = when {
            error.interruptedDraft -> SendReceiptStatus.ACCEPTED
            error.rolledBack -> SendReceiptStatus.FAILED_RETRYABLE
            else -> SendReceiptStatus.NEEDS_VERIFICATION
        }, errorDetail = error.message)

    fun afterException(receipt: SendReceipt, serverAcked: Boolean, failure: Exception): SendReceipt =
        receipt.copy(status = afterFailure(serverAcked, headersSent = failure is UnconfirmedSendIOException),
            errorDetail = failure.message.orEmpty())

    fun afterFailure(serverAcked: Boolean, headersSent: Boolean = false): SendReceiptStatus =
        if (serverAcked || headersSent) SendReceiptStatus.NEEDS_VERIFICATION else SendReceiptStatus.FAILED_RETRYABLE
    fun afterStatus(status: String): SendReceiptStatus? = when (status) {
        "completed", "interrupted" -> null
        "rolled_back", "failed" -> SendReceiptStatus.FAILED_RETRYABLE
        else -> SendReceiptStatus.NEEDS_VERIFICATION
    }
    fun isNotFoundStatus(status: String): Boolean = status == "not_found" || status == "unknown"
    fun canRetry(status: SendReceiptStatus): Boolean = status == SendReceiptStatus.FAILED_RETRYABLE
    fun retry(receipt: SendReceipt): SendReceipt {
        require(canRetry(receipt.status)) { "已受理的请求必须先核验，不能重发" }
        return receipt.copy(status = SendReceiptStatus.SENDING, errorDetail = "")
    }
    fun accepted(status: String): Boolean = status in setOf("running", "completed", "accepted_incomplete")

    /**
     * Only surface standalone orphan cards for non-active failures whose bubble is not already visible
     * (matched by either localMsgId OR server-assigned requestId). Prevents active SENDING/ACCEPTED turns
     * from falsely spawning a "待核验" card right after userMsgId replaces localMsgId!
     */
    fun filterOrphanReceipts(
        receipts: List<SendReceipt>,
        visibleMessages: List<TheaterMessage>,
    ): List<SendReceipt> {
        val visibleIds = visibleMessages.mapTo(HashSet()) { it.id }
        val visibleRequestIds = visibleMessages.mapNotNullTo(HashSet()) { it.requestId.takeIf(String::isNotBlank) }
        return receipts.filter { r ->
            r.status != SendReceiptStatus.SENDING &&
                r.status != SendReceiptStatus.ACCEPTED &&
                r.localMsgId !in visibleIds &&
                (r.requestId.isBlank() || r.requestId !in visibleRequestIds)
        }
    }

    /** Identifies pending receipts already completed on the server (user turn followed by an assistant reply). */
    fun settledRequestIds(
        receipts: Collection<SendReceipt>,
        projectId: String,
        sessionId: String,
        messages: List<TheaterMessage>,
    ): Set<String> {
        if (receipts.isEmpty() || messages.isEmpty()) return emptySet()
        val settled = HashSet<String>()
        for (r in receipts) {
            if (r.projectId != projectId || r.sessionId != sessionId) continue
            if (r.status == SendReceiptStatus.SENDING || r.requestId.isBlank()) continue
            val uIdx = messages.indexOfFirst { it.role == "user" && it.requestId == r.requestId }
            if (uIdx < 0) continue
            for (i in (uIdx + 1) until messages.size) {
                val m = messages[i]
                if (m.role == "user") break
                if (m.role == "assistant") {
                    settled += r.requestId
                    break
                }
            }
        }
        return settled
    }
}

object LorebookLogic {
    fun parseKeywords(raw: String): List<String> = raw.split(Regex("[,，、;；\\r\\n]+"))
        .asSequence()
        .map { it.trim().take(32).trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(20)
        .toList()

    fun matchLocalLore(entries: List<LocalLoreEntry>, messageText: String, maxMatched: Int = 4): List<LocalLoreEntry> =
        entries.asSequence()
            .filter { it.enabled && it.content.isNotBlank() }
            .filter { entry -> entry.alwaysActive || entry.keywords.any {
                val keyword = it.trim()
                keyword.isNotEmpty() && messageText.contains(keyword, ignoreCase = true)
            } }
            .sortedByDescending { it.alwaysActive }
            .distinctBy { it.id }
            .take(maxMatched.coerceAtLeast(0))
            .toList()

    fun filterNativeCards(cards: List<LoreCardItem>, filter: String, query: String): List<LoreCardItem> {
        val needle = query.trim()
        return cards.filter { card ->
            val categoryMatches = when (filter) {
                "hit" -> card.lastHitTurn != null
                "guard" -> card.category.equals("guard", ignoreCase = true)
                "background" -> !card.category.equals("guard", ignoreCase = true)
                "custom" -> false
                else -> true
            }
            categoryMatches && (needle.isEmpty() ||
                listOf(card.title, card.id, card.file, card.reminder).any { it.contains(needle, ignoreCase = true) } ||
                card.keywords.any { it.contains(needle, ignoreCase = true) })
        }
    }

    fun filterCustomEntries(entries: List<LocalLoreEntry>, query: String): List<LocalLoreEntry> {
        val needle = query.trim()
        return entries.filter { entry -> needle.isEmpty() || entry.title.contains(needle, ignoreCase = true) ||
            entry.content.contains(needle, ignoreCase = true) || entry.keywords.any { it.contains(needle, ignoreCase = true) } }
    }

    fun buildCombinedDirectorNotes(
        oneShot: String,
        pins: List<MemoryPinItem>,
        pinnedNativeCards: List<LoreCardItem>,
        matchedCustomLore: List<LocalLoreEntry>,
        maxItems: Int = 12,
        maxItemChars: Int = 260,
        maxTotalChars: Int = 1400,
    ): List<String> {
        if (maxItems <= 0 || maxItemChars <= 0 || maxTotalChars <= 0) return emptyList()
        val candidates = sequence {
            yield(oneShot.trim())
            pins.filter { it.enabled && it.text.isNotBlank() }.forEach { yield(it.text) }
            pinnedNativeCards.forEach { card ->
                yield("【世界书点名参考 · ${card.title}】${card.reminder.ifBlank { "请在本轮重点遵循世界书《${card.file.ifBlank { card.title }}》中的设定细节" }}")
            }
            matchedCustomLore.forEach { entry ->
                yield("【补充世界书 · ${entry.title.ifBlank { "设定" }}】${entry.content.trim()}")
            }
        }
        val notes = mutableListOf<String>()
        var remaining = maxTotalChars
        for (candidate in candidates) {
            if (notes.size >= maxItems) break
            val note = candidate.replace("\r\n", "\n").replace('\r', '\n').trim().take(maxItemChars)
            if (note.isEmpty()) continue
            if (note.length > remaining) {
                if (remaining >= 40) notes += note.take(remaining)
                break
            }
            notes += note
            remaining -= note.length
        }
        return notes
    }
}

internal object SessionHealthLogic {
    fun level(health: SessionHealth?): String = health?.advice?.level?.takeIf { it in setOf("info", "warn", "hot") } ?: "info"
    fun cacheRate(health: SessionHealth?): Int? = health?.cacheHitRatePct?.coerceIn(0, 100)
    fun isFirstTurnWarmup(health: SessionHealth?): Boolean {
        if (health == null) return true
        val pct = cacheRate(health) ?: return true
        return !health.seenCacheHit && health.turns == 1 && pct == 0
    }
}

internal fun TheaterUiState.openingProject(): TheaterUiState = copy(
    route = AppRoute.THEATER, pairingReturnRoute = null, isLoading = true,
    isRefreshing = false, isLoadingOlder = false, errorMessage = null,
    session = session.copy(theater = null, loadedMessageLimit = 80,
        editingLastUserMsgId = null, swipeBusyMsgId = null, returnRecap = null,
        waterlineHintDismissedKey = "", volumeColophons = emptyList()),
    reader = reader.copy(localTypography = LocalTypographyStyle(), savedReadingAnchor = null,
        readingAnchorSessionKey = "", isSearchActive = false, searchQuery = "",
        searchMatchMsgIds = emptyList(), pendingJumpMsgId = null, longPressedMessage = null,
        textSelectorMessage = null, showActionDock = false, sheetBackStack = emptyList(),
        isPeekMode = false, isFocusMode = false, sheet = SheetState.None, lightboxItems = emptyList()),
    director = director.copy(oneShotDirectorNote = "", memoryPins = emptyList(),
        localLoreEntries = emptyList(), pinnedLoreCardIds = emptySet(), loreSearchQuery = "",
        loreFilter = "all", selectedLoreCardId = null, loreDetailState = Async.Idle,
        suggestState = Async.Idle, rehearseState = Async.Idle),
    relay = relay.copy(usageLedgerState = Async.Idle),
)
