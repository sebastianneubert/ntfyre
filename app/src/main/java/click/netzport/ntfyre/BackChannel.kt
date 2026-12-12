package click.netzport.ntfyre

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Shares acknowledgements with everyone subscribed to the same topic, through a second
 * topic the user may write to. Messages have the lowest priority, so that other ntfy
 * clients are not disturbed.
 */
object BackChannel {
    /** Acknowledgements that arrived before their alert: the two streams are independent. */
    private val early = ConcurrentHashMap<String, Pair<JSONObject, Long>>()

    fun ack(context: Context, topic: Topic, alert: Alert, by: String, at: Long) = publish(context, "ack", topic, alert, by, at)

    fun release(context: Context, topic: Topic, alert: Alert, by: String, at: Long) =
        publish(context, "release", topic, alert, by, at)

    private fun publish(context: Context, type: String, topic: Topic, alert: Alert, by: String, at: Long) {
        val body = JSONObject().put("ntfyre", type).put("incident", alert.key.removePrefix("${topic.id}#"))
            .put("by", by).put("at", at)
        Store.update(context) { it.copy(outbox = it.outbox + Outgoing(topic.server, topic.ackTopic, body.toString())) }
        flush(context)
    }

    /** Sends what is waiting; what fails stays for the next connection. */
    fun flush(context: Context) {
        Thread { send(context.applicationContext) }.start()
    }

    @Synchronized
    private fun send(context: Context) {
        Store.state.value.outbox.forEach { message ->
            val code = post(message.server, message.topic, message.body)
            if (code == 200) Store.update(context) { it.copy(outbox = it.outbox - message) }
        }
    }

    /** HTTP status of publishing to a topic, or null if the server cannot be reached. */
    fun post(server: String, topic: String, body: String): Int? = runCatching {
        val connection = URL("$server/$topic").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Priority", "1")
        Store.state.value.logins[server]?.let { connection.setRequestProperty("Authorization", it) }
        connection.outputStream.use { it.write(body.toByteArray()) }
        connection.responseCode
    }.getOrNull()

    /** An acknowledgement from the back channel, possibly our own echoed back. */
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        if (json.optString("event") != "message") return
        val time = json.optLong("time")
        val message = runCatching { JSONObject(json.getString("message")) }.getOrNull()
        Store.update(context) { state ->
            state.copy(topics = state.topics.map { if (it.id == topic.id) it.copy(ackSince = time) else it })
        }
        if (message == null || message.optString("ntfyre") !in listOf("ack", "release")) return
        val key = "${topic.id}#${message.optString("incident")}"
        early[key] = message to time
        apply(context, key)
    }

    /** Applies a waiting acknowledgement once the alert is there. */
    fun apply(context: Context, key: String) {
        val (message, time) = early[key] ?: return
        val alert = Store.state.value.alerts.find { it.key == key } ?: return
        // Each message counts once; keeping it would bring back an ack that was released since.
        early.remove(key)
        // An older acknowledgement belongs to an earlier round of the same incident.
        if (alert.status == Status.DONE || time * 1000 < alert.openedAt) return
        val by = message.optString("by")
        val at = message.optLong("at", time * 1000)
        if (message.optString("ntfyre") == "release") {
            // Only the current holder's release counts.
            if (alert.status != Status.WORKING || by != alert.ackBy || at <= alert.ackAt) return
            Alerts.released(context, key, by, at)
            return
        }
        if (at <= alert.releasedAt) return
        // Someone taking over is newer than the ack we know; echoes and replays are not.
        if (alert.status == Status.WORKING && (by == alert.ackBy || at <= alert.ackAt)) return
        Alerts.acknowledged(context, key, by, at)
    }
}
