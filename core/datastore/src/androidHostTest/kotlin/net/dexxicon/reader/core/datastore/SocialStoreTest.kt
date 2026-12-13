package net.dexxicon.reader.core.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** issue #721 — a removed server's readers don't stay on the device. */
class SocialStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private suspend fun TestScope.storeWithReaders(): SocialStore {
        val file = temp.root.resolve("social.preferences_pb").toOkioPath()
        return SocialStore(PreferenceDataStoreFactory.createWithPath(scope = backgroundScope) { file }).apply {
            setFollowing("home::1", "Ada")
            setFollowing("away::1", "Ben")
            addSeen(mapOf("home::2" to "Cleo", "away::2" to "Dov"))
            setTrendingPeriod("month")
        }
    }

    @Test
    fun `removing a server forgets only its readers`() = runTest {
        val store = storeWithReaders()

        store.forgetServer("away")

        assertThat(store.following.first()).containsExactly("home::1", "Ada")
        assertThat(store.seen.first()).containsExactly("home::2", "Cleo")
        assertThat(store.trendingPeriod.first()).isEqualTo("month")
    }

    @Test
    fun `the sweep forgets the readers of servers no longer saved`() = runTest {
        val store = storeWithReaders()

        store.keepServers(setOf("home", "other"))

        assertThat(store.following.first()).containsExactly("home::1", "Ada")
        assertThat(store.seen.first()).containsExactly("home::2", "Cleo")
        assertThat(store.trendingPeriod.first()).isEqualTo("month")

        store.keepServers(emptySet())

        assertThat(store.exportForBackup().keys).containsExactly("trending_period")
    }
}
