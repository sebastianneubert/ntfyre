package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {
    private val now = 1_000_000_000L
    private val long = now - 3_600_000 // listening for an hour

    private fun stream(ago: Long, back: Boolean = false, refused: Boolean = false, topic: String = "a") =
        Stream(topic, back, now - ago, refused)

    private fun assess(vararg streams: Stream, device: Device = Device(), since: Long = long) =
        Health.assess(streams.toList(), device, now, since)

    @Test fun freshStreamsAreOk() {
        val health = assess(stream(30_000), stream(40_000, back = true))
        assertEquals(Level.OK, health.level)
        assertTrue(health.clear)
    }

    @Test fun aShortGapIsNoAlarmButNoAllClear() {
        val health = assess(stream(3 * 60_000))
        assertEquals(Level.OK, health.level)
        assertFalse(health.clear)
    }

    @Test fun anAlertStreamGoneForFiveMinutesIsBlind() {
        val health = assess(stream(30_000), stream(Health.GONE + 1, topic = "b"))
        assertEquals(Level.BLIND, health.level)
        assertEquals(listOf(Reason(Cause.OFFLINE, listOf("b"))), health.reasons)
    }

    @Test fun refusedIsBlindAtOnce() {
        assertEquals(Level.BLIND, assess(stream(0, refused = true)).level)
    }

    @Test fun aLostBackChannelOnlyDegrades() {
        assertEquals(Level.DEGRADED, assess(stream(30_000), stream(Health.GONE + 1, back = true)).level)
    }

    @Test fun aFreshlyStartedServiceGetsTimeToConnect() {
        val health = assess(stream(3_600_000), since = now - 1_000)
        assertEquals(Level.OK, health.level)
        assertTrue(health.pending)
        assertFalse(health.clear)
    }

    @Test fun alarmVolumeZeroIsSilent() {
        assertEquals(Level.SILENT, assess(stream(0), device = Device(alarmVolume = false)).level)
    }

    @Test fun theWorstReasonDecides() {
        val health = assess(stream(Health.GONE + 1), device = Device(batteryExempt = false, notifications = false))
        assertEquals(Level.BLIND, health.level)
        assertEquals(3, health.reasons.size)
    }
}
