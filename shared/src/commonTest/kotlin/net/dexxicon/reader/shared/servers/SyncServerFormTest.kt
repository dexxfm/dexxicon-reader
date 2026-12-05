package net.dexxicon.reader.shared.servers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.SyncServer
import net.dexxicon.reader.shared.settings.syncsWithLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #542 — Add / Edit sync server, and how a library's reading sync is worded. */
class SyncServerFormTest {

    private val tried = mutableListOf<String>()
    private val stored = mutableListOf<Pair<SyncServer, String?>>()
    private val saved = SyncServer("s1", "Home sync", "https://sync.example.org", "reader", 5L)

    private fun TestScope.form(editingId: String? = null, answersAt: Set<String> = emptySet()) = SyncServerFormState(
        editingId = editingId,
        scope = this,
        load = { id -> saved.takeIf { it.id == id } },
        savedPassword = { "saved-pw" },
        signIn = { url, _, _ -> tried += url; url in answersAt },
        store = { s, pw -> stored += s to pw; s.copy(id = s.id.ifBlank { "new" }) },
    )

    @Test
    fun aNewSyncServerSavesOnlyAfterATestPasses() = runTest {
        val f = form(answersAt = setOf("http://sync.example.org"))
        f.onUrlChange("sync.example.org/")
        f.onUsernameChange("reader")
        f.onPasswordChange("pw")
        assertFalse(f.canSave)
        f.test()
        advanceUntilIdle()
        // HTTPS first, then HTTP; the one that answered is kept.
        assertEquals(listOf("https://sync.example.org", "http://sync.example.org"), tried)
        assertEquals(SyncTest.Passed("http://sync.example.org"), f.testState)
        assertTrue(f.canSave)

        var result: SyncServer? = null
        f.save { result = it }
        advanceUntilIdle()
        val (server, pw) = stored.single()
        assertEquals("KOReader sync", server.displayName)
        assertEquals("http://sync.example.org", server.url)
        assertEquals("pw", pw)
        assertEquals("new", result?.id)
    }

    @Test
    fun aFailedTestSaysWhyAndEditingAFieldClearsIt() = runTest {
        val f = form()
        f.onUrlChange("https://sync.example.org")
        f.onUsernameChange("reader")
        f.onPasswordChange("bad")
        f.test()
        advanceUntilIdle()
        assertEquals(SyncTest.Failed(SyncServerFormState.TEST_FAILED), f.testState)
        assertEquals(listOf("https://sync.example.org"), tried)
        f.onPasswordChange("good")
        assertEquals(SyncTest.Idle, f.testState)
    }

    @Test
    fun renamingASavedSyncServerNeedsNoTestButANewPasswordDoes() = runTest {
        val f = form(editingId = "s1", answersAt = setOf("https://sync.example.org"))
        advanceUntilIdle()
        f.onNameChange("Sync at home")
        assertTrue(f.canSave)
        f.onPasswordChange("new-pw")
        assertFalse(f.canSave)
        f.onPasswordChange("")
        // Testing a saved one with the password left blank uses the saved password.
        f.test()
        advanceUntilIdle()
        assertTrue(f.testState is SyncTest.Passed)
        f.save {}
        advanceUntilIdle()
        val (server, pw) = stored.single()
        assertEquals(saved.copy(displayName = "Sync at home"), server)
        assertEquals(null, pw, "a blank password keeps the saved one")
    }

    @Test
    fun syncAddressesToTry() {
        assertEquals(listOf("https://h.example/k", "http://h.example/k"), syncUrlCandidates(" h.example/k/ "))
        assertEquals(listOf("http://h.example"), syncUrlCandidates("http://h.example"))
    }

    @Test
    fun aLibrarysReadingSyncIsWordedByWhatItHas() {
        assertEquals("Reading sync: built in", readingSyncLine(ownSync = true, syncName = null))
        assertEquals("Reading sync: built in · also Home sync", readingSyncLine(ownSync = true, syncName = "Home sync"))
        assertEquals("Reading sync: Home sync", readingSyncLine(ownSync = false, syncName = "Home sync"))
        assertEquals("Reading sync: none", readingSyncLine(ownSync = false, syncName = null))

        assertEquals("Built in · also Home sync", readingSyncSummary(true, saved))
        assertEquals("Home sync · sync.example.org", readingSyncSummary(false, saved))
        assertEquals("None", readingSyncSummary(false, null))

        assertEquals("Syncs with the library · also Home sync", syncsWithLine(true, "Home sync"))
        assertEquals("Reading position stays on this device", syncsWithLine(false, null))
    }

    @Test
    fun aSyncServerSaysWhichLibrariesUseIt() {
        val libs = listOf(
            Server(id = "a", displayName = "Calibre-Web", baseUrl = "x", syncServerId = "s1"),
            Server(id = "b", displayName = "Komga", baseUrl = "y"),
            Server(id = "c", displayName = "Gutenberg", baseUrl = "z", syncServerId = "s1"),
        )
        assertEquals("Used by Calibre-Web, Gutenberg", usedByLine(saved, libs))
        assertEquals("Not used by a library yet", usedByLine(saved.copy(id = "other"), libs))
    }
}
