package click.netzport.ntfyre

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow

/** Watches whether alerts can get through, and says so when they cannot. */
object Watch {
    private const val CHANNEL = "health"
    private const val TAG = "health"
    private const val INTERVAL = 15 * 60_000L

    val health = MutableStateFlow(Health())
    private val seen = HashMap<String, Long>()

    private fun prefs(context: Context) = context.getSharedPreferences("health", Context.MODE_PRIVATE)

    private fun stream(topic: String, back: Boolean) = if (back) "seen:ack:$topic" else "seen:$topic"

    /** Something arrived on a stream. Saved at most once a minute. */
    @Synchronized
    fun seen(context: Context, topic: String, back: Boolean) {
        val id = stream(topic, back)
        val now = System.currentTimeMillis()
        seen[id] = now
        if (now - prefs(context).getLong(id, 0) >= 60_000) prefs(context).edit().putLong(id, now).apply()
    }

    /** A stream nobody has heard of yet counts as heard now, so it gets the usual five minutes. */
    private fun lastSeen(context: Context, id: String, now: Long): Long = seen[id]
        ?: prefs(context).getLong(id, 0).takeIf { it > 0 }
        ?: now.also { prefs(context).edit().putLong(id, now).apply() }

    @Synchronized
    fun evaluate(context: Context, listeningSince: Long = ListenService.since.takeIf { it > 0 } ?: System.currentTimeMillis()): Health {
        Store.load(context)
        val topics = Store.state.value.topics
        val now = System.currentTimeMillis()
        val errors = ListenService.errors.value
        val streams = topics.flatMap { topic ->
            listOfNotNull(
                Stream(topic.id, false, lastSeen(context, stream(topic.id, false), now), errors[topic.id] in listOf(401, 403)),
                if (topic.ackTopic.isEmpty()) null else Stream(topic.id, true, lastSeen(context, stream(topic.id, true), now)),
            )
        }
        forget(context, streams.map { stream(it.topic, it.back) }.toSet())
        // Without topics there is nothing that could get lost.
        val result = if (topics.isEmpty()) Health() else Health.assess(streams, device(context), now, listeningSince)
        health.value = result
        notify(context, result)
        return result
    }

    private fun forget(context: Context, keep: Set<String>) {
        val old = prefs(context).all.keys.filter { it.startsWith("seen:") && it !in keep }
        if (old.isEmpty()) return
        old.forEach(seen::remove)
        prefs(context).edit().apply { old.forEach(::remove) }.apply()
    }

    private fun device(context: Context): Device {
        val notifications = context.getSystemService(NotificationManager::class.java)
        return Device(
            notifications = notifications.areNotificationsEnabled(),
            channels = listOf("siren", "high").none {
                notifications.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_NONE
            },
            alarmVolume = context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM) > 0,
            totalSilence = notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE,
            fullScreen = Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent(),
            batteryExempt = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
            backgroundFree = !context.getSystemService(ActivityManager::class.java).isBackgroundRestricted,
        )
    }

    fun title(level: Level) = when (level) {
        Level.OK -> "Ntfyre is listening"
        Level.DEGRADED -> "Listening, with limitations"
        Level.SILENT -> "Alerts would be silent"
        Level.BLIND -> "Not receiving alerts"
    }

    fun text(reason: Reason): String {
        val names = reason.topics.joinToString { id -> Store.state.value.topics.find { it.id == id }?.name ?: id }
        return when (reason.cause) {
            Cause.OFFLINE -> "No connection for over 5 minutes: $names"
            Cause.REFUSED -> "The server refuses: $names"
            Cause.BACK_CHANNEL -> "Back channel not connected: $names"
            Cause.NOTIFICATIONS_OFF -> "Notifications are turned off"
            Cause.CHANNEL_BLOCKED -> "Important notification categories are blocked"
            Cause.ALARM_VOLUME -> "Alarm volume is zero"
            Cause.TOTAL_SILENCE -> "Do Not Disturb blocks everything"
            Cause.FULL_SCREEN -> "Full-screen alarms are not allowed"
            Cause.BATTERY -> "Battery optimisation may stop the app"
            Cause.BACKGROUND -> "Background use is restricted"
        }
    }

    /** The system setting that solves a reason, or null if it is solved inside the app. */
    fun fix(context: Context, cause: Cause): Intent? {
        val own = Uri.parse("package:${context.packageName}")
        return when (cause) {
            Cause.OFFLINE -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            Cause.NOTIFICATIONS_OFF, Cause.CHANNEL_BLOCKED ->
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            Cause.ALARM_VOLUME -> Intent(Settings.ACTION_SOUND_SETTINGS)
            Cause.TOTAL_SILENCE -> Intent("android.settings.ZEN_MODE_SETTINGS")
            Cause.FULL_SCREEN ->
                if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own) else null
            Cause.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, own)
            Cause.BACKGROUND -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
            Cause.REFUSED, Cause.BACK_CHANNEL -> null
        }
    }

    /** One notification per disruption; it goes away by itself on recovery. */
    private fun notify(context: Context, health: Health) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val bad = health.reasons.filter { it.cause.level >= Level.SILENT }
        val before = prefs(context).getString("notified", null)
        if (bad.isEmpty()) {
            // While a restarted service is still connecting, nothing has recovered yet.
            if (!health.pending && before != null) {
                manager.cancel(TAG, 1)
                prefs(context).edit().remove("notified").apply()
            }
            return
        }
        val now = "${health.level}|${bad.joinToString { "${it.cause}${it.topics}" }}"
        if (now == before) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Connection problems", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = bad.joinToString("\n", transform = ::text)
        manager.notify(
            TAG, 1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.sym_warning)
                .setContentTitle(title(health.level))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                // Only going blind makes a sound, and only once.
                .setSilent(health.level < Level.BLIND)
                .setOnlyAlertOnce(before?.startsWith(Level.BLIND.name) == true)
                .build(),
        )
        prefs(context).edit().putString("notified", now).apply()
    }

    private fun alarm(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction("health"), PendingIntent.FLAG_IMMUTABLE,
    )

    /** The watchdog: looks again in a quarter of an hour, even if the app is asleep or gone by then. */
    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + INTERVAL
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context))
    }

    fun stop(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        evaluate(context)
    }
}
