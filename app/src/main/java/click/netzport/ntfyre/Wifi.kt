package click.netzport.ntfyre

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager

/** What has to be known about the network to tell whether the phone is at home. */
interface HomeNetwork {
    fun connected(context: Context): Boolean

    /**
     * Null if the name cannot be read. [fresh] reads it anew, for the button with which the user takes
     * the current network as home.
     */
    fun name(context: Context, fresh: Boolean = false): String?

    /** Enough to read the name while the app is in the background, which is when it matters. */
    fun allowedAlways(context: Context): Boolean
}

/** The current Wi-Fi. Its name counts as location data, so Android wants that permission. */
object Wifi : HomeNetwork {
    fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun allowedAlways(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION) &&
        granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    @Suppress("DEPRECATION")
    override fun connected(context: Context): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java)
        return network.allNetworks.any {
            network.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private val cache = NameCache()

    /**
     * Null without the permission, or with location switched off. Android counts every reading of the
     * name as a location access, so it is read once per Wi-Fi connection and remembered: a connection
     * to another network is another [android.net.Network], and so is a change of what the app may
     * read.
     */
    @Suppress("DEPRECATION")
    override fun name(context: Context, fresh: Boolean): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val networks = connectivity.allNetworks.filter {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }.map { it.networkHandle }.toSet()
        return cache.get(networks to allowedAlways(context), Clock.now(), fresh) {
            context.getSystemService(WifiManager::class.java).connectionInfo?.ssid
                ?.removeSurrounding("\"")
                ?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID }
        }
    }
}

/**
 * A name that cannot be read counts as "at home", which is loud when away, so it is soon tried again:
 * after [SETTLING_RETRY_MILLIS] while the connection is new, as the name may not be there yet, and
 * only every [UNREADABLE_NAME_MILLIS] later, when something else keeps it from the app.
 */
const val SETTLING_MILLIS = 2 * 60_000L
const val SETTLING_RETRY_MILLIS = 10_000L
const val UNREADABLE_NAME_MILLIS = 10 * 60_000L

/** The name of the Wi-Fi, as long as the [connection] stays the same. */
class NameCache {
    private var connection: Any? = null
    private var name: String? = null
    private var since = 0L
    private var readAt = 0L

    @Synchronized
    fun get(connection: Any, now: Long, fresh: Boolean, read: () -> String?): String? {
        val changed = connection != this.connection
        if (changed) since = now
        val wait = if (now - since < SETTLING_MILLIS) SETTLING_RETRY_MILLIS else UNREADABLE_NAME_MILLIS
        if (fresh || changed || (name == null && now - readAt >= wait)) {
            name = read()
            this.connection = connection
            readAt = now
        }
        return name
    }
}
