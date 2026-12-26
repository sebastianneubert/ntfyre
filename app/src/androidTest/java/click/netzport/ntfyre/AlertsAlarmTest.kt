package click.netzport.ntfyre

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** When [Alerts] lets the alarm ring and ends it, without a sound. */
class AlertsAlarmTest : DeviceTest() {
    private val minute = 60_000L

    private class Silent : Alarm {
        override val ringing = MutableStateFlow(emptySet<String>())
        override var screenHeldUntil = 0L
        val started = mutableListOf<Pair<String, Int>>()

        override fun start(context: Context, key: String, tone: Int) {
            started += key to tone
            ringing.value += key
        }

        override fun stop(key: String) {
            ringing.value -= key
        }

        override fun muteRinging(context: Context) = Unit
        override fun preview(context: Context, tone: Int) = Unit
        override fun stopPreview() = Unit
    }

    private val silent = Silent()

    @Before fun silence() {
        Alarm.current = silent
    }

    @After fun realAlarm() {
        Alarm.current = Siren
    }

    private fun receive(priority: Int): String {
        val topic = topic().copy(tone = 3)
        use(topic)
        Alerts.receive(context, topic, message("m1", priority = priority))
        return alert().key
    }

    @Test fun onlyPriority5Rings() {
        receive(priority = 4)
        assertEquals(emptyList<Pair<String, Int>>(), silent.started)
    }

    @Test fun priority5RingsWithTheToneOfItsTopicUntilItIsClosed() {
        val key = receive(priority = 5)
        assertEquals(listOf(key to 3), silent.started)

        Alerts.done(context, key)

        assertEquals(emptySet<String>(), silent.ringing.value)
        assertEquals(emptySet<String>(), Siren.ringing.value)
    }

    @Test fun theAppsOwnAlertRingsWithTheToneOfTheAppUnlessItIsAboutOneTopic() {
        val topic = topic().copy(tone = 3)
        use(topic)

        Alerts.raise(context, 5, "Not receiving alerts", "No connection")
        Alerts.raise(context, 5, "No heartbeat", "No heartbeat", about = topic.id)

        assertEquals(listOf(Alerts.CONNECTION to DEFAULT_TONE, Alerts.CONNECTION to 3), silent.started)
    }

    // Reported as #117: the siren went on, and a mute that ended made it ring again.
    @Test fun aRemovedTopicFallsSilentAndStaysSo() {
        val key = receive(priority = 5)
        Alerts.mute(context, key, now + 5 * minute)
        now += 5 * minute + 1_000
        Alerts.wake(context)
        assertEquals(setOf(key), silent.ringing.value)

        Alerts.remove(context, topic().id)

        assertEquals(emptySet<String>(), silent.ringing.value)
        assertEquals(emptyList<Alert>(), Store.state.value.alerts)
    }

    @Test fun aMuteOfARemovedTopicEndsWithoutASound() {
        val key = receive(priority = 5)
        Alerts.mute(context, key, now + 5 * minute)
        silent.started.clear()

        Alerts.remove(context, topic().id)
        now += 5 * minute + 1_000
        Alerts.wake(context)

        assertEquals(emptyList<Pair<String, Int>>(), silent.started)
    }

    /** What is left of the alarm after the process has ended: nothing. */
    private fun restart() {
        silent.ringing.value = emptySet()
        silent.started.clear()
    }

    @Test fun anAlertThatRangRingsOnAfterARestart() {
        val key = receive(priority = 5)
        restart()

        Alerts.ringOn(context)

        assertEquals(listOf(key to 3), silent.started)
    }

    @Test fun whatRingsAlreadyIsNotStartedAgain() {
        val key = receive(priority = 5)

        Alerts.ringOn(context)

        assertEquals(listOf(key to 3), silent.started)
    }

    @Test fun aSilencedAlertStaysOpenAndQuietAfterARestart() {
        val key = receive(priority = 5)
        Alerts.silence(context, key)
        assertEquals(emptySet<String>(), silent.ringing.value)
        assertEquals(Status.OPEN, alert().status)
        restart()

        Alerts.ringOn(context)

        assertEquals(emptyList<Pair<String, Int>>(), silent.started)
    }

    @Test fun aMutedAlertRingsAgainWhenTheTimeIsUp() {
        val key = receive(priority = 5)
        Alerts.mute(context, key, now + 5 * minute)
        assertEquals(emptySet<String>(), silent.ringing.value)

        now += 5 * minute + 1_000
        Alerts.wake(context)

        assertEquals(listOf(key to 3, key to 3), silent.started)
    }
}
