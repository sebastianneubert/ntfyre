package click.netzport.ntfyre

import android.content.res.Resources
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
        // On a first start the setup assistant asks, with the reasons next to the questions.
        if (savedInstanceState == null && !Setup.pending(this)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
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

fun Resources.ago(time: Long): String {
    val minutes = (Clock.now() - time) / 60_000
    return when {
        minutes < 1 -> getString(R.string.time_just_now)
        minutes < 60 -> getString(R.string.time_min_ago, minutes.toInt())
        minutes < 1440 -> getString(R.string.time_h_ago, (minutes / 60).toInt())
        else -> getString(R.string.time_d_ago, (minutes / 1440).toInt())
    }
}

@androidx.compose.runtime.Composable
fun ago(time: Long) = androidx.compose.ui.platform.LocalContext.current.resources.ago(time)

/**
 * One way to write dates and times, as chosen in the general settings: [full] with the zone, [time]
 * alone, and [day] for a label that names a day.
 */
class DateStyle(val full: String, val time: String, val day: String)

/** The ways to write a date, the default first. Settings store the index, so only append. */
val dateStyles = listOf(
    DateStyle("dd.MM.yyyy - HH:mm z", "HH:mm", "dd.MM."),
    DateStyle("yyyy-MM-dd HH:mm z", "HH:mm", "MM-dd"),
    DateStyle("dd/MM/yyyy HH:mm z", "HH:mm", "dd/MM"),
    DateStyle("MM/dd/yyyy h:mm a z", "h:mm a", "MM/dd"),
    DateStyle("d MMM yyyy, HH:mm z", "HH:mm", "d MMM"),
)

val dateFormats = dateStyles.map { it.full }

private fun write(pattern: String, time: Long) = SimpleDateFormat(pattern, Locale.UK).format(Date(time))

/** The time of day, with the weekday in front unless it is today. */
fun clock(time: Long, format: Int = Store.state.value.dateFormat, now: Long = Clock.now()): String {
    val style = dateStyles.pick(format)
    val sameDay = write("yyyyDDD", time) == write("yyyyDDD", now)
    return write(if (sameDay) style.time else "EEE ${style.time}", time)
}

/** The time of day alone. */
fun timeOfDay(time: Long, format: Int = Store.state.value.dateFormat) = write(dateStyles.pick(format).time, time)

/** A weekday and the day, for labels of a week. */
fun weekday(time: Long, format: Int = Store.state.value.dateFormat) = write("EEE ${dateStyles.pick(format).day}", time)

/** A full date with its time zone; the British locale names European zones (CET) instead of giving offsets. */
fun moment(time: Long, format: Int = Store.state.value.dateFormat): String =
    write(dateStyles.pick(format).full, time)

fun Resources.span(millis: Long): String {
    val minutes = millis.coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> getString(R.string.time_less_than_min)
        minutes < 60 -> getString(R.string.time_min, minutes.toInt())
        minutes < 1440 -> getString(R.string.time_h_min, (minutes / 60).toInt(), (minutes % 60).toInt())
        else -> getString(R.string.time_d_h, (minutes / 1440).toInt(), (minutes / 60 % 24).toInt())
    }
}

@androidx.compose.runtime.Composable
fun span(millis: Long) = androidx.compose.ui.platform.LocalContext.current.resources.span(millis)
