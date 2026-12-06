package net.dexxicon.reader.core.data.auth

import com.google.common.truth.Truth.assertThat
import io.ktor.http.Url
import net.dexxicon.reader.core.model.Server
import org.junit.Test

/** issue #578 — telling saved servers apart by their whole address. */
class ServerAddressesTest {

    private val kavita = Server(id = "k", displayName = "Kavita", baseUrl = "https://home.example/kavita")
    private val komga = Server(id = "m", displayName = "Komga", baseUrl = "https://home.example/komga/")
    private val root = Server(id = "r", displayName = "BookOrbit", baseUrl = "https://home.example")
    private val other = Server(id = "o", displayName = "Other", baseUrl = "http://192.168.1.5:5000")

    @Test
    fun serversOnOneHostAreToldApartByTheirPath() {
        // Saved last used to win for the whole host: every request here went out as Komga.
        val servers = listOf(kavita, komga)
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/kavita/api/Series/1"))).isEqualTo(kavita)
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/komga/api/v1/books"))).isEqualTo(komga)
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/komga"))).isEqualTo(komga)
    }

    @Test
    fun theLongestAddressWinsOverTheHostsRoot() {
        val servers = listOf(root, kavita)
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/kavita/api/Account/login"))).isEqualTo(kavita)
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/api/v1/books/3"))).isEqualTo(root)
        // A path that only starts with the same letters isn't under it.
        assertThat(ServerAddresses.serverFor(servers, Url("https://home.example/kavitas/x"))).isEqualTo(root)
    }

    @Test
    fun anAddressOffEveryPathFallsBackToTheHost() {
        // Neither has a better claim: the first in the app's order.
        assertThat(ServerAddresses.serverFor(listOf(komga, kavita), Url("https://home.example/covers/1.jpg"))).isEqualTo(komga)
        assertThat(ServerAddresses.serverFor(listOf(komga, root), Url("https://home.example/covers/1.jpg"))).isEqualTo(root)
        assertThat(ServerAddresses.serverFor(listOf(kavita), Url("https://HOME.example/kavita/api"))).isEqualTo(kavita)
        assertThat(ServerAddresses.serverFor(listOf(kavita), Url("https://home.example:8443/kavita/api"))).isNull()
        assertThat(ServerAddresses.serverFor(listOf(kavita, other), Url("https://api.hardcover.app/v1/graphql"))).isNull()
        assertThat(ServerAddresses.serverFor(listOf(other), Url("http://192.168.1.5:5000/api/opds"))).isEqualTo(other)
    }

    @Test
    fun aSecondEntryAtTheSameAddressIsTaken() {
        val servers = listOf(kavita, komga, other)
        assertThat(ServerAddresses.takenBy(servers, "https://home.example/kavita/")).isEqualTo(kavita)
        assertThat(ServerAddresses.takenBy(servers, "https://Home.Example:443/komga")).isEqualTo(komga)
        assertThat(ServerAddresses.takenBy(servers, "https://192.168.1.5:5000")).isEqualTo(other)
        // Another path on the same host is another server.
        assertThat(ServerAddresses.takenBy(servers, "https://home.example/storyteller")).isNull()
        assertThat(ServerAddresses.takenBy(servers, "https://home.example")).isNull()
        // Editing a server keeps its own address.
        assertThat(ServerAddresses.takenBy(servers, "https://home.example/kavita", exceptId = "k")).isNull()
        assertThat(ServerAddresses.takenBy(servers, "not an address")).isNull()
    }

    @Test
    fun theMessageSaysWhichServerAndWhatToDo() {
        assertThat(ServerAddresses.takenMessage(kavita)).isEqualTo(
            "Kavita already uses this address. The app signs in to a server with one account at a time: " +
                "to use another account, edit Kavita in Settings › Servers.",
        )
    }
}
