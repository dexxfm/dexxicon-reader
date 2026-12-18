package net.dexxicon.reader.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.dexxicon.reader.core.model.stats.StatsCard
import net.dexxicon.reader.core.model.stats.StatsCardOrder
import net.dexxicon.reader.core.model.stats.StatsCardTab
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** issue #800 — Arrange Stats is saved per tab and travels in backups, like Arrange Home. */
class StatsLayoutPrefsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun TestScope.store(name: String) = AppPreferencesStore(
        PreferenceDataStoreFactory.createWithPath(scope = backgroundScope) { temp.root.resolve("$name.preferences_pb").toOkioPath() },
    )

    private val me = StatsCardOrder(StatsCardTab.ME).moved(0, 3).withVisibility(StatsCard.FUNNEL, false)
    private val server = StatsCardOrder(StatsCardTab.SERVER).moved(4, 0).withVisibility(StatsCard.FORMATS, false)

    @Test
    fun `nothing saved is the usual order`() = runTest {
        val prefs = store("fresh")
        assertThat(prefs.statsLayout(StatsCardTab.ME).first()).isEqualTo(StatsCardOrder(StatsCardTab.ME))
        assertThat(prefs.statsLayout(StatsCardTab.SERVER).first()).isEqualTo(StatsCardOrder(StatsCardTab.SERVER))
    }

    @Test
    fun `each tab keeps its own arrangement`() = runTest {
        val prefs = store("tabs")
        prefs.setStatsLayout(me)
        prefs.setStatsLayout(server)
        assertThat(prefs.statsLayout(StatsCardTab.ME).first()).isEqualTo(me)
        assertThat(prefs.statsLayout(StatsCardTab.SERVER).first()).isEqualTo(server)
    }

    @Test
    fun `the arrangement and the cards seen come back from a backup`() = runTest {
        val from = store("from")
        from.setStatsLayout(me)
        from.setStatsLayout(server)
        from.markStatsCardsSeen(setOf(StatsCard.READING_HISTORY))

        val to = store("to")
        to.importFromBackup(from.exportForBackup(), replace = true)

        assertThat(to.statsLayout(StatsCardTab.ME).first()).isEqualTo(me)
        assertThat(to.statsLayout(StatsCardTab.SERVER).first()).isEqualTo(server)
        assertThat(to.statsCardsSeen.first()).contains(StatsCard.READING_HISTORY)
        assertThat(to.statsCardsSeen.first()).doesNotContain(StatsCard.CAWPILE)
    }

    @Test
    fun `cards shown before Arrange Stats count as seen`() = runTest {
        val seen = store("seen").statsCardsSeen.first()
        assertThat(seen).containsExactlyElementsIn(StatsCard.BEFORE_ARRANGING)
    }
}
