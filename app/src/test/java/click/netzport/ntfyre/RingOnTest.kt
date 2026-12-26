package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which alerts the siren goes on for after a restart. */
class RingOnTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val topic = Topic("https://ntfy.example", "t", 0, 0, since = 0, ackTopic = "back")

    private fun message(id: String, priority: Int = 5) = Message(id, id, now / 1000, "Disk full", "92 %", priority)

    private fun State.with(id: String, priority: Int = 5) = received(topic.id, message(id, priority), now).state
    private fun State.changed(change: (Alert) -> Alert) = copy(alerts = alerts.map(change))

    private val ringing = State(topics = listOf(topic)).with("m1")

    @Test fun anAlertNobodyHasHandledRingsOn() {
        assertEquals(listOf("Disk full"), ringing.interrupted().map { it.title })
    }

    @Test fun onlyPriority5RingsOn() {
        assertTrue(State(topics = listOf(topic)).with("m1", priority = 4).interrupted().isEmpty())
    }

    /** Flood protection takes the sound of lower priorities only, so a priority 5 alert that rings on has always rung. */
    @Test fun floodProtectionSilencesPriority4ButNeverWhatRingsOn() {
        fun flood(priority: Int) = (1..10).runningFold(Received(State(topics = listOf(topic)))) { last, n ->
            last.state.received(topic.id, message("m$n", priority).copy(title = "Disk $n"), now)
        }.drop(1)
        assertEquals("the flood is one", 5, flood(4).count { it.silent })

        val urgent = flood(5)

        assertEquals(0, urgent.count { it.silent })
        assertEquals(10, urgent.last().state.interrupted().size)
    }

    @Test fun aRepeatWithinMinutesIsNotSilencedAtPriority5() {
        val again = ringing.received(topic.id, message("m2"), now + 1_000)
        assertFalse(again.silent)
        assertEquals(1, again.state.interrupted().size)
        // The same at priority 4 is, so the rule was at work.
        val lower = State(topics = listOf(topic)).with("m1", priority = 4)
        assertTrue(lower.received(topic.id, message("m2", priority = 4), now + 1_000).silent)
    }

    @Test fun whatWasHandledStaysQuiet() {
        assertTrue(ringing.changed { it.acknowledgedBy("Kim", now, mine = false) }.interrupted().isEmpty())
        assertTrue(ringing.changed { it.closedByOther("Kim", now) }.interrupted().isEmpty())
        assertTrue(ringing.changed { it.changedTo(Status.MUTED, now + minute, "Sam", now) }.interrupted().isEmpty())
    }

    @Test fun whatWasReopenedByHandStaysQuiet() {
        val closed = ringing.changed { it.changedTo(Status.DONE, 0, "Sam", now) }
        assertTrue(closed.changed { it.changedTo(Status.OPEN, 0, "Sam", now) }.interrupted().isEmpty())
    }

    @Test fun aSilencedAlertRingsOnOnlyAfterItWasRepeated() {
        val silenced = ringing.changed { it.copy(rings = false) }
        assertTrue(silenced.interrupted().isEmpty())
        assertEquals(1, silenced.with("m2").interrupted().size)
    }

    @Test fun aRepeatOfAnAcknowledgedAlertDoesNotRingOn() {
        assertTrue(ringing.changed { it.acknowledgedBy("Kim", now, mine = false) }.with("m2").interrupted().isEmpty())
    }

    @Test fun aReleasedAlertRingsOn() {
        val taken = ringing.changed { it.acknowledgedBy("Kim", now, mine = false) }
        assertEquals(1, taken.changed { it.handedBack("Kim", now, now) }.interrupted().size)
    }

    @Test fun aMuteThatEndedRingsOnUnlessItsEndCameLate() {
        val muted = ringing.changed { it.changedTo(Status.MUTED, now, "Sam", now) }
        fun woken(at: Long) = muted.waking(at, LATE_WAKE_MILLIS).single().alert
        assertTrue(woken(now + minute).rings)
        assertFalse(woken(now + 60 * minute).rings)
    }

    @Test fun switchingTheTopicOffEndsItForGood() {
        val off = ringing.switched(topic.id, on = false, now = now)
        assertTrue(off.interrupted().isEmpty())
        assertTrue(off.switched(topic.id, on = true, now = now).interrupted().isEmpty())
    }

    @Test fun aMuteThatEndedWhileTheTopicWasOffDoesNotRingOn() {
        val off = ringing.changed { it.changedTo(Status.MUTED, now, "Sam", now) }.switched(topic.id, on = false, now = now)
        val on = off.switched(topic.id, on = true, now = now + minute)
        assertEquals(Status.OPEN, on.alerts.single().status)
        assertTrue(on.interrupted().isEmpty())
    }

    @Test fun anAlertFromBeforeThisWasKeptStaysQuiet() {
        val old = Codec.alert(ringing.alerts.single()).apply { remove("rings") }
        assertFalse(Codec.alert(old).rings)
    }

    @Test fun theAppsOwnAlertRingsOnOnlyAtPriority5() {
        val quiet = outageAlert(null, 4, "", now)
        assertFalse(quiet.rings)
        assertTrue(outageAlert(quiet, 5, "", now).rings)
    }
}
