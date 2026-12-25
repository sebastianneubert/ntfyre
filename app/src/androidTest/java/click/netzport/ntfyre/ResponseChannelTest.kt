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
    private val channel = ResponseChannel(
        network = { _, _, body, _ -> sent += body; 200 },
        state = { own },
        change = { _, edit -> own = edit(own) },
        scope = CoroutineScope(Dispatchers.Unconfined),
        pinged = { _, _, nonce -> pinged += nonce },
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
            network = { _, _, _, _ -> publishing.countDown(); answer.await(); 200 },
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

    @Test fun aTestMessageIsHandedOn() {
        val ping = JSONObject().put("ntfyre", "ping").put("nonce", "n1")

        channel.receive(context, topic(ackTopic = "back"), JSONObject().put("event", "message").put("message", ping.toString()))

        assertEquals(listOf("n1"), pinged)
    }
}
