package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun muted(key: String, until: Long, priority: Int = 5) =
        outageAlert(null, priority, "", now).copy(key = key, topicId = OWN_TOPIC, status = Status.MUTED, mutedUntil = until)

    private fun waking(vararg alerts: Alert) = State(alerts = alerts.toList()).waking(now, LATE_WAKE_MILLIS)

    @Test fun aMuteThatEndedJustNowRingsAsBefore() {
        val (alert, late) = waking(muted("a", now - 10_000)).single()
        assertEquals(Status.OPEN, alert.status)
        assertEquals(now, alert.rangAt)
        assertEquals(false, late)
    }

    @Test fun aLateWakeLeavesTheTimeOfTheLastRingAloneAndAnOnTimeWakeSetsIt() {
        val before = now - 3 * 60 * minute
        val late = waking(muted("a", now - 6 * minute).copy(rangAt = before)).single()
        assertEquals(before, late.alert.rangAt)
        val onTime = waking(muted("b", now - minute).copy(rangAt = before)).single()
        assertEquals(now, onTime.alert.rangAt)
    }

    @Test fun aLateWakeDoesNotSilenceTheNextRealMessageOfTheAlert() {
        // Priority 5 is never silenced by the flood rules; a lower one is, for five minutes after a ring.
        val topic = Topic("https://ntfy.example", "t", 0, 0, since = 0)
        val id = topicId(topic.server, topic.name)
        val message = Message("m2", "m2", now / 1000, "Door", "again", 4)
        val alert = muted(alertKey(id, message), now - 10 * minute, priority = 4).copy(topicId = id, rangAt = now - 3 * 60 * minute)
        val state = State(topics = listOf(topic), alerts = listOf(alert))
        val woken = state.copy(alerts = state.waking(now, LATE_WAKE_MILLIS).map { it.alert })
        assertEquals(false, woken.received(id, message, now + minute).silent)
        // The same with the time of the ring set, as an on-time wake does, would have been silenced.
        val rung = state.copy(alerts = listOf(alert.copy(status = Status.OPEN, mutedUntil = 0, rangAt = now)))
        assertEquals(true, rung.received(id, message, now + minute).silent)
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

    @Test fun theAlarmThatEndsAMuteMayComeLateAndStillRings() {
        // Without exact alarms the system may deliver it many minutes late; that is still news.
        val (alert, late) = State(alerts = listOf(muted("a", now - 20 * minute))).waking(now).single()
        assertEquals(false, late)
        assertEquals(now, alert.rangAt)
    }
}
