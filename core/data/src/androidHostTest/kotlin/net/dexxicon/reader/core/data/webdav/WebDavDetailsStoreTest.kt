package net.dexxicon.reader.core.data.webdav

import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.serverapi.webdav.FileBookInfo
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #616 — book details are read once and kept on the device, covers included. */
class WebDavDetailsStoreTest {

    private val cover = byteArrayOf(1, 2, 3, 4)
    private val details = BookFileDetails(FileBookInfo(title = "Café Stories", authors = listOf("Leo Vance")), cover, "png")

    @Test
    fun keptAcrossRestartsAndOnlyForTheSameVersionOfTheFile() = runTest {
        val dir = Files.createTempDirectory("webdav").toFile()
        val sig = WebDavDetailsStore.signature("\"abc\"", 10, 20)
        WebDavDetailsStore(dir.path).apply {
            put("s1", "Books/Café Stories.epub", sig, details)
            flush("s1")
        }
        val again = WebDavDetailsStore(dir.path)
        val stored = assertNotNull(again.get("s1", "Books/Café Stories.epub", sig))
        assertEquals("Café Stories", stored.title)
        assertNull(again.get("s1", "Books/Café Stories.epub", "changed"), "a changed file is read again")
        assertEquals("abc", sig)
        assertEquals("10-20", WebDavDetailsStore.signature(null, 10, 20))
        dir.deleteRecursively()
    }

    @Test
    fun coversStillShowAfterTheAppFolderMoves() = runTest {
        // iOS gives an updated app a new folder: a cover kept as a whole path would be lost.
        val parent = Files.createTempDirectory("webdav").toFile()
        val before = File(parent, "old/webdav")
        WebDavDetailsStore(before.path).apply {
            put("s1", "a.epub", "e1", details)
            flush("s1")
        }
        val after = File(parent, "new/webdav")
        before.copyRecursively(after)
        before.parentFile.deleteRecursively()

        val store = WebDavDetailsStore(after.path)
        val stored = assertNotNull(store.get("s1", "a.epub", "e1"))
        val file = assertNotNull(store.coverFile("s1", stored))
        assertTrue(file.startsWith(after.path), file)
        assertTrue(File(file).readBytes().contentEquals(cover))
        parent.deleteRecursively()
    }
}
