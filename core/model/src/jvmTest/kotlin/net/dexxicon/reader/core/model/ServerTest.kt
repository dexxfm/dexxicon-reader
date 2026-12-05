package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ServerTest {

    private fun server(type: ServerType, koSyncUrl: String? = null) = Server(
        id = "s1",
        displayName = "S",
        baseUrl = "https://books.example.com/",
        type = type,
        koSyncUrl = koSyncUrl,
    )

    @Test
    fun `web book url points at the server's own book page`() {
        assertThat(server(ServerType.BOOKORBIT).webBookUrl("42"))
            .isEqualTo("https://books.example.com/book/42")
        assertThat(server(ServerType.GRIMMORY).webBookUrl("42"))
            .isEqualTo("https://books.example.com/book/42")
    }

    @Test
    fun `generic servers and blank ids have no web book url`() {
        assertThat(server(ServerType.GENERIC).webBookUrl("42")).isNull()
        assertThat(server(ServerType.BOOKORBIT).webBookUrl("")).isNull()
    }

    @Test
    fun `normalizedBaseUrl trims trailing slash`() {
        assertThat(server(ServerType.BOOKORBIT).normalizedBaseUrl)
            .isEqualTo("https://books.example.com")
    }

    @Test
    fun `assumed kosync url is api v1 koreader for BookOrbit`() {
        assertThat(server(ServerType.BOOKORBIT).assumedKoSyncUrl)
            .isEqualTo("https://books.example.com/api/v1/koreader")
    }

    @Test
    fun `assumed kosync url is api koreader for Grimmory and generic`() {
        assertThat(server(ServerType.GRIMMORY).assumedKoSyncUrl)
            .isEqualTo("https://books.example.com/api/koreader")
        assertThat(server(ServerType.GENERIC).assumedKoSyncUrl)
            .isEqualTo("https://books.example.com/api/koreader")
    }

    @Test
    fun `a catalog's assumed kosync url hangs off its host, not its feed path`() {
        val catalog = Server(id = "c", displayName = "C", baseUrl = "http://10.0.0.5:8083/opds/v1.2/catalog?x=1")
        assertThat(catalog.assumedKoSyncUrl).isEqualTo("http://10.0.0.5:8083/api/koreader")
        assertThat(defaultKoSyncUrlForCatalog("https://books.example.com/opds")).isEqualTo("https://books.example.com/api/koreader")
    }

    @Test
    fun `effective kosync url prefers a custom override`() {
        assertThat(server(ServerType.GENERIC, koSyncUrl = "https://sync.example.com/kosync/").effectiveKoSyncUrl)
            .isEqualTo("https://sync.example.com/kosync")
    }

    @Test
    fun `effective kosync url falls back to assumed when the override is blank`() {
        assertThat(server(ServerType.BOOKORBIT, koSyncUrl = "  ").effectiveKoSyncUrl)
            .isEqualTo("https://books.example.com/api/v1/koreader")
    }

    @Test
    fun `resolve joins a path onto the base with exactly one slash`() {
        val s = server(ServerType.BOOKORBIT)
        assertThat(s.resolve("/api/v1/books")).isEqualTo("https://books.example.com/api/v1/books")
        assertThat(s.resolve("api/v1/books")).isEqualTo("https://books.example.com/api/v1/books")
    }

    @Test
    fun `supportsNativeApi for BookOrbit, Grimmory and Komga`() {
        assertThat(ServerType.BOOKORBIT.supportsNativeApi).isTrue()
        assertThat(ServerType.GRIMMORY.supportsNativeApi).isTrue()
        assertThat(ServerType.KOMGA.supportsNativeApi).isTrue()
        assertThat(ServerType.KAVITA.supportsNativeApi).isTrue()
        assertThat(ServerType.GENERIC.supportsNativeApi).isFalse()
    }

    /** issue #328 — Kavita keeps read/unread only, no rating, no synced annotations, no /book/ page. */
    @Test
    fun kavitaOffersOnlyWhatItStores() {
        assertThat(ServerType.KAVITA.readingStatuses).containsExactly(ReadingStatus.UNREAD, ReadingStatus.READ).inOrder()
        assertThat(ServerType.KAVITA.hasRatings).isFalse()
        assertThat(ServerType.KAVITA.syncsAnnotations).isFalse()
        val kavita = Server(id = "k", displayName = "Kavita", baseUrl = "https://kavita.test", type = ServerType.KAVITA)
        assertThat(kavita.webBookUrl("826")).isNull()
    }

    /** issue #353 — Stump keeps read, unread and "did not finish", but no ratings or annotations. */
    @Test
    fun stumpOffersOnlyWhatItStores() {
        assertThat(ServerType.STUMP.supportsNativeApi).isTrue()
        assertThat(ServerType.STUMP.readingStatuses)
            .containsExactly(ReadingStatus.UNREAD, ReadingStatus.READ, ReadingStatus.ABANDONED).inOrder()
        assertThat(ServerType.STUMP.hasRatings).isFalse()
        assertThat(ServerType.STUMP.syncsAnnotations).isFalse()
        val stump = Server(id = "s", displayName = "Stump", baseUrl = "https://stump.test/", type = ServerType.STUMP)
        assertThat(stump.webBookUrl("267e08db")).isEqualTo("https://stump.test/books/267e08db")
    }

    /** issue #511 — Codex keeps read and unread (a finished flag), but no ratings or annotations. */
    @Test
    fun codexOffersOnlyWhatItStores() {
        assertThat(ServerType.CODEX.supportsNativeApi).isTrue()
        assertThat(ServerType.CODEX.readingStatuses).containsExactly(ReadingStatus.UNREAD, ReadingStatus.READ).inOrder()
        assertThat(ServerType.CODEX.hasRatings).isFalse()
        assertThat(ServerType.CODEX.syncsAnnotations).isFalse()
        val codex = Server(id = "c", displayName = "Codex", baseUrl = "https://codex.test/codex/", type = ServerType.CODEX)
        assertThat(codex.webBookUrl("12")).isEqualTo("https://codex.test/codex/read/12")
    }

    /** issue #354 — Storyteller keeps To read, Reading and Read, but no ratings or annotations. */
    @Test
    fun storytellerOffersOnlyWhatItStores() {
        assertThat(ServerType.STORYTELLER.supportsNativeApi).isTrue()
        assertThat(ServerType.STORYTELLER.readingStatuses)
            .containsExactly(ReadingStatus.UNREAD, ReadingStatus.READING, ReadingStatus.READ).inOrder()
        assertThat(ServerType.STORYTELLER.hasRatings).isFalse()
        assertThat(ServerType.STORYTELLER.syncsAnnotations).isFalse()
        val storyteller = Server(id = "s", displayName = "Storyteller", baseUrl = "https://st.test/", type = ServerType.STORYTELLER)
        assertThat(storyteller.webBookUrl("0b6f")).isEqualTo("https://st.test/books/0b6f")
    }
}
