package net.dexxicon.reader.shared.backup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.backup.BackupManager
import net.dexxicon.reader.core.serverapi.backup.CloudRedirect
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import net.dexxicon.reader.core.serverapi.backup.readCloudRedirect
import net.dexxicon.reader.shared.backup.BackupWording.NOT_SET_UP
import net.dexxicon.reader.shared.di.AppContainer
import net.dexxicon.reader.shared.sso.Pkce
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
 * Opens [url] in the system sign-in sheet and hands back the redirect it ends on (null when the
 * sheet was closed). The callback scheme is the reversed iOS client id, which is what Google
 * redirects an iOS OAuth client to.
 */
private fun openSheet(url: String, callbackScheme: String, onDone: (String?) -> Unit) {
    val session = ASWebAuthenticationSession(
        uRL = NSURL(string = url),
        callbackURLScheme = callbackScheme,
    ) { callback, _ ->
        activeSession = null
        onDone(callback?.absoluteString)
    }
    session.presentationContextProvider = anchor
    activeSession = session
    if (!session.start()) {
        activeSession = null
        onDone(null)
    }
}

@Composable
actual fun rememberGoogleDriveSignIn(container: AppContainer, manager: BackupManager): GoogleDriveSignIn {
    val scope = rememberCoroutineScope()
    return remember(manager) {
        GoogleDriveSignIn { onResult ->
            if (!GoogleDriveOAuth.isConfiguredIos) {
                onResult(Result.failure(IllegalStateException("Google Drive: $NOT_SET_UP")))
                return@GoogleDriveSignIn
            }
            val pkce = Pkce.generate()
            val state = Pkce.generate().nonce
            openSheet(GoogleDriveOAuth.authorizeUrl(state, pkce.challenge), GoogleDriveOAuth.redirectScheme()) { redirect ->
                if (redirect == null) {
                    onResult(Result.failure(IllegalStateException("Google sign-in was cancelled.")))
                    return@openSheet
                }
                when (val r = readCloudRedirect(redirect, state)) {
                    CloudRedirect.Cancelled -> onResult(Result.failure(IllegalStateException("Google sign-in was cancelled.")))
                    is CloudRedirect.Failed -> onResult(Result.failure(IllegalStateException(r.message)))
                    is CloudRedirect.Code -> scope.launch {
                        onResult(
                            runCatching {
                                val tokens = container.cloudOAuth.exchange(
                                    GoogleDriveOAuth.TOKEN_URL, GoogleDriveOAuth.IOS_CLIENT_ID, r.code, pkce.verifier,
                                    GoogleDriveOAuth.redirectUri(),
                                )
                                manager.connectGoogle(tokens)
                            },
                        )
                    }
                }
            }
        }
    }
}
