package click.netzport.ntfyre

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URL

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
    fun ack(context: Context, topic: Topic, alert: Alert, by: String, at: Long) = publish(context, "ack", topic, alert, by, at)

    /** Offers the back channel to everybody reading the alerts. Returns like [post]. */
    fun share(topic: Topic): Int? = post(
        topic.server, topic.name, inviteText(topic.ackHost, topic.ackTopic),
        mapOf("Tags" to INVITE_TAG, "Title" to "Ntfyre response channel"),
    )

    fun release(context: Context, topic: Topic, alert: Alert, by: String, at: Long) =
        publish(context, "release", topic, alert, by, at)

    fun close(context: Context, topic: Topic, alert: Alert, by: String, at: Long) =
        publish(context, "close", topic, alert, by, at)

    private fun publish(context: Context, type: String, topic: Topic, alert: Alert, by: String, at: Long) {
        val body = JSONObject().put("ntfyre", type).put("incident", incident(topic, alert.key))
            .put("by", by).put("at", at).put("round", alert.openedAt).put("fresh", alert.reopened)
        change(context) { it.copy(outbox = it.outbox + Outgoing(topic.ackHost, topic.ackTopic, body.toString(), alert.key)) }
        flush(context)
    }

    private fun incident(topic: Topic, key: String) =
        incidentName(topic.server, topic.ackHost, key.removePrefix("${topic.id}#"))

    /** Sends what is waiting; what fails stays for the next connection. */
    fun flush(context: Context) {
        scope.launch { send(context.applicationContext) }
    }

    /** Held while sending, which may take as long as the network does. [apply] must not wait for that: every alert passes it. */
    private val sending = Any()

    private fun send(context: Context) = synchronized(sending) {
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

    /** A message from the back channel, possibly our own echoed back. */
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        if (json.optString("event") != "message" || state().isOff(topic.id)) return
        val time = json.optLong("time")
        val message = runCatching { JSONObject(json.getString("message")) }.getOrNull()
        val ping = message?.optString("ntfyre") == "ping"
        val waiting = message?.takeIf { it.optString("ntfyre") in listOf("ack", "release", "close") }
            ?.let { Incoming(topic.id, it.optString("incident"), it.toString(), time * 1000) }
        // The cursor and the message go into the state in one step, so that a message is not lost when the
        // app stops now: it is either read again, or in the inbox. What the server hands on again is read once.
        var again = false
        change(context) { state ->
            val current = state.topics.find { it.id == topic.id }
            val next = current?.read(json.optString("id"), time)
            again = current != null && next == null
            if (again) state
            else state.copy(
                topics = if (next != null) state.topics.map { if (it.id == topic.id) next else it } else state.topics,
                inbox = if (waiting != null) (state.inbox + waiting).takeLast(INBOX_LIMIT) else state.inbox,
            )
        }
        if (again) return
        if (ping) {
            pinged(context, topic, message.optString("nonce"))
            return
        }
        if (waiting == null) return
        state().alerts.find { it.topicId == topic.id && incident(topic, it.key) == waiting.incident }?.let { apply(context, it.key) }
    }

    /**
     * Applies the waiting messages of an alert one after the other, as the stream has them, once the alert is
     * there. Each leaves the inbox right after it is applied; if the app stops
     * in between, that one message comes round again and changes nothing, as [judge] knows what is applied already.
     */
    @Synchronized
    fun apply(context: Context, key: String) {
        val topic = state().alerts.find { it.key == key }?.let { alert -> state().topics.find { it.id == alert.topicId } } ?: return
        val incident = incident(topic, key)
        while (true) {
            val entry = state().inbox.firstOrNull { it.topicId == topic.id && it.incident == incident } ?: return
            val alert = state().alerts.find { it.key == key } ?: return
            val message = runCatching { JSONObject(entry.body) }.getOrNull()
            val round = message?.let { alert.roundOf(it.optLong("round"), it.optBoolean("fresh"), entry.time) }
            // One of a later round waits for the alert to come round; one of an earlier round is of no use.
            if (round == Round.COMING) return
            if (message != null && round == Round.CURRENT) {
                val by = message.optString("by")
                val at = message.optLong("at")
                when (alert.judge(message.optString("ntfyre"), by)) {
                    Verdict.ACK -> Alerts.acknowledged(context, key, by, at)
                    Verdict.RELEASE -> Alerts.released(context, key, by, at)
                    Verdict.CONFIRM -> Alerts.confirmed(context, key)
                    Verdict.CLOSE -> Alerts.closed(context, key, by)
                    Verdict.IGNORE -> Unit
                }
            }
            change(context) { it.copy(inbox = it.inbox - entry) }
        }
    }

    /** After the app was stopped: applies what waits for alerts that are there. */
    fun drain(context: Context) {
        val waiting = state().inbox.map { it.topicId to it.incident }.distinct()
        state().alerts.forEach { alert ->
            val topic = state().topics.find { it.id == alert.topicId } ?: return@forEach
            if ((topic.id to incident(topic, alert.key)) in waiting) apply(context, alert.key)
        }
    }
}
