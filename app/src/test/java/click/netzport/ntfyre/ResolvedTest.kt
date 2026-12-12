package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolvedTest {
    private val topic = Topic("https://ntfy.sh", "alerts", 0, 0, since = 0)

    private fun message(id: String, title: String, time: Long = 100) = Message(id, id, time, title, "text", 3)

    private val firing = message("a", "🚨 [FIRING:1] Disk full servers")
    private val resolved = message("b", "✅ [RESOLVED] Disk full servers", 101)
    private val raised = State(topics = listOf(topic)).received(topic.id, firing, 1_000_000).state

    @Test fun titlesAsGrafanaWritesThem() {
        assertEquals(StateTitle(false, "Disk full servers"), stateTitle(firing.title))
        assertEquals(StateTitle(true, "Disk full servers"), stateTitle(resolved.title))
        assertEquals(StateTitle(false, "x (a b)"), stateTitle("[FIRING:2, RESOLVED:1] x (a b)"))
        assertNull(stateTitle("Disk full"))
        assertNull(stateTitle("Now [RESOLVED] Disk full"))
        assertNull(stateTitle("[RESOLVED]"))
    }

    @Test fun resolvedNamesTheAlertThatWasRaised() {
        val result = raised.resolved(topic.id, resolved)
        assertEquals(raised.alerts.single(), result.close)
        assertEquals(1, result.state.history.size)
        assertEquals(101L, result.state.topics.single().since)
    }

    @Test fun anotherNumberOfFiringIsTheSameAlert() {
        val again = raised.received(topic.id, message("c", "🚨 [FIRING:2] Disk full servers"), 1_000_001).state
        assertEquals(2, again.alerts.single().count)
    }

    @Test fun aResolvedMessageSeenBeforeCannotCloseALaterRound() {
        val once = raised.resolved(topic.id, resolved).state
        assertNull(once.resolved(topic.id, resolved).close)
    }

    @Test fun nothingToCloseRaisesNothing() {
        val result = State(topics = listOf(topic)).resolved(topic.id, resolved)
        assertNull(result.close)
        assertEquals(emptyList<Alert>(), result.state.alerts)
    }

    @Test fun mutedForeverStays() {
        val muted = raised.copy(alerts = raised.alerts.map { it.changedTo(Status.MUTED, FOREVER, "me", 1) })
        assertNull(muted.resolved(topic.id, resolved).close)
    }
}
