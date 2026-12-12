package click.netzport.ntfyre

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.Calendar

/** Rules for what happens to an incoming message and to the user's decision. */
object Alerts {
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        val event = json.optString("event")
        val id = json.optString("id")
        val sequence = json.optString("sequence_id").ifEmpty { id }

        if (event == "message_delete" || event == "message_clear") {
            val key = "${topic.id}#$sequence"
            if (Store.state.value.alerts.any { it.key == key }) done(context, key, by = "sender")
            return
        }
        if (event != "message") return

        val time = json.optLong("time") * 1000
        val title = json.optString("title").ifEmpty { topic.name }
        val message = json.optString("message")
        val priority = json.optInt("priority", 3)
        // Updates share a sequence id; plain repeats are recognised by identical title.
        val key = if (sequence != id) "${topic.id}#$sequence"
        else "${topic.id}#${json.optString("title").ifEmpty { message }}"

        var ring: Alert? = null
        var silent = false
        Store.update(context) { state ->
            val old = state.alerts.find { it.key == key }
            if (old?.lastId == id) return@update state
            val now = System.currentTimeMillis()
            val muted = old?.status == Status.MUTED && old.mutedUntil > now
            val status = when {
                muted -> Status.MUTED
                old?.status == Status.WORKING -> Status.WORKING
                else -> Status.OPEN
            }
            // A done alert that returns is reopened. Its return is news, so it may ring at once.
            val reopened = old?.status == Status.DONE
            val lastRang = if (old == null || reopened) 0 else old.rangAt
            val others = state.alerts.filterNot { it.key == key }
            silent = status == Status.OPEN && Flood.silences(
                priority,
                lastRang,
                others.filter { it.topicId == topic.id }.map { it.rangAt },
                now,
            )
            val alert = Alert(
                key, topic.id, title, message, priority, time, (old?.count ?: 0) + 1, status,
                if (muted) old!!.mutedUntil else 0, id,
                if (status == Status.OPEN && !silent) now else lastRang,
                reopened || (old?.reopened == true),
                if (status == Status.WORKING) old?.ackBy.orEmpty() else "",
                if (old == null || reopened) time else old.openedAt,
                if (status == Status.WORKING) old?.ackAt ?: 0 else 0,
                // Muted forever stays filed, however often it repeats.
                if (status == Status.MUTED) old?.closedAt ?: 0 else 0,
                if (status == Status.MUTED) old?.closedBy.orEmpty() else "",
                if (reopened) 0 else old?.firstAckAt ?: 0,
                if (status == Status.WORKING) old?.takenFrom.orEmpty() else "",
                if (reopened) 0 else old?.releasedAt ?: 0,
                if (reopened || status == Status.WORKING) "" else old?.releasedBy.orEmpty(),
                status == Status.WORKING && old?.mine == true,
            )
            if (status == Status.OPEN) ring = alert
            state.copy(
                alerts = others + alert,
                history = state.history + Event(time, priority, topic.id, silent, title),
                topics = state.topics.map { if (it.id == topic.id) it.copy(since = json.optLong("time")) else it },
            )
        }
        ring?.let { Notifier.show(context, it, silent) }
        BackChannel.apply(context, key)
    }

    /** The app's own alert about receiving nothing, and the pseudo topic it lives in. */
    const val OWN_TOPIC = "ntfyre"
    const val CONNECTION = "$OWN_TOPIC#connection"

    /** Whether there is anybody to tell, or it is the app's own alert. */
    fun ackable(state: State, alert: Alert) = alert.topicId == OWN_TOPIC ||
        state.topics.any { it.id == alert.topicId && it.ackTopic.isNotEmpty() }

    /** Raises the app's own alert, or moves it up to [priority]. */
    fun raise(context: Context, priority: Int, message: String) {
        val now = System.currentTimeMillis()
        Store.update(context) { state ->
            val old = state.alerts.find { it.key == CONNECTION }
            val alert = if (old == null || old.status == Status.DONE) Alert(
                key = CONNECTION, topicId = OWN_TOPIC, title = "Not receiving alerts", message = message, priority = priority,
                time = now, count = 1, status = Status.OPEN, mutedUntil = 0, lastId = "", rangAt = now, openedAt = now,
            ) else old.copy(priority = priority, message = message, time = now, rangAt = now)
            state.copy(alerts = state.alerts.filter { it.key != CONNECTION } + alert)
        }
        Store.state.value.alerts.find { it.key == CONNECTION }?.let { Notifier.show(context, it) }
    }

    /** Acknowledge: tell the others over the back channel. */
    fun work(context: Context, key: String) {
        val state = Store.state.value
        val alert = state.alerts.find { it.key == key } ?: return
        if (alert.topicId == OWN_TOPIC) {
            acknowledged(context, key, state.userName(), System.currentTimeMillis(), mine = true)
            return
        }
        val topic = state.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = state.userName(topic)
        val at = System.currentTimeMillis()
        acknowledged(context, key, by, at, mine = true)
        BackChannel.ack(context, topic, alert, by, at)
    }

    /** Marks an alert as being worked on and stops its ringing. */
    fun acknowledged(context: Context, key: String, by: String, at: Long, mine: Boolean = false) {
        Store.update(context) { state ->
            state.copy(alerts = state.alerts.map {
                if (it.key != key) return@map it
                val takeover = it.status == Status.WORKING && it.ackBy != by
                it.copy(
                    ackBy = by,
                    ackAt = at,
                    firstAckAt = if (it.firstAckAt > 0) it.firstAckAt else at,
                    releasedBy = "",
                    mine = mine,
                    takenFrom = if (takeover) it.ackBy else "",
                )
            })
        }
        set(context, key, Status.WORKING, 0)
    }

    /** Hand an acknowledged alert back and tell the others. */
    fun release(context: Context, key: String) {
        val state = Store.state.value
        val alert = state.alerts.find { it.key == key && it.status == Status.WORKING } ?: return
        if (alert.topicId == OWN_TOPIC) {
            released(context, key, alert.ackBy, System.currentTimeMillis())
            return
        }
        val topic = state.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = alert.ackBy
        val at = System.currentTimeMillis()
        released(context, key, by, at)
        BackChannel.release(context, topic, alert, by, at)
    }

    /** Puts an alert back among the open ones. Nobody is on it any more, so it rings again. */
    fun released(context: Context, key: String, by: String, at: Long) {
        Store.update(context) { state ->
            state.copy(alerts = state.alerts.map {
                if (it.key != key) it
                else it.copy(
                    status = Status.OPEN, ackBy = "", ackAt = 0, takenFrom = "", releasedAt = at, releasedBy = by,
                    rangAt = System.currentTimeMillis(),
                )
            })
        }
        Store.state.value.alerts.find { it.key == key }?.let { Notifier.show(context, it) }
    }

    fun done(context: Context, key: String, by: String? = null) = set(context, key, Status.DONE, 0, by)
    fun reopen(context: Context, key: String) = set(context, key, Status.OPEN, 0)
    fun mute(context: Context, key: String, until: Long) {
        set(context, key, Status.MUTED, until)
        schedule(context)
    }

    /** Brings back every alert whose mute has run out. Only the most urgent one makes a sound. */
    fun wake(context: Context) {
        Store.load(context)
        val now = System.currentTimeMillis()
        var due = emptyList<Alert>()
        Store.update(context) { state ->
            due = state.alerts.filter { it.status == Status.MUTED && it.mutedUntil <= now }
                .sortedByDescending { it.priority }
                .map { it.copy(status = Status.OPEN, mutedUntil = 0, rangAt = now) }
            val byKey = due.associateBy { it.key }
            state.copy(alerts = state.alerts.map { byKey[it.key] ?: it })
        }
        due.forEachIndexed { index, alert -> Notifier.show(context, alert, silent = index > 0 && alert.priority < 5) }
        schedule(context)
    }

    /** One system alarm for the next mute that ends. */
    private fun schedule(context: Context) {
        val next = Store.state.value.alerts
            .filter { it.status == Status.MUTED && it.mutedUntil != FOREVER }
            .minOfOrNull { it.mutedUntil } ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ActionReceiver::class.java).setAction("wake"), PendingIntent.FLAG_IMMUTABLE,
        )
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
    }

    fun tomorrowMorning(): Long = Calendar.getInstance().apply {
        // In the small hours "tomorrow morning" means this morning.
        if (get(Calendar.HOUR_OF_DAY) >= 5) add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
    }.timeInMillis

    private fun set(context: Context, key: String, status: Status, mutedUntil: Long, by: String? = null) {
        Store.update(context) { state ->
            state.copy(alerts = state.alerts.map {
                if (it.key != key) return@map it
                val closes = status == Status.DONE || mutedUntil == FOREVER
                it.copy(
                    status = status,
                    mutedUntil = mutedUntil,
                    closedAt = if (closes) System.currentTimeMillis() else 0,
                    closedBy = if (closes) by ?: state.userName(state.topics.find { t -> t.id == it.topicId }) else "",
                )
            })
        }
        Notifier.cancel(context, key)
    }
}
