package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewTest {
    private val topic = Topic("https://ntfy.sh", "disk", 0, 0, since = 0)

    private fun alert(id: String, time: Long, status: Status = Status.OPEN) = outageAlert(null, 3, "", time)
        .copy(key = "${topic.id}#$id", topicId = topic.id, lastId = id, status = status)

    @Test fun theLimitDropsClosedAlertsBeforeOpenOnes() {
        val old = alert("old", 1)
        val closed = (2L..5L).map { alert("closed$it", it, Status.DONE) }
        assertEquals(listOf("closed5", "closed4", "old"), (closed + old).limited(3).map { it.lastId })
    }

    @Test fun theLimitStillHoldsForOpenOnes() {
        assertEquals(listOf("c", "b"), listOf(alert("a", 1), alert("b", 2), alert("c", 3)).limited(2).map { it.lastId })
    }

    @Test fun aSenderTakesAnAlertBackBySequenceOrMessageId() {
        val named = alert("m1", 1).copy(key = "${topic.id}#job")
        val titled = alert("m2", 2).copy(key = "${topic.id}#Disk full")
        val state = State(topics = listOf(topic), alerts = listOf(named, titled))
        assertEquals(named, state.withdrawn(topic.id, "job"))
        assertEquals(titled, state.withdrawn(topic.id, "m2"))
        assertNull(state.withdrawn(topic.id, "other"))
    }

    @Test fun anAlertIsUnsentWhileItsMessageWaitsForTheChannelInUse() {
        val shared = topic.copy(ackTopic = "disk-ack")
        val waiting = alert("m1", 1)
        val queued = Outgoing(shared.ackHost, "disk-ack", "{}", waiting.key)
        val state = State(topics = listOf(shared), alerts = listOf(waiting), outbox = listOf(queued))
        assertEquals(true, state.unsent(waiting))
        assertEquals(false, state.unsent(alert("m2", 2)))
        assertEquals(false, state.copy(topics = listOf(topic)).unsent(waiting))
        val moved = state.moved(shared.id, shared.server, "disk2", 5)
        assertEquals(true, moved.unsent(moved.alerts.single()))
    }

    @Test fun aClosedAlertStaysAsItWasClosed() {
        val state = State(topics = listOf(topic), alerts = listOf(alert("m1", 1, Status.DONE)))
        assertNull(state.withdrawn(topic.id, "m1"))
    }
}
