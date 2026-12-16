package net.dexxicon.reader.shared.settings

import androidx.compose.runtime.Composable

/** issue #768 — files chosen for a dictionary of your own: copies the app can read, and the first one's name. */
data class PickedFiles(val paths: List<String>, val displayName: String)

/**
 * issue #768 — the system's own file chooser, for several files at once. [onBusy] runs while
 * the chosen files are copied for the app (a dictionary can be tens of MB); [onPicked] gets
 * them, or null when nothing was chosen or they couldn't be read.
 */
@Composable
internal expect fun rememberDictionaryFilePicker(onBusy: () -> Unit, onPicked: (PickedFiles?) -> Unit): () -> Unit
