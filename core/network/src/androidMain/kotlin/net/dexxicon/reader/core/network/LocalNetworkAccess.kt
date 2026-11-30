package net.dexxicon.reader.core.network

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * issue #430 — from Android 17, an app that targets it can't reach anything on the local network
 * until the user allows `ACCESS_LOCAL_NETWORK` ("Nearby devices"). Requests just time out.
 */
object LocalNetworkAccess {
    /** Set once the user has been asked, so the launch prompt doesn't ask again straight after. */
    var askedThisLaunch: Boolean = false

    /** Whether the permission is needed here and hasn't been given. */
    fun isMissing(context: Context): Boolean = mustAskForLocalNetwork(
        Build.VERSION.SDK_INT,
        // Only looked at where it exists: earlier versions never get as far as asking.
        context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED,
    )

    /** Whether the server at [address] is on the local network. */
    suspend fun isNeededFor(address: String): Boolean = withContext(Dispatchers.IO) {
        isLocalNetworkAddress(address) { host ->
            InetAddress.getAllByName(host).mapNotNull { it.hostAddress }
        }
    }
}
