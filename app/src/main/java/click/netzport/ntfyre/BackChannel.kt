package click.netzport.ntfyre

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** The back channel of the app. */
object BackChannel : ResponseChannel()

/** Publishes to a topic on a server; HTTP status, or null if the server cannot be reached. */
private fun publishOverHttp(server: String, topic: String, body: String, headers: Map<String, String>): Int? = runCatching {
    Http.open(URL("$server/$topic"), Store.state.value.logins[server], body.toByteArray(), setup = {
        it.connectTimeout = 10_000
        it.readTimeout = 10_000
        it.requestMethod = "POST"
        it.setRequestProperty("Priority", "1")
        headers.forEach(it::setRequestProperty)
    }).responseCode
}.getOrNull()

/**
 * Shares acknowledgements with everyone subscribed to the same topic, through a second
 * topic the user may write to. Messages have the lowest priority, so that other ntfy
 * clients are not disturbed. Network, state and scope are handed in, for tests; the app has
 * one, [BackChannel].
 */
open class ResponseChannel(
    private val network: (server: String, topic: String, body: String, headers: Map<String, String>) -> Int? = ::publishOverHttp,
    private val state: () -> State = { Store.state.value },
    private val change: (Context, (State) -> State) -> Unit = { context, edit -> Store.update(context, change = edit) },
    private val scope: CoroutineScope = Background.scope,
    /** Takes the test messages that come back. */
    private val pinged: (Context, Topic, String) -> Unit = { context, topic, nonce -> Pinger.returned(context, topic, nonce) },
) {
    /** Acknowledgements that arrived before their alert: the two streams are independent. */
    private val early = ConcurrentHashMap<String, Pair<JSONObject, Long>>()

    /** Ids of messages already counted. Not kept across a restart: the stamps cover what this does not. */
    private val handled = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>) = size > HANDLED_LIMIT
    }

    /** False if the message with this id was counted before. */
    @Synchronized
    private fun counted(id: String) = handled.put(id, Unit) == null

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
        change(context) { it.copy(outbox = it.outbox + Outgoing(topic.ackHost, topic.ackTopic, body.toString(), alert.key)) }
        flush(context)
    }

    private fun incident(topic: Topic, key: String) =
        incidentName(topic.server, topic.ackHost, key.removePrefix("${topic.id}#"))

    /** Sends what is waiting; what fails stays for the next connection. */
    fun flush(context: Context) {
        scope.launch { send(context.applicationContext) }
    }

    @Synchronized
    private fun send(context: Context) {
        // After a failure the rest for that topic waits, which also keeps the order.
        val failed = mutableSetOf<Pair<String, String>>()
        state().outbox.forEach { message ->
            val target = message.server to message.topic
            if (target in failed) return@forEach
            val code = post(message.server, message.topic, message.body)
            if (code == 200) change(context) { it.copy(outbox = it.outbox - message) }
            else failed += target
        }
    }

    /** Writing a test message is the only sure way to know that writing is allowed. */
    fun check(server: String, topic: String): Int? = post(server, topic, "{\"ntfyre\":\"hello\"}")

    /** HTTP status of publishing to a topic, or null if the server cannot be reached. */
    fun post(server: String, topic: String, body: String, headers: Map<String, String> = emptyMap()): Int? =
        network(server, topic, body, headers)

    /** An acknowledgement from the back channel, possibly our own echoed back. */
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        if (json.optString("event") != "message" || state().isOff(topic.id)) return
        val time = json.optLong("time")
        val message = runCatching { JSONObject(json.getString("message")) }.getOrNull()
        if (message?.optString("ntfyre") == "ping") {
            pinged(context, topic, message.optString("nonce"))
            return
        }
        change(context) { state ->
            state.copy(topics = state.topics.map { if (it.id == topic.id) it.copy(ackSince = time) else it })
        }
        if (message == null || message.optString("ntfyre") !in listOf("ack", "release")) return
        val incident = message.optString("incident")
        early["${topic.id}#$incident"] = message.put(SERVER_ID, json.optString("id")) to time
        // Acknowledgements of alerts that never come would pile up: keep the newest ones.
        early.keepNewest(EARLY_LIMIT)
        state().alerts.find { it.topicId == topic.id && incident(topic, it.key) == incident }
            ?.let { apply(context, it.key) }
    }

    /** Applies a waiting acknowledgement once the alert is there. */
    fun apply(context: Context, key: String) {
        val alert = state().alerts.find { it.key == key } ?: return
        val topic = state().topics.find { it.id == alert.topicId } ?: return
        val waiting = "${topic.id}#${incident(topic, key)}"
        val (message, time) = early[waiting] ?: return
        // Each message counts once; keeping it would bring back an ack that was released since.
        early.remove(waiting)
        // The stream may give a message twice, and a second has room for two of them.
        val id = message.optString(SERVER_ID)
        if (id.isNotEmpty() && !counted(id)) return
        val by = message.optString("by")
        val at = message.optLong("at", time * 1000)
        when (alert.judge(message.optString("ntfyre") == "release", by, at, time * 1000)) {
            Verdict.ACK -> Alerts.acknowledged(context, key, by, at, sentAt = time * 1000)
            Verdict.RELEASE -> Alerts.released(context, key, by, at, sentAt = time * 1000)
            Verdict.CONFIRM -> Alerts.confirmed(context, key, time * 1000)
            Verdict.IGNORE -> Unit
        }
    }

    private companion object {
        const val EARLY_LIMIT = 200
        const val HANDLED_LIMIT = 500
        /** Where the server's id of a message is kept, next to what the phone wrote. */
        const val SERVER_ID = "serverId"
    }
}
