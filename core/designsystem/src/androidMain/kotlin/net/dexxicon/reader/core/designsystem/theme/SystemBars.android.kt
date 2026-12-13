package net.dexxicon.reader.core.designsystem.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * issue #306 — status/navigation bar icons (and the 3-button bar's contrast scrim, which
 * follows the same flag) match the theme actually drawn, i.e. the in-app Light/Dark setting
 * rather than the system's. Replaces androidx `enableEdgeToEdge()`, which Play flags for its
 * deprecated `Window.setStatusBarColor`/`setNavigationBarColor` calls; on Android 15+ the app
 * (targetSdk 35+) is edge-to-edge without it.
 */
@Composable
internal actual fun SystemBarsAppearance(darkTheme: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

/**
 * issue #686 — the reader's status and navigation bars, hidden while [hidden] (a tap in the
 * middle of the page hid the reader's controls). A swipe from the edge shows them for a moment;
 * leaving the reader shows them again.
 */
@Composable
fun ReaderSystemBars(hidden: Boolean) {
    val view = LocalView.current
    val window = checkNotNull(view.context.findActivity()) { "The reader's system bars need an Activity" }.window
    val controller = remember(window) { WindowInsetsControllerCompat(window, window.decorView) }

    DisposableEffect(controller) {
        val previousBehavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = previousBehavior
            if (Build.VERSION.SDK_INT < 35) {
                WindowCompat.setDecorFitsSystemWindows(window, true)
            }
        }
    }
    SideEffect {
        if (Build.VERSION.SDK_INT < 35) {
            // Otherwise older Android versions keep reserving navigation-bar space after hide().
            // issue #699 — for as long as the reader is open, not only while hidden: the window
            // changing size would change the page's too.
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
