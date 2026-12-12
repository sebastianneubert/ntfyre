package click.netzport.ntfyre

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.util.UUID

/** Runs the test messages over the back channels. The rules are in [Ping]. */
object Pinger {
    /** Topic id -> state of its test message. Kept in memory: after a restart it is simply tested again. */
    val pings = MutableStateFlow(emptyMap<String, Ping>())

    private fun fresh() = UUID.randomUUID().toString()

    /** Looks at every back channel; [usable] says whether there is a connection to test. */
    @Synchronized
    fun tick(context: Context, topics: List<Topic>, usable: (Topic) -> Boolean) {
        pings.value = topics.filter { it.ackTopic.isNotEmpty() }.associate { topic ->
            val before = pings.value[topic.id] ?: Ping()
            val after = if (!usable(topic)) before.abandon()
            else before.tick(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), ::fresh)
            if (after.waiting && (after.attempt != before.attempt || after.nonce != before.nonce)) send(context, topic, after.nonce)
            topic.id to after
        }
    }

    /** The button: test now, whatever the schedule says. */
    @Synchronized
    fun test(context: Context, topic: Topic) {
        val ping = (pings.value[topic.id] ?: Ping()).start(SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), fresh())
        pings.value += topic.id to ping
        send(context, topic, ping.nonce)
    }

    /** A connection is back: what was lost before is worth testing again at once. */
    @Synchronized
    fun retest(topic: String) {
        val ping = pings.value[topic] ?: return
        if (ping.lost && !ping.waiting) pings.value += topic to ping.copy(startedAt = null)
    }

    fun returned(context: Context, topic: String, nonce: String) {
        synchronized(this) {
            val ping = pings.value[topic] ?: return
            pings.value += topic to ping.returned(nonce, SystemClock.uptimeMillis())
        }
        Watch.evaluate(context)
    }

    private fun send(context: Context, topic: Topic, nonce: String) {
        val app = context.applicationContext
        val body = JSONObject().put("ntfyre", "ping").put("nonce", nonce).toString()
        // Neither stored on the server nor pushed through Google: only whoever listens now gets it.
        Thread { BackChannel.post(topic.ackHost, topic.ackTopic, body, mapOf("Cache" to "no", "Firebase" to "no")) }.start()
        // Look again once the time is up, without waiting for the next regular check.
        Handler(Looper.getMainLooper()).postDelayed({ Watch.evaluate(app) }, Timing().pingTimeout + 500)
    }
}
