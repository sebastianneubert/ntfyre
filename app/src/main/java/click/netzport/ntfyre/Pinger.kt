package click.netzport.ntfyre

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** The test messages of the app's back channels. */
object Pinger : PingRounds()

/**
 * Runs the test messages over the back channels. The rules are in [Ping]. What it needs from outside
 * is handed in, so that tests can do without a server and without waiting; the app has one, [Pinger].
 */
open class PingRounds(
    /** Keeps running while the phone sleeps; spaces the rounds. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** Stands still while the phone sleeps; measures how long a message takes. */
    private val uptime: () -> Long = SystemClock::uptimeMillis,
    private val publish: (server: String, topic: String, body: String, headers: Map<String, String>) -> Int? =
        { server, topic, body, headers -> BackChannel.post(server, topic, body, headers) },
    private val scope: CoroutineScope = Background.scope,
    /** Looks at the health again: a message came back, or its time is up. */
    private val lookAgain: (Context) -> Unit = { Watch.evaluate(it) },
) {
    /** A changed back channel is a new one and knows nothing of the old one's results. */
    fun key(topic: Topic) = "${topic.id} ${topic.ackHost}/${topic.ackTopic}"

    /** [key] -> state of its test message. Kept in memory: after a restart it is simply tested again. */
    val pings = MutableStateFlow(emptyMap<String, Ping>())

    private fun fresh() = UUID.randomUUID().toString()

    /** Looks at every back channel; [usable] says whether there is a connection to test. */
    @Synchronized
    fun tick(context: Context, topics: List<Topic>, usable: (Topic) -> Boolean) {
        pings.value = topics.filter { it.ackTopic.isNotEmpty() }.associate { topic ->
            val before = pings.value[key(topic)] ?: Ping()
            val after = if (!usable(topic)) before.abandon()
            else before.tick(elapsed(), uptime(), ::fresh)
            if (after.waiting && (after.attempt != before.attempt || after.nonce != before.nonce)) send(context, topic, after.nonce)
            key(topic) to after
        }
    }

    /** The button: test now, whatever the schedule says. */
    @Synchronized
    fun test(context: Context, topic: Topic) {
        val ping = (pings.value[key(topic)] ?: Ping()).start(elapsed(), uptime(), fresh())
        pings.value += key(topic) to ping
        send(context, topic, ping.nonce)
    }

    /** A connection is back: what was lost before is worth testing again at once. */
    @Synchronized
    fun retest(topic: String) {
        pings.value = pings.value.mapValues { (key, ping) ->
            if (key.startsWith("$topic ") && ping.lost && !ping.waiting) ping.copy(startedAt = null) else ping
        }
    }

    fun returned(context: Context, topic: Topic, nonce: String) {
        synchronized(this) {
            val ping = pings.value[key(topic)] ?: return
            pings.value += key(topic) to ping.returned(nonce, uptime())
        }
        lookAgain(context)
    }

    private fun send(context: Context, topic: Topic, nonce: String) {
        val app = context.applicationContext
        val body = JSONObject().put("ntfyre", "ping").put("nonce", nonce).toString()
        // Neither stored on the server nor pushed through Google: only whoever listens now gets it.
        scope.launch { publish(topic.ackHost, topic.ackTopic, body, mapOf("Cache" to "no", "Firebase" to "no")) ; Unit }
        // Look again once the time is up, without waiting for the next regular check.
        scope.launch {
            delay(Timing.current.pingTimeout + 500)
            lookAgain(app)
        }
    }
}
