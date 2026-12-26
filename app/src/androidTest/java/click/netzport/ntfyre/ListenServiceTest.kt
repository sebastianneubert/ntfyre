package click.netzport.ntfyre

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The running service against a server on the device: what it makes of a connection. */
class ListenServiceTest : DeviceTest() {
    private val ntfy = LocalServer()
    private val topic = Topic(ntfy.url, "alerts", 0, 0, since = 0)
    private var started = false

    @After fun stopService() {
        if (started) {
            Store.state.value = State()
            ListenService.sync(context)
            await("service stopped") { ListenService.since == 0L }
        }
        Watch.network = Wifi
        ntfy.close()
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    /** The switch for the whole device. */
    private fun switchLocation(on: Boolean) {
        val said = shell("cmd location set-location-enabled $on")
        await("location switched to $on: $said") { context.getSystemService(LocationManager::class.java).isLocationEnabled == on }
    }

    private fun listen(start: () -> Unit = { ListenService.sync(context) }, change: (State) -> State = { it }) {
        // Exempt from battery saving, an app may start its service from the background, as on a set up phone.
        shell("dumpsys deviceidle whitelist +${context.packageName}")
        use(topic)
        Store.state.value = change(Store.state.value)
        started = true
        start()
    }

    private fun connected() = topic.id in ListenService.connected.value

    @Test fun aMessageOnTheStreamBecomesAnAlert() {
        val line = message("m1").toString() + "\n"
        ntfy.answer = { LocalServer.Answer(body = line, keepOpen = true) }

        listen()

        await("connected") { connected() }
        await("alert") { Store.state.value.alerts.any { it.title == "Disk full" } }
        assertEquals("/alerts/json?since=0", ntfy.requests.first().path)
    }

    @Test fun aRefusalIsKeptUntilAConnectionSucceeds() {
        ntfy.answer = { LocalServer.Answer(401) }

        listen()

        await("refused") { ListenService.errors.value[topic.id] == 401 }
        assertTrue(!connected())

        ntfy.answer = { LocalServer.Answer(keepOpen = true) }
        await("connected") { connected() }
        assertEquals(null, ListenService.errors.value[topic.id])
    }

    @Test fun thePauseBetweenAttemptsGrows() {
        ntfy.answer = { LocalServer.Answer(500) }

        listen()

        await("three attempts") { ntfy.requests.size >= 3 }
        val (first, second, third) = ntfy.requests.take(3).map { it.at }
        assertTrue("${second - first} then ${third - second}", third - second > (second - first) * 3 / 2)
    }

    @Test fun aServerOnlyReachableAtHomeIsTriedLessOftenElsewhere() {
        var wifi: String? = null
        Watch.network = object : HomeNetwork {
            override fun connected(context: Context) = wifi != null
            override fun name(context: Context, fresh: Boolean) = wifi
            override fun access(context: Context) = WifiAccess()
        }
        ntfy.answer = { LocalServer.Answer(500) }
        listen { it.copy(homeWifi = mapOf(topic.server to "home")) }

        await("first attempt") { ntfy.requests.isNotEmpty() }
        // At home there would be two more by now, after one and after two seconds.
        Thread.sleep(3_500)
        assertEquals(1, ntfy.requests.size)

        wifi = "home"
        await("tried again at home") { ntfy.requests.size >= 2 }
    }

    @Test fun switchingLocationOffAndOnIsNoticedAtOnce() {
        val before = context.getSystemService(LocationManager::class.java).isLocationEnabled
        try {
            switchLocation(true)
            Watch.network = object : HomeNetwork {
                override fun connected(context: Context) = true
                override fun name(context: Context, fresh: Boolean) = "home"
                // Only the switch is the real one.
                override fun access(context: Context) = WifiAccess(locationOn = Wifi.access(context).locationOn)
            }
            ntfy.answer = { LocalServer.Answer(keepOpen = true) }
            listen { it.copy(homeWifi = mapOf(topic.server to "home")) }
            await("connected") { connected() }
            // The looks that follow a new connection are over; the next one by itself comes after half a minute.
            Thread.sleep(3_000)
            fun reported() = Watch.health.value.reasons.any { it.cause == Cause.LOCATION_OFF }
            assertTrue(!reported())

            switchLocation(false)
            await("reported") { reported() }

            switchLocation(true)
            await("solved") { !reported() }
        } finally {
            switchLocation(before)
        }
    }

    /** The app starts after an update, with an alert that rang before it. */
    private fun startAfterUpdate(): String {
        val shared = topic.copy(ackTopic = "back")
        val alert = Alert("${topic.id}#Disk full", topic.id, "Disk full", "92 %", 5, now, 1, Status.OPEN, 0, "m1", rings = true)
        listen({ BootReceiver().onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED)) }) {
            it.copy(topics = listOf(shared), alerts = listOf(alert))
        }
        await("shown") { posted(alert.key) != null }
        assertEquals("rings before anything was asked", emptySet<String>(), Siren.ringing.value)
        return alert.key
    }

    @Test fun anAlertThatRangRingsOnAfterAnUpdate() {
        ntfy.answer = { LocalServer.Answer(keepOpen = true) }

        val key = startAfterUpdate()

        await("rings", 15_000) { Siren.ringing.value == setOf(key) }
        await("still shown") { posted(key) != null }
    }

    @Test fun anAlertSomebodyTookDuringTheUpdateStaysQuiet() {
        val ack = JSONObject().put("ntfyre", "ack").put("incident", "Disk full").put("by", "Kim").put("at", now).put("round", now)
        val line = JSONObject().put("event", "message").put("id", "a1").put("time", now / 1000).put("message", ack.toString()).toString() + "\n"
        ntfy.answer = { LocalServer.Answer(body = if (it.path.startsWith("/back/")) line else "", keepOpen = true) }

        startAfterUpdate()

        await("taken", 15_000) { alert().status == Status.WORKING }
        // Longer than the service waits once it is connected.
        val until = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < until) {
            assertEquals(emptySet<String>(), Siren.ringing.value)
            Thread.sleep(50)
        }
    }

    @Test fun aServerThatCannotBeReachedDoesNotKeepAnAlertFromRingingOn() {
        ntfy.answer = { LocalServer.Answer(500) }

        val key = startAfterUpdate()

        await("rings", 40_000) { Siren.ringing.value == setOf(key) }
        assertTrue(!connected())
    }

    private fun outage() = Store.state.value.alerts.find { it.key == Alerts.CONNECTION }

    /** Fails until ten minutes have passed, which is when the app would say that it receives nothing. */
    private fun failForTenMinutes() {
        Timing.current = Timing(lastTry = 4_000)
        ntfy.answer = { LocalServer.Answer(500) }
        listen()
        // By now the pause between two attempts is longer than the last one gets.
        await("four attempts", 20_000) { ntfy.requests.size >= 4 }
        now += 11 * 60_000
    }

    @Test fun aConnectionThatComesBackAtTheLastAttemptRaisesNoAlert() {
        try {
            failForTenMinutes()
            ntfy.answer = { LocalServer.Answer(body = JSONObject().put("event", "open").toString() + "\n", keepOpen = true) }

            Watch.evaluate(context)

            // Sooner than the pause would have allowed.
            await("connected", 3_000) { connected() }
            Thread.sleep(6_000)
            assertEquals(null, outage())
        } finally {
            Timing.current = Timing()
        }
    }

    @Test fun ifTheLastAttemptFailsTooTheAlertComes() {
        try {
            failForTenMinutes()

            Watch.evaluate(context)

            assertEquals("raised before the last attempt", null, outage())
            // The clock of the app stands still in a test.
            now += 5_000
            await("alert", 15_000) { outage()?.priority == 1 }
        } finally {
            Timing.current = Timing()
        }
    }

    @Test fun aTopicSwitchedOffIsNotConnectedAnyMore() {
        ntfy.answer = { LocalServer.Answer(body = JSONObject().put("event", "open").toString() + "\n", keepOpen = true) }
        listen()
        await("connected") { connected() }

        Alerts.switch(context, topic.id, on = false)

        await("disconnected") { !connected() }
    }
}
