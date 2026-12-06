package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.model.*

internal data class VaultConnectionNotice(val gatewayId: String, val sessions: Int, val saves: Int,
    val books: List<VaultPendingBook>, val forks: List<VaultArchiveForkSummary>) {
    companion object {
        fun from(gatewayId: String, summary: VaultLocalSummary): VaultConnectionNotice? {
            if (!summary.hasPendingPush && summary.divergedBooks.isEmpty()) return null
            return VaultConnectionNotice(gatewayId, summary.pendingPushSessionCount, summary.pendingPushSaveCount,
                summary.pendingBooks.sortedBy { it.legacyProjectId }, summary.divergedBooks.sortedBy { it.bookId })
        }
    }
}
