package com.ye.zhijiantheater.data.backup

import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.prologue.prologueImagePath
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace

internal class RoomBackupStore(
    private val dao: VaultBackupDao,
    private val blobs: VaultBlobStore,
    private val onClearOwnerReplay: suspend (String) -> Unit = {},
    private val personaDao: VaultPersonaDao? = null,
    private val episodeDao: VaultEpisodeDao? = null, private val coreDao: VaultCoreEventDao? = null,
) {
    suspend fun snapshot(workspace: Workspace): BackupPayload {
        val owner = workspace.ownerKey
        val books = mutableListOf<BackupBook>()
        val states = mutableListOf<BackupState>()
        var personas = emptyList<BackupPlayerPersona>()
        var bindings = emptyList<BackupBookPersonaBinding>()
        dao.readSnapshot {
            val legacy = workspace is Workspace.Mac && owner != "__sealed_unclaimed__" &&
                dao.states(listOf("legacy_namespace_owner")).singleOrNull()?.json == owner
            val occupied = dao.occupiedBooks().toSet()
            val novels = dao.ownedNovels(owner)
            require(novels.size <= MAX_BOOKS)
            for (novel in novels) {
                val book = readBook(owner, novel)
                books += book
                states += bookStates(owner, novel, book, legacy, occupied)
            }
            personas = personaDao?.listPersonas(owner).orEmpty().map { it.portable() }
            bindings = personaDao?.bindings(owner).orEmpty().map {
                BackupBookPersonaBinding(it.bookId.removePrefix("$owner:"), it.mode, it.personaId, it.updatedAtMs)
            }
            val global = BackupStateKey(BackupStateKind.ACTION_PHRASES)
            val phraseKeys = listOfNotNull(global.stored(owner), global.raw().takeIf { legacy })
            readCandidates(owner, mapOf(global to phraseKeys)).let(states::addAll)
            val activePrologues = books.flatMapTo(mutableSetOf()) { listOf(it.novel.bookId, it.novel.legacyProjectId) }
            val deletedPrologues = PrologueCatalog.books.filter { it.bookId !in activePrologues }.associate { spec ->
                val key = BackupStateKey(BackupStateKind.PROLOGUE_DELETED, spec.bookId)
                key to listOf(key.stored(owner))
            }
            if (deletedPrologues.isNotEmpty()) states += readCandidates(owner, deletedPrologues)
        }
        return BackupPayload(books, states, personas, bindings)
    }

    private suspend fun readBook(owner: String, novel: VaultNovelEntity): BackupBook {
        val id = novel.bookId
        val portableId = id.removePrefix("$owner:")
        val assets = dao.readAsset(id).mapNotNull {
            if (!validHash.matches(it.sha256)) return@mapNotNull null
            val file = blobs.resolveBlobFile(it.sha256) ?: return@mapNotNull null
            it.portable().copy(sizeBytes = file.length(), fileParam = it.fileParam.takeUnless(::remoteLocation).orEmpty())
        }
        val chapters = dao.readSession(id)
        val epochs = chapters.associate { it.sessionId to it.historyEpoch }
        val sessions = chapters.map { it.portable() }
        val episodes = sessions.flatMap { session ->
            episodeDao?.list(owner, id, session.sessionId).orEmpty().mapNotNull { it.portableEpisode() }
        }
        val events = sessions.flatMap { coreDao?.events(owner, id, it.sessionId).orEmpty() }.mapNotNull { it.portableCore() }
        val ready = episodes.filter { it.status == EpisodeStatus.READY }.mapTo(hashSetOf()) { it.sessionId to it.cardId }
        val links = sessions.flatMap { coreDao?.inputs(owner, id, it.sessionId).orEmpty() }
            .filter { (it.sessionId to it.consumerCardId) in ready }
            .map { BackupEpisodeCoreInput(it.sessionId, it.consumerCardId, it.sourceEventId) }
        val portableCards = if (events.isEmpty() && links.isEmpty()) episodes.map { it.copy(extractRevision = 0) } else episodes
        return BackupBook(novel.portable().copy(bookId = portableId, legacyProjectId = novel.legacyProjectId.removePrefix("$owner:")),
            dao.readCharacterCard(id).map { it.portable() }, dao.readLoreEntry(id).map { it.portable() },
            sessions, dao.readMessage(id).map { it.portable() },
            dao.readArchiveSnapshot(id).map { it.portable() }, assets,
            dao.readTurnDraft(id, owner).map { row ->
                val discard = coreDao != null && row.expectedHistoryEpoch != epochs[row.sessionId]
                row.portable().let { if (discard) it.copy(partialText = "") else it }
            }, portableCards, events, links).projectMetadata()
    }

    private suspend fun bookStates(
        owner: String, novel: VaultNovelEntity, book: BackupBook, legacy: Boolean, occupied: Set<String>,
    ): List<BackupState> {
        val projects = listOf(novel.legacyProjectId, novel.bookId).filter { it.isNotBlank() }.distinct()
        val result = mutableListOf<BackupState>()
        for (keys in stateKeysFor(book).chunked(128)) {
            val candidates = keys.associateWith { key ->
                val variants = projects.map { key.copy(projectId = it) }
                when (key.kind) {
                    BackupStateKind.RADAR -> {
                        val stored = key.copy(projectId = novel.bookId).stored(owner)
                        if (radarOwners(stored, occupied) == listOf(novel.bookId)) listOf(stored) else emptyList()
                    }
                    BackupStateKind.PROLOGUE -> variants.map { it.stored(owner) }
                    else -> variants.map { it.stored(owner) } + if (legacy) variants.map { it.raw() } else emptyList()
                }
            }
            result += readCandidates(owner, candidates)
        }
        return result
    }

    private suspend fun readCandidates(owner: String, candidates: Map<BackupStateKey, List<String>>): List<BackupState> {
        require(owner.isNotBlank())
        val rows = candidates.values.flatten().distinct().chunked(500).flatMap { dao.states(it) }.associateBy { it.stateKey }
        return candidates.mapNotNull { (key, names) ->
            names.firstNotNullOfOrNull(rows::get)?.let { BackupState(key, key.portableValue(it.json), it.updatedAt) }
        }
    }

    suspend fun replace(owner: Workspace.Local, payload: BackupPayload, beforeCommitHook: suspend () -> Unit) =
        restore(owner, payload, BackupRestoreMode.REPLACE, beforeCommitHook)

    suspend fun restore(owner: Workspace.Local, payload: BackupPayload, mode: BackupRestoreMode, beforeCommitHook: suspend () -> Unit) {
        payload.books.forEach { it.validateCore() }
        require(payload.requiredFormatVersion() < 3 || coreDao != null)
        val target = owner.ownerKey
        dao.replaceOwnerWorkspace({
            val current = dao.ownedBookIds(target).toSet()
            val occupied = dao.occupiedBooks().toSet()
            val replacing = mode == BackupRestoreMode.REPLACE
            if (replacing) {
                personaDao?.clearOwner(target)
                clearWorkspace(target, current, occupied)
            }
            val existingAliases = if (replacing) emptySet() else dao.ownedNovels(target)
                .flatMap { listOf(it.bookId, it.legacyProjectId) }.toSet()
            val taken = if (replacing) occupied - current else occupied + existingAliases
            val ids = restoredBookIds(payload.books, taken, dao.occupiedRadarKeys(), target)
            val projects = mutableMapOf<String, String>()
            for (book in payload.books) {
                val original = book.novel.bookId
                val id = ids.getValue(original)
                val logical = book.novel.legacyProjectId.ifBlank { original }
                // Script playback and seeding address built-in prologues by the immutable catalog project ID.
                val keepAlias = logical !in existingAliases && (id == original || PrologueCatalog.find(logical) != null)
                val project = if (keepAlias) logical else id
                projects[original] = project
                insertBook(book, target, id, project)
            }
            restorePersonas(target, payload, ids)
            val states = payload.states.map {
                val key = it.key
                val project = when (key.kind) {
                    BackupStateKind.ACTION_PHRASES -> ""
                    BackupStateKind.PROLOGUE_DELETED -> key.projectId
                    BackupStateKind.RADAR -> ids.getValue(key.projectId)
                    else -> projects.getValue(key.projectId)
                }
                it.entity(target, project)
            }
            for (batch in states.chunked(400)) {
                val present = if (replacing) emptySet() else dao.states(batch.map { it.stateKey }).map { it.stateKey }.toSet()
                dao.insertStates(batch.filter { it.stateKey !in present })
            }
        }, beforeCommitHook)
    }

    private suspend fun restorePersonas(owner: String, payload: BackupPayload, bookIds: Map<String, String>) {
        if (payload.personas.isEmpty() && payload.personaBindings.isEmpty()) return
        val personas = requireNotNull(personaDao)
        val mapped = mutableMapOf<String, String>()
        val existingDefault = personas.findDefault(owner)
        for (incoming in payload.personas) {
            var id = incoming.personaId
            var suffix = 0
            while (personas.containsId(owner, id)) {
                val candidate = personas.findPersona(owner, id)?.portable()
                if (candidate?.copy(personaId = incoming.personaId, isDefault = incoming.isDefault) == incoming) break
                id = "${incoming.personaId}-restored-${++suffix}"
            }
            val default = incoming.isDefault && existingDefault == null
            if (!personas.containsId(owner, id)) personas.savePersona(incoming.entity(owner, id, default))
            else if (default) personas.setDefault(owner, id)
            mapped[incoming.personaId] = id
        }
        for (binding in payload.personaBindings) {
            val id = if (binding.mode == "specific") mapped.getValue(binding.personaId) else ""
            val book = bookIds.getValue(binding.bookId)
            personas.saveBinding(VaultBookPersonaBindingEntity(book, owner, binding.mode, id, binding.updatedAtMs))
        }
    }

    private suspend fun radarOwners(key: String, occupied: Set<String>): List<String> {
        val candidates = radarBooks(key, occupied)
        return if (candidates.size <= 1) candidates else dao.radarOwners(key).ifEmpty { candidates }
    }

    private suspend fun clearWorkspace(owner: String, books: Set<String>, occupied: Set<String>) {
        val prefix = TheaterCacheLogic.scopedKey(owner, "")
        val keys = dao.stateKeys(prefix).filter { parseCacheState(it.removePrefix(prefix)) != null }.toMutableList()
        keys += dao.stateKeys("prologue_progress:${owner.length}:$owner:")
        keys += dao.stateKeys("prologue_deleted:${owner.length}:$owner:")
        for (id in books) {
            keys += "vault.owner.$id"
            keys += "vault.fork.$id"
            keys += dao.stateKeys("vault.push.$id.")
            keys += dao.stateKeys("vault.promoted.$id.")
            keys += dao.stateKeys("vault.lore.$id.").filter { key -> radarOwners(key, occupied).all { it in books } }
            dao.deleteMessage(id)
            dao.deleteSession(id)
            dao.deleteLoreEntry(id)
            dao.deleteAsset(id)
            dao.deleteArchiveSnapshot(id)
            dao.deleteCharacterCard(id)
            dao.deleteNovel(id)
        }
        dao.deleteDrafts(owner)
        onClearOwnerReplay(owner)
        keys.distinct().chunked(500).forEach { dao.deleteStates(it) }
    }

    private suspend fun insertBook(book: BackupBook, owner: String, id: String, project: String) {
        val legacyId = if (project == id && book.novel.legacyProjectId.isEmpty()) "" else project
        dao.insertNovel(listOf(book.novel.entity(id, legacyId)))
        dao.insertStates(listOf(LocalStateEntity("vault.owner.$id", owner, System.currentTimeMillis())))
        dao.insertCharacterCard(book.cards.map { it.entity(id) })
        dao.insertLoreEntry(book.lore.map { it.entity(id) })
        dao.insertSession(book.sessions.map { it.entity(id) })
        dao.insertMessage(book.messages.map { it.entity(id) })
        dao.insertArchiveSnapshot(book.snapshots.map { it.entity(id) })
        dao.insertAsset(book.assets.map {
            it.entity(id, if (it.fileParam.isBlank()) "" else prologueImagePath(project, it.fileParam))
        })
        book.validateEpisodes()
        for (card in book.episodes) {
            val memories = requireNotNull(episodeDao)
            check(memories.occupy(card.entity(owner, id)) != -1L)
            if (card.status == EpisodeStatus.READY) memories.insertKeywords(requireNotNull(card.payload).keywords.map {
                VaultEpisodeKeywordEntity(owner, id, card.sessionId, card.cardId, it)
            })
        }
        if (book.coreEvents.isNotEmpty()) requireNotNull(coreDao).insert(book.coreEvents.map { it.entity(owner, id) })
        if (book.episodeCoreInputs.isNotEmpty()) requireNotNull(coreDao).link(book.episodeCoreInputs.map {
            VaultEpisodeCoreInputEntity(owner, id, it.sessionId, it.consumerCardId, it.sourceEventId)
        })
        dao.insertTurnDraft(book.drafts.map { it.entity(id, owner) })
    }
}

// Dotted book/session identifiers can share an unscoped radar key. Never copy or delete ambiguous foreign state.
private fun radarBooks(key: String, occupied: Set<String>): List<String> {
    val suffix = key.removePrefix("vault.lore.")
    return suffix.indices.filter { suffix[it] == '.' }.map { suffix.substring(0, it) }.filter { it in occupied }
}
