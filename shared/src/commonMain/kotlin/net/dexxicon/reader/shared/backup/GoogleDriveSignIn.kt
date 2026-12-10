package net.dexxicon.reader.shared.backup

import androidx.compose.runtime.Composable
import net.dexxicon.reader.core.data.backup.BackupManager
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #628 — "Continue with Google". Google doesn't allow its sign-in inside an app's own web
 * view, so each platform uses its own way in:
 *  - Android: Google Play services' authorization sheet (no browser, no password typed here);
 *  - iOS: the system's sign-in browser sheet (ASWebAuthenticationSession), with PKCE.
 *
 * [start] runs the sign-in and, when it works, picks Google Drive as the backup place; it calls
 * back with the outcome (a failure's message is ready to show).
 */
fun interface GoogleDriveSignIn {
    fun start(onResult: (Result<Unit>) -> Unit)
}

@Composable
expect fun rememberGoogleDriveSignIn(container: AppContainer, manager: BackupManager): GoogleDriveSignIn
