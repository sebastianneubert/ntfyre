package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the back channel is read from: the server resumes by the second of the last id, not by the id. */
class BackChannelCursorTest {
    private val topic = Topic("https://ntfy.example", "t", 0, 0, since = 0, ackTopic = "back")

    @Test fun anAlertThatWaitsForItsOwnMessageStopsWaitingWithoutBackChannel() {
        val base = outageAlert(null, 3, "", 1_000)
        val acked = base.acknowledgedBy("Anna", 2_000, true)
        val released = acked.handedBack("Anna", 3_000, 3_000, true)
        assertEquals(true, acked.awaiting)
        acked.withoutBackChannel().let { assertEquals(false, it.awaiting); assertEquals(Status.OPEN, it.status); assertEquals("", it.ackBy) }
        released.withoutBackChannel().let { assertEquals(false, it.awaiting); assertEquals(Status.OPEN, it.status) }
    }

    @Test fun anIdThatIsNotMadeOfWhatIdsAreMadeOfIsNotUsedInTheAddress() {
        val next = topic.read("x&auth=1", 100)!!
        assertEquals("", next.ackLast)
        assertEquals(100L, next.ackSince)
        assertEquals("", topic.read("", 100)!!.ackLast)
    }

    @Test fun aMessageMovesTheCursor() {
        val next = topic.read("a", 100)!!
        assertEquals("a", next.ackLast)
        assertEquals(100L, next.ackSince)
    }

    @Test fun whatTheServerHandsOnAgainInTheSameSecondIsReadOnce() {
        val after = topic.read("a", 100)!!.read("b", 100)!!
        // The stream restarts from b, and the server sends a again.
        assertNull(after.read("a", 100))
        assertNull(after.read("b", 100))
        assertEquals("b", after.ackLast)
    }

    @Test fun aNewSecondStartsAgain() {
        val next = topic.read("a", 100)!!.read("b", 100)!!.read("c", 101)!!
        assertEquals("c", next.ackSeen)
        assertEquals("c", next.ackLast)
    }

    @Test fun anotherMessageInTheSameSecondIsNew() {
        assertEquals("a,b", topic.read("a", 100)!!.read("b", 100)!!.ackSeen)
    }
}
