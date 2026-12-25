package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchTest {
    private val topic = Topic("https://ntfy.sh", "disk", 0, 0, since = 1, seen = mapOf("a" to 1L), lastBeat = 1)
    private val other = topic.copy(name = "other")
    private fun alert(of: Topic, key: String, status: Status, mutedUntil: Long = 0) =
        Alert("${of.id}#$key", of.id, key, "", 3, 1, 1, status, mutedUntil, key)

    private val state = State(
        topics = listOf(topic, other),
        alerts = listOf(alert(topic, "open", Status.OPEN), alert(topic, "done", Status.DONE), alert(other, "kept", Status.OPEN)),
        history = listOf(Event(1, 3, topic.id), Event(1, 3, other.id)),
    )
    private val off = state.switched(topic.id, false, 5_000)

    @Test fun aRemovedTopicTakesAllThatIsLeftToDoForItAlong() {
        val message = Outgoing("https://ntfy.sh", "back", "{}", "${topic.id}#open")
        val kept = message.copy(key = "${other.id}#kept")
        val left = state.copy(
            outbox = listOf(message, kept),
            inbox = listOf(Incoming(topic.id, "open", "{}"), Incoming(other.id, "kept", "{}")),
        ).removed(topic.id)
        assertEquals(listOf(other), left.topics)
        assertEquals(listOf("kept"), left.alerts.map { it.title })
        assertEquals(listOf(kept), left.outbox)
        assertEquals(listOf(other.id), left.inbox.map { it.topicId })
        assertEquals(state.history, left.history)
    }

    @Test fun nothingOfASwitchedOffTopicIsSeen() {
        val active = off.active()
        assertEquals(listOf(other), active.topics)
        assertEquals(listOf("kept"), active.alerts.map { it.title })
        assertEquals(listOf(other.id), active.history.map { it.topicId })
        // Nothing is lost.
        assertEquals(3, off.alerts.size)
    }

    @Test fun messagesForASwitchedOffTopicDoNothing() {
        val message = Message("m", "m", 9, "full", "", 5)
        assertNull(off.received(topic.id, message, 9_000).ring)
        assertEquals(off, off.received(topic.id, message, 9_000).state)
        assertEquals(off, off.resolved(topic.id, message).state)
    }

    @Test fun switchedOnAgainItListensFromNowAndKeepsItsAlerts() {
        val on = off.switched(topic.id, true, 9_000)
        val again = on.topics.first()
        assertTrue(again.enabled)
        assertEquals(9, again.since)
        assertEquals(emptyMap<String, Long>(), again.seen)
        assertEquals(0, again.lastBeat)
        assertEquals(state.alerts, on.alerts)
    }

    @Test fun aMuteThatRanOutMeanwhileIsOver() {
        val muted = off.copy(alerts = listOf(alert(topic, "short", Status.MUTED, 6_000), alert(topic, "long", Status.MUTED, 20_000)))
        assertEquals(listOf(Status.OPEN, Status.MUTED), muted.switched(topic.id, true, 9_000).alerts.map { it.status })
    }

    @Test fun cleaningLeavesTheHiddenOnes() {
        assertEquals(3, off.withoutClosed().alerts.size)
        assertEquals(2, state.withoutClosed().alerts.size)
    }

    @Test fun switchingToWhatItIsChangesNothing() {
        assertEquals(state, state.switched(topic.id, true, 9_000))
    }
}
