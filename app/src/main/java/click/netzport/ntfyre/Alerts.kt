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
        // The connection may still deliver while its topic is being switched off.
        if (Store.state.value.isOff(topic.id)) return
        val event = json.optString("event")
        val id = json.optString("id")
        val sequence = json.optString("sequence_id").ifEmpty { id }

        if (event == "message_delete" || event == "message_clear") {
            Store.state.value.withdrawn(topic.id, sequence)?.let { done(context, it.key, by = "sender") }
            return
        }
        if (event != "message") return

        val time = json.optLong("time") * 1000
        val message = json.optString("message")
        val priority = json.optInt("priority", 3)
        val tags = json.optJSONArray("tags")?.let { list -> List(list.length()) { list.getString(it) } }.orEmpty()
        if (isHeartbeat(priority, tags)) {
            Store.update(context) { state ->
                state.copy(topics = state.topics.map {
                    if (it.id != topic.id) it
                    // A server clock running ahead must not buy the sender extra time.
                    else it.heard(id, json.optLong("time")).beaten(minOf(time, Clock.now()))
                })
            }
            // Ends a "quiet sender" right away.
            Watch.evaluate(context)
            return
        }
        if (isInvite(priority, tags)) {
            Store.update(context) { it.invited(topic.id, id, json.optLong("time"), message) }
            return
        }
        // An alert counts as a sign of life too. A server clock running ahead must not buy extra time.
        Store.update(context) { it.alive(topic.id, minOf(time, Clock.now())) }
        if (topic.beatEvery > 0) Watch.evaluate(context)
        val received = Message(id, sequence, json.optLong("time"), json.optString("title"), message, priority,
            markdown = json.optString("content_type").startsWith("text/markdown"))
        if (stateTitle(received.title)?.resolved == true) {
            var close: Alert? = null
            Store.update(context) { state -> state.resolved(topic.id, received).also { close = it.close }.state }
            close?.let { done(context, it.key, by = "sender") }
            return
        }
        var result: Received? = null
        Store.update(context) { state ->
            state.received(topic.id, received, Clock.now()).also { result = it }.state
        }
        result?.let { it.ring?.let { alert -> Notifications.current.show(context, alert, it.silent) } }
        BackChannel.apply(context, alertKey(topic.id, received))
    }

    /** The app's own alert about receiving nothing, and the pseudo topic it lives in. */
    const val CONNECTION = "$OWN_TOPIC#connection"

    /** Whether there is anybody to tell, or it is the app's own alert. */
    fun ackable(state: State, alert: Alert) = alert.topicId == OWN_TOPIC ||
        state.topics.any { it.id == alert.topicId && it.ackTopic.isNotEmpty() }

    /** Raises the app's own alert, or moves it up to [priority]. */
    fun raise(context: Context, priority: Int, title: String, message: String, about: String = "") {
        val now = Clock.now()
        Store.update(context) { state ->
            val alert = outageAlert(state.alerts.find { it.key == CONNECTION }, priority, message, now, title, about)
            state.copy(alerts = state.alerts.filter { it.key != CONNECTION } + alert)
        }
        Store.state.value.alerts.find { it.key == CONNECTION }?.let { Notifications.current.show(context, it) }
    }

    /** Acknowledge: tell the others over the back channel. */
    fun work(context: Context, key: String) {
        val state = Store.state.value
        val alert = state.alerts.find { it.key == key } ?: return
        if (alert.topicId == OWN_TOPIC) {
            acknowledged(context, key, state.userName(), Clock.now(), mine = true)
            return
        }
        val topic = state.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = state.userName(topic)
        val at = Clock.now()
        acknowledged(context, key, by, at, mine = true)
        BackChannel.ack(context, topic, alert, by, at)
    }

    /** Marks an alert as being worked on and stops its ringing. */
    fun acknowledged(context: Context, key: String, by: String, at: Long, mine: Boolean = false) {
        change(context, key) { it.acknowledgedBy(by, at, mine) }
        Notifications.current.cancel(context, key)
    }

    /** Hand an acknowledged alert back and tell the others. */
    fun release(context: Context, key: String) {
        val state = Store.state.value
        val alert = state.alerts.find { it.key == key && it.status == Status.WORKING } ?: return
        if (alert.topicId == OWN_TOPIC) {
            released(context, key, alert.ackBy, Clock.now())
            return
        }
        val topic = state.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = alert.ackBy
        val at = Clock.now()
        released(context, key, by, at)
        BackChannel.release(context, topic, alert, by, at)
    }

    /** Puts an alert back among the open ones. Nobody is on it any more, so it rings again. */
    fun released(context: Context, key: String, by: String, at: Long) {
        change(context, key) { it.handedBack(by, at, Clock.now()) }
        Store.state.value.alerts.find { it.key == key }?.let { Notifications.current.show(context, it) }
    }

    fun done(context: Context, key: String, by: String? = null) = set(context, key, Status.DONE, 0, by)
    fun reopen(context: Context, key: String) = set(context, key, Status.OPEN, 0)
    fun mute(context: Context, key: String, until: Long) {
        set(context, key, Status.MUTED, until)
        schedule(context)
    }

    /** Subscribes a topic elsewhere. Notifications carry the old keys, so they are raised anew. */
    fun move(context: Context, id: String, server: String, name: String) {
        // The key changes with the topic, so remember which alarms were ringing under the new one.
        val ringing = Alarm.current.ringing.value.filter { it.startsWith("$id#") }.map { "$server/$name" + it.removePrefix(id) }
        Store.state.value.alerts.filter { it.topicId == id }.forEach { Notifications.current.cancel(context, it.key) }
        Notifications.current.cancelSummary(context, id)
        Store.update(context) { it.moved(id, server, name, Clock.now() / 1000) }
        val moved = topicId(server, name)
        Store.state.value.alerts.filter { it.topicId == moved && it.status == Status.OPEN }
            .forEach { Notifications.current.show(context, it, silent = true, alarm = it.key in ringing) }
        ListenService.sync(context)
        Watch.evaluate(context)
    }

    /** Switches a topic off or on. Off takes its notifications and siren along. */
    fun switch(context: Context, id: String, on: Boolean) {
        Store.update(context) { it.switched(id, on, Clock.now()) }
        val own = Store.state.value.alerts.filter { it.topicId == id }
        if (on) {
            Notifications.current.restore(context, own)
            schedule(context)
        } else {
            own.forEach { Notifications.current.cancel(context, it.key) }
            Notifications.current.cancelSummary(context, id)
        }
        ListenService.sync(context)
        Watch.evaluate(context)
    }

    fun cleanClosed(context: Context) {
        // A closed outage alert restarts the escalation; let that be noted while it is still there.
        Watch.evaluate(context)
        Store.update(context) { it.withoutClosed() }
    }

    fun resetStats(context: Context) = Store.update(context) { it.withStatsReset() }

    /** Brings back every alert whose mute has run out. Only the most urgent one makes a sound. */
    fun wake(context: Context, onStart: Boolean = false) {
        Store.load(context)
        val now = Clock.now()
        var due = emptyList<Waking>()
        Store.update(context) { state ->
            due = state.waking(now, if (onStart) LATE_WAKE_MILLIS else Long.MAX_VALUE)
            val byKey = due.associate { it.alert.key to it.alert }
            state.copy(alerts = state.alerts.map { byKey[it.key] ?: it })
        }
        // At the start of the service: an alert whose mute ended while the app was not running (an
        // update, a restart, a phone that was off) must not ring at a time nobody expects. It is open
        // again, quietly. Of those that ring, only the most urgent makes a sound.
        var rung = 0
        due.forEach { (alert, late) ->
            val silent = late || (rung > 0 && alert.priority < 5)
            if (!late) rung++
            Notifications.current.show(context, alert, silent = silent, alarm = !late)
        }
        schedule(context)
    }

    /** One system alarm for the next mute that ends. */
    private fun schedule(context: Context) {
        val next = Store.state.value.active().alerts
            .filter { it.status == Status.MUTED && it.mutedUntil != FOREVER }
            .minOfOrNull { it.mutedUntil } ?: return
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, ActionReceiver::class.java).setAction("wake"), PendingIntent.FLAG_IMMUTABLE,
        )
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, intent)
    }

    fun tomorrowMorning(now: Long = Clock.now()): Long = Calendar.getInstance().apply {
        timeInMillis = now
        // In the small hours "tomorrow morning" means this morning.
        if (get(Calendar.HOUR_OF_DAY) >= 5) add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun change(context: Context, key: String, to: (Alert) -> Alert) {
        Store.update(context) { state -> state.copy(alerts = state.alerts.map { if (it.key == key) to(it) else it }) }
    }

    private fun set(context: Context, key: String, status: Status, mutedUntil: Long, by: String? = null) {
        val state = Store.state.value
        val topic = state.topics.find { t -> t.id == state.alerts.find { it.key == key }?.topicId }
        change(context, key) { it.changedTo(status, mutedUntil, by ?: state.userName(topic), Clock.now()) }
        Notifications.current.cancel(context, key)
    }
}
