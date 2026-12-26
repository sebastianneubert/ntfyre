package click.netzport.ntfyre

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.util.Calendar

/** The alerts of the app. */
object Alerts : AlertActions() {
    /** The app's own alert about receiving nothing, and the pseudo topic it lives in. */
    const val CONNECTION = "$OWN_TOPIC#connection"
}

/** Has [ActionReceiver] called when the next mute ends. */
private fun wakeByAlarm(context: Context, at: Long) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val intent = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction("wake"), PendingIntent.FLAG_IMMUTABLE,
    )
    if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
}

/**
 * What happens to an incoming message and to the user's decision. The rules are pure and in the state;
 * this ties them to the rest of the app, which is handed in, so that tests can stand in for it. The
 * app has one, [Alerts].
 */
open class AlertActions(
    private val state: () -> State = { Store.state.value },
    private val update: (Context, (State) -> State) -> Unit = { context, edit -> Store.update(context, change = edit) },
    private val load: (Context) -> Unit = { Store.load(it) },
    private val notifications: () -> Notifications = { Notifications.current },
    private val alarm: () -> Alarm = { Alarm.current },
    private val backChannel: () -> ResponseChannel = { BackChannel },
    private val now: () -> Long = { Clock.now() },
    /** Looks at the health again. */
    private val lookAgain: (Context) -> Unit = { Watch.evaluate(it) },
    /** Opens and closes connections to match the topics. */
    private val resubscribe: (Context) -> Unit = { ListenService.sync(it) },
    private val wakeAt: (Context, Long) -> Unit = ::wakeByAlarm,
) {
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        // The connection may still deliver while its topic is being switched off.
        if (state().isOff(topic.id)) return
        val event = json.optString("event")
        val id = json.optString("id")
        val sequence = json.optString("sequence_id").ifEmpty { id }

        if (event == "message_delete" || event == "message_clear") {
            state().withdrawn(topic.id, sequence)?.let { done(context, it.key, by = "sender") }
            return
        }
        if (event != "message") return

        val time = json.optLong("time") * 1000
        val message = json.optString("message")
        val priority = json.optInt("priority", 3)
        val tags = json.optJSONArray("tags")?.let { list -> List(list.length()) { list.getString(it) } }.orEmpty()
        if (isHeartbeat(priority, tags)) {
            update(context) { state ->
                state.copy(topics = state.topics.map {
                    if (it.id != topic.id) it
                    // A server clock running ahead must not buy the sender extra time.
                    else it.heard(id, json.optLong("time")).beaten(minOf(time, now()))
                })
            }
            // Ends a "quiet sender" right away.
            lookAgain(context)
            return
        }
        if (isInvite(priority, tags)) {
            update(context) { it.invited(topic.id, id, json.optLong("time"), message) }
            return
        }
        // An alert counts as a sign of life too. A server clock running ahead must not buy extra time.
        update(context) { it.alive(topic.id, minOf(time, now())) }
        if (topic.beatEvery > 0) lookAgain(context)
        val received = Message(id, sequence, json.optLong("time"), json.optString("title"), message, priority,
            markdown = json.optString("content_type").startsWith("text/markdown"))
        if (stateTitle(received.title)?.resolved == true) {
            var close: Alert? = null
            update(context) { state -> state.resolved(topic.id, received).also { close = it.close }.state }
            close?.let { done(context, it.key, by = "sender") }
            return
        }
        var result: Received? = null
        update(context) { state ->
            state.received(topic.id, received, now()).also { result = it }.state
        }
        result?.let {
            it.ring?.let { alert ->
                notifications().show(context, alert, it.silent)
                // The user removed the topic in between, too early to take this along.
                if (state().topics.none { t -> t.id == topic.id }) takeAway(context, topic.id, listOf(alert))
            }
        }
        backChannel().apply(context, alertKey(topic.id, received))
    }

    /** Whether there is anybody to tell, or it is the app's own alert. */
    fun ackable(state: State, alert: Alert) = alert.topicId == OWN_TOPIC ||
        state.topics.any { it.id == alert.topicId && it.ackTopic.isNotEmpty() }

    /** Raises the app's own alert, or moves it up to [priority]. */
    fun raise(context: Context, priority: Int, title: String, message: String, about: String = "") {
        val now = now()
        update(context) { state ->
            val alert = outageAlert(state.alerts.find { it.key == Alerts.CONNECTION }, priority, message, now, title, about)
            state.copy(alerts = state.alerts.filter { it.key != Alerts.CONNECTION } + alert)
        }
        state().alerts.find { it.key == Alerts.CONNECTION }?.let { notifications().show(context, it) }
    }

    /** Acknowledge: tell the others over the back channel. */
    fun work(context: Context, key: String) {
        val current = state()
        val alert = current.alerts.find { it.key == key } ?: return
        if (alert.topicId == OWN_TOPIC) {
            acknowledged(context, key, current.userName(), now(), mine = true)
            return
        }
        val topic = current.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = current.userName(topic)
        val at = now()
        acknowledged(context, key, by, at, mine = true)
        backChannel().ack(context, topic, alert, by, at)
    }

    /** Marks an alert as being worked on and stops its ringing. */
    fun acknowledged(context: Context, key: String, by: String, at: Long, mine: Boolean = false) {
        change(context, key) { it.acknowledgedBy(by, at, mine) }
        notifications().cancel(context, key)
    }

    /** The back channel gave our own message back. */
    fun confirmed(context: Context, key: String) = change(context, key) { it.confirmed() }

    /** Hand an acknowledged alert back and tell the others. */
    fun release(context: Context, key: String) {
        val current = state()
        val alert = current.alerts.find { it.key == key && it.status == Status.WORKING } ?: return
        if (alert.topicId == OWN_TOPIC) {
            released(context, key, alert.ackBy, now())
            return
        }
        val topic = current.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        val by = alert.ackBy
        val at = now()
        released(context, key, by, at, mine = true)
        backChannel().release(context, topic, alert, by, at)
    }

    /** Puts an alert back among the open ones. Nobody is on it any more, so it rings again. */
    fun released(context: Context, key: String, by: String, at: Long, mine: Boolean = false) {
        change(context, key) { it.handedBack(by, at, now(), mine) }
        state().alerts.find { it.key == key }?.let { notifications().show(context, it) }
    }

    /** Closes an alert; for the user's own close ([by] null) the others who share the back channel are told. */
    fun done(context: Context, key: String, by: String? = null) {
        val current = state()
        set(context, key, Status.DONE, 0, by)
        if (by != null) return
        val alert = current.alerts.find { it.key == key } ?: return
        val topic = current.topics.find { it.id == alert.topicId }?.takeIf { it.ackTopic.isNotEmpty() } ?: return
        backChannel().close(context, topic, alert, current.userName(topic), now())
    }

    /** Another phone closed it. */
    fun closed(context: Context, key: String, by: String) {
        change(context, key) { it.closedByOther(by, now()) }
        notifications().cancel(context, key)
    }

    fun reopen(context: Context, key: String) = set(context, key, Status.OPEN, 0)
    fun mute(context: Context, key: String, until: Long) {
        set(context, key, Status.MUTED, until)
        schedule(context)
    }

    /** Stops the siren for an alert, which stays open. It rings again only when there is news of it. */
    fun silence(context: Context, key: String) {
        alarm().stop(key)
        change(context, key) { it.copy(rings = false) }
    }

    /** Takes up the siren where a restart of the phone or an update of the app ended it. */
    fun ringOn(context: Context) {
        val sounding = alarm().ringing.value
        val again = state().interrupted().filter { it.key !in sounding }
        if (again.isEmpty()) return
        History.add(context, "ringing on after a restart: ${again.size}")
        again.forEach { alert ->
            // Taken away first: Android opens the alarm screen for a new notification, not for a changed one.
            notifications().cancel(context, alert.key)
            notifications().show(context, alert)
            // Somebody took or closed it in between, too early to stop this.
            if (state().interrupted().none { it.key == alert.key }) notifications().cancel(context, alert.key)
        }
    }

    /** Subscribes a topic elsewhere. Notifications carry the old keys, so they are raised anew. */
    fun move(context: Context, id: String, server: String, name: String) {
        // The key changes with the topic, so remember which alarms were ringing under the new one.
        val ringing = alarm().ringing.value.filter { it.startsWith("$id#") }.map { "$server/$name" + it.removePrefix(id) }
        state().alerts.filter { it.topicId == id }.forEach { notifications().cancel(context, it.key) }
        notifications().cancelSummary(context, id)
        update(context) { it.moved(id, server, name, now() / 1000) }
        val moved = topicId(server, name)
        state().alerts.filter { it.topicId == moved && it.status == Status.OPEN }
            .forEach { notifications().show(context, it, silent = true, alarm = it.key in ringing) }
        resubscribe(context)
        lookAgain(context)
    }

    /** Switches a topic off or on. Off takes its notifications and siren along. */
    fun switch(context: Context, id: String, on: Boolean) {
        update(context) { it.switched(id, on, now()) }
        val own = state().alerts.filter { it.topicId == id }
        if (on) {
            notifications().restore(context, own)
            schedule(context)
        } else {
            takeAway(context, id, own)
        }
        resubscribe(context)
        lookAgain(context)
    }

    /** Removes a topic with its alerts, their notifications and siren. */
    fun remove(context: Context, id: String) {
        var gone = emptyList<Alert>()
        update(context) { state ->
            gone = state.alerts.filter { it.topicId == id }
            state.removed(id)
        }
        takeAway(context, id, gone)
        resubscribe(context)
        lookAgain(context)
    }

    private fun takeAway(context: Context, id: String, alerts: List<Alert>) {
        alerts.forEach { notifications().cancel(context, it.key) }
        notifications().cancelSummary(context, id)
    }

    fun cleanClosed(context: Context) {
        // A closed outage alert restarts the escalation; let that be noted while it is still there.
        lookAgain(context)
        update(context) { it.withoutClosed() }
    }

    fun resetStats(context: Context) = update(context) { it.withStatsReset() }

    /** Brings back every alert whose mute has run out. Only the most urgent one makes a sound. */
    fun wake(context: Context, onStart: Boolean = false) {
        load(context)
        val now = now()
        var due = emptyList<Waking>()
        update(context) { state ->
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
            notifications().show(context, alert, silent = silent, alarm = !late)
        }
        schedule(context)
    }

    /** One system alarm for the next mute that ends. */
    private fun schedule(context: Context) {
        val next = state().active().alerts
            .filter { it.status == Status.MUTED && it.mutedUntil != FOREVER }
            .minOfOrNull { it.mutedUntil } ?: return
        wakeAt(context, next)
    }

    fun tomorrowMorning(at: Long = now()): Long = Calendar.getInstance().apply {
        timeInMillis = at
        // In the small hours "tomorrow morning" means this morning.
        if (get(Calendar.HOUR_OF_DAY) >= 5) add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun change(context: Context, key: String, to: (Alert) -> Alert) {
        update(context) { state -> state.copy(alerts = state.alerts.map { if (it.key == key) to(it) else it }) }
    }

    private fun set(context: Context, key: String, status: Status, mutedUntil: Long, by: String? = null) {
        val current = state()
        val topic = current.topics.find { t -> t.id == current.alerts.find { it.key == key }?.topicId }
        change(context, key) { it.changedTo(status, mutedUntil, by ?: current.userName(topic), now()) }
        notifications().cancel(context, key)
    }
}
