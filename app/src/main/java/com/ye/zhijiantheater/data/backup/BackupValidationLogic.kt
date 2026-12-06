package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.prologue.PrologueCatalog

internal fun BackupPayload.validate(manifest: BackupManifest) {
    require(manifest.formatVersion == requiredFormatVersion())
    val booksById = books.associateBy { it.novel.bookId }
    require(books.size == manifest.bookCount && booksById.size == books.size)
    val projectOwners = mutableMapOf<String, String>()
    for (book in books) {
        val id = book.novel.bookId
        for (alias in setOf(id, book.novel.legacyProjectId).filter { it.isNotEmpty() }) {
            require(projectOwners.put(alias, id) == null) { "作品逻辑 ID 冲突" }
        }
    }
    val blobs = manifest.blobs.associateBy { it.sha256 }
    val matchedMime = mutableSetOf<String>()
    val personaIds = uniqueIds(personas.map { it.personaId })
    require(personas.count { it.isDefault } <= 1)
    for (persona in personas) {
        persona.draft().validated()
        if (persona.avatarSha256.isEmpty()) continue
        require(validHash.matches(persona.avatarSha256) && blobs[persona.avatarSha256]?.mime == "image/jpeg")
        matchedMime += persona.avatarSha256
    }
    uniqueIds(personaBindings.map { it.bookId })
    for (binding in personaBindings) {
        require(binding.bookId in booksById)
        when (binding.mode) {
            "specific" -> require(binding.personaId in personaIds)
            "follow_default", "book_native" -> require(binding.personaId.isEmpty())
            else -> error("未知主控绑定模式")
        }
    }
    var rows = states.size.toLong() + personas.size + personaBindings.size
    require(rows <= MAX_ROWS)
    val sessions = mutableMapOf<String, Set<String>>()
    for (book in books) {
        require(book.projectMetadata() == book) { "包含不可迁移的元数据" }
        val id = book.novel.bookId
        require(id.isNotBlank() && id.length <= 1024)
        rows += 1L + book.cards.size + book.lore.size + book.sessions.size + book.messages.size +
            book.snapshots.size + book.assets.size + book.drafts.size
        require(rows <= MAX_ROWS)
        rows += book.coreEvents.size.toLong() + book.episodeCoreInputs.size
        rows += book.episodes.size + book.episodes.sumOf { it.payload?.keywords?.size?.toLong() ?: 0L }
        require(rows <= MAX_ROWS)
        require(manifest.formatVersion == 3 || book.episodes.all { it.extractRevision == 0L })
        book.validateEpisodes()
        require(book.cards.size <= 1)
        uniqueIds(book.lore.map { it.entryId })
        uniqueIds(book.snapshots.map { it.rev })
        uniqueIds(book.assets.map { it.assetKey })
        sessions[id] = uniqueIds(book.sessions.map { it.sessionId })
        book.validateTree(sessions.getValue(id))
        book.validateCore()
        val draftIds = mutableSetOf<Pair<String, String>>()
        for (draft in book.drafts) {
            require(draft.sessionId in sessions.getValue(id) && draft.requestId.isNotBlank())
            require(draftIds.add(draft.sessionId to draft.requestId))
        }
        for (asset in book.assets) {
            val blob = requireNotNull(blobs[asset.sha256])
            require(asset.localReady && blob.sizeBytes == asset.sizeBytes && !remoteLocation(asset.fileParam))
            if (asset.mime == blob.mime) matchedMime.add(blob.sha256)
        }
    }
    require(matchedMime == blobs.keys)
    val keys = mutableSetOf<BackupStateKey>()
    for (state in states) {
        state.key.validate()
        require(keys.add(state.key))
        val key = state.key
        if (key.kind == BackupStateKind.PROLOGUE_DELETED) {
            require(PrologueCatalog.find(key.projectId) != null && key.projectId !in projectOwners)
        } else {
            if (key.kind.ids >= 1) require(key.projectId in booksById)
            if (key.kind.ids == 2) require(key.sessionId in sessions.getValue(key.projectId))
        }
        require(key.portableValue(state.json) == state.json)
    }
}

internal fun remoteLocation(value: String): Boolean =
    value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)

private fun uniqueIds(ids: List<String>): Set<String> {
    val unique = ids.toSet()
    require(unique.size == ids.size && ids.all { it.isNotBlank() })
    return unique
}

private fun BackupBook.validateTree(sessionIds: Set<String>) {
    val groups = messages.groupBy { it.sessionId }
    require(groups.keys.all { it in sessionIds })
    for (session in sessions) {
        val rows = groups[session.sessionId].orEmpty()
        val parents = rows.associate { it.msgId to it.parentId }
        require(parents.size == rows.size && parents.keys.none { it.isBlank() })
        require(session.headMsgId.isEmpty() || session.headMsgId in parents)
        val proven = mutableSetOf<String>()
        for (id in parents.keys) {
            var cursor = id
            val path = mutableSetOf<String>()
            while (cursor.isNotEmpty() && cursor !in proven) {
                require(path.add(cursor)) { "消息祖先链存在环" }
                cursor = requireNotNull(parents[cursor]) { "消息祖先缺失" }
            }
            proven += path
        }
    }
}

internal fun restoredBookIds(
    books: List<BackupBook>, occupied: Set<String>, occupiedRadars: List<String>, owner: String,
): Map<String, String> {
    val reserved = (occupied + books.flatMap { listOf(it.novel.bookId, it.novel.legacyProjectId) }).toMutableSet()
    val radars = occupiedRadars.toMutableSet()
    return books.sortedBy { it.novel.bookId }.associate { book ->
        val original = book.novel.bookId
        fun overlaps(id: String) = book.sessions.any { "vault.lore.$id.${it.sessionId}" in radars }
        var id = original
        if (id in occupied || overlaps(id)) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val base = "restored-" + digest.digest("${owner.length}:$owner:$original".toByteArray()).hex()
            id = base
            var suffix = 0
            while (id in reserved || overlaps(id)) id = "$base-${++suffix}"
            reserved.add(id)
        }
        book.sessions.forEach { radars.add("vault.lore.$id.${it.sessionId}") }
        original to id
    }
}
