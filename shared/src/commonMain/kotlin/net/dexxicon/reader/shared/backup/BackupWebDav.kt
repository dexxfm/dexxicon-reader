package net.dexxicon.reader.shared.backup

import androidx.compose.runtime.Composable
import net.dexxicon.reader.shared.di.AppContainer

/**
 * issue #628 — the "WebDAV folder" form for Backup. WebDAV backups use issue #616's WebDAV
 * client; until that's in, there's no form and WebDAV shows as not set up.
 */
@Suppress("UNUSED_PARAMETER")
fun backupWebDavForm(container: AppContainer): (@Composable (onDone: () -> Unit, onCancel: () -> Unit) -> Unit)? = null
