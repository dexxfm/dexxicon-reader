package net.dexxicon.reader.core.common.profile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** issue #937 — each profile's files and keys stay apart, and the first profile's stay where they were. */
class ProfileSpaceTest {

    @Test
    fun theFirstProfileKeepsTheAppsOwnPlaces() {
        assertEquals("", ProfileSpace.folder(ProfileSpace.FIRST))
        assertEquals("books.example.org", ProfileSpace.key("books.example.org", ProfileSpace.FIRST))
    }

    @Test
    fun anotherProfileHasItsOwnFolderAndKeys() {
        assertEquals("profiles/ab12/", ProfileSpace.folder("ab12"))
        val key = ProfileSpace.key("books.example.org", "ab12")
        assertTrue(ProfileSpace.owns(key, "ab12"))
        assertEquals("books.example.org", ProfileSpace.plain(key, "ab12"))
    }

    @Test
    fun noProfileOwnsAnothersKeys() {
        val key = ProfileSpace.key("books.example.org", "ab12")
        assertFalse(ProfileSpace.owns(key, ProfileSpace.FIRST))
        assertFalse(ProfileSpace.owns(key, "ab1"))
        assertFalse(ProfileSpace.owns("books.example.org", "ab12"))
        assertTrue(ProfileSpace.owns("books.example.org", ProfileSpace.FIRST))
    }
}
