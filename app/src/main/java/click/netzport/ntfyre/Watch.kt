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
        val blind = result.reasons.filter { it.cause.level == Level.BLIND }
        // While a restarted service is still connecting, nothing has recovered yet.
        if (blind.isNotEmpty()) escalate(context, blind, streams, now) else if (!result.pending) recover(context)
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

    /** One silent notification while alerts would not be heard; it goes away by itself. */
    private fun notify(context: Context, health: Health) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val bad = health.reasons.filter { it.cause.level == Level.SILENT }
        val before = prefs(context).getString("notified", null)
        if (bad.isEmpty()) {
            if (before != null) {
                manager.cancel(TAG, 1)
                prefs(context).edit().remove("notified").apply()
            }
            return
        }
        val now = bad.joinToString { it.cause.name }
        if (now == before) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Connection problems", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = bad.joinToString("\n", transform = ::text)
        manager.notify(
            TAG, 1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.sym_warning)
                .setContentTitle(title(Level.SILENT))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setSilent(true)
                .build(),
        )
        prefs(context).edit().putString("notified", now).apply()
    }

    /** Receiving nothing: an alert of its own that gets more urgent until somebody reacts. */
    private fun escalate(context: Context, blind: List<Reason>, streams: List<Stream>, now: Long) {
        val saved = prefs(context)
        val topics = blind.flatMap { it.topics }.toSet()
        val start = saved.getLong("outage.start", 0).takeIf { it > 0 }
            ?: streams.filter { !it.back && it.topic in topics }.minOf { it.lastSeen }
        val alert = Store.state.value.alerts.find { it.key == Alerts.CONNECTION }
        val before = Escalation(saved.getInt("outage.stage", 0), saved.getLong("outage.since", start))
        val after = before.next(alert?.status, alert?.closedAt ?: 0, alert?.rangAt ?: 0, now)
        saved.edit().putLong("outage.start", start).putInt("outage.stage", after.stage).putLong("outage.since", after.since).apply()
        if (after.stage > before.stage) {
            val names = topics.joinToString { id -> Store.state.value.topics.find { it.id == id }?.name ?: id }
            val refused = if (blind.any { it.cause == Cause.REFUSED }) " The server refuses the login." else ""
            Alerts.raise(context, after.stage, "Nothing from $names for ${span(now - start)}.$refused")
        }
        // Only for a step still to come: a time in the past would fire at once, over and over.
        val next = after.since + Escalation.STEP
        if (after.stage < Escalation.TOP && next > now) setAlarm(context, "escalate", next)
    }

    /** Receiving again: the alert is settled and the count starts from zero next time. */
    private fun recover(context: Context) {
        if (!prefs(context).contains("outage.start")) return
        prefs(context).edit().remove("outage.start").remove("outage.stage").remove("outage.since").apply()
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context, "escalate"))
        val alert = Store.state.value.alerts.find { it.key == Alerts.CONNECTION } ?: return
        if (alert.status != Status.DONE) Alerts.done(context, alert.key, by = "Ntfyre")
    }

    private fun alarm(context: Context, action: String) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun setAlarm(context: Context, action: String, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context, action))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context, action))
    }

    /** The watchdog: looks again in a quarter of an hour, even if the app is asleep or gone by then. */
    fun schedule(context: Context) = setAlarm(context, "health", System.currentTimeMillis() + INTERVAL)

    fun stop(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context, "health"))
        evaluate(context)
    }
}
