package net.dexxicon.reader.shared.stats

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/**
 * issue #506 — hands a picture (named [String], without an extension) to the platform's share
 * sheet: Android's chooser, iOS's activity sheet. Null where there's no way to share.
 */
@Composable
internal expect fun rememberPictureSharer(): ((ImageBitmap, String) -> Unit)?
