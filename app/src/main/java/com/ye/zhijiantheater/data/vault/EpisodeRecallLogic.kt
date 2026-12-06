package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class EpisodeRef(val cardId: String, val revision: Long)
internal data class EpisodeDelivery(val text: String = "", val refs: List<EpisodeRef> = emptyList())

internal object EpisodeRecallLogic {
    fun select(
        path: List<VaultMessageEntity>, cards: List<VaultEpisodeEntity>, scores: Map<String, Int>,
        window: ReplayWindow, turn: Int, maxChars: Int = 1600, suppressed: Set<String> = emptySet(),
        hashes: Map<String, String> = EpisodeTree.hashes(path),
    ): EpisodeDelivery {
        if (cards.isEmpty() || path.isEmpty()) return EpisodeDelivery()
        val pairs = EpisodeTree.pairs(path)
        val starts = pairs.mapIndexed { i, pair -> pair.first.msgId to i }.toMap()
        val ends = pairs.mapIndexed { i, pair -> pair.second.msgId to i }.toMap()
        val eligible = cards.filter { card ->
            val first = starts[card.startUserId]
            val last = ends[card.endAssistantId]
            first != null && last != null && first <= last && card.status == EpisodeStatus.READY &&
                card.sourceHash == hashes[card.endAssistantId] && card.payloadJson != null
        }.sortedWith(compareByDescending<VaultEpisodeEntity> { ends[it.endAssistantId] }.thenBy { it.cardId })
        fun absent(card: VaultEpisodeEntity) = EpisodeRef(card.cardId, card.revision) !in window.activeMemory
        val earlier = eligible.drop(3).filter { card ->
            val lastHit = window.memoryHits[EpisodeRef(card.cardId, card.revision)]
            absent(card) && card.cardId in scores && (lastHit == null || turn - lastHit >= 18)
        }.sortedByDescending { scores[it.cardId] }.take(1)
        val refs = mutableListOf<EpisodeRef>()
        val text = buildString {
            for (card in eligible.take(3).filter(::absent) + earlier) {
                val body = Json.decodeFromString<EpisodePayload>(requireNotNull(card.payloadJson)).render(suppressed)
                val header = LocalPromptAssembler.EPISODE_HEADER.length + 1
                if (header + length + body.length + (if (isEmpty()) 0 else 1) > maxChars) continue
                if (isNotEmpty()) append('\n')
                append(body)
                refs.add(EpisodeRef(card.cardId, card.revision))
            }
        }
        return EpisodeDelivery(text, refs)
    }

    suspend fun resolve(
        episodes: VaultEpisodeDao, dao: VaultDao, row: VaultTurnDraftEntity, prior: List<VaultMessageEntity>,
        window: ReplayWindow, maxChars: Int = 1600, suppressed: Set<String> = emptySet(), proof: ChainProof? = null,
    ): EpisodeDelivery {
        if (prior.isEmpty()) return EpisodeDelivery()
        val cards = episodes.list(row.ownerKey, row.bookId, row.sessionId)
        if (cards.isEmpty()) return EpisodeDelivery()
        val valid = proof ?: StrictChainProofLogic.verify(dao.listMessages(row.bookId, row.sessionId), row.expectedHeadMsgId, prior)
        val path = (valid as? ChainProof.ValidPrefix)?.priorPath ?: return EpisodeDelivery()
        val previous = path.lastOrNull { it.isStoryNode() && it.role == "assistant" }?.text.orEmpty().takeLast(500)
        val query = EpisodeContent.normalize(row.userText.take(1500) + "\n" + previous)
        val keys = episodes.vocabulary(row.ownerKey, row.bookId, row.sessionId).filter(query::contains)
        val scores = keys.chunked(400).flatMap { episodes.matches(row.ownerKey, row.bookId, row.sessionId, it) }
            .groupingBy { it.cardId }.eachCount()
        val turn = path.count { it.isStoryNode() && it.role == "user" } + 1
        return select(path, cards, scores, window, turn, maxChars, suppressed, valid.hashes)
    }
}
