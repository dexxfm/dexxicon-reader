package net.dexxicon.reader.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import coil3.Image
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cover colours are sampled on a grid this many pixels across and down. */
internal const val COVER_SAMPLES = 24

/** Tints already worked out, so a screen opened again is in its colour from the first frame. */
private val knownTints = mutableMapOf<String, CoverTint>()

/** The tint of the cover at [coverUrl]; null until it has loaded, or if it can't be read. */
@Composable
fun rememberCoverTint(coverUrl: String?): CoverTint? {
    val context = LocalPlatformContext.current
    var tint by remember(coverUrl) { mutableStateOf(coverUrl?.let { knownTints[it] }) }
    LaunchedEffect(coverUrl) {
        if (coverUrl == null || tint != null) return@LaunchedEffect
        // The app's own loader, so covers behind a sign-in come with it, and from its cache.
        val request = ImageRequest.Builder(context).data(coverUrl).size(COVER_SAMPLES * 4).build()
        val image = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image
            ?: return@LaunchedEffect
        val found = withContext(Dispatchers.Default) { samplePixels(image)?.let(::coverTintOf) }
            ?: return@LaunchedEffect
        knownTints[coverUrl] = found
        tint = found
    }
    return tint
}

/**
 * issue #395 — draws [content] in the colours of the cover at [coverUrl]: everything inside
 * takes them from [MaterialTheme] as usual. The app's own colours until the cover has loaded.
 */
@Composable
fun CoverTheme(coverUrl: String?, content: @Composable () -> Unit) {
    val tint = rememberCoverTint(coverUrl)
    val dark = LocalDarkTheme.current
    val base = MaterialTheme.colorScheme
    val scheme = remember(tint, dark, base) { tint?.let { coverColorScheme(it, dark, base) } ?: base }
    MaterialTheme(
        colorScheme = scheme,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

/** [COVER_SAMPLES]² ARGB pixels spread across [image], or null if they can't be read. */
internal expect fun samplePixels(image: Image): IntArray?
