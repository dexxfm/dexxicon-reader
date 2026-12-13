package net.dexxicon.reader.shared.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * issue #706 — whether the app's window is wider than it is tall: "Auto" page layout shows two
 * pages then, and one otherwise. The whole window, not the page between the reader's controls:
 * on a nearly square screen hiding those could flip the page between one column and two (#693).
 */
@Composable
fun windowIsLandscape(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return window.width > window.height
}
