package net.dexxicon.reader.feature.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * issue #423 — from Android 17, an app that targets it can't find or reach anything on the local
 * network, Cast devices included, until the user allows `ACCESS_LOCAL_NETWORK` ("Nearby
 * devices"). Earlier versions have nothing to ask for.
 */
internal fun mustAskForLocalNetwork(sdkInt: Int, granted: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.CINNAMON_BUN && !granted

internal fun mustAskForLocalNetwork(context: Context): Boolean = mustAskForLocalNetwork(
    Build.VERSION.SDK_INT,
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
        PackageManager.PERMISSION_GRANTED,
)
