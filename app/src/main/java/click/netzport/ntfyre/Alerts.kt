package click.netzport.ntfyre

import android.content.Context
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
            if (Store.state.value.alerts.any { it.key == key }) done(context, key)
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
            )
            if (status == Status.OPEN) ring = alert
            state.copy(
                alerts = others + alert,
                history = state.history + Event(time, priority, topic.id, silent),
                topics = state.topics.map { if (it.id == topic.id) it.copy(since = json.optLong("time")) else it },
            )
        }
        ring?.let { Notifier.show(context, it, silent) }
    }

    fun work(context: Context, key: String) = set(context, key, Status.WORKING, 0)
    fun done(context: Context, key: String) = set(context, key, Status.DONE, 0)
    fun reopen(context: Context, key: String) = set(context, key, Status.OPEN, 0)
    fun mute(context: Context, key: String, until: Long) = set(context, key, Status.MUTED, until)

    fun tomorrowMorning(): Long = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, 1)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
    }.timeInMillis

    private fun set(context: Context, key: String, status: Status, mutedUntil: Long) {
        Store.update(context) { state ->
            state.copy(alerts = state.alerts.map {
                if (it.key == key) it.copy(status = status, mutedUntil = mutedUntil) else it
            })
        }
        Notifier.cancel(context, key)
    }
}
