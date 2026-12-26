package click.netzport.ntfyre

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow

/** Watches whether alerts can get through, and says so when they cannot. */
object Watch {
    private const val CHANNEL = "health"
    private const val TAG = "health"

    val health = MutableStateFlow(Health())
    /** Where the phone is; tests tell it. */
    var network: HomeNetwork = Wifi
    private val seen = HashMap<String, Long>()
    /** What was last written to the history, so that only changes are. */
    private var noted = emptyList<String>()

    private fun note(context: Context, health: Health) {
        val now = health.reasons.filter { it.cause.level >= Level.SILENT }.map { "${it.cause} ${it.topics.joinToString()}".trim() } +
            health.away.map { "out of reach $it" }
        // While a connection is being opened, what was wrong is not judged, which is no recovery.
        if (health.pending || now == noted) return
        noted = now
        History.add(context, "state: ${now.joinToString("; ").ifEmpty { "receiving" }}")
    }

    private fun prefs(context: Context) = context.getSharedPreferences("health", Context.MODE_PRIVATE)

    private fun stream(topic: String, back: Boolean) = if (back) "seen:ack:$topic" else "seen:$topic"

    /** Something arrived on a stream. Saved at most once a minute. */
    @Synchronized
    fun seen(context: Context, topic: String, back: Boolean) {
        val id = stream(topic, back)
        val now = Clock.now()
        seen[id] = now
        if (now - prefs(context).getLong(id, 0) >= 60_000) prefs(context).edit { putLong(id, now) }
    }

    /** When something last arrived on a stream. */
    @Synchronized
    fun lastSeen(context: Context, topic: String, back: Boolean): Long = lastSeen(context, stream(topic, back), Clock.now())

    /** Whether the server of a stream is only reachable on a Wi-Fi the phone is not on. */
    fun outOfReach(context: Context, topic: String, back: Boolean): Boolean {
        val state = Store.state.value
        val found = state.topics.find { it.id == topic } ?: return false
        val home = state.homeWifi[if (back) found.ackHost else found.server] ?: return false
        val onWifi = network.connected(context)
        return isAway(home, onWifi, if (onWifi) network.name(context) else null)
    }

    /** A stream nobody has heard of yet counts as heard now, so it gets the usual five minutes. */
    private fun lastSeen(context: Context, id: String, now: Long): Long = seen[id]
        ?: prefs(context).getLong(id, 0).takeIf { it > 0 }
        ?: now.also { prefs(context).edit { putLong(id, now) } }

    @Synchronized
    fun evaluate(context: Context, listeningSince: Long = ListenService.since.takeIf { it > 0 } ?: Clock.now()): Health {
        Store.load(context)
        val topics = Store.state.value.active().topics
        val now = Clock.now()
        val errors = ListenService.errors.value
        val home = Store.state.value.homeWifi
        val onWifi = home.isNotEmpty() && network.connected(context)
        val ssid = if (onWifi) network.name(context) else null
        fun read(topic: Topic, back: Boolean): Stream {
            val server = if (back) topic.ackHost else topic.server
            val away = home[server]?.let { isAway(it, onWifi, ssid) } == true
            // Out of reach counts as heard, so that coming home starts with the usual five minutes.
            if (away) seen(context, topic.id, back)
            val refused = !back && errors[topic.id] in listOf(401, 403)
            val echoLost = back && Pinger.pings.value[Pinger.key(topic)]?.lost == true
            val heard = lastSeen(context, stream(topic.id, back), now)
            val quiet = !back && quietSender(context, topic, away, heard, now)
            return Stream(topic.id, back, heard, refused, away, echoLost, quiet, ListenService.isReconnecting(topic.id, back))
        }
        // Only a connected back channel can answer; a missing connection is reported as such.
        Pinger.tick(context, topics) { topic -> topic.id in ListenService.backConnected.value }
        val streams = topics.flatMap { topic ->
            listOfNotNull(read(topic, false), if (topic.ackTopic.isEmpty()) null else read(topic, true))
        }
        // A server without a topic in use needs no home.
        val homes = topics.flatMap { topic -> listOf(topic.server, topic.ackHost).mapNotNull(home::get).map { topic.id to it } }
        val wifi = if (homes.isEmpty()) null else wifiProblem(homes.map { it.second }, network.access(context), onWifi, ssid)?.let { cause ->
            Reason(cause, if (cause == Cause.WIFI_UNSET) homes.filter { it.second.isBlank() }.map { it.first }.distinct() else emptyList())
        }
        forget(context, streams.map { stream(it.topic, it.back) }.toSet(), topics.map { it.id }.toSet())
        // Without topics there is nothing that could get lost.
        val result = if (topics.isEmpty()) Health() else Health.assess(streams, device(context).copy(wifi = wifi), now, listeningSince)
        health.value = result
        note(context, result)
        notify(context, result)
        follow(context, result, streams, now)
        return result
    }

    /** From when on the sender of [topic] has to be heard, 0 before the first look at it. */
    fun beatSince(context: Context, topic: Topic): Long = prefs(context).getLong(beatKey(topic), 0)

    // The period is part of the key: switching it on or changing it starts the time afresh.
    private fun beatKey(topic: Topic) = "beat:${topic.id}|${topic.beatEvery}"

    private fun quietSender(context: Context, topic: Topic, away: Boolean, lastSeen: Long, now: Long): Boolean {
        val saved = prefs(context)
        val id = beatKey(topic)
        val old = saved.all.keys.filter { it.startsWith("beat:${topic.id}|") && (it != id || topic.beatEvery == 0) }
        if (old.isNotEmpty()) saved.edit { old.forEach(::remove) }
        if (topic.beatEvery == 0) return false
        val before = saved.getLong(id, 0).takeIf { it > 0 }
        val base = beatBase(before, away, lastSeen, now)
        if (base != before) saved.edit { putLong(id, base) }
        return senderQuiet(topic.beatEvery * Timing.current.minute, topic.lastBeat, base, now)
    }

    /** Drops what is kept about streams and senders that are not listened to any more. */
    private fun forget(context: Context, keep: Set<String>, topics: Set<String>) {
        // A sender's time must start afresh when its topic is switched on again.
        val old = prefs(context).all.keys.filter {
            (it.startsWith("seen:") && it !in keep) ||
                (it.startsWith("beat:") && it.removePrefix("beat:").substringBeforeLast('|') !in topics)
        }
        if (old.isEmpty()) return
        old.forEach(seen::remove)
        prefs(context).edit { old.forEach(::remove) }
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

    fun title(context: Context, level: Level): String = context.getString(when (level) {
        Level.OK -> R.string.health_ok
        Level.DEGRADED -> R.string.health_degraded
        Level.SILENT -> R.string.health_silent
        Level.BLIND -> R.string.health_blind
    })

    /** Like [title] of a level, but a quiet sender does not mean that nothing is received. */
    fun title(context: Context, reasons: List<Reason>): String {
        val level = reasons.maxOfOrNull { it.cause.level } ?: Level.OK
        val failures = reasons.filter { it.cause.level == Level.BLIND }
        return if (failures.isNotEmpty() && failures.all { it.cause == Cause.SENDER_QUIET }) context.getString(R.string.health_missing_heartbeat) else title(context, level)
    }

    fun text(context: Context, reason: Reason): String {
        val names = reason.topics.joinToString { id -> Store.state.value.topics.find { it.id == id }?.shownName ?: id }
        return when (reason.cause) {
            Cause.SENDER_QUIET -> context.getString(R.string.why_sender_quiet, names)
            Cause.OFFLINE -> context.getString(R.string.why_offline, names)
            Cause.REFUSED -> context.getString(R.string.why_refused, names)
            Cause.BACK_CHANNEL -> context.getString(R.string.why_back_channel, names)
            Cause.NOTIFICATIONS_OFF -> context.getString(R.string.why_notifications_off)
            Cause.CHANNEL_BLOCKED -> context.getString(R.string.why_channel_blocked)
            Cause.ALARM_VOLUME -> context.getString(R.string.why_alarm_volume)
            Cause.TOTAL_SILENCE -> context.getString(R.string.why_total_silence)
            Cause.FULL_SCREEN -> context.getString(R.string.why_full_screen)
            Cause.PING -> context.getString(R.string.why_ping, names)
            Cause.WIFI_NAME -> context.getString(R.string.why_wifi_name)
            Cause.WIFI_APPROXIMATE -> context.getString(R.string.why_wifi_approximate)
            Cause.LOCATION_OFF -> context.getString(R.string.why_location_off)
            Cause.WIFI_UNREADABLE -> context.getString(R.string.why_wifi_unreadable)
            Cause.WIFI_UNSET -> context.getString(R.string.why_wifi_unset)
            Cause.BATTERY -> context.getString(R.string.why_battery)
            Cause.BACKGROUND -> context.getString(R.string.why_background)
        }
    }

    /** The system setting that solves a reason, or null if it is solved inside the app. */
    // The dialog the Play Store restricts: an app that has to ring needs it, and this one is not there.
    @SuppressLint("BatteryLife")
    fun fix(context: Context, cause: Cause): Intent? {
        val own = "package:${context.packageName}".toUri()
        return when (cause) {
            Cause.OFFLINE -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            Cause.NOTIFICATIONS_OFF, Cause.CHANNEL_BLOCKED ->
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            Cause.ALARM_VOLUME -> Intent(Settings.ACTION_SOUND_SETTINGS)
            Cause.TOTAL_SILENCE -> Intent("android.settings.ZEN_MODE_SETTINGS")
            Cause.FULL_SCREEN ->
                if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own) else null
            Cause.BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, own)
            Cause.BACKGROUND, Cause.WIFI_NAME, Cause.WIFI_APPROXIMATE -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
            Cause.LOCATION_OFF -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            Cause.REFUSED, Cause.BACK_CHANNEL, Cause.PING, Cause.SENDER_QUIET, Cause.WIFI_UNREADABLE, Cause.WIFI_UNSET -> null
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
                prefs(context).edit { remove("notified") }
            }
            return
        }
        val now = bad.joinToString { it.cause.name }
        if (now == before) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = bad.joinToString("\n") { text(context, it) }
        manager.notify(
            TAG, 1,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.sym_warning)
                .setContentTitle(title(context, Level.SILENT))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setSilent(true)
                .build(),
        )
        prefs(context).edit { putString("notified", now) }
    }

    /** Receiving nothing: an alert of its own that gets more urgent until somebody reacts. See [Outage]. */
    private fun follow(context: Context, health: Health, streams: List<Stream>, now: Long) {
        val saved = prefs(context)
        val current = saved.getLong("outage.start", 0).takeIf { it > 0 }?.let { start ->
            Outage(
                start, Escalation(saved.getInt("outage.stage", 0), saved.getLong("outage.since", start)),
                saved.getStringSet("outage.covers", null).orEmpty(), saved.getLong("outage.trying", 0),
            )
        }
        val alert = Store.state.value.alerts.find { it.key == Alerts.CONNECTION }
        // Without the service there is nobody to try again.
        val next = Outage.next(current, health, streams, alert, now, canRetry = ListenService.since > 0)
        val outage = next.outage
        saved.edit {
            if (outage == null) remove("outage.start").remove("outage.stage").remove("outage.since").remove("outage.covers").remove("outage.trying")
            else putLong("outage.start", outage.start).putInt("outage.stage", outage.escalation.stage)
                .putLong("outage.since", outage.escalation.since).putStringSet("outage.covers", outage.covers)
                .putLong("outage.trying", outage.trying)
        }

        next.raise?.let { priority ->
            History.add(context, "not receiving: alert with priority $priority")
            val blind = health.reasons.filter { it.cause.level == Level.BLIND }
            val names = blind.flatMap { it.topics }.distinct()
                .joinToString { id -> Store.state.value.topics.find { it.id == id }?.shownName ?: id }
            val refused = if (blind.any { it.cause == Cause.REFUSED }) context.getString(R.string.outage_refused) else ""
            val quiet = blind.all { it.cause == Cause.SENDER_QUIET }
            // A quiet sender has been quiet since its last sign of life, not just since we noticed.
            val since = Store.state.value.topics
                .filter { quiet && it.lastBeat > 0 && it.id in blind.flatMap { reason -> reason.topics } }
                .minOfOrNull { it.lastBeat } ?: outage!!.start
            // A single quiet sender lends the alert its look, and the alert leads to it.
            val about = blind.flatMap { it.topics }.distinct().singleOrNull().takeIf { quiet }.orEmpty()
            Alerts.raise(
                context, priority, title(context, blind),
                context.getString(if (quiet) R.string.outage_quiet else R.string.outage_blind, names, context.resources.span(now - since), refused), about,
            )
        }
        next.wakeAt?.let { setAlarm(context, "escalate", it) }
        if (next.retry.isNotEmpty()) ListenService.tryOnceMore(next.retry)
        if (next.settle) {
            if (outage == null) context.getSystemService(AlarmManager::class.java).cancel(alarm(context, "escalate"))
            if (alert != null && alert.status != Status.DONE) {
                History.add(context, if (outage == null) "receiving again: alert closed" else "something else failed: alert closed")
                Alerts.done(context, alert.key, by = "Ntfyre")
            }
        }
    }

    private fun alarm(context: Context, action: String) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun setAlarm(context: Context, action: String, at: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context, action))
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(context, action))
    }

    /** After a reboot or update no notification is left, whatever was posted before. */
    fun repost(context: Context) = prefs(context).edit { remove("notified") }

    /** The watchdog: looks again in a quarter of an hour, even if the app is asleep or gone by then. */
    fun schedule(context: Context) = setAlarm(context, "health", Clock.now() + Timing.current.watchdog)

    fun stop(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context, "health"))
        evaluate(context)
    }
}
