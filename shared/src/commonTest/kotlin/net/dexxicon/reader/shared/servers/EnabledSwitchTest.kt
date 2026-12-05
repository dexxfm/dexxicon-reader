package net.dexxicon.reader.shared.servers

import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Issue #544 — Add/Edit server's Enabled switch. */
class EnabledSwitchTest {

    @Test
    fun switchedOffNeverWaitsForATest() {
        assertFalse(saveNeedsTest(enabled = false, isEditing = false, wasEnabled = null))
        assertFalse(saveNeedsTest(enabled = false, isEditing = true, wasEnabled = true))
    }

    @Test
    fun switchedOnANewServerNeedsAPassingTest() {
        assertTrue(saveNeedsTest(enabled = true, isEditing = false, wasEnabled = null))
    }

    @Test
    fun editingAServerThatsOnDoesntNeedATestAsBefore() {
        assertFalse(saveNeedsTest(enabled = true, isEditing = true, wasEnabled = true))
    }

    @Test
    fun turningAServerOnFromTheFormTestsFirstLikeTurnOn() {
        assertTrue(saveNeedsTest(enabled = true, isEditing = true, wasEnabled = false))
    }

    @Test
    fun theNoteSaysWhatTheSwitchDoes() {
        assertEquals("Saved turned off: not browsed or synced until you turn it on. No test needed.", enabledNote(false, false))
        assertEquals("Browsed and synced. Save needs a passing test.", enabledNote(true, true))
        assertEquals("Browsed and synced.", enabledNote(true, false))
    }

    @Test
    fun anUntestedServerStandsInAsItsMenuEntry() {
        assertEquals(ServerType.BOOKORBIT, ServerKind.NATIVE.defaultType)
        assertEquals(ServerType.KOMGA, ServerKind.KOMGA.defaultType)
        assertEquals(ServerType.GENERIC, ServerKind.GUTENBERG.defaultType)
        // Every native family maps back to its own entry, so an untested one edits as itself.
        ServerKind.entries.filterNot { it.isOpds }.forEach { assertEquals(it, ServerKind.forType(it.defaultType)) }
    }

    @Test
    fun theSignInFollowsTheType() {
        assertEquals(AuthMode.BASIC, authModeFor(ServerType.KOMGA, AuthMode.NATIVE))
        assertEquals(AuthMode.DIGEST, authModeFor(ServerType.CALIBRE, AuthMode.NATIVE))
        assertEquals(AuthMode.OIDC, authModeFor(ServerType.BOOKORBIT, AuthMode.OIDC))
        // A "Komga" that turned out to be Kavita stops sending HTTP Basic.
        assertEquals(AuthMode.NATIVE, authModeFor(ServerType.KAVITA, AuthMode.BASIC))
    }

    @Test
    fun theRowSaysWhenItWasTested() {
        assertEquals("Couldn't reach the catalog", testedErrorLine("Couldn't reach the catalog", null))
        assertTrue(testedErrorLine("Couldn't reach the catalog", 1L).startsWith("Couldn't reach the catalog · tested "))
    }

    @Test
    fun anUntestedCatalogKeepsItsExactFeedUrl() {
        assertEquals("https://www.gutenberg.org/ebooks.opds/", untestedUrl("https://www.gutenberg.org/ebooks.opds/", isCatalog = true))
        assertEquals("https://books.example.org/opds/", untestedUrl(" books.example.org/opds/ ", isCatalog = true))
        // A server's address still loses its trailing slash, as before.
        assertEquals("https://home.example.org", untestedUrl("home.example.org/", isCatalog = false))
        assertEquals("http://192.168.1.2:3001", untestedUrl("http://192.168.1.2:3001/", isCatalog = false))
    }
}
