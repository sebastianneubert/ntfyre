package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A phone on a virtual clock: one step of the escalation takes one second. The decisions are
 * the app's own (Health, Outage, the rules for alerts); only Android is played.
 */
class HeartbeatSimulationTest {
    private val timing = Timing(stale = 200, gone = 500, grace = 100, step = 1_000, minute = 100, lastTry = 300)

    private class Phone(val timing: Timing) {
        var now = 1_000_000L
        private val start = now
        var network = true
        var backChannelUp = true
        var refused = false
        /** Whether the service runs and can try once more. */
        var retries = false
        /** The connection comes back when it is tried anew. */
        var retryHelps = false
        var away = false
        /** How often the sender signs in; 0 expects nothing. */
        var period = 0L
        var sending = true
        private var lastBeat = 0L
        private var base: Long? = null
        var listeningSince = now - 60_000
        private var lastSeen = now
        private var lastSeenBack = now
        private var outage: Outage? = null
        var alert: Alert? = null
        var health = Health()
        val log = mutableListOf<String>()

        private fun note(what: String) = log.add("%.1f %s".format(java.util.Locale.US, (now - start) / 1000.0, what))

        fun look() {
            if (away || (network && !refused)) lastSeen = now
            if (away || (network && backChannelUp)) lastSeenBack = now
            alert?.let { if (it.status == Status.MUTED && it.mutedUntil <= now) { alert = it.woken(now); note("rings again ${it.priority}") } }
            if (period > 0 && sending && network && !away && (now - lastBeat) >= period) lastBeat = now
            base = beatBase(base, away, lastSeen, now, timing)
            val quiet = senderQuiet(period, lastBeat, base!!, now, timing)
            val streams = listOf(
                Stream("t", false, lastSeen, refused, away, senderQuiet = quiet),
                Stream("t", true, lastSeenBack, away = away),
            )
            health = Health.assess(streams, Device(), now, listeningSince, timing)
            val next = Outage.next(outage, health, streams, alert, now, timing, canRetry = retries)
            outage = next.outage
            if (next.retry.isNotEmpty()) {
                note("tries ${next.retry.joinToString()}")
                if (retryHelps) network = true
            }
            next.raise?.let { alert = outageAlert(alert, it, "", now); note("priority $it") }
            if (next.settle && alert?.status != Status.DONE) {
                alert = alert?.changedTo(Status.DONE, 0, "Ntfyre", now)
                if (alert != null) note("closed by itself")
            }
        }

        /** Lets [seconds] pass, looking every tenth of one. */
        fun run(seconds: Double) = repeat((seconds * 10).toInt()) { now += 100; look() }

        fun ack() { alert = alert!!.acknowledgedBy("Robin", now, true); note("ack") }
        fun release() { alert = alert!!.handedBack("Robin", now, now); note("release") }
        fun mute(seconds: Int) { alert = alert!!.changedTo(Status.MUTED, now + seconds * 1000, "", now); note("mute ${seconds}s") }
        fun close() { alert = alert!!.changedTo(Status.DONE, 0, "Robin", now); note("close") }
    }

    private fun simulate(script: Phone.() -> Unit): List<String> {
        val phone = Phone(timing).apply { look() }
        phone.script()
        println(phone.log.joinToString("\n"))
        return phone.log
    }

    @Test fun nobodyReacts() = assertEquals(
        listOf("1.0 priority 1", "2.0 priority 2", "3.0 priority 3", "4.0 priority 4", "5.0 priority 5"),
        simulate { network = false; run(20.0) },
    )

    @Test fun acknowledgedItWaitsUntilHandedBack() = assertEquals(
        listOf("1.0 priority 1", "2.0 priority 2", "2.5 ack", "12.5 release", "13.5 priority 3"),
        simulate { network = false; run(2.5); ack(); run(10.0); release(); run(1.2) },
    )

    @Test fun mutedItRingsAgainAndGoesOnFromThere() = assertEquals(
        listOf("1.0 priority 1", "1.5 mute 5s", "6.5 rings again 1", "7.5 priority 2"),
        simulate { network = false; run(1.5); mute(5); run(6.2) },
    )

    @Test fun closingStartsOverWhileTheOutageLasts() = assertEquals(
        listOf("1.0 priority 1", "2.0 priority 2", "2.5 close", "3.5 priority 1", "4.5 priority 2"),
        simulate { network = false; run(2.5); close(); run(2.0) },
    )

    @Test fun theConnectionComingBackSettlesItAndTheNextOutageStartsAtOne() = assertEquals(
        listOf("1.0 priority 1", "2.0 priority 2", "2.5 closed by itself", "6.4 priority 1"),
        simulate { network = false; run(2.4); network = true; run(3.0); network = false; run(1.2) },
    )

    @Test fun leavingHomeSettlesItAndComingBackStartsAfresh() = assertEquals(
        listOf("1.0 priority 1", "1.5 closed by itself", "22.4 priority 1"),
        // Home again at 21.5 with the server still down: the first step comes a second later, not at once.
        simulate { network = false; run(1.4); away = true; run(20.0); away = false; run(1.2) },
    )

    @Test fun aSenderThatKeepsSigningInRaisesNothing() = assertEquals(
        emptyList<String>(),
        simulate { period = 2_000; run(20.0) },
    )

    @Test fun aQuietSenderEscalatesAndItsReturnSettlesIt() = assertEquals(
        // Last sign of life at 4.1, quiet two periods and two minutes later, first step one second after that.
        listOf("9.4 priority 1", "10.4 priority 2", "10.6 closed by itself"),
        simulate { period = 2_000; run(5.0); sending = false; run(5.5); sending = true; run(1.0) },
    )

    @Test fun aSenderGetsItsFullTimeAfterTheConnectionWasGone() {
        val log = simulate { period = 2_000; run(1.0); sending = false; network = false; run(2.8); network = true; run(3.9) }
        // Only the outage itself was reported, and nothing more once the line was back.
        assertEquals(listOf("2.0 priority 1", "3.0 priority 2", "3.9 closed by itself"), log)
    }

    @Test fun aShortGapGoesUnnoticed() = assertEquals(
        emptyList<String>(),
        simulate { repeat(5) { network = false; run(0.4); network = true; run(0.4) } },
    )

    @Test fun aRefusedLoginEscalatesToo() = assertEquals(
        listOf("1.0 priority 1"),
        simulate { refused = true; run(1.5); assertEquals(Level.BLIND, health.level) },
    )

    @Test fun aLostBackChannelIsNoOutage() = assertEquals(
        emptyList<String>(),
        simulate { backChannelUp = false; run(10.0); assertEquals(Level.DEGRADED, health.level) },
    )

    @Test fun beforeTheFirstAlertItIsTriedOnceMore() = assertEquals(
        // Only before the first one, and the steps that follow count from it.
        listOf("1.0 tries t", "1.3 priority 1", "2.3 priority 2", "3.3 priority 3"),
        simulate { retries = true; network = false; run(3.5) },
    )

    @Test fun ifThatHelpsThereIsNoAlert() = assertEquals(
        listOf("1.0 tries t"),
        simulate { retries = true; retryHelps = true; network = false; run(5.0) },
    )

    @Test fun theNextOutageGetsAnAttemptOfItsOwn() = assertEquals(
        listOf("1.0 tries t", "4.0 tries t", "4.3 priority 1"),
        simulate { retries = true; retryHelps = true; network = false; run(3.0); retryHelps = false; network = false; run(1.5) },
    )

    @Test fun closingTheAlertBringsAnotherAttemptBeforeItReturns() = assertEquals(
        listOf("1.0 tries t", "1.3 priority 1", "1.5 close", "2.5 tries t", "2.8 priority 1"),
        simulate { retries = true; network = false; run(1.5); close(); run(1.5) },
    )

    @Test fun aRefusedLoginOrAQuietSenderIsAnnouncedAtOnce() {
        assertEquals(listOf("1.0 priority 1"), simulate { retries = true; refused = true; run(1.5) })
        assertEquals(
            listOf("9.4 priority 1"),
            simulate { retries = true; period = 2_000; run(5.0); sending = false; run(4.8) },
        )
    }

    @Test fun aRestartedServiceKeepsTheStep() = assertEquals(
        listOf("1.0 priority 1", "2.0 priority 2", "3.0 priority 3"),
        simulate { network = false; run(2.5); listeningSince = now; run(0.6) },
    )
}
