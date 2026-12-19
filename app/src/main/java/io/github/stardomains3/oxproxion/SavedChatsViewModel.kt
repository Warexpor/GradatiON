package io.github.stardomains3.oxproxion

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

sealed class ChatImportResult {
    data object Success : ChatImportResult()
    data class Error(val message: String) : ChatImportResult()
}

class SavedChatsViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        // A backup from a newer version may carry fields this one doesn't know.
        private val importJson = Json { ignoreUnknownKeys = true }
        private const val MAX_IMPORT_MESSAGES = 5000

        /**
         * Test hook. When false, the import leaves the side log in place and does not commit
         * the notes, as a kill after the rows landed would. True in production.
         */
        @androidx.annotation.VisibleForTesting
        internal var commitImportedNotesForTest: Boolean = true
    }
    // Lazy, so building the ViewModel never opens the encrypted database on the main thread; the
    // chat screen's ViewModel has already started that on IO by the time a history screen exists.
    private val repository: ChatRepository by lazy {
        ChatRepository(AppDatabase.getDatabase(getApplication()).chatDao())
    }
    private val rpRepository: RpRepository by lazy {
        RpRepository(AppDatabase.getDatabase(getApplication()).rpDao())
    }
    val allSessions: LiveData<List<ChatSession>> by lazy { repository.allSessions }

    fun sessionsForMode(mode: ChatMode): LiveData<List<ChatSession>> =
        repository.sessionsByMode(mode)

    fun deleteSession(sessionId: Long) = viewModelScope.launch {
        val prefs = SharedPreferencesHelper(getApplication())
        // Before the row goes: the open chat just parked its field under this id.
        prefs.saveAskComposerDrafts(ComposerDrafts.drop(prefs.getAskComposerDrafts(), sessionId))
        val photos = repository.scenePhotoNames(sessionId)
        val swipePhotos = ScenePhoto.fileNamesIn(prefs.getRpSwipeJson(sessionId).orEmpty()) +
            ScenePhoto.fileNamesIn(prefs.getChatForkMessagesJson(sessionId).orEmpty())
        repository.deleteSession(sessionId)
        val unused = (photos + swipePhotos).distinct().filter {
            !repository.scenePhotoStillUsed(it) &&
                !withContext(Dispatchers.IO) { prefs.rpSwipeNamesPhoto(it, setOf(sessionId)) }
        }
        ScenePhoto.deleteSceneFiles(getApplication(), unused)
        listOf(ChatMode.ASK, ChatMode.RP).forEach { mode ->
            if (prefs.getRpDraftSessionId(mode) == sessionId) {
                prefs.saveRpDraftSessionId(mode, null)
            }
        }
        // Fork, swipe alternates and memory facts live in prefs, keyed by the session id.
        prefs.clearSessionPrefs(sessionId)
    }

    fun updateSessionTitle(sessionId: Long, newTitle: String) = viewModelScope.launch {
        repository.updateSessionTitle(sessionId, newTitle)
    }
    suspend fun getChatsAsJson(): String = buildString { writeChatsBackup(this) }

    /**
     * Writes the backup one chat at a time. The whole history used to be loaded, then copied into
     * one string, which was enough to kill the process on a long chat list.
     */
    suspend fun writeChatsBackup(out: Appendable) {
        val sessions = repository.getAllSessionsOnce()
        val prefs = SharedPreferencesHelper(getApplication())
        out.append("{\"sessions\":[")
        sessions.forEachIndexed { index, session ->
            if (index > 0) out.append(',')
            try {
                val character = session.characterId?.let { rpRepository.getCharacterById(it) }
                val exportKey = character?.exportKey
                val forkJson = prefs.getChatForkMessagesJson(session.id)
                val forkIndex = prefs.getChatForkIndex(session.id)
                val editing = prefs.isChatForkEditing(session.id)
                ChatBackupWriter.writeSession(
                    out,
                    // A deleted character's raw id would attach the chat to whoever holds that id on import.
                    if (session.characterId != null && character == null) session.copy(characterId = null) else session,
                    characterExportKey = exportKey,
                    facts = prefs.getRpFacts(session.id).takeIf { it.isNotBlank() },
                    pinned = prefs.isSessionPinned(session.id),
                    forkIndex = forkIndex.takeIf { it >= 0 && !forkJson.isNullOrBlank() },
                    forkAnchor = prefs.getChatForkAnchor(session.id),
                    forkMessages = forkJson?.takeIf { it.isNotBlank() && forkIndex >= 0 },
                    swipeJson = prefs.getRpSwipeJson(session.id)?.takeIf { it.isNotBlank() },
                    draft = ComposerDrafts.text(prefs.getAskComposerDrafts(), session.id).takeIf { it.isNotBlank() },
                    forkEditing = editing.takeIf { it },
                    forkEditDraft = if (editing) prefs.getChatForkEditDraft(session.id).orEmpty() else null,
                    factsPrev = prefs.getRpFactsPrevious(session.id).takeIf { it.isNotBlank() },
                    factsPaused = prefs.isRpFactsPaused(session.id).takeIf { it },
                    factsRunAt = prefs.getRpFactsRunAt(session.id).takeIf { it > 0 },
                    forkEditCut = if (editing) prefs.getChatForkEditCut(session.id).takeIf { it >= 0 } else null,
                    forkEditFrom = if (editing) prefs.getChatForkEditFrom(session.id).takeIf { it >= 0 } else null,
                ) { emit ->
                    repository.forEachMessage(session.id, emit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SavedChats", "Could not export \"${session.title}\"", e)
                throw e
            }
        }
        out.append("]}")
    }

    /**
     * Writes the backup to a cache file and syncs it, then copies it to [uri]. [uri] is not opened
     * until the cache file is complete. A copy that stops early throws, so the caller does not
     * report success. The destination is opened with mode "wt" so an overwrite truncates; a
     * failed copy can still leave a short file there.
     */
    /** Whether a backup would hold anything. Reads the table: [allSessions] stays empty until observed. */
    suspend fun hasSessions(): Boolean =
        withContext(Dispatchers.IO) { repository.getAllSessionsOnce().isNotEmpty() }

    suspend fun exportChatsTo(uri: Uri) {
        val app = getApplication<Application>()
        val cache = File(app.cacheDir, "chat-export-${System.nanoTime()}.json")
        withContext(Dispatchers.IO) {
            BackupIo.publish(cache, { app.contentResolver.openOutputStream(uri, "wt") }) { stream ->
                stream.writer(Charsets.UTF_8).buffered().use { writeChatsBackup(it) }
            }
        }
    }

    fun importChatsFromJson(jsonText: String, onResult: (ChatImportResult) -> Unit) {
        viewModelScope.launch {
            val result = importChatsFromJsonInternal(jsonText)
            onResult(result)
        }
    }

    internal suspend fun importChatsFromJsonInternal(jsonText: String): ChatImportResult {
        val app = getApplication<Application>()
        // Editors on Windows save a BOM. It is not JSON, and it used to fail an otherwise valid file.
        val text = jsonText.removePrefix("\uFEFF")
        val maxBytes = ImportBounds.MAX_TEXT_BYTES
        // The limit is in bytes; a string's length counts UTF-16 units, which undercounts non-ASCII text.
        if (text.length > maxBytes || text.toByteArray(Charsets.UTF_8).size > maxBytes) {
            return ChatImportResult.Error(
                app.getString(R.string.import_error_too_large, maxBytes / (1024 * 1024))
            )
        }

        // Reading the file and writing the database fail for different reasons, so the user is told which.
        val backup = try {
            importJson.decodeFromString<ChatBackup>(text)
        } catch (e: SerializationException) {
            return ChatImportResult.Error(app.getString(R.string.import_error_format))
        } catch (e: IllegalArgumentException) {
            return ChatImportResult.Error(app.getString(R.string.import_error_format))
        }
        val totalMessages = backup.sessions.sumOf { it.messages.size }
        if (totalMessages > MAX_IMPORT_MESSAGES) {
            return ChatImportResult.Error(app.getString(R.string.import_error_too_many))
        }

        return try {
            val batch = backup.sessions.map { exportedSession ->
                val characterId = when {
                    !exportedSession.characterExportKey.isNullOrBlank() ->
                        rpRepository.getCharacterByExportKey(exportedSession.characterExportKey)?.id
                    exportedSession.characterId != null ->
                        exportedSession.characterId.takeIf { rpRepository.getCharacterById(it) != null }
                    else -> null
                }
                val session = ChatSession(
                    title = exportedSession.title,
                    modelUsed = exportedSession.modelUsed,
                    timestamp = exportedSession.timestamp?.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    mode = exportedSession.mode,
                    characterId = characterId,
                    isLlm = exportedSession.isLlm
                )
                val messages = exportedSession.messages.map { exportedMessage ->
                    ChatMessage(
                        sessionId = 0,
                        role = exportedMessage.role,
                        content = exportedMessage.content
                    )
                }
                session to messages
            }
            // One transaction. The side file is written before it commits, and it keeps a
            // previous log whose notes have not landed yet. A kill after the commit is finished
            // on the next launch. A log for a row that is not there is dropped.
            val carried = ChatImportSideLog.read(ChatImportSideLog.file(app)).orEmpty()
            repository.insertImportedSessions(batch) { ids ->
                val fresh = ids.mapIndexed { index, id ->
                    val exported = backup.sessions[index]
                    val session = batch[index].first
                    ImportedChatMeta(
                        id = id,
                        facts = exported.facts?.take(RpPromptEngine.MEMORY_MAX_CHARS)?.takeIf { it.isNotBlank() },
                        pinned = exported.pinned,
                        forkIndex = exported.forkIndex,
                        forkAnchor = exported.forkAnchor,
                        forkMessages = exported.forkMessages?.takeIf { it.isNotBlank() },
                        swipeJson = exported.swipe?.takeIf { it.isNotBlank() },
                        title = session.title,
                        timestamp = session.timestamp,
                        messageCount = batch[index].second.size,
                        draft = exported.draft?.take(ComposerDrafts.MAX_CHARS)?.takeIf { it.isNotBlank() },
                        forkEditing = exported.forkEditing,
                        forkEditDraft = exported.forkEditDraft,
                        factsPrev = exported.factsPrev,
                        factsPaused = exported.factsPaused,
                        factsRunAt = exported.factsRunAt,
                        forkEditCut = exported.forkEditCut,
                        forkEditFrom = exported.forkEditFrom,
                    )
                }
                val freshIds = fresh.map { it.id }.toSet()
                ChatImportSideLog.write(
                    ChatImportSideLog.file(app),
                    carried.filter { it.id !in freshIds } + fresh,
                )
            }
            if (commitImportedNotesForTest) {
                val pending = ChatImportSideLog.read(ChatImportSideLog.file(app)).orEmpty()
                val ok = pending.filter { entry ->
                    ChatImportSideLog.matches(
                        entry,
                        repository.getSessionById(entry.id),
                        repository.messageCount(entry.id),
                    )
                }.map { it.id }.toSet()
                val applied = ChatImportSideLog.resume(app) { it.id in ok }
                if (!applied) {
                    Log.e("SavedChats", "Imported chat notes could not be saved; will retry next launch")
                }
            }
            ChatImportResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ChatImportResult.Error(app.getString(R.string.import_error_database))
        }
    }

    private val rpBackupFile: RpBackupFile by lazy {
        RpBackupFile(
            getApplication(),
            repository,
            rpRepository,
            SharedPreferencesHelper(getApplication()),
        )
    }

    /**
     * One backup operation at a time. Scan, export and import all read or write the same
     * side logs; two imports racing would overwrite each other's notes file and lose one
     * import's facts, portraits and pins for good. The fragment also disables its buttons
     * while busy, but the lock is what makes the loss impossible.
     */
    private val rpBackupMutex = Mutex()

    /** A picked backup waiting on its confirmation, kept here so a rotation can re-ask. */
    internal var pendingRpBackupUri: Uri? = null
    internal var pendingRpBackupScan: RpBackupScan? = null

    /** Whether a roleplay backup would hold anything, LLM-mode block included. */
    suspend fun hasRpBackupData(): Boolean = withContext(Dispatchers.IO) {
        val prefs = SharedPreferencesHelper(getApplication())
        rpRepository.getAllCharactersOnce().isNotEmpty() ||
            rpRepository.getAllLorebooksOnce().isNotEmpty() ||
            prefs.getRpPersonaPresets().isNotEmpty() ||
            prefs.getRpPersonaFor(null) != null ||
            prefs.getRpMemory(null).isNotBlank() ||
            repository.getAllSessionsOnce().any { it.mode == ChatMode.RP.storageValue }
    }

    /**
     * Writes the whole roleplay library (characters, lorebooks, personas, RP chats) as one
     * ZIP to [uri], through a synced cache file like the chat export. The destination is a
     * user-chosen folder, so the file survives an uninstall.
     */
    suspend fun exportRpBackupTo(uri: Uri): RpBackupCounts {
        val app = getApplication<Application>()
        val cache = File(app.cacheDir, "rp-backup-${System.nanoTime()}.zip")
        var counts = RpBackupCounts()
        rpBackupMutex.withLock {
            withContext(Dispatchers.IO) {
                BackupIo.publish(cache, { app.contentResolver.openOutputStream(uri, "wt") }) { stream ->
                    counts = rpBackupFile.writeBackup(stream)
                }
            }
        }
        return counts
    }

    /** Counts what a picked backup would update, before anything is written. */
    suspend fun scanRpBackup(uri: Uri): RpBackupScan = rpBackupMutex.withLock {
        withContext(Dispatchers.Default) {
            withRpBackupZip(uri) { rpBackupFile.scan(it) }
        }
    }

    /** Imports a picked backup: lorebooks, characters, personas, photos, then chats. */
    suspend fun importRpBackup(uri: Uri): RpBackupCounts = rpBackupMutex.withLock {
        withContext(Dispatchers.Default) {
            withRpBackupZip(uri) { rpBackupFile.importBackup(it) }
        }
    }

    /** Copies the picked file to a temp ZIP for random access, and always removes it. */
    private suspend fun <T> withRpBackupZip(uri: Uri, block: suspend (java.util.zip.ZipFile) -> T): T {
        val app = getApplication<Application>()
        val tmp = File(app.cacheDir, "rp-backup-import-${System.nanoTime()}.zip")
        try {
            app.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().buffered().use { out ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        // The copy is blocking IO; without this a cancelled scan keeps
                        // copying up to the cap before anyone notices.
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) throw java.io.IOException("Backup read returned no bytes")
                        total += n
                        if (total > RpBackupFile.MAX_ZIP_BYTES) {
                            throw RpBackupException(
                                RpBackupException.Kind.TooLarge, RpBackupFile.MAX_ZIP_BYTES,
                            )
                        }
                        out.write(buf, 0, n)
                    }
                }
            } ?: throw RpBackupException(RpBackupException.Kind.BadFormat)
            // Count entries before ZipFile parses the whole central directory: a crafted
            // file under the copy cap can carry millions of tiny entries.
            if (zipEntryCount(tmp) > RpBackupFile.MAX_ENTRIES) {
                throw RpBackupException(RpBackupException.Kind.TooManyEntries)
            }
            // Only the open is translated: a ZipException from inside the import, after
            // lorebooks and photos have landed, is a failed import, not a bad file.
            val zip = try {
                java.util.zip.ZipFile(tmp)
            } catch (e: java.util.zip.ZipException) {
                throw RpBackupException(RpBackupException.Kind.BadFormat)
            }
            return zip.use { block(it) }
        } finally {
            tmp.delete()
        }
    }

    /**
     * Total entries from the end-of-central-directory record, which is O(1) to read. The
     * ZIP64 sentinel (and a missing record) falls back to a streaming count that stops
     * past the cap without reading entry bodies.
     */
    private fun zipEntryCount(file: File): Int {
        val len = file.length()
        if (len >= 22) {
            val tailSize = minOf(len, 65_557L).toInt()
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(len - tailSize)
                val tail = ByteArray(tailSize)
                raf.readFully(tail)
                for (i in tail.size - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                        tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                    ) {
                        val commentLen = (tail[i + 20].toInt() and 0xFF) or
                            ((tail[i + 21].toInt() and 0xFF) shl 8)
                        if (commentLen != tail.size - (i + 22)) continue
                        val total = (tail[i + 10].toInt() and 0xFF) or
                            ((tail[i + 11].toInt() and 0xFF) shl 8)
                        if (total != 0xFFFF) return total
                        break
                    }
                }
            }
        }
        return try {
            java.util.zip.ZipInputStream(file.inputStream()).use { zis ->
                var count = 0
                while (zis.nextEntry != null) {
                    count++
                    if (count > RpBackupFile.MAX_ENTRIES) return count
                }
                count
            }
        } catch (e: java.util.zip.ZipException) {
            throw RpBackupException(RpBackupException.Kind.BadFormat)
        }
    }

    suspend fun searchSessions(query: String, mode: ChatMode = ChatMode.ASK): List<ChatSession> {
        return repository.searchSessions(query, mode)
    }

    suspend fun lastMessagePrefixes(sessionIds: List<Long>): List<ChatMessage> =
        repository.lastMessagePrefixes(sessionIds)

    suspend fun searchWindows(sessionIds: List<Long>, query: String): List<MessageWindow> =
        repository.searchWindows(sessionIds, query)
}
