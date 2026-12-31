package net.dexxicon.reader

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import net.dexxicon.reader.review.askForPlayRating
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import net.dexxicon.reader.core.data.auth.SignInNotifier
import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.network.DexxiconHttpClient
import net.dexxicon.reader.shared.di.AndroidAppContainer
import net.dexxicon.reader.ui.ConfirmExit
import net.dexxicon.reader.ui.DexxiconApp
import net.dexxicon.reader.ui.ReauthCoordinator
import okhttp3.OkHttpClient
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var reauthCoordinator: ReauthCoordinator

    /** issue #156/#161 — see [AndroidAppContainer.get]'s doc comment; [DexxiconApplication]
     * already initializes the singleton with these same instances before this Activity is
     * ever created, but injecting them here too means `.get()` is never called without them,
     * regardless of startup order. */
    @Inject
    lateinit var database: DexxiconDatabase

    @Inject
    @DexxiconHttpClient
    lateinit var okHttpClient: OkHttpClient

    /** issue #408 — a book was opened from here, so coming back is the moment to ask. */
    private var bookWasOpened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bookWasOpened = savedInstanceState?.getBoolean(STATE_BOOK_OPENED) ?: false
        handleReauthIntent(intent)
        useLocalReadwise(intent)
        // issue #937 — "Who's reading?", when that's turned on.
        AndroidAppContainer.get(applicationContext, database, okHttpClient).profiles
            ?.appOpened(fresh = savedInstanceState == null)

        setContent {
            val container = remember { AndroidAppContainer.get(applicationContext, database, okHttpClient) }
            // issue #409 — before the app's own UI, so it only gets the Back nothing else wants.
            ConfirmExit(container, onExit = ::finish)
            DexxiconApp(
                container = container,
                // Phase 4 Stage I (issue #146) — mirrors iOS's ContentView.swift exactly:
                // reading always hands off to a screen outside :shared's own Compose tree
                // (see ReaderActivity's doc comment for why an Activity, not a route inside
                // App()'s NavHost). url/authHeader/isManga/audiobook are ignored here — unlike
                // iOS's Swift readers, the native Hilt-injected reader ViewModels this Activity
                // hosts already resolve everything they need themselves from serverId/bookId
                // via their own repositories, the same way they did before :shared existed.
                onOpenReader = { serverId, bookId, format, _, _, _, _, _ ->
                    bookWasOpened = true
                    startActivity(ReaderActivity.intent(this, serverId, bookId, format))
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (!bookWasOpened) return
        bookWasOpened = false
        val container = AndroidAppContainer.get(applicationContext, database, okHttpClient)
        lifecycleScope.launch {
            if (container.takeReviewRequest()) askForPlayRating(this@MainActivity)
        }
    }

    /**
     * issue #796 — debug builds only: a `readwise_base_url` extra on the launch intent (from
     * `adb shell am start --es readwise_base_url http://127.0.0.1:8796/api/v2/ ...`) sends
     * Readwise's calls to a local stand-in, for testing without a real Readwise account.
     * Release builds ignore it.
     */
    private fun useLocalReadwise(intent: Intent?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val url = intent?.getStringExtra(EXTRA_READWISE_BASE_URL)?.takeIf { it.startsWith("http") } ?: return
        AndroidAppContainer.get(applicationContext, database, okHttpClient).readwiseBaseUrlOverride = url
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_BOOK_OPENED, bookWasOpened)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReauthIntent(intent)
    }

    private fun handleReauthIntent(intent: Intent?) {
        val serverId = intent?.getStringExtra(SignInNotifier.EXTRA_REAUTH_SERVER) ?: return
        reauthCoordinator.request(serverId)
        intent.removeExtra(SignInNotifier.EXTRA_REAUTH_SERVER)
    }
}

private const val STATE_BOOK_OPENED = "bookWasOpened"
private const val EXTRA_READWISE_BASE_URL = "readwise_base_url"
