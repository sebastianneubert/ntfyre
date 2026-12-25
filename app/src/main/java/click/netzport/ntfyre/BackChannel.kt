package click.netzport.ntfyre

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URL

/** The back channel of the app. */
object BackChannel : ResponseChannel()

/** Publishes to a topic on a server; what it answered, or null if it cannot be reached. */
private fun publishOverHttp(server: String, topic: String, body: String, headers: Map<String, String>): Reply? = runCatching {
    val connection = Http.open(URL("$server/$topic"), Store.state.value.logins[server], body.toByteArray(), setup = {
        it.connectTimeout = 10_000
        it.readTimeout = 10_000
        it.requestMethod = "POST"
        it.setRequestProperty("Priority", "1")
        headers.forEach(it::setRequestProperty)
    })
    // The server's own time, if it tells: the clock of the phone may differ.
    val now = connection.date.takeIf { it > 0 } ?: Clock.now()
    Reply(connection.responseCode, secondsToWait(connection.getHeaderField("Retry-After"), now))
}.getOrNull()

/**
 * Shares acknowledgements with everyone subscribed to the same topic, through a second
 * topic the user may write to. Messages have the lowest priority, so that other ntfy
 * clients are not disturbed. Network, state and scope are handed in, for tests; the app has
 * one, [BackChannel].
 */
open class ResponseChannel(
    private val network: (server: String, topic: String, body: String, headers: Map<String, String>) -> Reply? = ::publishOverHttp,
    private val state: () -> State = { Store.state.value },
    private val change: (Context, (State) -> State) -> Unit = { context, edit -> Store.update(context, change = edit) },
    private val scope: CoroutineScope = Background.scope,
    /** Takes the test messages that come back. */
    private val pinged: (Context, Topic, String) -> Unit = { context, topic, nonce -> Pinger.returned(context, topic, nonce) },
    /** Runs on while the phone sleeps, and nobody can set it. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    private val refused = MutableStateFlow(emptyMap<Pair<String, String>, Refusal>())

    /** Server and topic -> why nothing is sent there for now. Kept in memory: after a restart it is simply tried again. */
    val refusals = refused.asStateFlow()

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
        val message = Outgoing(topic.ackHost, topic.ackTopic, body.toString(), alert.key)
        var lost = 0
        change(context) { state -> state.queued(message).also { lost = it.lost }.state }
        if (lost > 0) History.add(context, "gave up sending $lost over a response channel: too many waiting")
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
        val waiting = mutableSetOf<Pair<String, String>>()
        state().outbox.forEach { message ->
            val target = message.server to message.topic
            // Replaced by a later one, or gone with its topic, while others were being sent.
            if (target in waiting || message !in state().outbox) return@forEach
            val login = state().logins[message.server].hashCode()
            val before = refused.value[target]
            if (before?.holds(elapsed(), login) == true) {
                waiting += target
                return@forEach
            }
            val reply = publishTo(message.server, message.topic, message.body)
            if (reply?.code == 200) change(context) { it.copy(outbox = it.outbox - message) }
            else {
                waiting += target
                // No answer and an error of the server pass by themselves: tried again as soon as there is a chance.
                if (reply != null && reply.code in 400..499) refused.update { it + (target to refusal(before, reply, login, elapsed())) }
            }
        }
    }

    /** Writing a test message is the only sure way to know that writing is allowed. */
    fun check(server: String, topic: String): Int? = post(server, topic, "{\"ntfyre\":\"hello\"}")

    /** HTTP status of publishing to a topic, or null if the server cannot be reached. */
    fun post(server: String, topic: String, body: String, headers: Map<String, String> = emptyMap()): Int? =
        publishTo(server, topic, body, headers)?.code

    /** Whatever gets through, also a test, shows that the channel takes messages again. */
    private fun publishTo(server: String, topic: String, body: String, headers: Map<String, String> = emptyMap()): Reply? =
        network(server, topic, body, headers).also { if (it?.code == 200) refused.update { all -> all - (server to topic) } }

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
