package click.netzport.ntfyre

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
        ntfy.close()
    }

    private fun listen() {
        // Exempt from battery saving, an app may start its service from the background, as on a set up phone.
        val command = instrumentation.uiAutomation.executeShellCommand("dumpsys deviceidle whitelist +${context.packageName}")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
        use(topic)
        started = true
        ListenService.sync(context)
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

    @Test fun aTopicSwitchedOffIsNotConnectedAnyMore() {
        ntfy.answer = { LocalServer.Answer(body = JSONObject().put("event", "open").toString() + "\n", keepOpen = true) }
        listen()
        await("connected") { connected() }

        Alerts.switch(context, topic.id, on = false)

        await("disconnected") { !connected() }
    }
}
