package net.dexxicon.reader.review

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * issue #408 — Google Play's rating popup, over [activity]. Play decides whether it appears: not
 * for an install from anywhere else, nor when it has shown it recently, and it doesn't say which.
 */
suspend fun askForPlayRating(activity: Activity) {
    runCatching {
        val manager = ReviewManagerFactory.create(activity)
        val info = manager.requestReview()
        manager.launchReview(activity, info)
    }.onFailure { Log.i(TAG, "No rating popup: ${it.message}") }
}

/** This app's page in the Play Store app, or on the web where there is no store app. */
fun openPlayListing(context: Context) {
    // A debug build has its own id; the listing is the released app's.
    val id = context.packageName.removeSuffix(".debug")
    fun open(address: String) = context.startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    try {
        open("market://details?id=$id")
    } catch (_: ActivityNotFoundException) {
        runCatching { open("https://play.google.com/store/apps/details?id=$id") }
    }
}

private const val TAG = "StoreRating"
