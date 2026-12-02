package net.dexxicon.reader.core.media

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/**
 * Wired to the Cast framework via the `OPTIONS_PROVIDER_CLASS_NAME` manifest meta-data.
 * We use the Default Media Receiver — the app has no custom Cast receiver — so the Cast
 * device fetches the stream URL itself. That URL points back at this phone, which passes the
 * book on from the server or from a downloaded copy (issue #434).
 */
class DexxiconCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            // issue #446 — a session that ends closes the player on the Cast device too. Left
            // open, as when switching to another device, it waits on a book this phone has
            // stopped passing on.
            .setStopReceiverApplicationWhenEndingSession(true)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** Cast selector category for the Default Media Receiver — used to discover Cast routes. */
val CAST_RECEIVER_APP_ID: String = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
