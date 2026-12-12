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

    /** Null without the permission, or with location switched off. */
    @Suppress("DEPRECATION")
    fun name(context: Context): String? = context.getSystemService(WifiManager::class.java).connectionInfo?.ssid
        ?.removeSurrounding("\"")
        ?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID }
}
