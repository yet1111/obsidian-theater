package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.EpisodeStatus
import com.ye.zhijiantheater.data.local.VaultEpisodeEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity

internal data class EpisodeMemoryCardItem(
    val cardId: String,
    val revision: Long,
    val status: EpisodeStatus,
    val humanEdited: Boolean,
    val onActiveBranch: Boolean,
    val turnRangeLabel: String,
    val endTurnOrder: Int,
    val payload: EpisodePayload?,
    val updatedAtMs: Long,
) {
    val canEdit: Boolean
        get() = status == EpisodeStatus.READY && payload != null && onActiveBranch

    val canRetry: Boolean
        get() = onActiveBranch && (status == EpisodeStatus.FAILED || status == EpisodeStatus.DISPATCHED)

    val isStaleHumanCard: Boolean
        get() = status == EpisodeStatus.STALE && humanEdited
}

internal data class EpisodeMemoryChapterView(
    val bookId: String,
    val cards: List<EpisodeMemoryCardItem>,
    val deletedCount: Int,
) {
    val activeReadyCount: Int
        get() = cards.count { it.status == EpisodeStatus.READY && it.onActiveBranch }
}

internal data class EpisodeEditDraft(
    val title: String,
    val time: String,
    val place: String,
    val summary: String,
    val keywordsRaw: String,
    val openThreadsRaw: String,
)

internal sealed interface EpisodeFormCheck {
    data class Valid(val payload: EpisodePayload) : EpisodeFormCheck
    data class Invalid(val reason: String) : EpisodeFormCheck
}

internal object EpisodeCardFormLogic {
    const val MAX_TITLE = 48
    const val MAX_META = 48
    const val MAX_SUMMARY = 120
    const val MAX_KEYWORD_COUNT = 8
    const val MAX_KEYWORD_LENGTH = 32
    const val MAX_THREAD_COUNT = 3
    const val MAX_THREAD_LENGTH = 80

    fun codePoints(text: String): Int = text.codePointCount(0, text.length)

    fun buildPayload(draft: EpisodeEditDraft, baseEvidence: List<EpisodeEvidence>): EpisodeFormCheck {
        val title = draft.title.trim()
        val time = draft.time.trim().takeIf { it.isNotEmpty() }
        val place = draft.place.trim().takeIf { it.isNotEmpty() }
        val summary = draft.summary.trim()
        val keywords = EpisodeContent.splitKeywords(draft.keywordsRaw)
        val threads = draft.openThreadsRaw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        return when {
            title.isEmpty() -> EpisodeFormCheck.Invalid("请填写幕间标题")
            codePoints(title) > MAX_TITLE -> EpisodeFormCheck.Invalid("标题最多 $MAX_TITLE 字")
            hasControlOrSurrogate(title) -> EpisodeFormCheck.Invalid("标题包含不支持的控制字符")
            time != null && codePoints(time) > MAX_META -> EpisodeFormCheck.Invalid("时间最多 $MAX_META 字")
            time != null && hasControlOrSurrogate(time) -> EpisodeFormCheck.Invalid("时间包含不支持的控制字符")
            place != null && codePoints(place) > MAX_META -> EpisodeFormCheck.Invalid("地点最多 $MAX_META 字")
            place != null && hasControlOrSurrogate(place) -> EpisodeFormCheck.Invalid("地点包含不支持的控制字符")
            summary.isEmpty() -> EpisodeFormCheck.Invalid("请填写幕间摘要")
            codePoints(summary) > MAX_SUMMARY -> EpisodeFormCheck.Invalid("摘要最多 $MAX_SUMMARY 字")
            hasControlOrSurrogate(summary) -> EpisodeFormCheck.Invalid("摘要包含不支持的控制字符")
            keywords.size > MAX_KEYWORD_COUNT -> EpisodeFormCheck.Invalid("关键词最多保留 $MAX_KEYWORD_COUNT 个")
            keywords.any { codePoints(it) > MAX_KEYWORD_LENGTH || hasControlOrSurrogate(it) } ->
                EpisodeFormCheck.Invalid("单个关键词最多 $MAX_KEYWORD_LENGTH 字")
            threads.size > MAX_THREAD_COUNT -> EpisodeFormCheck.Invalid("未竟伏笔最多 $MAX_THREAD_COUNT 条")
            threads.any { codePoints(it) > MAX_THREAD_LENGTH || hasControlOrSurrogate(it) } ->
                EpisodeFormCheck.Invalid("单条伏笔最多 $MAX_THREAD_LENGTH 字")
            baseEvidence.isEmpty() -> EpisodeFormCheck.Invalid("缺少原文依据，无法保存")
            else -> EpisodeFormCheck.Valid(
                EpisodePayload(
                    title = title,
                    time = time,
                    place = place,
                    summary = summary,
                    keywords = keywords,
                    openThreads = threads,
                    evidence = baseEvidence,
                ),
            )
        }
    }

    fun mergeAddedKeywords(existing: List<String>, rawInput: String): Result<List<String>> {
        val incoming = EpisodeContent.splitKeywords(rawInput)
        if (incoming.isEmpty()) return Result.failure(IllegalArgumentException("请输入要补充的关键词"))
        if (incoming.any { codePoints(it) > MAX_KEYWORD_LENGTH || hasControlOrSurrogate(it) }) {
            return Result.failure(IllegalArgumentException("单个关键词最多 $MAX_KEYWORD_LENGTH 字"))
        }
        val base = existing.map(EpisodeContent::normalize).filter { it.isNotBlank() }.distinct()
        val merged = (base + incoming).distinct()
        if (merged.size == base.size) {
            return Result.failure(IllegalArgumentException("这些关键词已存在"))
        }
        if (merged.size > MAX_KEYWORD_COUNT) {
            return Result.failure(IllegalArgumentException("每张卡最多保留 $MAX_KEYWORD_COUNT 个关键词（当前 ${base.size} 个）"))
        }
        return Result.success(merged)
    }

    fun projectChapter(
        bookId: String,
        rows: List<VaultEpisodeEntity>,
        messages: List<VaultMessageEntity>,
        headMsgId: String,
        decodePayload: (VaultEpisodeEntity) -> EpisodePayload?,
    ): EpisodeMemoryChapterView {
        val chain = EpisodeTree.chain(messages, headMsgId)
        val hashes = EpisodeTree.hashes(chain)
        val pairs = EpisodeTree.pairs(chain)
        val starts = pairs.mapIndexed { idx, pair -> pair.first.msgId to (idx + 1) }.toMap()
        val ends = pairs.mapIndexed { idx, pair -> pair.second.msgId to (idx + 1) }.toMap()
        var deletedCount = 0
        val items = mutableListOf<EpisodeMemoryCardItem>()
        for (row in rows) {
            if (row.status == EpisodeStatus.USER_DELETED) {
                deletedCount++
                continue
            }
            if (row.status == EpisodeStatus.STALE && !row.humanEdited) continue
            val startTurn = starts[row.startUserId]
            val endTurn = ends[row.endAssistantId]
            val onChain = startTurn != null && endTurn != null && startTurn <= endTurn
            val hashMatched = onChain && hashes[row.endAssistantId] == row.sourceHash
            val onActiveBranch = when (row.status) {
                EpisodeStatus.READY -> hashMatched
                EpisodeStatus.STALE -> false
                else -> onChain
            }
            val rangeLabel = when {
                startTurn != null && endTurn != null && startTurn == endTurn -> "第 $startTurn 轮"
                startTurn != null && endTurn != null -> "第 $startTurn–$endTurn 轮"
                row.status == EpisodeStatus.STALE -> "原来源已变更"
                else -> "其他分支"
            }
            items.add(
                EpisodeMemoryCardItem(
                    cardId = row.cardId,
                    revision = row.revision,
                    status = row.status,
                    humanEdited = row.humanEdited,
                    onActiveBranch = onActiveBranch,
                    turnRangeLabel = rangeLabel,
                    endTurnOrder = endTurn ?: -1,
                    payload = decodePayload(row),
                    updatedAtMs = row.updatedAtMs,
                ),
            )
        }
        val sorted = items.sortedWith(
            compareByDescending<EpisodeMemoryCardItem> { it.onActiveBranch }
                .thenByDescending { it.endTurnOrder }
                .thenByDescending { it.updatedAtMs }
                .thenBy { it.cardId },
        )
        return EpisodeMemoryChapterView(bookId = bookId, cards = sorted, deletedCount = deletedCount)
    }

    private fun hasControlOrSurrogate(text: String): Boolean =
        text.any { it.isISOControl() } || text.codePoints().anyMatch { it in 0xD800..0xDFFF }
}
