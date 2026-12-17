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
    private const val EARLY_LIMIT = 200

    fun ack(context: Context, topic: Topic, alert: Alert, by: String, at: Long) = publish(context, "ack", topic, alert, by, at)

    /** Offers the back channel to everybody reading the alerts. Returns like [post]. */
    fun share(topic: Topic): Int? = post(
        topic.server, topic.name, inviteText(topic.ackHost, topic.ackTopic),
        mapOf("Tags" to INVITE_TAG, "Title" to "Ntfyre response channel"),
    )

    fun release(context: Context, topic: Topic, alert: Alert, by: String, at: Long) =
        publish(context, "release", topic, alert, by, at)

    private fun publish(context: Context, type: String, topic: Topic, alert: Alert, by: String, at: Long) {
        val body = JSONObject().put("ntfyre", type).put("incident", incident(topic, alert.key))
            .put("by", by).put("at", at)
        Store.update(context) { it.copy(outbox = it.outbox + Outgoing(topic.ackHost, topic.ackTopic, body.toString(), alert.key)) }
        flush(context)
    }

    private fun incident(topic: Topic, key: String) =
        incidentName(topic.server, topic.ackHost, key.removePrefix("${topic.id}#"))

    /** Sends what is waiting; what fails stays for the next connection. */
    fun flush(context: Context) {
        Thread { send(context.applicationContext) }.start()
    }

    @Synchronized
    private fun send(context: Context) {
        // After a failure the rest for that topic waits, which also keeps the order.
        val failed = mutableSetOf<Pair<String, String>>()
        Store.state.value.outbox.forEach { message ->
            val target = message.server to message.topic
            if (target in failed) return@forEach
            val code = post(message.server, message.topic, message.body)
            if (code == 200) Store.update(context) { it.copy(outbox = it.outbox - message) }
            else failed += target
        }
    }

    /** Writing a test message is the only sure way to know that writing is allowed. */
    fun check(server: String, topic: String): Int? = post(server, topic, "{\"ntfyre\":\"hello\"}")

    /** HTTP status of publishing to a topic, or null if the server cannot be reached. */
    fun post(server: String, topic: String, body: String, headers: Map<String, String> = emptyMap()): Int? = runCatching {
        val connection = URL("$server/$topic").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Priority", "1")
        headers.forEach(connection::setRequestProperty)
        Store.state.value.logins[server]?.let {
            // A redirect must not take the login to another host.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Authorization", it)
        }
        connection.outputStream.use { it.write(body.toByteArray()) }
        connection.responseCode
    }.getOrNull()

    /** An acknowledgement from the back channel, possibly our own echoed back. */
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        if (json.optString("event") != "message" || Store.state.value.isOff(topic.id)) return
        val time = json.optLong("time")
        val message = runCatching { JSONObject(json.getString("message")) }.getOrNull()
        if (message?.optString("ntfyre") == "ping") {
            Pinger.returned(context, topic, message.optString("nonce"))
            return
        }
        Store.update(context) { state ->
            state.copy(topics = state.topics.map { if (it.id == topic.id) it.copy(ackSince = time) else it })
        }
        if (message == null || message.optString("ntfyre") !in listOf("ack", "release")) return
        val incident = message.optString("incident")
        early["${topic.id}#$incident"] = message to time
        // Acknowledgements of alerts that never come would pile up: keep the newest ones.
        if (early.size > EARLY_LIMIT) early.entries.sortedBy { it.value.second }.take(early.size - EARLY_LIMIT).forEach { early.remove(it.key) }
        Store.state.value.alerts.find { it.topicId == topic.id && incident(topic, it.key) == incident }
            ?.let { apply(context, it.key) }
    }

    /** Applies a waiting acknowledgement once the alert is there. */
    fun apply(context: Context, key: String) {
        val alert = Store.state.value.alerts.find { it.key == key } ?: return
        val topic = Store.state.value.topics.find { it.id == alert.topicId } ?: return
        val waiting = "${topic.id}#${incident(topic, key)}"
        val (message, time) = early[waiting] ?: return
        // Each message counts once; keeping it would bring back an ack that was released since.
        early.remove(waiting)
        val by = message.optString("by")
        val at = message.optLong("at", time * 1000)
        when (alert.judge(message.optString("ntfyre") == "release", by, at, time * 1000)) {
            Verdict.ACK -> Alerts.acknowledged(context, key, by, at)
            Verdict.RELEASE -> Alerts.released(context, key, by, at)
            Verdict.IGNORE -> Unit
        }
    }
}
