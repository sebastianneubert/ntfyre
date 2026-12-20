package click.netzport.ntfyre

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** [PingRounds] with clocks the test moves and nothing sent over a network. */
class PingRoundsTest : DeviceTest() {
    private var elapsed = 1_000L
    private var uptime = 1_000L
    private val nonces = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val rounds = PingRounds(
        elapsed = { elapsed },
        uptime = { uptime },
        publish = { _, _, body, _ -> nonces += JSONObject(body).getString("nonce"); 200 },
        scope = scope,
        lookAgain = {},
    )
    private val topic = Topic("https://ntfy.invalid", "alerts", 0, 0, since = 0, ackTopic = "back")

    @After fun stopWaiting() = scope.cancel()

    private fun ping() = rounds.pings.value.getValue(rounds.key(topic))

    @Test fun theRoundTripIsTheTimeThePhoneWasAwake() {
        rounds.test(context, topic)

        elapsed += 60_000
        uptime += 42
        rounds.returned(context, topic, nonces.single())

        assertEquals(42L, ping().roundTrip)
    }

    @Test fun theNextRoundStartsAfterItsTime() {
        rounds.tick(context, listOf(topic)) { true }
        rounds.returned(context, topic, nonces.single())

        elapsed += Timing.current.pingEvery - 1
        rounds.tick(context, listOf(topic)) { true }
        assertEquals(1, nonces.size)

        elapsed += 1
        rounds.tick(context, listOf(topic)) { true }
        assertEquals(2, nonces.size)
    }
}
