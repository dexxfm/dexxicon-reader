package net.dexxicon.reader.core.media.relay

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress

/**
 * issue #434 — runs the [RelayServer] for as long as a Cast session uses it, reading each book
 * the way the phone's own player does ([dataSources]: the signed-in client for a stream, the
 * file for a downloaded copy). The phone and its Wi-Fi are kept awake meanwhile, since the
 * receiver asks for more of the book while the screen is off.
 *
 * Used from the main thread.
 */
internal class CastRelay(
    private val context: Context,
    private val dataSources: DataSource.Factory,
) {
    private var server: RelayServer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    val isRunning: Boolean get() = server != null

    /**
     * The address [device] can fetch [uri] from, or null if this phone has no address on a
     * Wi-Fi or wired network.
     */
    fun urlFor(uri: String, mimeType: String?, device: InetAddress?): String? {
        val address = pickRelayAddress(localLinks(), device) ?: return null
        return runCatching {
            serverOn(address).publish(uri, mimeType, DataSourceRelaySource(dataSources, Uri.parse(uri)))
        }.onFailure { Log.w(TAG, "couldn't start the relay", it) }.getOrNull()
    }

    fun stop() {
        server?.close()
        server = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }

    private fun serverOn(address: InetAddress): RelayServer {
        server?.takeIf { it.address == address }?.let { return it }
        // The phone has moved to another network: addresses given out before no longer work.
        stop()
        val started = RelayServer(address, log = { Log.i(TAG, it) })
        server = started
        stayAwake()
        return started
    }

    // Held until stop(): the session ends them, and a receiver closes an idle session itself.
    @Suppress("WakelockTimeout", "DEPRECATION")
    private fun stayAwake() {
        runCatching {
            wakeLock = context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:cpu")
                .apply { setReferenceCounted(false); acquire() }
            wifiLock = context.applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$TAG:wifi")
                .apply { setReferenceCounted(false); acquire() }
        }.onFailure { Log.w(TAG, "couldn't keep the phone awake", it) }
    }

    @Suppress("DEPRECATION") // allNetworks: a VPN may be the active network, and isn't wanted.
    private fun localLinks(): List<LocalLink> {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        return connectivity.allNetworks.flatMap { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            val local = capabilities != null &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    )
            val links = if (local) connectivity.getLinkProperties(network)?.linkAddresses else null
            links.orEmpty().map { LocalLink(it.address, it.prefixLength) }
        }
    }

    private companion object {
        const val TAG = "CastRelay"
    }
}

/** A book's bytes through a media3 [DataSource], a new one for each request. */
@OptIn(UnstableApi::class)
internal class DataSourceRelaySource(
    private val factory: DataSource.Factory,
    private val uri: Uri,
) : RelaySource {

    override fun open(position: Long): RelayStream {
        val source = factory.createDataSource()
        val length = try {
            source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        } catch (e: IOException) {
            runCatching { source.close() }
            if (DataSourceException.isCausedByPositionOutOfRange(e)) throw RelayOutOfRangeException()
            throw e
        }
        val type = source.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.firstOrNull()
        return RelayStream(
            length = length.takeIf { it != C.LENGTH_UNSET.toLong() },
            contentType = type,
            input = DataSourceStream(source),
        )
    }
}

@OptIn(UnstableApi::class)
private class DataSourceStream(private val source: DataSource) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val read = source.read(b, off, len)
        return if (read == C.RESULT_END_OF_INPUT) -1 else read
    }

    override fun close() = source.close()
}
