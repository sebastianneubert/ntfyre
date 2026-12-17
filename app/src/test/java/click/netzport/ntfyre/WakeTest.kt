package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun muted(key: String, until: Long, priority: Int = 5) =
        outageAlert(null, priority, "", now).copy(key = key, topicId = OWN_TOPIC, status = Status.MUTED, mutedUntil = until)

    private fun waking(vararg alerts: Alert) = State(alerts = alerts.toList()).waking(now)

    @Test fun aMuteThatEndedJustNowRingsAsBefore() {
        val (alert, late) = waking(muted("a", now - 10_000)).single()
        assertEquals(Status.OPEN, alert.status)
        assertEquals(now, alert.rangAt)
        assertEquals(false, late)
    }

    @Test fun aMuteThatEndedLongAgoOpensTheAlertButIsLate() {
        val (alert, late) = waking(muted("a", now - 6 * minute)).single()
        assertEquals(Status.OPEN, alert.status)
        assertTrue(late)
    }

    @Test fun theEdgeIsFiveMinutes() {
        assertEquals(false, waking(muted("a", now - 5 * minute)).single().late)
        assertEquals(true, waking(muted("a", now - 5 * minute - 1)).single().late)
    }

    @Test fun aMuteThatIsNotOverStaysMutedAndOneForeverToo() {
        assertTrue(waking(muted("a", now + minute), muted("b", FOREVER)).isEmpty())
    }

    @Test fun theMostUrgentComesFirstAndEachKnowsItsOwnLateness() {
        val list = waking(muted("low", now - minute, priority = 3), muted("high", now - 2 * 60 * minute, priority = 5))
        assertEquals(listOf("high", "low"), list.map { it.alert.key })
        assertEquals(listOf(true, false), list.map { it.late })
    }
}
