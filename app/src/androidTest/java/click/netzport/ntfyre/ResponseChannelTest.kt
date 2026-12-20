package click.netzport.ntfyre

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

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

    @Test fun aTestMessageIsHandedOn() {
        val ping = JSONObject().put("ntfyre", "ping").put("nonce", "n1")

        channel.receive(context, topic(ackTopic = "back"), JSONObject().put("event", "message").put("message", ping.toString()))

        assertEquals(listOf("n1"), pinged)
    }
}
