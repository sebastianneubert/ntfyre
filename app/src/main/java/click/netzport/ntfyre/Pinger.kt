package click.netzport.ntfyre

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Runs the test messages over the back channels. The rules are in [Ping]. */
object Pinger {
    /** A changed back channel is a new one and knows nothing of the old one's results. */
    fun key(topic: Topic) = "${topic.id} ${topic.ackHost}/${topic.ackTopic}"

    /** [key] -> state of its test message. Kept in memory: after a restart it is simply tested again. */
    val pings = MutableStateFlow(emptyMap<String, Ping>())

    private fun fresh() = UUID.randomUUID().toString()

    /** Sending and the look after the timeout: one failing send must not stop the others. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Looks at every back channel; [usable] says whether there is a connection to test. */
    @Synchronized
    fun tick(context: Context, topics: List<Topic>, usable: (Topic) -> Boolean) {
        pings.value = topics.filter { it.ackTopic.isNotEmpty() }.associate { topic ->
            val before = pings.value[key(topic)] ?: Ping()
            val after = if (!usable(topic)) before.abandon()
            else before.tick(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), ::fresh)
            if (after.waiting && (after.attempt != before.attempt || after.nonce != before.nonce)) send(context, topic, after.nonce)
            key(topic) to after
        }
    }

    /** The button: test now, whatever the schedule says. */
    @Synchronized
    fun test(context: Context, topic: Topic) {
        val ping = (pings.value[key(topic)] ?: Ping()).start(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), fresh())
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
            pings.value += key(topic) to ping.returned(nonce, SystemClock.uptimeMillis())
        }
        Watch.evaluate(context)
    }

    private fun send(context: Context, topic: Topic, nonce: String) {
        val app = context.applicationContext
        val body = JSONObject().put("ntfyre", "ping").put("nonce", nonce).toString()
        // Neither stored on the server nor pushed through Google: only whoever listens now gets it.
        scope.launch { BackChannel.post(topic.ackHost, topic.ackTopic, body, mapOf("Cache" to "no", "Firebase" to "no")) }
        // Look again once the time is up, without waiting for the next regular check.
        scope.launch {
            delay(Timing.current.pingTimeout + 500)
            Watch.evaluate(app)
        }
    }
}
