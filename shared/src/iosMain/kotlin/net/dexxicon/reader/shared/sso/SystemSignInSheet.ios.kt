package net.dexxicon.reader.shared.sso

import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.darwin.NSObject

/** The window the sign-in sheet shows over. */
private class SheetAnchor : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor =
        UIApplication.sharedApplication.keyWindow ?: UIWindow()
}

/** Kept alive while a sheet is up: the session and its anchor are only weakly held by UIKit. */
private var activeSession: ASWebAuthenticationSession? = null
private val anchor = SheetAnchor()

/**
 * Opens [url] in Apple's sign-in sheet and hands back the address it ended on (null when the
 * sheet was closed). Not ephemeral (issue #867): the sheet shares Safari's cookies, saved
 * passwords and passkeys, so an existing sign-in at the provider is reused and passkeys work.
 * The [callbackScheme] is matched inside this session only; nothing is registered with iOS.
 */
internal fun openSignInSheet(url: String, callbackScheme: String, onDone: (String?) -> Unit) {
    val session = ASWebAuthenticationSession(
        uRL = NSURL(string = url),
        callbackURLScheme = callbackScheme,
    ) { callback, _ ->
        activeSession = null
        onDone(callback?.absoluteString)
    }
    session.presentationContextProvider = anchor
    session.prefersEphemeralWebBrowserSession = false
    activeSession = session
    if (!session.start()) {
        activeSession = null
        onDone(null)
    }
}

actual fun systemSignInSheet(): SystemSignInSheet? = SystemSignInSheet(::openSignInSheet)
