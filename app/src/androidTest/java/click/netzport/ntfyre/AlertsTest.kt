package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What [Alerts] does with an alert: the state after it, what is notified, what rings and what is sent. */
class AlertsTest : DeviceTest() {
    private val minute = 60_000L

    /** Puts [message] through as the connection of [topic] does and waits for its notification. */
    private fun receive(topic: Topic, id: String, priority: Int = 3): String {
        Alerts.receive(context, topic, message(id, priority = priority))
        val key = alert().key
        await("notified") { posted(key) != null }
        return key
    }

    @Test fun aMessageOpensAnAlertAndNotifies() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1")
        assertEquals(Status.OPEN, alert().status)
        assertEquals("normal", posted(key)!!.notification.channelId)
        assertTrue(Siren.ringing.value.isEmpty())
    }

    @Test fun priority5RingsAndAckingStopsItAndTellsTheOthers() {
        val topic = topic(ackTopic = "back")
        use(topic)
        val key = receive(topic, "m1", priority = 5)
        assertEquals(setOf(key), Siren.ringing.value)

        Alerts.work(context, key)

        assertEquals(Status.WORKING, alert().status)
        assertEquals("Sam", alert().ackBy)
        assertTrue(Siren.ringing.value.isEmpty())
        await("notification gone") { posted(key) == null }
        // The server does not exist, so what is to be sent stays in the outbox.
        val sent = Store.state.value.outbox.single()
        assertEquals("back", sent.topic)
        assertTrue(sent.body, "\"ntfyre\":\"ack\"" in sent.body)
    }

    @Test fun releasingRingsAgainAndTellsTheOthers() {
        val topic = topic(ackTopic = "back")
        use(topic)
        val key = receive(topic, "m1", priority = 5)
        Alerts.work(context, key)
        // Gone first, or the old notification would pass for the new one.
        await("notification gone") { posted(key) == null }

        Alerts.release(context, key)

        assertEquals(Status.OPEN, alert().status)
        assertEquals(setOf(key), Siren.ringing.value)
        await("notified again") { posted(key) != null }
        assertTrue(Store.state.value.outbox.last().body.contains("\"ntfyre\":\"release\""))
    }

    @Test fun aNewMessageReopensAnAlertThatWasDone() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1")
        Alerts.done(context, key)
        assertEquals(Status.DONE, alert().status)
        await("notification gone") { posted(key) == null }

        now += minute
        receive(topic, "m2")

        assertEquals(Status.OPEN, alert().status)
        assertTrue(alert().reopened)
        assertEquals(2, alert().count)
    }

    @Test fun theSenderCanTakeItsAlertBack() {
        val topic = topic()
        use(topic)
        Alerts.receive(context, topic, message("m1", sequence = "s1"))
        val key = alert().key
        await("notified") { posted(key) != null }

        Alerts.receive(context, topic, message("m2", event = "message_delete", sequence = "s1"))

        assertEquals(Status.DONE, alert().status)
        assertEquals("sender", alert().closedBy)
        await("notification gone") { posted(key) == null }
    }

    @Test fun aMutedAlertRingsAgainWhenItsTimeHasCome() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1", priority = 5)
        Alerts.mute(context, key, now + 60 * minute)
        assertEquals(Status.MUTED, alert().status)
        assertTrue(Siren.ringing.value.isEmpty())
        await("notification gone") { posted(key) == null }

        now += 60 * minute + 1_000
        Alerts.wake(context)

        assertEquals(Status.OPEN, alert().status)
        assertEquals(setOf(key), Siren.ringing.value)
        await("notified again") { posted(key) != null }
    }

    @Test fun aMuteThatEndedLongBeforeTheStartDoesNotRing() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1", priority = 5)
        Alerts.mute(context, key, now + minute)
        await("notification gone") { posted(key) == null }

        now += 60 * minute
        Alerts.wake(context, onStart = true)

        assertEquals(Status.OPEN, alert().status)
        assertTrue(Siren.ringing.value.isEmpty())
        await("notified") { posted(key) != null }
    }

    @Test fun switchingATopicOffTakesItsNotificationsAndSirenAlong() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1", priority = 5)

        Alerts.switch(context, topic.id, on = false)

        assertTrue(Siren.ringing.value.isEmpty())
        await("notifications gone") { notifications.activeNotifications.none { it.tag == key || it.tag == topic.id } }
        Alerts.receive(context, topic, message("m2", title = "Another"))
        assertEquals(key, alert().key)
    }

    @Test fun movingATopicKeepsItsAlerts() {
        // Switched off, so that no connection is opened.
        val topic = topic().copy(enabled = false)
        val alert = Alert("${topic.id}#Disk full", topic.id, "Disk full", "92 %", 3, now, 1, Status.OPEN, 0, "m1")
        use(topic)
        Store.state.value = Store.state.value.copy(alerts = listOf(alert))

        Alerts.move(context, topic.id, server, "elsewhere")

        assertEquals("$server/elsewhere", alert().topicId)
        assertEquals("$server/elsewhere#Disk full", alert().key)
    }

    @Test fun cleaningUpRemovesOnlyWhatIsClosed() {
        val topic = topic()
        use(topic)
        val closed = receive(topic, "m1")
        Alerts.done(context, closed)
        Alerts.receive(context, topic, message("m2", title = "Another"))

        Alerts.cleanClosed(context)

        assertEquals("Another", alert().title)
    }

    @Test fun aNewMessageForADoneAlertOpensItAgain() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1")
        Alerts.done(context, key)

        now += minute
        Alerts.receive(context, topic, message("m2"))

        assertEquals(Status.OPEN, alert().status)
    }

    @Test fun aMessageTheSenderTakesBackIsClosed() {
        val topic = topic()
        use(topic)
        receive(topic, "m1")

        Alerts.receive(context, topic, message("x", event = "message_delete", sequence = "m1"))

        assertEquals(Status.DONE, alert().status)
    }

    @Test fun theAppsOwnAlertIsAcknowledgedWithoutTellingAnybody() {
        use(topic(ackTopic = "back"))
        Alerts.raise(context, 3, "Not receiving alerts", "No connection")

        Alerts.work(context, Alerts.CONNECTION)

        assertEquals(Status.WORKING, alert().status)
        assertTrue(Store.state.value.outbox.isEmpty())
    }

    @Test fun closedAlertsCanBeCleared() {
        val topic = topic()
        use(topic)
        val key = receive(topic, "m1")
        Alerts.done(context, key)

        Alerts.cleanClosed(context)

        assertTrue(Store.state.value.alerts.none { it.key == key })
    }
}
