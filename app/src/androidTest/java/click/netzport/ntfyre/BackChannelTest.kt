package click.netzport.ntfyre

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The outbox and what arrives over the back channel. */
class BackChannelTest : DeviceTest() {
    private val ntfy = LocalServer()

    @After fun stopServer() {
        ListenService.backConnected.value = emptySet()
        ntfy.close()
    }

    /** Of its own name each time: early acknowledgements are remembered by it. */
    private fun shared() = Topic(ntfy.url, "t" + UUID.randomUUID().toString().take(8), 0, 0, since = 0, ackTopic = "back")

    private fun outgoing(topic: String, body: String) = Outgoing(ntfy.url, topic, body)

    private fun sent() = ntfy.requests.map { it.path to it.body }

    private fun fromOthers(topic: Topic, content: JSONObject) = BackChannel.receive(
        context, topic,
        JSONObject().put("event", "message").put("time", now / 1000 + 60).put("message", content.toString()),
    )

    private fun ackBy(name: String, topic: Topic, title: String = "Disk full") = JSONObject().put("ntfyre", "ack")
        .put("incident", incidentName(topic.server, topic.ackHost, title)).put("by", name).put("at", now + 60_000)
        .put("round", now / 1000 * 1000)

    @Test fun afterAFailureTheRestOfThatTopicWaitsInOrder() {
        use(shared())
        val first = outgoing("x", "1")
        val other = outgoing("y", "2")
        val second = outgoing("x", "3")
        Store.state.value = Store.state.value.copy(outbox = listOf(first, other, second))
        ntfy.answer = { LocalServer.Answer(if (it.path == "/x") 500 else 200) }

        BackChannel.flush(context)

        await("the other topic sent") { Store.state.value.outbox == listOf(first, second) }
        Thread.sleep(300)
        assertEquals(listOf("/x" to "1", "/y" to "2"), sent())

        ntfy.answer = { LocalServer.Answer() }
        ntfy.requests.clear()
        BackChannel.flush(context)

        await("all sent") { Store.state.value.outbox.isEmpty() }
        assertEquals(listOf("/x" to "1", "/x" to "3"), sent())
    }

    @Test fun twoFlushesAtOnceSendEverythingOnce() {
        use(shared())
        Store.state.value = Store.state.value.copy(outbox = listOf(outgoing("x", "1"), outgoing("x", "2")))
        ntfy.answer = { Thread.sleep(300); LocalServer.Answer() }

        BackChannel.flush(context)
        BackChannel.flush(context)

        await("all sent") { Store.state.value.outbox.isEmpty() }
        Thread.sleep(700)
        assertEquals(listOf("/x" to "1", "/x" to "2"), sent())
    }

    @Test fun anAcknowledgementThatCameFirstWaitsForItsAlert() {
        val topic = shared()
        use(topic)
        fromOthers(topic, ackBy("Alex", topic))

        Alerts.receive(context, topic, message("m1"))

        assertEquals(Status.WORKING, alert().status)
        assertEquals("Alex", alert().ackBy)
    }

    @Test fun anOldAcknowledgementComingAgainDoesNotUndoARelease() {
        val topic = shared()
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))
        val ack = ackBy("Sam", topic).put("at", now)
        Alerts.work(context, alert().key)
        now += 1_000
        Alerts.release(context, alert().key)

        fromOthers(topic, ack)

        assertEquals(Status.OPEN, alert().status)
    }

    @Test fun aTestMessageGoesToThePinger() {
        val topic = shared()
        use(topic)
        ListenService.backConnected.value = setOf(topic.id)
        Pinger.test(context, topic)
        val nonce = Pinger.pings.value.getValue(Pinger.key(topic)).nonce

        fromOthers(topic, JSONObject().put("ntfyre", "ping").put("nonce", nonce))

        assertNotNull(Pinger.pings.value.getValue(Pinger.key(topic)).roundTrip)
        assertTrue(Store.state.value.alerts.isEmpty())
    }
}
