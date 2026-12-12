package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class MoveTest {
    private val topic = Topic("https://ntfy.sh", "disk", 0, 0, since = 1, ackTopic = "disk-ack", label = "Disks")
    private val alert = Alert("${topic.id}#full", topic.id, "full", "", 3, 1, 1, Status.OPEN, 0, "a")
    private val state = State(topics = listOf(topic), alerts = listOf(alert), history = listOf(Event(1, 3, topic.id)))

    @Test fun alertsAndHistoryComeAlong() {
        val moved = state.moved(topic.id, "https://ntfy.example.org", "disks", 500)
        val id = "https://ntfy.example.org/disks"
        assertEquals(id, moved.topics.single().id)
        assertEquals("Disks", moved.topics.single().shownName)
        assertEquals(500, moved.topics.single().since)
        assertEquals("$id#full", moved.alerts.single().key)
        assertEquals(id, moved.alerts.single().topicId)
        assertEquals(id, moved.history.single().topicId)
    }

    @Test fun aBackChannelOnTheOldServerIsSwitchedOff() {
        assertEquals("", state.moved(topic.id, "https://ntfy.example.org", "disk", 500).topics.single().ackTopic)
        assertEquals("disk-ack", state.moved(topic.id, topic.server, "disks", 500).topics.single().ackTopic)
    }

    @Test fun aTopicIsNotMovedOntoItsBackChannel() {
        assertEquals(state, state.moved(topic.id, topic.server, "disk-ack", 500))
    }

    @Test fun aTopicIsNotMovedOntoAnother() {
        val two = state.copy(topics = state.topics + topic.copy(name = "other"))
        assertEquals(two, two.moved(topic.id, topic.server, "other", 500))
    }
}
