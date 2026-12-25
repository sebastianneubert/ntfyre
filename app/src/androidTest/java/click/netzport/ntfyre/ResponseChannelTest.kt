package click.netzport.ntfyre

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** [ResponseChannel] with a state of its own and nothing sent over a network. */
class ResponseChannelTest : DeviceTest() {
    private var own = State()
    private val sent = mutableListOf<String>()
    private val pinged = mutableListOf<String>()
    private var reply = Reply(200)
    private var uptime = 0L
    private val channel = ResponseChannel(
        network = { _, _, body, _ -> sent += body; reply },
        state = { own },
        change = { _, edit -> own = edit(own) },
        scope = CoroutineScope(Dispatchers.Unconfined),
        pinged = { _, _, nonce -> pinged += nonce },
        elapsed = { uptime },
    )

    @Test fun whatIsWaitingIsSentAndLeavesTheOutbox() {
        own = State(outbox = listOf(Outgoing(server, "x", "1"), Outgoing(server, "x", "2")))

        channel.flush(context)

        assertEquals(listOf("1", "2"), sent)
        assertEquals(emptyList<Outgoing>(), own.outbox)
    }

    // Reported as #116: an alert of any topic waited for a publish that hung.
    @Test fun anAlertDoesNotWaitForAPublishThatHangs() {
        val publishing = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val hanging = ResponseChannel(
            network = { _, _, _, _ -> publishing.countDown(); answer.await(); Reply(200) },
            state = { own },
            change = { _, edit -> own = edit(own) },
            scope = CoroutineScope(Dispatchers.IO),
        )
        val alert = outageAlert(null, 5, "", now).copy(key = "${topic().id}#Disk full", topicId = topic().id)
        own = State(topics = listOf(topic()), alerts = listOf(alert), outbox = listOf(Outgoing(server, "x", "1")))
        try {
            hanging.flush(context)
            assertTrue("publishing", publishing.await(5, TimeUnit.SECONDS))

            val applying = thread { hanging.apply(context, alert.key) }
            applying.join(5_000)

            assertFalse("still waiting for the publish", applying.isAlive)
            assertEquals(1, own.outbox.size)
        } finally {
            answer.countDown()
        }
    }

    // Reported as #118: refused messages were sent again with every flush, for ever.
    @Test fun whatTheServerRefusesIsNotSentAgainAtOnce() {
        own = State(outbox = listOf(Outgoing(server, "x", "1"), Outgoing(server, "x", "2")))
        reply = Reply(403)

        repeat(20) { channel.flush(context) }

        assertEquals(listOf("1"), sent)
        assertEquals(403, channel.refusals.value[server to "x"]?.code)
        assertEquals(2, own.outbox.size)

        // When the pause is over it is tried again; once it is allowed, all goes out in order.
        uptime += 60_000
        reply = Reply(200)
        channel.flush(context)

        assertEquals(listOf("1", "1", "2"), sent)
        assertEquals(emptyMap<Pair<String, String>, Refusal>(), channel.refusals.value)
        assertEquals(emptyList<Outgoing>(), own.outbox)
    }

    @Test fun aNewLoginIsTriedAtOnce() {
        own = State(outbox = listOf(Outgoing(server, "x", "1")))
        reply = Reply(401)
        channel.flush(context)

        own = own.copy(logins = mapOf(server to "Bearer new"))
        reply = Reply(200)
        channel.flush(context)

        assertEquals(emptyList<Outgoing>(), own.outbox)
    }

    @Test fun aTestThatGetsThroughEndsThePause() {
        own = State(outbox = listOf(Outgoing(server, "x", "1")))
        reply = Reply(403)
        channel.flush(context)

        reply = Reply(200)
        channel.check(server, "x")
        channel.flush(context)

        assertEquals(emptyList<Outgoing>(), own.outbox)
    }

    @Test fun anErrorOfTheServerIsTriedAgainWithTheNextFlush() {
        own = State(outbox = listOf(Outgoing(server, "x", "1")))
        reply = Reply(500)

        repeat(2) { channel.flush(context) }

        assertEquals(listOf("1", "1"), sent)
    }

    @Test fun aTestMessageIsHandedOn() {
        val ping = JSONObject().put("ntfyre", "ping").put("nonce", "n1")

        channel.receive(context, topic(ackTopic = "back"), JSONObject().put("event", "message").put("message", ping.toString()))

        assertEquals(listOf("n1"), pinged)
    }
}
