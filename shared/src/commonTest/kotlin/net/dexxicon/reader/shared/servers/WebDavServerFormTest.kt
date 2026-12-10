package net.dexxicon.reader.shared.servers

import net.dexxicon.reader.core.model.AuthMode
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.SyncServer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** issue #616 — Add server's WebDAV wording and the Turn on check. */
class WebDavServerFormTest {

    @Test
    fun theTypeMapsBothWaysAndSignsInWithBasic() {
        assertEquals(ServerType.WEBDAV, ServerKind.WEBDAV.defaultType)
        assertEquals(ServerKind.WEBDAV, ServerKind.forType(ServerType.WEBDAV))
        assertEquals(AuthMode.BASIC, authModeFor(ServerType.WEBDAV, AuthMode.NATIVE))
        assertEquals("Nextcloud, ownCloud or a network drive", ServerKind.WEBDAV.subtitle)
    }

    @Test
    fun connectedLine() {
        assertEquals("Connection successful. 2 libraries, 532 books.", webDavConnectedLine(2, 532))
        assertEquals("Connection successful. 1 library, 1 book.", webDavConnectedLine(1, 1))
        assertEquals("Connection successful. 3 libraries.", webDavConnectedLine(3, null))
    }

    @Test
    fun librariesAndProgressSummaries() {
        assertEquals("Books, Comics", librariesSummary(listOf("Books", "Media/Comics")))
        assertEquals("All folders", librariesSummary(listOf("")))
        val sync = SyncServer("k", "KOReader", "https://sync.example.org/koreader", "reader")
        assertEquals("Saved on the WebDAV server", webDavProgressSummary(file = true, sync = sync))
        assertEquals("Saved with KOReader sync · sync.example.org", webDavProgressSummary(file = false, sync = sync))
        assertEquals("Saved on this device only", webDavProgressSummary(file = false, sync = null))
    }

    @Test
    fun turnOnListsTheWebDavFolder() = runTest {
        val server = Server("w", "Files", "https://cloud.example.org/dav", type = ServerType.WEBDAV, authMode = AuthMode.BASIC, username = "reader")
        var listed = 0
        val check = ServerCheck(
            probe = { _, _, _ -> error("not probed") },
            loadFeed = { error("not a feed") },
            signedInAs = { null },
            savedPassword = { null },
            listWebDav = { listed++ },
        )
        assertEquals(ServerCheck.Result.Connected(server), check.check(server))
        assertEquals(1, listed)

        val failing = ServerCheck({ _, _, _ -> error("x") }, {}, { null }, { null }, listWebDav = { error("timeout") })
        assertIs<ServerCheck.Result.Failed>(failing.check(server))
    }
}
