package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.Server
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.model.SyncServer
import org.junit.Test

/** issue #542 — pre-1.8.0 per-catalog KOReader accounts become sync servers. */
class LegacyAdoptionTest {

    private var n = 0
    private fun plan(servers: List<Server>, existing: List<SyncServer> = emptyList()) =
        planLegacyAdoption(servers, existing, newId = { "sync-${++n}" }, now = 1_000L)

    private fun catalog(id: String, url: String? = null, user: String? = "reader", syncServerId: String? = null) = Server(
        id = id,
        displayName = id,
        baseUrl = "https://books.example.org/opds",
        type = ServerType.GENERIC,
        koSyncUrl = url,
        koSyncUsername = user,
        syncServerId = syncServerId,
    )

    @Test
    fun `an account becomes a sync server at the address it used`() {
        val steps = plan(listOf(catalog("c1", url = "https://sync.example.org/")))
        val step = steps.single()
        assertThat(step.serverId).isEqualTo("c1")
        assertThat(step.newSync).isEqualTo(SyncServer("sync-1", "KOReader sync", "https://sync.example.org", "reader", 1_000L))
        assertThat(step.syncServerId).isEqualTo("sync-1")
    }

    @Test
    fun `no custom address means the catalog's assumed one`() {
        val step = plan(listOf(catalog("c1"))).single()
        assertThat(step.newSync?.url).isEqualTo("https://books.example.org/api/koreader")
    }

    @Test
    fun `catalogs sharing an account share one sync server`() {
        val steps = plan(
            listOf(
                catalog("c1", url = "https://sync.example.org"),
                catalog("c2", url = "https://sync.example.org/"),
                catalog("c3", url = "https://kosync.example.net"),
            ),
        )
        assertThat(steps.map { it.serverId to it.syncServerId })
            .containsExactly("c1" to "sync-1", "c2" to "sync-1", "c3" to "sync-2").inOrder()
        assertThat(steps.mapNotNull { it.newSync?.displayName })
            .containsExactly("KOReader sync", "KOReader sync (kosync.example.net)").inOrder()
    }

    @Test
    fun `a sync server already added is reused`() {
        val existing = SyncServer("mine", "KOReader sync", "https://sync.example.org", "reader")
        val step = plan(listOf(catalog("c1", url = "https://sync.example.org")), listOf(existing)).single()
        assertThat(step.syncServerId).isEqualTo("mine")
        assertThat(step.newSync).isNull()
    }

    @Test
    fun `catalogs without an account, or already moved, are left alone`() {
        val steps = plan(
            listOf(
                catalog("none", user = null),
                catalog("blank", user = " "),
                catalog("moved", url = "https://sync.example.org", syncServerId = "sync-x"),
            ),
        )
        assertThat(steps).isEmpty()
    }
}
