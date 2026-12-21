package net.dexxicon.reader.shared.sso

/**
 * issue #867 — the system's own sign-in sheet, which shares the browser's saved passwords,
 * passkeys and existing sign-ins (an in-app web view gets none of them). iPhone: Apple's
 * `ASWebAuthenticationSession`. Null where the app keeps its in-app web view (Android).
 */
fun interface SystemSignInSheet {
    /**
     * Shows [url] and hands back the address the sign-in ended on once the provider sends the
     * browser to a [callbackScheme] address, or null when the sheet was closed.
     */
    fun open(url: String, callbackScheme: String, onDone: (redirect: String?) -> Unit)
}

expect fun systemSignInSheet(): SystemSignInSheet?
