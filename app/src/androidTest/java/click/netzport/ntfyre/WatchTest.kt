package click.netzport.ntfyre

import android.app.NotificationManager
import android.os.ParcelFileDescriptor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What [Watch] makes of the streams and the phone: the alert about receiving nothing, and the notification of problems. */
class WatchTest : DeviceTest() {
    private val minute = 60_000L
    private var silenced = false

    @After fun allowSoundAgain() {
        if (silenced) doNotDisturb("off", NotificationManager.INTERRUPTION_FILTER_ALL)
    }

    private fun doNotDisturb(mode: String, expected: Int) {
        val output = instrumentation.uiAutomation.executeShellCommand("cmd notification set_dnd $mode")
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
        await("do not disturb $mode") { notifications.currentInterruptionFilter == expected }
    }

    private fun outage() = Store.state.value.alerts.find { it.key == Alerts.CONNECTION }

    @Test fun theAlertAboutReceivingNothingComesAfterTheGraceTimeAndNotBefore() {
        use(topic())
        val start = now
        Watch.evaluate(context, listeningSince = start)

        // Five minutes of silence count as offline, ten as worth an alert.
        now = start + 6 * minute
        val health = Watch.evaluate(context, listeningSince = start)
        assertTrue(health.reasons.any { it.cause == Cause.OFFLINE })
        assertNull(outage())

        now = start + 9 * minute
        Watch.evaluate(context, listeningSince = start)
        assertNull(outage())

        now = start + 11 * minute
        Watch.evaluate(context, listeningSince = start)
        assertEquals(1, outage()!!.priority)
        await("notified") { posted(Alerts.CONNECTION) != null }

        now = start + 22 * minute
        Watch.evaluate(context, listeningSince = start)
        assertEquals(2, outage()!!.priority)
    }

    @Test fun theAlertEndsWhenSomethingArrivesAgain() {
        val topic = topic()
        use(topic)
        val start = now
        Watch.evaluate(context, listeningSince = start)
        now = start + 11 * minute
        Watch.evaluate(context, listeningSince = start)
        await("notified") { posted(Alerts.CONNECTION) != null }

        Watch.seen(context, topic.id, back = false)
        Watch.evaluate(context, listeningSince = start)

        assertEquals(Status.DONE, outage()!!.status)
        assertEquals("Ntfyre", outage()!!.closedBy)
        await("notification gone") { posted(Alerts.CONNECTION) == null }
    }

    @Test fun aProblemOfThePhoneIsNotifiedOnceAndGoesAwayWhenSolved() {
        use(topic())
        fun problem() = notifications.activeNotifications.find { it.tag == "health" }
        silenced = true
        doNotDisturb("none", NotificationManager.INTERRUPTION_FILTER_NONE)
        // Do not disturb goes on to mute the streams a moment later, which is a second problem.
        Thread.sleep(1_000)

        val health = Watch.evaluate(context, listeningSince = now)
        assertTrue(health.reasons.any { it.cause == Cause.TOTAL_SILENCE })
        await("problem notified") { problem() != null }
        val posted = problem()!!.postTime

        val again = Watch.evaluate(context, listeningSince = now)
        Thread.sleep(500)
        assertEquals("the phone changed in between", health.reasons, again.reasons)
        assertEquals("posted a second time", posted, problem()!!.postTime)

        doNotDisturb("off", NotificationManager.INTERRUPTION_FILTER_ALL)
        Watch.evaluate(context, listeningSince = now)
        await("problem gone") { problem() == null }
    }
}
