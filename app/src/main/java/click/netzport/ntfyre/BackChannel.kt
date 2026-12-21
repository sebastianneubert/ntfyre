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
    /**
     * Messages that wait for their alert, in the order of the stream: the two streams are
     * independent, so they may come first. The time is when the newest arrived.
     */
    private val early = ConcurrentHashMap<String, Pair<List<JSONObject>, Long>>()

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
            .put("by", by).put("at", at).put("round", alert.openedAt)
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

    /** A message from the back channel, possibly our own echoed back. */
    fun receive(context: Context, topic: Topic, json: JSONObject) {
        if (json.optString("event") != "message" || state().isOff(topic.id)) return
        val time = json.optLong("time")
        val message = runCatching { JSONObject(json.getString("message")) }.getOrNull()
        // A restarted stream goes on after this message; what the server hands on again is read once.
        // Read and written in one step: other parts of the topic change at the same time.
        var again = false
        change(context) { state ->
            again = false
            state.copy(topics = state.topics.map { t ->
                if (t.id != topic.id) t else t.read(json.optString("id"), time) ?: t.also { again = true }
            })
        }
        if (again) return
        if (message?.optString("ntfyre") == "ping") {
            pinged(context, topic, message.optString("nonce"))
            return
        }
        if (message == null || message.optString("ntfyre") !in listOf("ack", "release")) return
        val key = "${topic.id}#${message.optString("incident")}"
        early.merge(key, listOf(message) to time) { old, new -> (old.first + new.first).takeLast(WAITING_LIMIT) to new.second }
        // Messages of alerts that never come would pile up: keep the newest ones.
        early.keepNewest(EARLY_LIMIT)
        state().alerts.find { it.topicId == topic.id && incident(topic, it.key) == message.optString("incident") }
            ?.let { apply(context, it.key) }
    }

    /** Applies the waiting messages of an alert once it is there, one after the other as the stream has them. */
    @Synchronized
    fun apply(context: Context, key: String) {
        val topic = state().alerts.find { it.key == key }?.let { alert -> state().topics.find { it.id == alert.topicId } } ?: return
        val waiting = "${topic.id}#${incident(topic, key)}"
        val queue = early[waiting]?.first ?: return
        var used = 0
        for (message in queue) {
            val alert = state().alerts.find { it.key == key } ?: break
            // One of a later round waits for the alert to come round; one of an earlier round is of no use.
            val round = alert.roundOf(message.optLong("round"))
            if (round == Round.COMING) break
            used++
            if (round == Round.PAST) continue
            val by = message.optString("by")
            val at = message.optLong("at")
            when (alert.judge(message.optString("ntfyre") == "release", by)) {
                Verdict.ACK -> Alerts.acknowledged(context, key, by, at)
                Verdict.RELEASE -> Alerts.released(context, key, by, at)
                Verdict.CONFIRM -> Alerts.confirmed(context, key)
                Verdict.IGNORE -> Unit
            }
        }
        // What came meanwhile stays behind what was used.
        early.compute(waiting) { _, old -> old?.let { (list, time) -> list.drop(used).takeIf { it.isNotEmpty() }?.let { it to time } } }
    }

    private companion object {
        const val EARLY_LIMIT = 200
        const val WAITING_LIMIT = 50
    }
}
