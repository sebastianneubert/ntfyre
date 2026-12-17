package click.netzport.ntfyre

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        askForBattery()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so the system bar icons must always be light.
        val bars = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        Store.load(this)
        Notifier.createChannels(this)
        ListenService.sync(this)
        // A restored activity has seen its intent; only a fresh launch is a tap on a notification.
        if (savedInstanceState == null) take(intent)
        setContent { App() }
        if (savedInstanceState == null) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent) {
        intent.getStringExtra(EXTRA_ALERT)?.let { focus.value = it }
        intent.removeExtra(EXTRA_ALERT)
    }

    override fun onResume() {
        super.onResume()
        // The user may just have come back from the system settings.
        Watch.evaluate(this)
    }

    companion object {
        const val EXTRA_ALERT = "alert"

        /** The alert a tapped notification asks to see; the list shows it and clears this again. */
        val focus = MutableStateFlow<String?>(null)
    }

    @SuppressLint("BatteryLife")
    private fun askForBattery() {
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        // Ask once; whoever declined has the health check to remind them.
        val asked = getSharedPreferences("health", MODE_PRIVATE)
        if (asked.getBoolean("askedBattery", false)) return
        asked.edit().putBoolean("askedBattery", true).apply()
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }
}

fun ago(time: Long): String {
    val minutes = (System.currentTimeMillis() - time) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 1440 -> "${minutes / 60} h ago"
        else -> "${minutes / 1440} d ago"
    }
}

fun clock(time: Long): String {
    val day = SimpleDateFormat("yyyyDDD", Locale.US)
    val pattern = if (day.format(Date(time)) == day.format(Date())) "HH:mm" else "EEE HH:mm"
    return SimpleDateFormat(pattern, Locale.US).format(Date(time))
}

/** The ways to write a full date, the default first. Settings store the index, so only append. */
val dateFormats = listOf(
    "dd.MM.yyyy - HH:mm z",
    "yyyy-MM-dd HH:mm z",
    "dd/MM/yyyy HH:mm z",
    "MM/dd/yyyy h:mm a z",
    "d MMM yyyy, HH:mm z",
)

/** A full date with its time zone; the British locale names European zones (CET) instead of giving offsets. */
fun moment(time: Long, format: Int = Store.state.value.dateFormat): String =
    SimpleDateFormat(dateFormats.pick(format), Locale.UK).format(Date(time))

fun span(millis: Long): String {
    val minutes = millis.coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> "less than 1 min"
        minutes < 60 -> "$minutes min"
        minutes < 1440 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "${minutes / 1440} d ${minutes / 60 % 24} h"
    }
}
