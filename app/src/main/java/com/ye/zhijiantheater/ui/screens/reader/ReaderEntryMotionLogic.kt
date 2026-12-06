package com.ye.zhijiantheater.ui.screens.reader

class ReaderEntryMotionTracker {
    private var sessionKey: String? = null
    private val seenIds = mutableSetOf<String>()
    private var initialized = false
    private var tailId: String? = null

    fun syncSession(
        sessionKey: String,
        messageIds: List<String>,
        excludedIds: Set<String> = emptySet(),
    ): Set<String> {
        if (this.sessionKey != sessionKey || !initialized) {
            this.sessionKey = sessionKey
            seenIds.clear()
            seenIds.addAll(messageIds)
            tailId = messageIds.lastOrNull()
            initialized = messageIds.isNotEmpty()
            return emptySet()
        }

        // A missing anchor cannot distinguish a replacement snapshot from an append.
        val anchor = tailId?.let(messageIds::lastIndexOf) ?: -1
        val arrivals = mutableSetOf<String>()
        messageIds.forEachIndexed { index, id ->
            if (seenIds.add(id) && anchor >= 0 && index > anchor && id !in excludedIds && arrivals.size < 2) {
                arrivals.add(id)
            }
        }
        tailId = messageIds.lastOrNull()
        return arrivals
    }
}

internal const val EntryRevealMillis = 220

/** Only a row composed during the arrival window can claim the motion, once. */
internal class ReaderEntryMotionWindow(ids: Set<String>, arrivedAtMillis: Long) {
    private val pending = ids.toMutableSet()
    private val expiresAtMillis = arrivedAtMillis + EntryRevealMillis

    fun claim(id: String, nowMillis: Long): Boolean =
        pending.remove(id) && nowMillis < expiresAtMillis
}
