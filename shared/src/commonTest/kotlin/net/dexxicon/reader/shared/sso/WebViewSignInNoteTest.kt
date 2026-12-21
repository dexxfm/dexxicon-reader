package net.dexxicon.reader.shared.sso

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.dexxicon.reader.core.model.ServerType
import net.dexxicon.reader.core.serverapi.oidc.OidcHandshake

/** issue #867 — the note over the in-app sign-in names the exact address to add. */
class WebViewSignInNoteTest {

    private fun handshake(type: ServerType, app: String?) = OidcHandshake(
        authorizationEndpoint = "https://idp.test/authorize",
        tokenEndpoint = null,
        clientId = "c",
        scopes = "openid",
        state = "st",
        exchangeUrl = "https://books.test/api/v1/auth/oidc/callback",
        redirectUri = "https://books.test/oauth2-callback",
        serverType = type,
        providerName = null,
        appRedirectUri = app,
    )

    @Test
    fun theProviderRefusingNamesTheAddressForTheProvider() {
        assertEquals(
            "Signing in inside the app. Passkeys and saved passwords will work once the server's administrator " +
                "adds grimmory://oauth2-callback to the sign-in provider's redirect URIs (for example in Authentik).",
            webViewSignInNote(handshake(ServerType.GRIMMORY, "grimmory://oauth2-callback")),
        )
    }

    @Test
    fun grimmoryRefusingNamesItsMobileRedirectList() {
        assertEquals(
            "Signing in inside the app. Passkeys and saved passwords will work once the server's administrator " +
                "adds grimmory://oauth2-callback to Grimmory's mobile redirect URIs.",
            webViewSignInNote(handshake(ServerType.GRIMMORY, "grimmory://oauth2-callback"), serverRefused = true),
        )
    }

    @Test
    fun bookOrbitRefusingNamesItsSetting() {
        assertEquals(
            "Signing in inside the app. Passkeys and saved passwords will work once the server's administrator " +
                "sets BookOrbit's NATIVE_REDIRECT_URI to bookorbit://oauth2-callback.",
            webViewSignInNote(handshake(ServerType.BOOKORBIT, "bookorbit://oauth2-callback"), serverRefused = true),
        )
    }

    @Test
    fun nothingToSayWithoutAnAppAddressOrForAudiobookshelf() {
        assertNull(webViewSignInNote(handshake(ServerType.GRIMMORY, null)))
        assertNull(webViewSignInNote(handshake(ServerType.AUDIOBOOKSHELF, "dexxicon://oauth")))
    }
}
