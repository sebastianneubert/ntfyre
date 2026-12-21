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

    private fun releaseBy(name: String, topic: Topic) = ackBy(name, topic).put("ntfyre", "release")

    private fun closeBy(name: String, topic: Topic) = ackBy(name, topic).put("ntfyre", "close")

    /** With the id the server gives it, which is what the stream is read by. */
    private fun fromOthers(topic: Topic, content: JSONObject, id: String, time: Long = now / 1000 + 60) = BackChannel.receive(
        context, topic,
        JSONObject().put("event", "message").put("id", id).put("time", time).put("message", content.toString()),
    )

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

    @Test fun messagesThatCameBeforeTheirAlertAreAppliedInTheOrderOfTheStream() {
        val topic = shared()
        use(topic)
        fromOthers(topic, ackBy("Alex", topic))
        fromOthers(topic, releaseBy("Alex", topic))
        fromOthers(topic, ackBy("Robin", topic))

        Alerts.receive(context, topic, message("m1"))

        assertEquals(Status.WORKING, alert().status)
        assertEquals("Robin", alert().ackBy)
    }

    @Test fun aMessageOfALaterRoundWaitsUntilTheAlertHasComeRound() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val later = now + 600_000
        fromOthers(topic, ackBy("Alex", topic).put("round", later / 1000 * 1000).put("fresh", true))
        assertEquals(Status.OPEN, alert().status)

        Alerts.done(context, alert().key)
        Alerts.receive(context, topic, message("m2").put("time", later / 1000))

        assertEquals(Status.WORKING, alert().status)
        assertEquals("Alex", alert().ackBy)
    }

    @Test fun aMessageOfAnEarlierRoundIsNotApplied() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val old = ackBy("Alex", topic)
        Alerts.done(context, alert().key)
        Alerts.receive(context, topic, message("m2").put("time", now / 1000 + 600))

        fromOthers(topic, old)

        assertEquals(Status.OPEN, alert().status)
    }

    @Test fun ownMessageComingBackConfirmsAndAnEarlierOneFromAnotherPhoneLoses() {
        val topic = shared()
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))
        Alerts.work(context, alert().key)
        val me = Store.state.value.userName(Store.state.value.topics.single())
        assertTrue(alert().awaiting)

        // Before the echo: sent before ours, so it loses.
        fromOthers(topic, ackBy("Alex", topic), "a1")
        assertEquals(me, alert().ackBy)
        assertTrue(alert().awaiting)

        fromOthers(topic, ackBy(me, topic), "a2")
        assertEquals(me, alert().ackBy)
        assertEquals(false, alert().awaiting)

        // After the echo: a take over.
        fromOthers(topic, ackBy("Alex", topic), "a3")
        assertEquals("Alex", alert().ackBy)
    }

    @Test fun aMessageTheServerHandsOnAgainIsReadOnce() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        fromOthers(topic, ackBy("Alex", topic), "a1")
        fromOthers(topic, releaseBy("Alex", topic), "a2")
        assertEquals(Status.OPEN, alert().status)

        // The stream restarts and gives the ack of the same second again.
        fromOthers(topic, ackBy("Alex", topic), "a1")

        assertEquals(Status.OPEN, alert().status)
        assertEquals("a2", Store.state.value.topics.single().ackLast)
    }

    @Test fun anAckForAnAlertWithoutBackChannelIsNotWaitedFor() {
        val topic = topic(ackTopic = "back")
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))
        Alerts.work(context, alert().key)
        assertTrue(alert().awaiting)

        Store.update(context) { it.copy(topics = it.topics.map { t -> t.copy(ackTopic = "") }) }

        assertEquals(false, alert().awaiting)
        assertEquals(Status.OPEN, alert().status)
    }

    @Test fun aMessageThatWaitedInTheInboxIsAppliedAfterTheAppWasStopped() {
        val topic = shared()
        use(topic)
        fromOthers(topic, ackBy("Alex", topic), "a1")
        assertEquals(1, Store.state.value.inbox.size)

        // The alert arrives while nothing remembers the message but the stored state: as after a restart.
        Store.update(context) { it.received(topic.id, Message("m1", "m1", now / 1000, "Disk full", "92 %", 3), now).state }
        assertEquals(Status.OPEN, alert().status)
        BackChannel.drain(context)

        assertEquals("Alex", alert().ackBy)
        assertEquals(emptyList<Incoming>(), Store.state.value.inbox)
    }

    @Test fun aMessageAppliedButStillInTheInboxChangesNothingWhenItComesRoundAgain() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        fromOthers(topic, ackBy("Alex", topic), "a1")
        assertEquals("Alex", alert().ackBy)
        val applied = alert()
        // The app stopped after applying it, before the inbox was emptied.
        Store.update(context) { it.copy(inbox = listOf(Incoming(topic.id, "Disk full", ackBy("Alex", topic).toString()))) }

        BackChannel.drain(context)

        assertEquals(applied, alert())
        assertEquals(emptyList<Incoming>(), Store.state.value.inbox)
    }

    @Test fun aReleaseAppliedButStillInTheInboxChangesNothingWhenItComesRoundAgain() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        fromOthers(topic, ackBy("Alex", topic), "a1")
        fromOthers(topic, releaseBy("Alex", topic), "a2")
        val applied = alert()
        Store.update(context) { it.copy(inbox = listOf(Incoming(topic.id, "Disk full", releaseBy("Alex", topic).toString()))) }

        BackChannel.drain(context)

        assertEquals(applied, alert())
    }

    @Test fun aCloseFromAnotherPhoneClosesTheAlert() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))

        fromOthers(topic, closeBy("Robin", topic), "c1")

        assertEquals(Status.DONE, alert().status)
        assertEquals("Robin", alert().closedBy)
    }

    @Test fun aCloseEndsWhatThisPhoneAcknowledgedMeanwhile() {
        val topic = shared()
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))
        Alerts.work(context, alert().key)

        fromOthers(topic, closeBy("Robin", topic), "c1")

        assertEquals(Status.DONE, alert().status)
        assertEquals(false, alert().awaiting)
    }

    @Test fun theUsersCloseIsToldToTheOthers() {
        val topic = shared()
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))

        Alerts.done(context, alert().key)

        await("close sent") { sent().any { it.second.contains("\"ntfyre\":\"close\"") } }
        assertEquals(Status.DONE, alert().status)
    }

    @Test fun aCloseByTheSenderStaysOnThisPhone() {
        val topic = shared()
        use(topic)
        ntfy.answer = { LocalServer.Answer() }
        Alerts.receive(context, topic, message("m1"))

        Alerts.done(context, alert().key, by = "sender")

        Thread.sleep(500)
        assertEquals(emptyList<Pair<String, String>>(), sent())
        assertEquals(Status.DONE, alert().status)
    }

    @Test fun aCloseFromAnEarlierRoundDoesNotCloseTheAlertThatCameBack() {
        val topic = shared()
        use(topic)
        Alerts.receive(context, topic, message("m1"))
        val old = closeBy("Robin", topic)
        Alerts.done(context, alert().key, by = "sender")
        Alerts.receive(context, topic, message("m2").put("time", now / 1000 + 600))
        assertEquals(Status.OPEN, alert().status)

        fromOthers(topic, old)

        assertEquals(Status.OPEN, alert().status)
    }
}
