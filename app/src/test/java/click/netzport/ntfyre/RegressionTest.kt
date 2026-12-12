package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class RegressionTest {
    private val timing = Timing(step = 1_000, gone = 500, grace = 0, pingEvery = 10_000, pingTimeout = 1_000)

    /** A silenced outage alert must not swallow a second, different failure. */
    @Test fun aNewFailureUnderAnAcknowledgedAlertIsStillRaised() {
        var now = 100_000L
        var outage: Outage? = null
        var alert: Alert? = null
        val raised = mutableListOf<Int>()
        fun look(vararg streams: Stream) {
            val health = Health.assess(streams.toList(), Device(), now, 0, timing)
            val next = Outage.next(outage, health, streams.toList(), alert, now, timing)
            outage = next.outage
            if (next.settle) alert = alert?.changedTo(Status.DONE, 0, "Ntfyre", now)
            next.raise?.let { alert = outageAlert(alert, it, "", now); raised += it }
        }
        val quietA = { Stream("a", false, now, senderQuiet = true) }
        repeat(12) { now += 100; look(quietA(), Stream("b", false, now)) }
        alert = alert!!.acknowledgedBy("Robin", now, true)
        val lost = now
        repeat(40) { now += 100; look(quietA(), Stream("b", false, lost)) }
        assertNotNull(alert)
        assertEquals(listOf(1, 1, 2, 3), raised)
    }

    /** A back channel that flaps must not send a message on every reconnect (ntfy.sh limits them). */
    @Test fun aShortDisconnectDoesNotRestartTheSchedule() {
        val tested = Ping().start(0, 0, "a").returned("a", 10)
        val after = tested.abandon().tick(1_000, 1_000, { "b" }, timing)
        assertEquals("", after.nonce)
    }
}
