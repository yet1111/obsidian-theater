package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultMessageEntity

internal sealed interface ChainProof {
    data object ValidEmpty : ChainProof
    data class ValidPrefix(val fullChain: List<VaultMessageEntity>, val priorPath: List<VaultMessageEntity>,
        val hashes: Map<String, String>) : ChainProof
    data class Corrupted(val reason: String) : ChainProof
}

internal object StrictChainProofLogic {
    fun verify(rows: List<VaultMessageEntity>, head: String, prior: List<VaultMessageEntity>): ChainProof {
        if (head.isBlank() && prior.isEmpty()) return ChainProof.ValidEmpty
        val full = EpisodeTree.chain(rows, head)
        if (full.isEmpty() || full.take(prior.size) != prior) return ChainProof.Corrupted("消息分支不能证明")
        return ChainProof.ValidPrefix(full, prior, EpisodeTree.hashes(prior))
    }
}
