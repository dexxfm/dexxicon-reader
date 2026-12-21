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
import net.dexxicon.reader.shared.sso.openSignInSheet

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
            openSignInSheet(GoogleDriveOAuth.authorizeUrl(state, pkce.challenge), GoogleDriveOAuth.redirectScheme()) { redirect ->
                if (redirect == null) {
                    onResult(Result.failure(IllegalStateException("Google sign-in was cancelled.")))
                    return@openSignInSheet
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
