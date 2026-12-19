package io.github.stardomains3.oxproxion

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException

/** The whole roleplay library in one file: lorebooks, characters with their portraits and
 *  wallpapers, personas, and every RP chat with its facts, swipe versions, branches and
 *  scene photos. Exported from Settings so it survives an uninstall (the destination is a
 *  user-chosen folder, never app storage), and imported back through the same merge rules
 *  as the separate character and chat backups it is made of. */
@Serializable
data class RpBackupManifest(
    // No defaults: a manifest that omits either field does not decode, instead of
    // quietly passing as the current format.
    val format: String,
    val version: Int,
    val createdAt: Long = 0L,
    val appVersion: String = "",
    val characters: Int = 0,
    val lorebooks: Int = 0,
    val chats: Int = 0,
    val messages: Int = 0,
    val photos: Int = 0,
    /** The character the roleplay tab was left on, so a restore lands where it left off. */
    val activeCharacterExportKey: String? = null,
)

@Serializable
internal data class RpPersonaPresetsBackup(
    val presets: List<RpPersonaPreset> = emptyList(),
    /** The GradatiON (LLM mode) persona and per-"character" prefs, which have no character row. */
    val llmChoice: RpPersonaChoice? = null,
    val llmMemory: String? = null,
    val llmLayout: String? = null,
    val llmVoiceName: String? = null,
    val llmVoicePitch: Float? = null,
    val llmVoiceRate: Float? = null,
    val llmShowPersona: Boolean? = null,
)

data class RpBackupCounts(
    val characters: Int = 0,
    val lorebooks: Int = 0,
    val chats: Int = 0,
    val messages: Int = 0,
    /** Chat entries that could not be read or written. The rest of the backup still landed. */
    val skippedChats: Int = 0,
)

/** What a picked backup would do, counted before anything is written. */
data class RpBackupScan(
    val manifest: RpBackupManifest,
    val charactersTotal: Int,
    val charactersOverwrite: Int,
    val lorebooksTotal: Int,
    val lorebooksOverwrite: Int,
    val chats: Int,
    /** The backup would replace the LLM-mode persona/memory/layout/voice block. */
    val llmOverwrite: Boolean = false,
)

internal class RpBackupException(val kind: Kind, val limitBytes: Long = 0L) : IOException(kind.name) {
    enum class Kind { BadFormat, TooNew, TooLarge, TooManyEntries }
}

internal class RpBackupFile(
    private val context: Context,
    private val chats: ChatRepository,
    private val rp: RpRepository,
    private val prefs: SharedPreferencesHelper,
) {
    private val app get() = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }

    // -- Export -----------------------------------------------------------------------------

    /**
     * Streams the whole roleplay library into [out] as one ZIP. Callers own [out]; the ZIP
     * is finished and flushed but the underlying stream is left open for BackupIo to close.
     */
    suspend fun writeBackup(out: OutputStream): RpBackupCounts {
        val characters = rp.getAllCharactersOnce()
        val loreExports = RpLoreBackup.exports(rp.getAllLorebooksOnce())
        val sessions = chats.getAllSessionsOnce().filter { it.mode == ChatMode.RP.storageValue }
        val loreNameById = rp.getAllLorebooksOnce().associate { it.id to it.name }
        var photos = 0
        var messages = 0

        val zip = ZipOutputStream(out)
        try {
            zip.putTextEntry(LOREBOOKS_ENTRY) { RpBackupWriter.writeLorebooks(it, loreExports) }

            // Portraits and wallpapers as binary entries, by position in characters.json:
            // the encoding is the existing capped one, without another Base64 layer.
            // Encoded per character and written at once: retaining every encoding until
            // characters.json would hold the whole picture library in memory. Only the
            // JSON field outcome is kept ("removed" vs torn vs carried-as-entry).
            val avatarJson = mutableListOf<String?>()
            val wallpaperJson = mutableListOf<String?>()
            characters.forEachIndexed { index, character ->
                avatarJson += zip.putPictureEntry(
                    "photos/avatars/${index.padded()}.jpg",
                    RpAvatarStorage.encodeAvatarBase64(app, character.id),
                ) { photos++ }
                wallpaperJson += zip.putPictureEntry(
                    "photos/wallpapers/${index.padded()}.jpg",
                    RpWallpaperBackup.encode(
                        BackgroundPhoto.file(app, BackgroundPhoto.slotForCharacter(character.id)),
                    ),
                ) { photos++ }
            }

            val exports = characters.mapIndexed { index, c ->
                val voice = prefs.getRpVoice(c.id)
                RpCharacterExport(
                    name = c.name.trim(),
                    personality = c.personality,
                    style = c.style,
                    greeting = c.greeting,
                    scenario = c.scenario,
                    examplesJson = c.examplesJson,
                    prompt = c.prompt,
                    instruction = c.instruction,
                    exportKey = c.exportKey,
                    // A written binary entry carries the picture, so the field is null.
                    // No entry keeps the encode result: "" (removed) clears on merge,
                    // null (torn) leaves the local picture alone.
                    avatarBase64 = avatarJson[index],
                    photoUri = null,
                    memory = prefs.getRpMemory(c.id),
                    layout = prefs.getRpLayout(c.id),
                    voiceName = voice.name,
                    voicePitch = voice.pitch,
                    voiceRate = voice.rate,
                    lorebookName = prefs.getRpLorebookId(c.id)?.let { loreNameById[it] }
                        ?: prefs.getPendingRpLorebookName(c.id)
                        ?: "",
                    wallpaperBase64 = wallpaperJson[index],
                    personaChoice = prefs.getRpPersonaFor(c.id),
                    showPersona = prefs.isRpShowPersona(c.id),
                )
            }
            zip.putTextEntry(CHARACTERS_ENTRY) { RpBackupWriter.writeCharacters(it, exports) }

            val presets = prefs.getRpPersonaPresets()
            val llmVoice = prefs.getRpVoice(null)
            val personas = RpPersonaPresetsBackup(
                presets = presets,
                llmChoice = prefs.getRpPersonaFor(null),
                llmMemory = prefs.getRpMemory(null),
                llmLayout = prefs.getRpLayout(null),
                llmVoiceName = llmVoice.name,
                llmVoicePitch = llmVoice.pitch,
                llmVoiceRate = llmVoice.rate,
                llmShowPersona = prefs.isRpShowPersona(null),
            )
            zip.putTextEntry(PERSONAS_ENTRY) { it.append(json.encodeToString(personas)) }

            val personaPhotos = (presets.mapNotNull { it.photo } +
                exports.mapNotNull { it.personaChoice?.photo } +
                listOfNotNull(personas.llmChoice?.photo))
                .filter { RP_PERSONA_PHOTO_FILE.matches(it) }
                .distinct()
            for (name in personaPhotos) {
                if (!RpAvatarStorage.hasPersonaPhoto(app, name)) continue
                val file = RpAvatarStorage.personaFile(app, name)
                if (zip.putFileEntry("photos/personas/$name", file, MAX_PHOTO_ENTRY_BYTES)) photos++
            }

            // Scene photos by file name. A message's own picture also rides inside its JSON,
            // but a swipe alternate's picture exists only as a file.
            val sceneNames = sortedSetOf<String>()
            for (session in sessions) {
                sceneNames += chats.scenePhotoNames(session.id)
                sceneNames += ScenePhoto.fileNamesIn(prefs.getRpSwipeJson(session.id).orEmpty())
                sceneNames += ScenePhoto.fileNamesIn(prefs.getChatForkMessagesJson(session.id).orEmpty())
            }
            val sceneDir = ScenePhoto.sceneDir(app)
            for (name in sceneNames) {
                if (zip.putFileEntry("photos/scene/$name", File(sceneDir, name), MAX_PHOTO_ENTRY_BYTES)) {
                    photos++
                }
            }

            sessions.forEachIndexed { index, session ->
                zip.putTextEntry("chats/${index.padded()}.json") { out2 ->
                    val character = session.characterId?.let { rp.getCharacterById(it) }
                    val forkJson = prefs.getChatForkMessagesJson(session.id)
                    val forkIndex = prefs.getChatForkIndex(session.id)
                    val editing = prefs.isChatForkEditing(session.id)
                    ChatBackupWriter.writeSession(
                        out2,
                        // A deleted character's raw id would attach the chat to whoever
                        // holds that id on import, as in the chat backup.
                        if (session.characterId != null && character == null) {
                            session.copy(characterId = null)
                        } else {
                            session
                        },
                        characterExportKey = character?.exportKey,
                        facts = prefs.getRpFacts(session.id).takeIf { it.isNotBlank() },
                        pinned = prefs.isSessionPinned(session.id),
                        forkIndex = forkIndex.takeIf { it >= 0 && !forkJson.isNullOrBlank() },
                        forkAnchor = prefs.getChatForkAnchor(session.id),
                        forkMessages = forkJson?.takeIf { it.isNotBlank() && forkIndex >= 0 },
                        swipeJson = prefs.getRpSwipeJson(session.id)?.takeIf { it.isNotBlank() },
                        draft = ComposerDrafts.text(prefs.getAskComposerDrafts(), session.id)
                            .takeIf { it.isNotBlank() },
                        forkEditing = editing.takeIf { it },
                        forkEditDraft = if (editing) prefs.getChatForkEditDraft(session.id).orEmpty() else null,
                        factsPrev = prefs.getRpFactsPrevious(session.id).takeIf { it.isNotBlank() },
                        factsPaused = prefs.isRpFactsPaused(session.id).takeIf { it },
                        factsRunAt = prefs.getRpFactsRunAt(session.id).takeIf { it > 0 },
                        forkEditCut = if (editing) prefs.getChatForkEditCut(session.id).takeIf { it >= 0 } else null,
                        forkEditFrom = if (editing) prefs.getChatForkEditFrom(session.id).takeIf { it >= 0 } else null,
                    ) { emit ->
                        chats.forEachMessage(session.id) { message ->
                            messages++
                            emit(message)
                        }
                    }
                }
            }

            val activeKey = prefs.getRpActiveCharacterId()
                ?.let { rp.getCharacterById(it) }?.exportKey?.takeIf { it.isNotBlank() }
            val manifest = RpBackupManifest(
                format = FORMAT,
                version = VERSION,
                createdAt = System.currentTimeMillis(),
                appVersion = runCatching {
                    app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                }.getOrDefault(""),
                characters = characters.size,
                lorebooks = loreExports.size,
                chats = sessions.size,
                messages = messages,
                photos = photos,
                activeCharacterExportKey = activeKey,
            )
            zip.putTextEntry(MANIFEST_ENTRY) { it.append(json.encodeToString(manifest)) }
            zip.finish()
        } finally {
            // Closing the ZIP also closes the caller's stream; BackupIo's own close of the
            // cache stream afterwards is a no-op. On failure the cache file is deleted.
            runCatching { zip.close() }
        }
        return RpBackupCounts(
            characters = characters.size,
            lorebooks = loreExports.size,
            chats = sessions.size,
            messages = messages,
        )
    }

    // -- Scan (pre-confirmation counts) ------------------------------------------------------

    suspend fun scan(zip: ZipFile): RpBackupScan {
        checkEntryCount(zip)
        val manifest = readManifest(zip)
        val lorebooks = readLorebooks(zip)
        val characters = readCharacters(zip).filter { it.name.trim().isNotEmpty() }
        val existing = rp.getAllCharactersOnce()
        return RpBackupScan(
            manifest = manifest,
            charactersTotal = RpImportRules.characterFileCount(characters),
            charactersOverwrite = RpImportRules.characterOverwriteCount(
                characters,
                existing.map { it.exportKey }.filter { it.isNotBlank() }.toSet(),
                existing.map { it.name to it.exportKey },
            ),
            lorebooksTotal = RpImportRules.loreFileCount(lorebooks),
            lorebooksOverwrite = RpImportRules.loreOverwriteCount(
                lorebooks,
                rp.getAllLorebooksOnce().map { it.name },
            ),
            chats = chatEntries(zip).size,
            llmOverwrite = llmBlockDiffers(readPersonas(zip)),
        )
    }

    // -- Import ------------------------------------------------------------------------------

    suspend fun importBackup(zip: ZipFile): RpBackupCounts {
        checkEntryCount(zip)
        val manifest = readManifest(zip)

        // Lorebooks first: character pins resolve by name against what is here.
        var loreCount = 0
        val lorebooks = readLorebooks(zip)
        if (lorebooks.isNotEmpty()) {
            loreCount = rp.importLorebooks(lorebooks)
            RpCharacterPrefsBackup.bindPending(prefs, rp.getAllLorebooksOnce())
        }

        val personaBytes = restorePersonaPhotoFiles(zip, alreadyWritten = 0L)
        restoreScenePhotoFiles(zip, alreadyWritten = personaBytes)

        val characterCount = importCharactersBatched(zip)

        applyPersonasBackup(zip)

        var chatCount = 0
        var skipped = 0
        var messageTotal = 0
        for (entry in chatEntries(zip)) {
            // One bad or oversized chat entry skips that chat; the rest of the backup
            // still lands. (The exporter has no per-chat ceiling, so a photo-heavy chat
            // over the entry cap is a skip with a count, never a lost import.)
            val exported = try {
                decodeEntry<ExportedChatSession>(zip, entry, MAX_JSON_ENTRY_BYTES)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("RpBackupFile", "Skipped an unreadable chat entry in the backup", e)
                skipped++
                continue
            }
            if (exported.messages.size > MAX_MESSAGES_PER_CHAT) {
                skipped++
                continue
            }
            try {
                importChat(exported)
                chatCount++
                messageTotal += exported.messages.size
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("RpBackupFile", "Skipped a chat entry in the backup", e)
                skipped++
            }
        }

        manifest.activeCharacterExportKey?.takeIf { it.isNotBlank() }
            ?.let { rp.getCharacterByExportKey(it)?.id }
            ?.let { prefs.saveRpActiveCharacterId(it) }

        return RpBackupCounts(
            characters = characterCount,
            lorebooks = loreCount,
            chats = chatCount,
            messages = messageTotal,
            skippedChats = skipped,
        )
    }

    /**
     * Characters through the hub's merge and crash-safe side log, in batches bounded by
     * cumulative picture bytes. Folding every portrait and wallpaper into one retained
     * Base64 list (then re-encoding it all into the side log) held hundreds of MB for a
     * hundred characters and OOMs mid-transaction; a batch folds, imports, resumes and
     * frees its pictures before the next. No greeting sync: there is no open chat on
     * screen in Settings, and the next open reloads it. The deleted-character tombstone
     * remap rides inside the side-log resume.
     */
    private suspend fun importCharactersBatched(zip: ZipFile): Int {
        val all = readCharacters(zip)
        if (all.isEmpty()) return 0
        var carried = CharacterImportSideLog.read(CharacterImportSideLog.file(app)).orEmpty()
        // Only ids are kept: an ImportedCharacter carries its folded Base64 pictures, and
        // retaining them all is exactly the memory the batches exist to bound.
        val importedIds = mutableSetOf<Long>()
        var batch = mutableListOf<RpCharacterExport>()
        var batchBytes = 0L

        suspend fun flush() {
            if (batch.isEmpty()) return
            val rows = rp.importCharacters(batch) { imported ->
                val fresh = CharacterImportSideLog.notesFor(imported, batch)
                val freshIds = fresh.map { it.id }.toSet()
                CharacterImportSideLog.write(
                    CharacterImportSideLog.file(app),
                    carried.filter { it.id !in freshIds } + fresh,
                )
            }
            rows.mapTo(importedIds) { it.id }
            if (!CharacterImportSideLog.resume(app, AppDatabase.getDatabase(app))) {
                Log.e("RpBackupFile", "Imported character notes could not be saved; will retry next launch")
            }
            carried = CharacterImportSideLog.read(CharacterImportSideLog.file(app)).orEmpty()
            batch = mutableListOf()
            batchBytes = 0L
        }

        for ((index, exported) in all.withIndex()) {
            if (exported.name.trim().isEmpty()) continue
            val (folded, bytes) = foldCharacterPhotos(zip, index, exported)
            if (batch.isNotEmpty() && batchBytes + bytes > MAX_BATCH_PHOTO_BYTES) flush()
            batch += folded
            batchBytes += bytes
        }
        flush()
        return importedIds.size
    }

    /** One character with its binary picture entries folded back into the Base64 fields the
     *  existing import machinery stores, plus the decoded picture bytes it now carries.
     *  An inline Base64 picture in a crafted characters.json is held to the same caps as
     *  a binary entry, by encoded length, without decoding it first. */
    private fun foldCharacterPhotos(
        zip: ZipFile,
        index: Int,
        exported: RpCharacterExport,
    ): Pair<RpCharacterExport, Long> {
        var bytes = 0L
        val avatarBytes = zip.readPhotoEntry("photos/avatars/${index.padded()}.jpg")
        if (avatarBytes != null) bytes += avatarBytes.size
        val wallpaperBytes = zip.readPhotoEntry("photos/wallpapers/${index.padded()}.jpg")
        if (wallpaperBytes != null) bytes += wallpaperBytes.size
        val avatarInline = exported.avatarBase64?.takeIf { inlinePictureOk(it, RpAvatarStorage.EXPORT_MAX_BYTES) }
        val wallpaperInline = exported.wallpaperBase64?.takeIf { inlinePictureOk(it, RpWallpaperBackup.MAX_BYTES) }
        if (avatarBytes == null && avatarInline != null) bytes += avatarInline.length * 3L / 4
        if (wallpaperBytes == null && wallpaperInline != null) bytes += wallpaperInline.length * 3L / 4
        return exported.copy(
            avatarBase64 = avatarBytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: avatarInline,
            wallpaperBase64 = wallpaperBytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: wallpaperInline,
        ) to bytes
    }

    private fun inlinePictureOk(encoded: String, maxDecodedBytes: Int): Boolean =
        encoded.length.toLong() <= maxDecodedBytes * 4L / 3 + 16

    private fun readPersonas(zip: ZipFile): RpPersonaPresetsBackup? {
        val entry = zip.getEntry(PERSONAS_ENTRY) ?: return null
        return runCatching {
            json.decodeFromString<RpPersonaPresetsBackup>(
                ImportBounds.decode(readEntryBytes(zip, entry, MAX_JSON_ENTRY_BYTES)),
            )
        }.getOrNull()
    }

    /** Whether the backup's LLM-mode block would replace what is here now (so the import
     *  confirmation must mention it, even when no character or lorebook is overwritten). */
    private fun llmBlockDiffers(backup: RpPersonaPresetsBackup?): Boolean {
        if (backup == null) return false
        backup.llmChoice?.let { choice ->
            val safe = choice.copy(
                name = choice.name.take(200),
                description = choice.description.take(RpPromptEngine.MEMORY_MAX_CHARS),
                photo = choice.photo?.takeIf { RP_PERSONA_PHOTO_FILE.matches(it) },
            )
            if (safe != prefs.getRpPersonaFor(null)) return true
        }
        backup.llmMemory?.let { memory ->
            if (memory.trim().take(RpPromptEngine.MEMORY_MAX_CHARS) != prefs.getRpMemory(null)) return true
        }
        backup.llmLayout?.takeIf { it in RP_LAYOUTS }?.let { layout ->
            if (layout != prefs.getRpLayout(null)) return true
        }
        llmVoice(backup)?.let { voice ->
            if (voice != prefs.getRpVoice(null)) return true
        }
        backup.llmShowPersona?.let { show ->
            if (show != prefs.isRpShowPersona(null)) return true
        }
        return false
    }

    private fun llmVoice(backup: RpPersonaPresetsBackup): SharedPreferencesHelper.RpVoice? {
        if (backup.llmVoicePitch == null && backup.llmVoiceRate == null) return null
        val current = prefs.getRpVoice(null)
        return SharedPreferencesHelper.RpVoice(
            name = backup.llmVoiceName?.takeIf { it.isNotBlank() },
            pitch = backup.llmVoicePitch?.takeIf { it.isFinite() && it in 0.25f..4f } ?: current.pitch,
            rate = backup.llmVoiceRate?.takeIf { it.isFinite() && it in 0.25f..4f } ?: current.rate,
        )
    }

    /** Presets and the LLM block in one commit, so a kill cannot leave half of it applied
     *  with no next-launch retry (re-importing to retry would duplicate every chat). */
    private fun applyPersonasBackup(zip: ZipFile) {
        val backup = readPersonas(zip) ?: return
        val saved = prefs.applyRpBackupLlmBlock(
            incomingPresets = backup.presets.takeIf { it.isNotEmpty() },
            choice = backup.llmChoice,
            memory = backup.llmMemory,
            layout = backup.llmLayout?.takeIf { it in RP_LAYOUTS },
            voice = llmVoice(backup),
            showPersona = backup.llmShowPersona,
        )
        if (!saved) Log.e("RpBackupFile", "Imported personas could not be saved; re-import to retry")
    }

    private suspend fun importChat(exported: ExportedChatSession) {
        // The export key only. A raw Room id from another phone would attach the chat to
        // whoever holds that id here; a keyless chat in this format is an orphan by design.
        val characterId = exported.characterExportKey?.takeIf { it.isNotBlank() }
            ?.let { rp.getCharacterByExportKey(it)?.id }
        val session = ChatSession(
            title = exported.title,
            modelUsed = exported.modelUsed,
            timestamp = exported.timestamp?.takeIf { it > 0L } ?: System.currentTimeMillis(),
            // This file was made of RP chats; a crafted mode changes nothing above.
            mode = ChatMode.RP.storageValue,
            characterId = characterId,
            isLlm = exported.isLlm && characterId == null,
        )
        val messages = exported.messages.map { exportedMessage ->
            ChatMessage(
                sessionId = 0,
                role = exportedMessage.role.takeIf { it in ROLES } ?: "user",
                content = exportedMessage.content,
            )
        }
        val carried = ChatImportSideLog.read(ChatImportSideLog.file(app)).orEmpty()
        var newId = -1L
        val ids = chats.insertImportedSessions(listOf(session to messages)) { inserted ->
            newId = inserted.single()
            val meta = ImportedChatMeta(
                id = newId,
                facts = exported.facts?.take(RpPromptEngine.MEMORY_MAX_CHARS)?.takeIf { it.isNotBlank() },
                pinned = exported.pinned,
                forkIndex = exported.forkIndex,
                forkAnchor = exported.forkAnchor,
                forkMessages = exported.forkMessages?.takeIf { it.isNotBlank() },
                swipeJson = exported.swipe?.takeIf { it.isNotBlank() },
                title = session.title,
                timestamp = session.timestamp,
                messageCount = messages.size,
                draft = exported.draft?.take(ComposerDrafts.MAX_CHARS)?.takeIf { it.isNotBlank() },
                forkEditing = exported.forkEditing,
                forkEditDraft = exported.forkEditDraft,
                factsPrev = exported.factsPrev,
                factsPaused = exported.factsPaused,
                factsRunAt = exported.factsRunAt,
                forkEditCut = exported.forkEditCut,
                forkEditFrom = exported.forkEditFrom,
            )
            ChatImportSideLog.write(
                ChatImportSideLog.file(app),
                carried.filter { it.id != newId } + meta,
            )
        }
        val id = ids.single()
        check(id == newId)
        val pending = ChatImportSideLog.read(ChatImportSideLog.file(app)).orEmpty()
        val ok = pending.filter { entry ->
            ChatImportSideLog.matches(
                entry,
                chats.getSessionById(entry.id),
                chats.messageCount(entry.id),
            )
        }.map { it.id }.toSet()
        if (!ChatImportSideLog.resume(app) { it.id in ok }) {
            Log.e("RpBackupFile", "Imported chat notes could not be saved; will retry next launch")
        }
    }

    // -- Photo files ---------------------------------------------------------------------------

    /** Bytes actually written. The aggregate cap is enforced while writing, not after:
     *  a post-hoc check would let a crafted ZIP fill the disk first. */
    private fun restorePersonaPhotoFiles(zip: ZipFile, alreadyWritten: Long): Long {
        var written = 0L
        for (entry in zip.entries().toList()) {
            val name = entry.name.removePrefix("photos/personas/")
            if (entry.name == name || !RP_PERSONA_PHOTO_FILE.matches(name)) continue
            val dest = RpAvatarStorage.personaFile(app, name)
            if (ScenePhoto.completeJpeg(dest)) continue
            val bytes = runCatching { readEntryBytes(zip, entry, MAX_PHOTO_ENTRY_BYTES) }.getOrNull()
                ?: continue
            if (ScenePhoto.completeJpeg(bytes)) {
                runCatching { ScenePhoto.writeAtomically(dest, bytes) }
                written += bytes.size
                if (alreadyWritten + written > MAX_ZIP_BYTES) {
                    throw RpBackupException(RpBackupException.Kind.TooLarge, MAX_ZIP_BYTES)
                }
            }
        }
        return written
    }

    private fun restoreScenePhotoFiles(zip: ZipFile, alreadyWritten: Long): Long {
        var written = 0L
        val dir = ScenePhoto.sceneDir(app)
        for (entry in zip.entries().toList()) {
            val name = entry.name.removePrefix("photos/scene/")
            if (entry.name == name || !ScenePhoto.isSceneFileName(name)) continue
            val dest = File(dir, name)
            ScenePhoto.recover(dest)
            if (ScenePhoto.completeJpeg(dest)) continue
            val bytes = runCatching { readEntryBytes(zip, entry, MAX_PHOTO_ENTRY_BYTES) }.getOrNull()
                ?: continue
            if (ScenePhoto.completeJpeg(bytes)) {
                runCatching { ScenePhoto.writeAtomically(dest, bytes) }
                written += bytes.size
                if (alreadyWritten + written > MAX_ZIP_BYTES) {
                    throw RpBackupException(RpBackupException.Kind.TooLarge, MAX_ZIP_BYTES)
                }
            }
        }
        return written
    }

    // -- Entry reading --------------------------------------------------------------------------

    private fun readManifest(zip: ZipFile): RpBackupManifest {
        val entry = zip.getEntry(MANIFEST_ENTRY)
            ?: throw RpBackupException(RpBackupException.Kind.BadFormat)
        val manifest = runCatching {
            json.decodeFromString<RpBackupManifest>(
                ImportBounds.decode(readEntryBytes(zip, entry, MAX_MANIFEST_BYTES)),
            )
        }.getOrElse { throw RpBackupException(RpBackupException.Kind.BadFormat) }
        if (manifest.format != FORMAT || manifest.version < 1) {
            throw RpBackupException(RpBackupException.Kind.BadFormat)
        }
        if (manifest.version > VERSION) throw RpBackupException(RpBackupException.Kind.TooNew)
        return manifest
    }

    private fun readLorebooks(zip: ZipFile): List<RpLorebookExport> {
        val entry = zip.getEntry(LOREBOOKS_ENTRY) ?: return emptyList()
        val bytes = try {
            readEntryBytes(zip, entry, MAX_JSON_ENTRY_BYTES)
        } catch (e: ImportBounds.TooLarge) {
            throw RpBackupException(RpBackupException.Kind.TooLarge, e.limitBytes.toLong())
        } catch (e: ZipException) {
            throw RpBackupException(RpBackupException.Kind.BadFormat)
        }
        return runCatching {
            json.decodeFromString<RpLorebookBackup>(ImportBounds.decode(bytes)).lorebooks
        }.getOrElse { throw RpBackupException(RpBackupException.Kind.BadFormat) }
    }

    private fun readCharacters(zip: ZipFile): List<RpCharacterExport> {
        val entry = zip.getEntry(CHARACTERS_ENTRY) ?: return emptyList()
        val bytes = try {
            readEntryBytes(zip, entry, MAX_JSON_ENTRY_BYTES)
        } catch (e: ImportBounds.TooLarge) {
            throw RpBackupException(RpBackupException.Kind.TooLarge, e.limitBytes.toLong())
        } catch (e: ZipException) {
            throw RpBackupException(RpBackupException.Kind.BadFormat)
        }
        return runCatching {
            json.decodeFromString<RpCharacterBackup>(ImportBounds.decode(bytes)).characters
        }.getOrElse { throw RpBackupException(RpBackupException.Kind.BadFormat) }
    }

    private inline fun <reified T> decodeEntry(zip: ZipFile, entry: ZipEntry, maxBytes: Int): T {
        val bytes = try {
            readEntryBytes(zip, entry, maxBytes)
        } catch (e: ImportBounds.TooLarge) {
            throw RpBackupException(RpBackupException.Kind.TooLarge, e.limitBytes.toLong())
        }
        return runCatching {
            json.decodeFromString<T>(ImportBounds.decode(bytes))
        }.getOrElse { throw RpBackupException(RpBackupException.Kind.BadFormat) }
    }

    private fun readEntryBytes(zip: ZipFile, entry: ZipEntry, maxBytes: Int): ByteArray =
        zip.getInputStream(entry).use { ImportBounds.readBytes(it, maxBytes) }

    private fun ZipFile.readPhotoEntry(name: String): ByteArray? {
        val entry = getEntry(name) ?: return null
        return runCatching { readEntryBytes(this, entry, MAX_PHOTO_ENTRY_BYTES) }.getOrNull()
    }

    private fun checkEntryCount(zip: ZipFile) {
        if (zip.size() > MAX_ENTRIES) {
            throw RpBackupException(RpBackupException.Kind.TooManyEntries)
        }
    }

    private fun chatEntries(zip: ZipFile): List<ZipEntry> =
        zip.entries().toList()
            .filter { CHAT_ENTRY.matches(it.name) }
            .sortedBy { it.name }

    private fun Int.padded(): String = toString().padStart(4, '0')

    companion object {
        const val FORMAT = "gradation-rp-backup"
        const val VERSION = 1

        const val MANIFEST_ENTRY = "manifest.json"
        const val LOREBOOKS_ENTRY = "lorebooks.json"
        const val CHARACTERS_ENTRY = "characters.json"
        const val PERSONAS_ENTRY = "personas.json"

        /** Per-entry caps on import. A chat entry holds one chat's stored JSON, photos
         *  included as data URLs, so it gets more than a text backup ever did. */
        const val MAX_MANIFEST_BYTES = 1024 * 1024
        const val MAX_JSON_ENTRY_BYTES = 64 * 1024 * 1024
        const val MAX_PHOTO_ENTRY_BYTES = 4 * 1024 * 1024
        const val MAX_ENTRIES = 100_000
        const val MAX_MESSAGES_PER_CHAT = 50_000

        /** The picked file itself, before it is copied to a temp file for random access. */
        const val MAX_ZIP_BYTES = 1_000_000_000L

        /** Decoded portrait/wallpaper bytes folded into one character-import batch. */
        const val MAX_BATCH_PHOTO_BYTES = 8 * 1024 * 1024L

        private val CHAT_ENTRY = Regex("^chats/\\d{4,}\\.json$")
        private val ROLES = setOf("user", "assistant", "system")
        private val RP_LAYOUTS = setOf(
            SharedPreferencesHelper.RP_LAYOUT_CLASSIC,
            SharedPreferencesHelper.RP_LAYOUT_BUBBLES,
            SharedPreferencesHelper.RP_LAYOUT_BOOK,
        )
    }
}

/** Writes one entry from a file, streamed. False when the file is missing, torn, or over
 *  [maxBytes]: the backup carries on without it, as the picture encoders already do. */
private fun ZipOutputStream.putFileEntry(name: String, file: File, maxBytes: Int): Boolean {
    ScenePhoto.recover(file)
    if (!file.isFile || file.length() == 0L || file.length() > maxBytes) return false
    if (!ScenePhoto.completeJpeg(file)) return false
    putNextEntry(ZipEntry(name))
    file.inputStream().buffered().use { it.copyTo(this) }
    closeEntry()
    return true
}

/**
 * Writes one encoded picture as a binary entry and returns the JSON field for it: null
 * when the entry carries the picture (or the picture is torn and leaves the local copy
 * alone), "" when there was no picture to carry (removed, which merge-import clears).
 */
private fun ZipOutputStream.putPictureEntry(
    name: String,
    encoded: String?,
    onWritten: () -> Unit,
): String? {
    if (encoded.isNullOrEmpty()) return encoded
    val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
    if (bytes == null || bytes.isEmpty()) return null
    putBytesEntry(name, bytes)
    onWritten()
    return null
}

private fun ZipOutputStream.putBytesEntry(name: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(name))
    write(bytes)
    closeEntry()
}

/** Writes one JSON entry. The writer is flushed, never closed: closing it would close the ZIP. */
private suspend fun ZipOutputStream.putTextEntry(name: String, write: suspend (Appendable) -> Unit) {
    putNextEntry(ZipEntry(name))
    val writer = OutputStreamWriter(this, Charsets.UTF_8).buffered()
    write(writer)
    writer.flush()
    closeEntry()
}
