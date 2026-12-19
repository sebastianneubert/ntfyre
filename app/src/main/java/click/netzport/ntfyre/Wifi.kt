package click.netzport.ntfyre

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager

/** The current Wi-Fi. Its name counts as location data, so Android wants that permission. */
object Wifi {
    fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Enough to read the name while the app is in the background, which is when it matters. */
    fun allowedAlways(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION) &&
        granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    @Suppress("DEPRECATION")
    fun connected(context: Context): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java)
        return network.allNetworks.any {
            network.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private val cache = NameCache()

    /**
     * Null without the permission, or with location switched off. Android counts every reading of the
     * name as a location access, so it is read once per Wi-Fi connection and remembered: a connection
     * to another network is another [android.net.Network]. [fresh] reads it anyway, for the button
     * with which the user takes the current network as home.
     */
    @Suppress("DEPRECATION")
    fun name(context: Context, fresh: Boolean = false): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val networks = connectivity.allNetworks.filter {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.map { it.networkHandle }.toSet()
        return cache.get(networks, Clock.now(), fresh) {
            context.getSystemService(WifiManager::class.java).connectionInfo?.ssid
                ?.removeSurrounding("\"")
                ?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID }
        }
    }
}

/** How long a name that could not be read is believed, before it is tried again. */
const val UNREADABLE_NAME_MILLIS = 10 * 60_000L

/** The name of the Wi-Fi, as long as the connections stay the same ones. */
class NameCache {
    private var networks: Set<Long> = emptySet()
    private var name: String? = null
    private var readAt = 0L

    @Synchronized
    fun get(connected: Set<Long>, now: Long, fresh: Boolean, read: () -> String?): String? {
        // Without a permission or with location off there is no name; that may change while connected.
        val outdated = name == null && now - readAt >= UNREADABLE_NAME_MILLIS
        if (fresh || connected != networks || outdated) {
            name = read()
            networks = connected
            readAt = now
        }
        return name
    }
}
