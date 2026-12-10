package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #670 — Home's "Couldn't update" names only servers still in use. */
class SyncReportTest {
    private val report = SyncReport(
        at = 1L,
        failures = listOf(
            ServerSyncFailure("a", "Library A", SyncFailureReason.OFFLINE),
            ServerSyncFailure("b", "Library B", SyncFailureReason.SIGN_IN_REQUIRED),
        ),
    )

    @Test
    fun `a server removed since the pass is no longer named`() {
        assertThat(report.forServers(setOf("b")).failures.map { it.serverId }).containsExactly("b")
    }

    @Test
    fun `with every server gone, nothing failed`() {
        val none = report.forServers(emptySet())
        assertThat(none.ok).isTrue()
        assertThat(none.at).isEqualTo(1L)
    }

    @Test
    fun `servers still in use keep their failures`() {
        assertThat(report.forServers(setOf("a", "b", "c"))).isEqualTo(report)
    }
}
