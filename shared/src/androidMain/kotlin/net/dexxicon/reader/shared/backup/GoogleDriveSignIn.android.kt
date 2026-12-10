package net.dexxicon.reader.shared.backup

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.launch
import net.dexxicon.reader.core.data.backup.BackupManager
import net.dexxicon.reader.core.serverapi.backup.GoogleDriveOAuth
import net.dexxicon.reader.shared.backup.BackupWording.NOT_SET_UP
import net.dexxicon.reader.shared.di.AppContainer

@Composable
actual fun rememberGoogleDriveSignIn(container: AppContainer, manager: BackupManager): GoogleDriveSignIn {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pending = remember { arrayOfNulls<(Result<Unit>) -> Unit>(1) }

    fun finish(result: Result<Unit>) {
        pending[0]?.invoke(result)
        pending[0] = null
    }

    fun connect() {
        scope.launch {
            finish(runCatching { manager.connectGoogleWithPlayServices() })
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            finish(Result.failure(IllegalStateException("Google sign-in was cancelled.")))
            return@rememberLauncherForActivityResult
        }
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data) }
            .onSuccess { connect() }
            .onFailure { finish(Result.failure(IllegalStateException(describe(it)))) }
    }

    return remember(manager) {
        GoogleDriveSignIn { onResult ->
            if (!GoogleDriveOAuth.isConfiguredAndroid) {
                onResult(Result.failure(IllegalStateException("Google Drive: $NOT_SET_UP")))
                return@GoogleDriveSignIn
            }
            pending[0] = onResult
            scope.launch {
                runCatching { PlayServicesGoogle.authorize(context) }
                    .onSuccess { auth ->
                        val intent = auth.pendingIntent
                        if (auth.hasResolution() && intent != null) {
                            launcher.launch(IntentSenderRequest.Builder(intent.intentSender).build())
                        } else {
                            connect()
                        }
                    }
                    .onFailure { finish(Result.failure(IllegalStateException(describe(it)))) }
            }
        }
    }
}

/** Play services' errors, said plainly. A developer error means the app isn't registered with Google yet. */
private fun describe(e: Throwable): String = when ((e as? ApiException)?.statusCode) {
    CommonStatusCodes.DEVELOPER_ERROR -> "Google Drive: $NOT_SET_UP"
    CommonStatusCodes.NETWORK_ERROR -> "Couldn't reach Google. Check your connection and try again."
    CommonStatusCodes.CANCELED -> "Google sign-in was cancelled."
    else -> "Google sign-in didn't work. Try again."
}
