package click.netzport.ntfyre

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat

object Notifier {
    /** The notification Android demands for the connection; the user can hide it in the settings of this channel. */
    const val SERVICE_CHANNEL = "service"
    private const val SUMMARY = 2

    fun createChannels(context: Context) {
        // Silent on purpose: Siren provides sound and vibration.
        val alarm = NotificationChannel("siren", context.getString(R.string.channel_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            enableVibration(false)
        }
        manager(context).deleteNotificationChannel("alarm")
        // Tried and dropped: a channel made blocked is not hidden, Android shows the service anyway.
        manager(context).deleteNotificationChannel("connection")
        manager(context).deleteNotificationChannel("connection_hidden")
        manager(context).createNotificationChannels(listOf(
            alarm,
            NotificationChannel("high", context.getString(R.string.channel_high), NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel("normal", context.getString(R.string.channel_normal), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel("quiet", context.getString(R.string.channel_quiet), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(SERVICE_CHANNEL, context.getString(R.string.channel_connection), NotificationManager.IMPORTANCE_MIN),
        ))
    }

    /**
     * The text under the title. A notification cannot show Markdown: with a title of its own, that is
     * enough; without one, the text goes in without the marks.
     */
    fun notificationText(alert: Alert): String = when {
        !alert.markdown -> alert.message
        alert.titled -> ""
        else -> stripMarkdown(alert.message)
    }

    /** [alarm] false shows a priority 5 alert without siren and alarm screen. */
    fun show(context: Context, alert: Alert, silent: Boolean = false, alarm: Boolean = true) {
        if (Store.state.value.isOff(alert.topicId)) return
        val channel = when (alert.priority) {
            5 -> "siren"
            4 -> "high"
            3 -> "normal"
            else -> "quiet"
        }
        val topic = Store.state.value.topics.find { it.id == alert.look }
        val body = notificationText(alert)
        val open = openAlert(context, alert.key)
        // Ringing starts first, so that the alarm screen finds the alert.
        if (alert.priority == 5 && alarm) Alarm.current.start(context, alert.key, topic?.tone ?: 0)
        val alarmScreen = PendingIntent.getActivity(
            context, 1, Intent(context, AlarmActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(alert.icon(topic))
            .setColor(palette.pick(topic?.color ?: 0).toInt())
            .setContentTitle(if (alert.count > 1) "${alert.title} (${alert.count}×)" else alert.title)
            .setContentText(body)
            .setSubText(topic?.shownName)
            .setGroup(alert.topicId)
            .setSilent(silent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(open)
            // Swiping the notification away stops the siren; the alert stays open.
            .setDeleteIntent(action(context, alert.key, "silence"))
            .apply { if (Alerts.ackable(Store.state.value, alert)) addAction(0, context.getString(R.string.ack), action(context, alert.key, "work")) }
            .addAction(0, context.getString(R.string.action_mute_1h), action(context, alert.key, "mute"))
            .addAction(0, context.getString(R.string.close), action(context, alert.key, "done"))
            .apply {
                if (alert.priority == 5) {
                    // As an alarm it passes Do Not Disturb and may take over a locked or dark screen.
                    setCategory(NotificationCompat.CATEGORY_ALARM)
                    if (alarm) setFullScreenIntent(alarmScreen, true)
                }
            }
            .build()
        manager(context).notify(alert.key, 1, notification)
        summarize(context, alert.topicId, channel)
    }

    /**
     * Shows the open alerts again, without sound or siren: a reboot takes all notifications.
     * Not all of them, as Android drops new ones from an app that already shows too many.
     */
    fun restore(context: Context, alerts: List<Alert> = Store.state.value.active().alerts) {
        createChannels(context)
        alerts.filter { it.status == Status.OPEN }
            .sortedByDescending { it.priority }.take(RESTORE_LIMIT)
            .forEach { show(context, it, silent = true, alarm = false) }
    }

    private const val RESTORE_LIMIT = 20

    /** One collapsible bundle per topic. Only the alerts themselves make sound. */
    private fun summarize(context: Context, topicId: String, channel: String) {
        val state = Store.state.value
        val topic = state.topics.find { it.id == topicId }
        val open = state.alerts.filter { it.topicId == topicId && it.status == Status.OPEN }
        val style = NotificationCompat.InboxStyle()
        open.take(5).forEach { style.addLine(it.title) }
        val summary = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icons.pick(topic?.symbol ?: 0))
            .setColor(palette.pick(topic?.color ?: 0).toInt())
            .setContentTitle(topic?.shownName ?: "Ntfyre")
            .setContentText(
                if (Flood.silenced(state.history.filter { it.topicId == topicId }, Clock.now()).isNotEmpty())
                    context.getString(R.string.summary_open_flood, open.size)
                else context.getString(R.string.summary_open, open.size),
            )
            .setStyle(style)
            .setGroup(topicId)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
        manager(context).notify(topicId, SUMMARY, summary)
    }

    fun cancelSummary(context: Context, topicId: String) = manager(context).cancel(topicId, SUMMARY)

    fun cancel(context: Context, key: String) {
        Alarm.current.stop(key)
        manager(context).cancel(key, 1)
        // Remove the bundle together with its last alert.
        val topicId = Store.state.value.alerts.find { it.key == key }?.topicId ?: return
        if (Store.state.value.alerts.none { it.topicId == topicId && it.status == Status.OPEN }) {
            manager(context).cancel(topicId, SUMMARY)
        }
    }

    /** Opens the app on the list, with this alert in view. The data keeps each alert's intent apart. */
    private fun openAlert(context: Context, key: String) = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java)
            .setData(Uri.fromParts("open", key, null))
            .putExtra(MainActivity.EXTRA_ALERT, key),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, key: String, name: String): PendingIntent {
        val intent = Intent(context, ActionReceiver::class.java)
            .setAction(name)
            .setData(Uri.fromParts("alert", key, null))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
