package net.dexxicon.reader.core.data.hardcover

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.common.DexxiconError
import org.junit.Test

/** issue #600 — Sync now names the server that couldn't be read instead of blaming the site. */
class SyncRunTextTest {

    @Test
    fun anOfflineServersBooksAreNotCheckedRatherThanFailed() {
        val run = HardcoverSyncRun.Finished(
            sent = 0, notFound = 0, failed = 0,
            servers = listOf(SyncServerTrouble("Tidebank", 4, SyncServerProblem.NOT_ANSWERING)),
        )
        assertThat(SyncRunText.summary(run, books = false)).isEqualTo("0 sent, 4 not checked.")
        assertThat(SyncRunText.serverLines(run))
            .containsExactly("Tidebank isn't answering, so its 4 books weren't checked. Sync again once it's back.")
    }

    @Test
    fun eachServerGetsItsOwnLine() {
        val run = HardcoverSyncRun.Finished(
            sent = 1, notFound = 2, failed = 1,
            servers = listOf(
                SyncServerTrouble("Tidebank", 1, SyncServerProblem.NOT_ANSWERING),
                SyncServerTrouble("Kestrel", 2, SyncServerProblem.SIGNED_OUT),
                SyncServerTrouble("Saltmarsh", 3, SyncServerProblem.UNREADABLE),
            ),
        )
        assertThat(SyncRunText.summary(run, books = true)).isEqualTo("1 book sent, 2 not found, 6 not checked, 1 couldn't be sent.")
        assertThat(SyncRunText.serverLines(run)).containsExactly(
            "Tidebank isn't answering, so its 1 book wasn't checked. Sync again once it's back.",
            "Kestrel needs you to sign in again, so its 2 books weren't checked.",
            "Saltmarsh couldn't be read, so its 3 books weren't checked. Sync again later.",
        ).inOrder()
    }

    @Test
    fun aRunWithNoServerTroubleReadsAsBefore() {
        val run = HardcoverSyncRun.Finished(sent = 3, notFound = 0, failed = 2, stopped = true)
        assertThat(SyncRunText.summary(run, books = true)).isEqualTo("3 books sent, 2 couldn't be sent. Sync stopped early.")
        assertThat(SyncRunText.serverLines(run)).isEmpty()
    }

    @Test
    fun aServerErrorSaysWhatKindOfTroubleItIs() {
        assertThat(SyncRunText.problemOf(DexxiconError.Network("down"))).isEqualTo(SyncServerProblem.NOT_ANSWERING)
        assertThat(SyncRunText.problemOf(DexxiconError.Unauthorized("401"))).isEqualTo(SyncServerProblem.SIGNED_OUT)
        assertThat(SyncRunText.problemOf(DexxiconError.Parse("bad"))).isEqualTo(SyncServerProblem.UNREADABLE)
        // A book that's gone from the server is just skipped.
        assertThat(SyncRunText.problemOf(DexxiconError.NotFound("gone"))).isNull()
    }

    @Test
    fun booksFromOneServerAddUp() {
        val into = linkedMapOf<String, SyncServerTrouble>()
        repeat(3) { SyncRunText.count(into, "s1", "Tidebank", SyncServerProblem.NOT_ANSWERING) }
        SyncRunText.count(into, "s2", "Kestrel", SyncServerProblem.SIGNED_OUT)
        assertThat(into.values.toList()).containsExactly(
            SyncServerTrouble("Tidebank", 3, SyncServerProblem.NOT_ANSWERING),
            SyncServerTrouble("Kestrel", 1, SyncServerProblem.SIGNED_OUT),
        ).inOrder()
    }
}
