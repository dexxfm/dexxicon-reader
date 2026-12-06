package net.dexxicon.reader.shared.share

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** issue #567 — where a post can go: each network's own app, or the system's share sheet. */
enum class ShareTarget(val label: String) {
    X("X"),
    BLUESKY("Bluesky"),
    FACEBOOK("Facebook"),
    INSTAGRAM("Instagram"),
    MORE("More"),
}

/**
 * Hands a post to [ShareTarget]: [picture] is the landscape card, [story] the Stories-size one
 * (Instagram's), [name] the pictures' file name without an extension. Returns a line to show the
 * user afterwards (the text was copied, the app isn't installed), or null.
 */
fun interface ShareLauncher {
    suspend fun share(target: ShareTarget, text: String, picture: ImageBitmap, story: ImageBitmap, name: String): String?
}

@Composable
internal expect fun rememberShareLauncher(): ShareLauncher

/** X's and Bluesky's own compose pages: text only, the app opens them where it's installed. */
fun xComposeUrl(text: String): String = "https://x.com/intent/post?text=" + encodeForUrl(text)

fun blueskyComposeUrl(text: String): String = "https://bsky.app/intent/compose?text=" + encodeForUrl(text)

internal const val TEXT_COPIED = "Your text is copied: paste it into your post."
internal const val PICTURE_COPIED = "The picture is copied: paste it into your post."

internal fun openedOnTheWeb(app: String) = "$app isn’t installed, so the post opened on the web, without the picture."

internal fun notInstalled(app: String) = "$app isn’t installed, so the system’s share sheet opened instead."
