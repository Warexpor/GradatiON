package io.github.stardomains3.oxproxion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * The one-file roleplay backup: export a seeded library, wipe database, preferences and
 * files, import, and every piece is back under its new ids.
 * Run: ./gradlew :app:testDebugUnitTest --tests '*RpBackupFileTest*'
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScreenshotApp::class, sdk = [35])
class RpBackupFileTest {

    private lateinit var db: AppDatabase
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = SharedPreferencesHelper(app)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        AppDatabase.setInstanceForTesting(db)
        wipeState()
    }

    @After
    fun tearDown() {
        ChatImportSideLog.clear(ChatImportSideLog.file(app))
        CharacterImportSideLog.clear(CharacterImportSideLog.file(app))
        AppDatabase.setInstanceForTesting(null)
        db.close()
    }

    private fun wipeState() {
        app.getSharedPreferences(SharedPreferencesHelper.MAIN_PREFS, 0).edit().clear().commit()
        for (dir in listOf("rp_avatars", "backgrounds", "scene_photos", "chat_blobs", "rp_persona_avatars")) {
            File(app.filesDir, dir).deleteRecursively()
        }
    }

    private fun writeJpeg(file: File) {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.DKGRAY)
        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            .toByteArray()
        bmp.recycle()
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    private fun backupFile(db: AppDatabase) = RpBackupFile(
        app,
        ChatRepository(db.chatDao()),
        RpRepository(db.rpDao()),
        SharedPreferencesHelper(app),
    )

    private fun zipOf(bytes: ByteArray): ZipFile {
        val tmp = File(app.cacheDir, "rp-backup-test-${System.nanoTime()}.zip")
        tmp.writeBytes(bytes)
        tmp.deleteOnExit()
        return ZipFile(tmp)
    }

    @Test
    fun exportWipeImportRestoresTheLibrary() = runBlocking {
        val loreId = db.rpDao().insertLorebook(
            RpLorebook(name = "Docks", content = "[keys: dock]\nThe tide goes out.", isActive = true),
        )
        val exportKey = "11111111-2222-3333-4444-555555555555"
        val charId = db.rpDao().insertCharacter(
            RpCharacter(exportKey = exportKey, name = "Mira", personality = "Sharp", greeting = "Fine. Show me."),
        )
        prefs.saveRpMemory(charId, "Owes Sam a favor")
        prefs.saveRpLayout(charId, SharedPreferencesHelper.RP_LAYOUT_BUBBLES)
        prefs.saveRpLorebookId(charId, loreId)
        writeJpeg(RpAvatarStorage.avatarFile(app, charId))
        val personaPhoto = "persona_1700000000000.jpg"
        writeJpeg(RpAvatarStorage.personaFile(app, personaPhoto))
        prefs.saveRpPersonaFor(
            charId,
            RpPersonaChoice(name = "Sam", description = "A ferryman", photo = personaPhoto, enabled = true),
        )
        prefs.saveRpPersonaPresets(listOf(RpPersonaPreset("Sam", "Ferryman", personaPhoto)))
        prefs.saveRpActiveCharacterId(charId)

        val sceneName = "${UUID.randomUUID()}.jpg"
        writeJpeg(File(ScenePhoto.sceneDir(app), sceneName))

        val sessionId = db.chatDao().insertSessionAndMessages(
            ChatSession(
                title = "Mira at the docks",
                modelUsed = "local/model",
                mode = ChatMode.RP.storageValue,
                characterId = charId,
            ),
            listOf(
                ChatMessage(sessionId = 0, role = "user", content = "\"I need a boat.\""),
                ChatMessage(sessionId = 0, role = "assistant", content = "\"Fine. Show me.\""),
            ),
        )
        prefs.saveRpFacts(sessionId, "Mira showed Sam the map.")
        prefs.saveRpFacts(sessionId, "Sam hid the map in his coat.")
        prefs.setRpFactsPaused(sessionId, true)
        prefs.saveRpFactsRunAt(sessionId, 7)
        prefs.setSessionPinned(sessionId, true)
        val swipeJson = """{"alts":["Fine. Show me.","She nods once."],"index":0,""" +
            """"pictureUris":["content://io.github.warexpor.gradation.fileprovider/owned/scene_photos/$sceneName"],"earlier":{}}"""
        prefs.saveRpSwipeJson(sessionId, swipeJson)
        prefs.saveChatFork(
            sessionId, forkIndex = 1, anchorIndex = 1,
            messagesJson = """[{"role":"assistant","content":"\"An older reply.\""}]""",
        )
        prefs.setChatForkEditing(sessionId, true, "closer look", cut = 1, from = 0)
        prefs.saveAskComposerDrafts(
            ComposerDrafts.remember(prefs.getAskComposerDrafts(), sessionId, "unsent dock line"),
        )

        val exported = ByteArrayOutputStream()
        val counts = backupFile(db).writeBackup(exported)
        assertEquals(1, counts.characters)
        assertEquals(1, counts.lorebooks)
        assertEquals(1, counts.chats)
        assertEquals(2, counts.messages)

        // A fresh install: new database, cleared preferences, no files.
        val fresh = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        AppDatabase.setInstanceForTesting(fresh)
        wipeState()
        try {
            val restored = backupFile(fresh).importBackup(zipOf(exported.toByteArray()))
            assertEquals(1, restored.characters)
            assertEquals(1, restored.lorebooks)
            assertEquals(1, restored.chats)
            assertEquals(0, restored.skippedChats)

            val character = fresh.rpDao().getCharacterByExportKey(exportKey)
            assertNotNull(character)
            val newCharId = character!!.id
            assertEquals("Mira", character.name)
            assertEquals("Owes Sam a favor", prefs.getRpMemory(newCharId))
            assertEquals(SharedPreferencesHelper.RP_LAYOUT_BUBBLES, prefs.getRpLayout(newCharId))
            val pinnedBook = prefs.getRpLorebookId(newCharId)?.let { fresh.rpDao().getLorebookById(it) }
            assertEquals("Docks", pinnedBook?.name)
            assertTrue("portrait restored", RpAvatarStorage.hasAvatar(app, newCharId))
            val persona = prefs.getRpPersonaFor(newCharId)
            assertEquals("Sam", persona?.name)
            assertEquals(personaPhoto, persona?.photo)
            assertTrue(
                "persona portrait restored",
                ScenePhoto.completeJpeg(RpAvatarStorage.personaFile(app, personaPhoto)),
            )
            assertEquals(listOf("Sam"), prefs.getRpPersonaPresets().map { it.name })
            assertEquals(newCharId, prefs.getRpActiveCharacterId())

            val sessions = fresh.chatDao().getAllSessionsOnce()
            assertEquals(1, sessions.size)
            val session = sessions.single()
            assertEquals(newCharId, session.characterId)
            assertEquals("Mira at the docks", session.title)
            assertEquals(2, fresh.chatDao().countMessages(session.id))
            assertEquals("Sam hid the map in his coat.", prefs.getRpFacts(session.id))
            assertEquals("Mira showed Sam the map.", prefs.getRpFactsPrevious(session.id))
            assertTrue(prefs.isRpFactsPaused(session.id))
            assertEquals(7, prefs.getRpFactsRunAt(session.id))
            assertTrue(prefs.isSessionPinned(session.id))
            assertEquals(swipeJson, prefs.getRpSwipeJson(session.id))
            assertTrue(
                "scene photo restored",
                ScenePhoto.completeJpeg(File(ScenePhoto.sceneDir(app), sceneName)),
            )
            assertEquals(1, prefs.getChatForkIndex(session.id))
            assertTrue(prefs.isChatForkEditing(session.id))
            assertEquals(1, prefs.getChatForkEditCut(session.id))
            assertEquals(0, prefs.getChatForkEditFrom(session.id))
            assertEquals(
                "unsent dock line",
                ComposerDrafts.text(prefs.getAskComposerDrafts(), session.id),
            )
        } finally {
            fresh.close()
        }
    }

    @Test
    fun scanRejectsForeignNewerAndMissingManifests() = runBlocking {
        val file = backupFile(db)

        fun zipWith(entries: Map<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                for ((name, body) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(body.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            return out.toByteArray()
        }

        val foreign = zipOf(zipWith(mapOf("manifest.json" to """{"format":"something-else","version":1}""")))
        try {
            file.scan(foreign)
            fail("foreign manifest accepted")
        } catch (_: RpBackupException) {
            // expected
        }
        foreign.close()

        val newer = zipOf(zipWith(mapOf("manifest.json" to """{"format":"gradation-rp-backup","version":99}""")))
        try {
            file.scan(newer)
            fail("newer manifest accepted")
        } catch (e: RpBackupException) {
            assertEquals(RpBackupException.Kind.TooNew, e.kind)
        }
        newer.close()

        val missing = zipOf(zipWith(mapOf("characters.json" to """{"characters":[]}""")))
        try {
            file.scan(missing)
            fail("manifest-less file accepted")
        } catch (e: RpBackupException) {
            assertEquals(RpBackupException.Kind.BadFormat, e.kind)
        }
        missing.close()
    }

    @Test
    fun traversalPhotoEntriesAreNeverWrittenOutsideTheirFolder() = runBlocking {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"format":"gradation-rp-backup","version":1}""".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("photos/scene/../evil.jpg"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("photos/personas/../../evil2.jpg"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
        val counts = backupFile(db).importBackup(zipOf(out.toByteArray()))
        assertEquals(0, counts.chats)
        assertFalse(File(app.filesDir, "evil.jpg").exists())
        assertFalse(File(app.filesDir.parentFile, "evil2.jpg").exists())
        assertFalse(File(ScenePhoto.sceneDir(app), "evil.jpg").exists())
    }
}
