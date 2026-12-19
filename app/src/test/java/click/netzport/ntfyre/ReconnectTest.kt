package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectTest {
    private val timing = Timing()
    private val now = 10_000_000L
    private val topic = "https://ntfy.example.org/alerts"
    private val alerts = "$topic alerts 0"
    private val back = "$topic ack:https://ntfy.example.org/alerts-ack 0"

    private fun silent(alertsSeen: Long, backSeen: Long) =
        silentJobs(listOf(alerts, back), { id, isBack -> assertEquals(topic, id); if (isBack) backSeen else alertsSeen }, now, timing)

    @Test
    fun `a connection with a recent sign of life stays`() {
        assertEquals(emptyList<String>(), silent(now - 45_000, now - timing.stale))
    }

    @Test
    fun `only the silent stream is opened anew`() {
        assertEquals(listOf(alerts), silent(now - timing.stale - 1, now))
        assertEquals(listOf(back), silent(now, now - 10 * 60_000))
    }

    private fun assess(reconnecting: Boolean) = Health.assess(
        listOf(Stream(topic, false, now - 10 * 60_000, reconnecting = reconnecting)), Device(), now, listeningSince = 0, timing,
    )

    @Test
    fun `a stream that is connecting anew is not judged yet`() {
        val health = assess(reconnecting = true)
        assertEquals(emptyList<Reason>(), health.reasons)
        assertEquals(true, health.pending)
    }

    @Test
    fun `once its time is over it counts as offline`() {
        val health = assess(reconnecting = false)
        assertEquals(listOf(Reason(Cause.OFFLINE, listOf(topic))), health.reasons)
        assertEquals(false, health.pending)
    }
}
