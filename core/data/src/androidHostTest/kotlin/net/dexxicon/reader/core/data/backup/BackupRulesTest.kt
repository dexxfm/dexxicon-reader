package net.dexxicon.reader.core.data.backup

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.network.NetworkStatus
import org.junit.Test

/** issue #628 — Merge and Replace, how many backups are kept, and when automatic ones run. */
class BackupRulesTest {
    private fun server(id: String, url: String = "https://$id.example.org", user: String = "reader", type: String = "KAVITA") =
        BackupServer(id, id, url, type, "NATIVE", username = user)

    private fun place(server: String, book: String, percent: Double?, at: Long = 0) =
        BackupProgress(server, book, percent = percent, updatedAt = at)

    // --- Merge -------------------------------------------------------------------------------

    @Test
    fun `merge keeps the further-on place for each book, whichever side it's on`() {
        val local = BackupFile(
            servers = listOf(server("s1")),
            progress = listOf(place("s1", "ahead-here", 0.8), place("s1", "ahead-there", 0.2)),
        )
        val backup = BackupFile(
            servers = listOf(server("s1")),
            progress = listOf(place("s1", "ahead-here", 0.5), place("s1", "ahead-there", 0.6), place("s1", "only-there", 0.1)),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.MERGE)
        assertThat(plan.progressToSave.map { it.bookId to it.percent })
            .containsExactly("ahead-there" to 0.6, "only-there" to 0.1)
        assertThat(plan.clearProgress).isFalse()
    }

    @Test
    fun `merge breaks a tie with the newer place`() {
        val local = BackupFile(progress = listOf(place("s1", "b", 0.5, at = 100)))
        val newer = BackupFile(progress = listOf(place("s1", "b", 0.5, at = 200)))
        val older = BackupFile(progress = listOf(place("s1", "b", 0.5, at = 50)))
        assertThat(BackupRestore.plan(local, newer, RestoreMode.MERGE).progressToSave).hasSize(1)
        assertThat(BackupRestore.plan(local, older, RestoreMode.MERGE).progressToSave).isEmpty()
    }

    @Test
    fun `a book never read here counts as the start`() {
        val local = BackupFile(progress = listOf(place("s1", "b", null, at = 500)))
        val backup = BackupFile(progress = listOf(place("s1", "b", 0.01, at = 1)))
        assertThat(BackupRestore.plan(local, backup, RestoreMode.MERGE).progressToSave).hasSize(1)
    }

    @Test
    fun `merge adds new servers, signed out, and never the same server twice`() {
        val local = BackupFile(servers = listOf(server("here", url = "https://books.example.org/", user = "Reader")))
        val backup = BackupFile(
            servers = listOf(
                server("there", url = "https://books.example.org", user = "reader"),
                server("new"),
            ),
            progress = listOf(place("there", "b1", 0.7)),
            highlights = listOf(BackupHighlight("h1", "there", "b1", "{}")),
            bookmarks = listOf(BackupBookmark("m1", "there", "b1", "{}")),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.MERGE)
        assertThat(plan.serversToSave.map { it.id }).containsExactly("new")
        assertThat(plan.needSignIn.map { it.id }).containsExactly("new")
        assertThat(plan.serverIdsToRemove).isEmpty()
        // The same server added here separately: its places and highlights move onto it.
        assertThat(plan.progressToSave.single().serverId).isEqualTo("here")
        assertThat(plan.highlightsToSave.single().serverId).isEqualTo("here")
        assertThat(plan.bookmarksToSave.single().serverId).isEqualTo("here")
    }

    @Test
    fun `the same address on another kind of server is a different server`() {
        val local = BackupFile(servers = listOf(server("a", url = "https://x.example.org", type = "KOMGA")))
        val backup = BackupFile(servers = listOf(server("b", url = "https://x.example.org", type = "KAVITA")))
        assertThat(BackupRestore.plan(local, backup, RestoreMode.MERGE).serversToSave.map { it.id }).containsExactly("b")
    }

    @Test
    fun `merge adds highlights and keeps the newer edit of one on both sides`() {
        val local = BackupFile(
            highlights = listOf(
                BackupHighlight("same-newer-here", "s", "b", "{}", note = "here", updatedAt = 9),
                BackupHighlight("same-newer-there", "s", "b", "{}", note = "here", updatedAt = 1),
            ),
            bookmarks = listOf(BackupBookmark("m1", "s", "b", "{}")),
        )
        val backup = BackupFile(
            highlights = listOf(
                BackupHighlight("same-newer-here", "s", "b", "{}", note = "there", updatedAt = 5),
                BackupHighlight("same-newer-there", "s", "b", "{}", note = "there", updatedAt = 5),
                BackupHighlight("only-there", "s", "b", "{}"),
            ),
            bookmarks = listOf(BackupBookmark("m1", "s", "b", "{}"), BackupBookmark("m2", "s", "b", "{}")),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.MERGE)
        assertThat(plan.highlightsToSave.map { it.id }).containsExactly("same-newer-there", "only-there")
        assertThat(plan.bookmarksToSave.map { it.id }).containsExactly("m2")
    }

    @Test
    fun `merge adds saved words, moved onto the server that's here, and keeps the newer of one on both sides`() {
        val local = BackupFile(
            servers = listOf(server("here", url = "https://books.example.org")),
            savedWords = listOf(
                BackupSavedWord("here", "b", "lustrous", meaning = "here", createdAt = 9),
                BackupSavedWord("here", "b", "wretch", meaning = "here", createdAt = 1),
            ),
        )
        val backup = BackupFile(
            servers = listOf(server("there", url = "https://books.example.org")),
            savedWords = listOf(
                BackupSavedWord("there", "b", "lustrous", meaning = "there", createdAt = 5),
                BackupSavedWord("there", "b", "wretch", meaning = "there", createdAt = 5),
                BackupSavedWord("there", "b", "delineate"),
                // The same word looked up in another language is another word.
                BackupSavedWord("there", "b", "lustrous", language = "fr"),
            ),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.MERGE)
        assertThat(plan.savedWordsToSave.map { it.word to it.language })
            .containsExactly("wretch" to "", "delineate" to "", "lustrous" to "fr")
        assertThat(plan.savedWordsToSave.map { it.serverId }.distinct()).containsExactly("here")
    }

    @Test
    fun `replace takes saved words with the highlights, or leaves them with a backup without any`() {
        val words = listOf(BackupSavedWord("s", "b", "delineate"))
        val local = BackupFile(servers = listOf(server("s")))
        val full = BackupRestore.plan(local, BackupFile(servers = listOf(server("s")), savedWords = words), RestoreMode.REPLACE)
        assertThat(full.savedWordsToSave).isEqualTo(words)
        assertThat(full.clearAnnotations).isTrue()
        val without = BackupFile(servers = listOf(server("s")), savedWords = words, parts = listOf("SERVERS"))
        assertThat(BackupRestore.plan(local, without, RestoreMode.REPLACE).savedWordsToSave).isEmpty()
    }

    @Test
    fun `merge matches sync servers by address too`() {
        val local = BackupFile(syncServers = listOf(BackupSyncServer("k-here", "KOSync", "https://sync.example.org", "me")))
        val backup = BackupFile(
            syncServers = listOf(BackupSyncServer("k-there", "KOSync", "https://sync.example.org/", "me")),
            servers = listOf(server("new").copy(syncServerId = "k-there")),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.MERGE)
        assertThat(plan.syncServersToSave).isEmpty()
        assertThat(plan.serversToSave.single().syncServerId).isEqualTo("k-here")
    }

    // --- Replace -----------------------------------------------------------------------------

    @Test
    fun `replace makes the device match the backup`() {
        val local = BackupFile(
            servers = listOf(server("kept"), server("only-here")),
            syncServers = listOf(BackupSyncServer("sync-here", "S", "https://s", "")),
            progress = listOf(place("kept", "b", 0.9)),
        )
        val backup = BackupFile(
            servers = listOf(server("kept"), server("new")),
            progress = listOf(place("kept", "b", 0.1)),
            settings = mapOf("app" to emptyList()),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.REPLACE)
        assertThat(plan.clearProgress).isTrue()
        assertThat(plan.clearAnnotations).isTrue()
        assertThat(plan.serverIdsToRemove).containsExactly("only-here")
        assertThat(plan.syncServerIdsToRemove).containsExactly("sync-here")
        assertThat(plan.serversToSave.map { it.id }).containsExactly("kept", "new")
        // Even a place further on here goes: the device matches the backup.
        assertThat(plan.progressToSave.single().percent).isEqualTo(0.1)
        // A server on both sides keeps its saved password; only the new one needs signing in.
        assertThat(plan.needSignIn.map { it.id }).containsExactly("new")
    }

    @Test
    fun `the summary counts what the backup brought`() {
        val backup = BackupFile(
            servers = listOf(server("a"), server("b")),
            progress = listOf(place("a", "1", 0.1), place("a", "2", 0.2), place("b", "3", 0.3)),
            highlights = listOf(BackupHighlight("h", "a", "1", "{}")),
        )
        val plan = BackupRestore.plan(BackupFile(), backup, RestoreMode.MERGE)
        val summary = BackupRestore.summary(plan, backup)
        assertThat(summary).isEqualTo(RestoreSummary(servers = 2, positions = 3, highlights = 1, needSignIn = 2))
        assertThat(BackupText.restored(summary)).isEqualTo("Restored 2 servers, 3 reading positions and 1 highlight.")
    }

    // --- Backups kept ------------------------------------------------------------------------

    private fun backups(vararg at: Long) = at.map { RemoteBackup("id$it", "n$it", it, "Pixel 9", 1) }

    @Test
    fun `the oldest go once there are more than the number kept`() {
        val all = backups(5, 1, 4, 2, 3)
        assertThat(BackupRetention.toDelete(all, 3).map { it.createdAt }).containsExactly(2L, 1L)
        assertThat(BackupRetention.toDelete(all, 5)).isEmpty()
        assertThat(BackupRetention.toDelete(all, 10)).isEmpty()
    }

    @Test
    fun `All keeps every backup`() {
        assertThat(BackupRetention.toDelete(backups(1, 2, 3, 4), 0)).isEmpty()
        assertThat(BackupRetention.CHOICES).containsExactly(3, 5, 10, 0).inOrder()
    }

    // --- When automatic backups run ------------------------------------------------------------

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun `daily is due a day after the last backup, with an hour's slack`() {
        val now = 100 * day
        assertThat(BackupSchedule.isDue("ONEDRIVE", BackupFrequency.DAILY, null, now)).isTrue()
        assertThat(BackupSchedule.isDue("ONEDRIVE", BackupFrequency.DAILY, now - day, now)).isTrue()
        assertThat(BackupSchedule.isDue("ONEDRIVE", BackupFrequency.DAILY, now - day + 30 * 60_000, now)).isTrue()
        assertThat(BackupSchedule.isDue("ONEDRIVE", BackupFrequency.DAILY, now - 12 * 60 * 60_000, now)).isFalse()
    }

    @Test
    fun `weekly waits a week, and off or no place never runs`() {
        val now = 100 * day
        assertThat(BackupSchedule.isDue("ICLOUD", BackupFrequency.WEEKLY, now - 2 * day, now)).isFalse()
        assertThat(BackupSchedule.isDue("ICLOUD", BackupFrequency.WEEKLY, now - 7 * day, now)).isTrue()
        assertThat(BackupSchedule.isDue("ICLOUD", BackupFrequency.OFF, null, now)).isFalse()
        assertThat(BackupSchedule.isDue(null, BackupFrequency.DAILY, null, now)).isFalse()
    }

    @Test
    fun `Wi-Fi only waits for an unmetered network`() {
        assertThat(BackupSchedule.networkAllows(wifiOnly = true, NetworkStatus.UNMETERED)).isTrue()
        assertThat(BackupSchedule.networkAllows(wifiOnly = true, NetworkStatus.AVAILABLE)).isFalse()
        assertThat(BackupSchedule.networkAllows(wifiOnly = false, NetworkStatus.AVAILABLE)).isTrue()
        assertThat(BackupSchedule.networkAllows(wifiOnly = false, NetworkStatus.UNAVAILABLE)).isFalse()
        assertThat(
            BackupSchedule.shouldRun("GOOGLE_DRIVE", BackupFrequency.DAILY, null, wifiOnly = true, NetworkStatus.AVAILABLE, now = day),
        ).isFalse()
        assertThat(
            BackupSchedule.shouldRun("GOOGLE_DRIVE", BackupFrequency.DAILY, null, wifiOnly = true, NetworkStatus.UNMETERED, now = day),
        ).isTrue()
    }

    @Test
    fun `frequency defaults to daily`() {
        assertThat(BackupFrequency.of(null)).isEqualTo(BackupFrequency.DAILY)
        assertThat(BackupFrequency.of("WEEKLY")).isEqualTo(BackupFrequency.WEEKLY)
    }

    // --- Parts left out ------------------------------------------------------------------------

    @Test
    fun `replace leaves alone what the backup left out`() {
        val local = BackupFile(
            servers = listOf(server("a")),
            highlights = listOf(BackupHighlight("h", "a", "b", "{}")),
            progress = listOf(place("a", "b", 0.5)),
        )
        val backup = BackupFile(
            parts = listOf(BackupPart.READING.name),
            progress = listOf(place("a", "b", 0.2)),
        )
        val plan = BackupRestore.plan(local, backup, RestoreMode.REPLACE)
        assertThat(plan.serverIdsToRemove).isEmpty()
        assertThat(plan.needSignIn).isEmpty()
        assertThat(plan.clearProgress).isTrue()
        assertThat(plan.clearAnnotations).isFalse()
        assertThat(plan.settings).isNull()
    }

    @Test
    fun `a backup without the parts field has everything`() {
        assertThat(BackupPart.of(BackupFile().parts)).containsExactlyElementsIn(BackupPart.entries)
    }

    // --- Profiles (issue #937) ---------------------------------------------------------------

    @Test
    fun `a profile's backup says whose it is, and the first profile's is named as it always was`() {
        val first = BackupNames.fileName(1_765_271_520_000, "Pixel 9")
        val kids = BackupNames.fileName(1_765_271_520_000, "Pixel 9 Kids", "1a2b3c4d")
        assertThat(first).isEqualTo("dexxicon-backup-1765271520000-Pixel_9.json")
        assertThat(BackupNames.profileOf(first)).isEmpty()
        assertThat(BackupNames.profileOf(kids)).isEqualTo("1a2b3c4d")
        assertThat(BackupNames.parse(kids)).isEqualTo(1_765_271_520_000 to "Pixel 9 Kids")
    }
}
