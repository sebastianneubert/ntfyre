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

    private fun muted(priority: Int, until: Long) = State(topics = listOf(topic)).received(topic.id, message("a").copy(priority = priority), 1_000).state
        .let { state -> state.copy(alerts = state.alerts.map { it.changedTo(Status.MUTED, until, "me", 2_000) }) }

    // Reported as #120.
    @Test fun aMutedAlertThatBecomesUrgentRings() {
        val received = muted(priority = 2, until = 60_000).received(topic.id, message("b").copy(priority = 5), 3_000)
        assertEquals(Status.OPEN, received.ring?.status)
        assertEquals(0L, received.ring?.mutedUntil)
        assertEquals(false, received.silent)
        assertEquals(3_000L, received.state.alerts.single().rangAt)
    }

    @Test fun aMuteHoldsAgainstAnythingElse() {
        fun after(priority: Int, until: Long, next: Int) = muted(priority, until).received(topic.id, message("b").copy(priority = next), 3_000)
        // Less than urgent; urgent already when it was muted; muted forever.
        listOf(after(2, 60_000, 4), after(5, 60_000, 5), after(2, FOREVER, 5)).forEach {
            assertNull(it.ring)
            assertEquals(Status.MUTED, it.state.alerts.single().status)
        }
        assertEquals(FOREVER, after(2, FOREVER, 5).state.alerts.single().mutedUntil)
    }

    @Test fun theRememberedIdsAreLimited() {
        var heard = topic
        repeat(SEEN_LIMIT + 100) { heard = heard.heard("m$it", 100) }
        assertEquals(SEEN_LIMIT, heard.seen.size)
        assertEquals(true, "m${SEEN_LIMIT + 99}" in heard.seen)
    }
}
