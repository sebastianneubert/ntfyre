package click.netzport.ntfyre

import android.app.NotificationManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.Settings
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

    /** A phone that is on the Wi-Fi [on], or on none. */
    private class Phone(var on: String?, var mayRead: Boolean = true, var locationOn: Boolean = true) : HomeNetwork {
        override fun connected(context: Context) = on != null
        override fun name(context: Context, fresh: Boolean) = on.takeIf { mayRead }
        override fun access(context: Context) = WifiAccess(precise = mayRead, approximate = mayRead, always = mayRead, locationOn = locationOn)
    }

    @After fun realNetwork() {
        Watch.network = Wifi
    }

    private fun homeOnly(phone: Phone) {
        val topic = topic()
        use(topic)
        Store.state.value = Store.state.value.copy(homeWifi = mapOf(topic.server to "home"))
        Watch.network = phone
    }

    @Test fun awayFromHomeTheSilenceOfAHomeServerIsNoOutage() {
        val phone = Phone(on = null)
        homeOnly(phone)
        val start = now
        Watch.evaluate(context, listeningSince = start)

        now = start + 11 * minute
        val away = Watch.evaluate(context, listeningSince = start)
        assertEquals(1, away.away.size)
        assertNull(outage())

        // Coming home starts with the usual time to connect, and only then it counts.
        phone.on = "home"
        now += minute
        val home = Watch.evaluate(context, listeningSince = start)
        assertTrue(home.away.isEmpty())
        assertNull(outage())

        now += 11 * minute
        Watch.evaluate(context, listeningSince = start)
        assertEquals(1, outage()!!.priority)
    }

    @Test fun aNameThatCannotBeReadIsReportedAndCountsAsHome() {
        homeOnly(Phone(on = "home", mayRead = false))

        val health = Watch.evaluate(context, listeningSince = now)

        assertTrue(health.away.isEmpty())
        assertTrue(health.reasons.any { it.cause == Cause.WIFI_NAME })
    }

    @Test fun locationSwitchedOffIsReportedOnlyWhileAServerIsAtHome() {
        val phone = Phone(on = "home", locationOn = false)
        homeOnly(phone)
        fun causes() = Watch.evaluate(context, listeningSince = now).reasons.map { it.cause }

        assertTrue(Cause.LOCATION_OFF in causes())
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Watch.fix(context, Cause.LOCATION_OFF)!!.action)

        phone.locationOn = true
        assertTrue(Cause.LOCATION_OFF !in causes())

        phone.locationOn = false
        // The server is remembered, but no topic is on it any more.
        Store.state.value = Store.state.value.copy(topics = listOf(Topic("https://other.invalid", "t", 0, 0, since = 0)))
        assertTrue(Cause.LOCATION_OFF !in causes())
    }

    @Test fun aHomeWithoutANameIsReportedWithItsTopic() {
        homeOnly(Phone(on = "cafe"))
        Store.state.value = Store.state.value.let { it.copy(homeWifi = it.homeWifi.mapValues { "" }) }

        val health = Watch.evaluate(context, listeningSince = now)

        assertTrue(Reason(Cause.WIFI_UNSET, listOf(topic().id)) in health.reasons)
    }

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
