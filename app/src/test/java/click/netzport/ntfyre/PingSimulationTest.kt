package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

/** The test message on a virtual clock: a round every 10 s, one second to come back. */
class PingSimulationTest {
    private val timing = Timing(pingEvery = 10_000, pingTimeout = 1_000)

    /** A phone and a pretend server that returns what it is told to. */
    private inner class Phone {
        var now = 0L
        var asleep = 0L
        var connected = true
        /** How many of the next messages get lost on the way. */
        var losing = 0
        var ping = Ping()
        private var rounds = 0
        private val underway = mutableListOf<String>()
        val log = mutableListOf<String>()

        private fun note(what: String) = log.add("%d %s".format(now / 1000, what))

        fun run(seconds: Int) = repeat(seconds * 10) {
            now += 100
            // Arrives a moment after it was sent.
            underway.toList().forEach { ping = ping.returned(it, now - asleep); underway.remove(it); note("back") }
            val before = ping
            ping = if (!connected) ping.abandon() else ping.tick(now, now - asleep, { "n${++rounds}" }, timing)
            if (ping.waiting && (ping.attempt != before.attempt || ping.nonce != before.nonce)) {
                note("sent ${ping.attempt}")
                if (losing > 0) losing-- else underway.add(ping.nonce)
            }
            if (ping.lost && !before.lost) note("lost")
        }

        fun health() = Health.assess(listOf(Stream("t", true, now, echoLost = ping.lost)), Device(), now, -60_000, timing)
    }

    @Test fun itComesBackAndIsSentAgainEveryRound() {
        val phone = Phone().apply { run(15) }
        assertEquals(listOf("0 sent 1", "0 back", "10 sent 1", "10 back"), phone.log)
        assertEquals(Level.OK, phone.health().level)
    }

    @Test fun oneLostMessageGetsASecondTry() {
        val phone = Phone().apply { losing = 1; run(5) }
        assertEquals(listOf("0 sent 1", "1 sent 2", "1 back"), phone.log)
        assertEquals(Level.OK, phone.health().level)
    }

    @Test fun twoLostMessagesDegradeUntilALaterRoundSucceeds() {
        val phone = Phone().apply { losing = 2; run(5) }
        assertEquals(listOf("0 sent 1", "1 sent 2", "2 lost"), phone.log)
        assertEquals(listOf(Reason(Cause.PING, listOf("t"))), phone.health().reasons)
        phone.run(6)
        assertEquals(Level.OK, phone.health().level)
    }

    @Test fun withoutAConnectionNothingIsJudged() {
        val phone = Phone().apply { losing = 9; run(1); connected = false; run(5) }
        assertEquals(listOf("0 sent 1"), phone.log)
        assertEquals(Level.OK, phone.health().level)
    }

    @Test fun sleepingIsNotALostMessage() {
        val ping = Ping().start(clock = 0, awake = 0, fresh = "a")
        // An hour on the clock, but the phone was only awake for half a second of it.
        assertEquals(ping, ping.tick(3_600_000, 500, { "b" }, timing))
    }

    @Test fun theMessageOfAnotherPhoneDoesNotCount() {
        val ping = Ping().start(0, 0, "mine")
        assertEquals(ping, ping.returned("theirs", 10))
    }
}
