package click.netzport.ntfyre

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** When test messages go over a back channel. The rules of one are in [Ping] and tested without a device. */
class PingerTest : DeviceTest() {
    private val ntfy = LocalServer()
    private val topic = Topic(ntfy.url, "alerts", 0, 0, since = 0, ackTopic = "back")

    @Before fun subscribe() {
        Pinger.pings.value = emptyMap()
        use(topic)
        // Looking at the app's health gives up a round whose back channel is not connected.
        ListenService.backConnected.value = setOf(topic.id)
    }

    @After fun stopServer() {
        ListenService.backConnected.value = emptySet()
        ntfy.close()
    }

    private fun ping() = Pinger.pings.value.getValue(Pinger.key(topic))

    private fun awaitSent(count: Int) {
        await("$count test messages sent") { ntfy.requests.size >= count }
        Thread.sleep(300)
        assertEquals(count, ntfy.requests.size)
    }

    @Test fun theTestMessageCarriesItsNonceAndStaysOutOfStoreAndGoogle() {
        Pinger.test(context, topic)

        awaitSent(1)
        val request = ntfy.requests.single()
        assertEquals("/back", request.path)
        assertEquals(ping().nonce, JSONObject(request.body).getString("nonce"))
        assertEquals("no", request.headers["cache"])
        assertEquals("no", request.headers["firebase"])
    }

    @Test fun onlyTheRightNonceCountsAndEveryRoundHasItsOwn() {
        Pinger.test(context, topic)
        val first = ping().nonce

        Pinger.returned(context, topic, "somebody else's")
        assertTrue(ping().waiting)

        Pinger.returned(context, topic, first)
        assertTrue(!ping().waiting)
        assertNotNull(ping().roundTrip)

        Pinger.test(context, topic)
        assertNotEquals(first, ping().nonce)
    }

    @Test fun theScheduleSendsOnceAndWaits() {
        Pinger.tick(context, listOf(topic)) { true }
        Pinger.tick(context, listOf(topic)) { true }

        awaitSent(1)
    }

    @Test fun withoutAConnectionNothingIsSentAndARoundIsGivenUp() {
        Pinger.tick(context, listOf(topic)) { false }
        assertTrue(!ping().waiting)
        awaitSent(0)

        Pinger.test(context, topic)
        Pinger.tick(context, listOf(topic)) { false }
        assertTrue(!ping().waiting)
        assertTrue(!ping().lost)
    }

    @Test fun whatWasLostIsTestedAgainOnceTheConnectionIsBack() {
        Pinger.tick(context, listOf(topic)) { true }
        awaitSent(1)
        Pinger.pings.value = mapOf(Pinger.key(topic) to ping().copy(attempt = 0, lost = true))

        Pinger.retest(topic.id)
        Pinger.tick(context, listOf(topic)) { true }

        awaitSent(2)
    }
}
