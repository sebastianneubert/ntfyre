package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiveTest {
    private val topic = Topic("https://ntfy.sh", "disk", 0, 0, since = 0)

    private fun message(id: String, title: String = "full", time: Long = 100) = Message(id, id, time, title, "92 %", 3)

    /** An old connection may deliver after its topic was removed or moved. */
    @Test fun aMessageForATopicThatIsGoneRaisesNothing() {
        val moved = State(topics = listOf(topic)).moved(topic.id, "https://ntfy.example.org", "disk", 50)
        val received = moved.received(topic.id, message("a"), 0)
        assertEquals(moved, received.state)
        assertNull(received.ring)
    }

    @Test fun aRepeatCountsUpAndTheSameMessageDoesNot() {
        val once = State(topics = listOf(topic)).received(topic.id, message("a"), 1_000_000).state
        val twice = once.received(topic.id, message("b"), 1_000_001)
        assertEquals(2, twice.state.alerts.single().count)
        assertEquals(true, twice.silent)
        assertEquals(twice.state, twice.state.received(topic.id, message("b"), 1_000_002).state)
    }

    @Test fun theRememberedIdsAreLimited() {
        var heard = topic
        repeat(SEEN_LIMIT + 100) { heard = heard.heard("m$it", 100) }
        assertEquals(SEEN_LIMIT, heard.seen.size)
        assertEquals(true, "m${SEEN_LIMIT + 99}" in heard.seen)
    }
}
