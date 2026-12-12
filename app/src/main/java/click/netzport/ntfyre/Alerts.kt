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
        Store.update(context) { state ->
            val old = state.alerts.find { it.key == key }
            if (old?.lastId == id) return@update state
            val muted = old?.status == Status.MUTED && old.mutedUntil > System.currentTimeMillis()
            val status = when {
                muted -> Status.MUTED
                old?.status == Status.WORKING -> Status.WORKING
                else -> Status.OPEN
            }
            val count = if (old == null || old.status == Status.DONE) 1 else old.count + 1
            val alert = Alert(
                key, topic.id, title, message, priority, time, count, status,
                if (muted) old!!.mutedUntil else 0, id,
            )
            if (status == Status.OPEN) ring = alert
            state.copy(
                alerts = state.alerts.filterNot { it.key == key } + alert,
                history = state.history + Event(time, priority, topic.id),
                topics = state.topics.map { if (it.id == topic.id) it.copy(since = json.optLong("time")) else it },
            )
        }
        ring?.let { Notifier.show(context, it) }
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
