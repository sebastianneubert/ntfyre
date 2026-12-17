package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {
    private val now = 1_000_000_000L
    private val long = now - 3_600_000 // listening for an hour

    private fun stream(ago: Long, back: Boolean = false, refused: Boolean = false, topic: String = "a") =
        Stream(topic, back, now - ago, refused)

    private fun assess(vararg streams: Stream, device: Device = Device(), since: Long = long) =
        Health.assess(streams.toList(), device, now, since)

    @Test fun freshStreamsAreOk() {
        val health = assess(stream(30_000), stream(40_000, back = true))
        assertEquals(Level.OK, health.level)
        assertTrue(health.clear)
    }

    @Test fun aShortGapIsNoAlarmButNoAllClear() {
        val health = assess(stream(3 * 60_000))
        assertEquals(Level.OK, health.level)
        assertFalse(health.clear)
    }

    @Test fun anAlertStreamGoneForFiveMinutesIsBlind() {
        val health = assess(stream(30_000), stream(Timing().gone + 1, topic = "b"))
        assertEquals(Level.BLIND, health.level)
        assertEquals(listOf(Reason(Cause.OFFLINE, listOf("b"))), health.reasons)
    }

    @Test fun refusedIsBlindAtOnce() {
        assertEquals(Level.BLIND, assess(stream(0, refused = true)).level)
    }

    @Test fun aLostBackChannelOnlyDegrades() {
        assertEquals(Level.DEGRADED, assess(stream(30_000), stream(Timing().gone + 1, back = true)).level)
    }

    @Test fun aFreshlyStartedServiceGetsTimeToConnect() {
        val health = assess(stream(3_600_000), since = now - 1_000)
        assertEquals(Level.OK, health.level)
        assertTrue(health.pending)
        assertFalse(health.clear)
    }

    @Test fun alarmVolumeZeroIsSilent() {
        assertEquals(Level.SILENT, assess(stream(0), device = Device(alarmVolume = false)).level)
    }

    private fun minutes(n: Int) = now + n * 60_000L

    @Test fun oneStepEveryTenMinutesUpToTheAlarm() {
        var escalation = Escalation(0, now)
        var status: Status? = null
        val stages = (1..70).mapNotNull { minute ->
            val before = escalation.stage
            escalation = escalation.next(status, 0, 0, minutes(minute))
            if (escalation.stage == before) null else (minute to escalation.stage).also { status = Status.OPEN }
        }
        assertEquals(listOf(10 to 1, 20 to 2, 30 to 3, 40 to 4, 50 to 5), stages)
    }

    @Test fun acknowledgedAndMutedDoNotEscalate() {
        val escalation = Escalation(2, now)
        assertEquals(escalation, escalation.next(Status.WORKING, 0, 0, minutes(60)))
        assertEquals(escalation, escalation.next(Status.MUTED, 0, 0, minutes(60)))
    }

    @Test fun afterAMuteTheNextStepIsTenMinutesAway() {
        val woken = Escalation(2, now)
        assertEquals(2, woken.next(Status.OPEN, 0, minutes(60), minutes(65)).stage)
        assertEquals(3, woken.next(Status.OPEN, 0, minutes(60), minutes(70)).stage)
    }

    @Test fun closingStartsOver() {
        val closed = Escalation(3, now).next(Status.DONE, minutes(5), 0, minutes(6))
        assertEquals(Escalation(0, minutes(5)), closed)
        assertEquals(0, closed.next(Status.DONE, minutes(5), 0, minutes(14)).stage)
        assertEquals(1, closed.next(Status.DONE, minutes(5), 0, minutes(15)).stage)
    }

    @Test fun awayFromHomeSilenceIsFine() {
        val health = assess(Stream("a", false, now - 3_600_000, refused = true, away = true))
        assertEquals(Level.OK, health.level)
        assertEquals(listOf("a"), health.away)
        assertFalse(health.clear)
    }

    @Test fun homeIsTheNamedWifiOrOneWhoseNameCannotBeRead() {
        assertFalse(isAway("home", onWifi = true, ssid = "home"))
        assertFalse(isAway("home", onWifi = true, ssid = null))
        assertTrue(isAway("home", onWifi = true, ssid = "cafe"))
        assertTrue(isAway("home", onWifi = false, ssid = null))
        // No name entered yet: nothing counts as away.
        assertFalse(isAway("", onWifi = true, ssid = "cafe"))
    }

    @Test fun aQuietSenderIsBlind() {
        val health = assess(Stream("a", false, now, senderQuiet = true))
        assertEquals(listOf(Reason(Cause.SENDER_QUIET, listOf("a"))), health.reasons)
        assertEquals(Level.BLIND, health.level)
    }

    @Test fun aSenderIsOnTimeThenOverdueThenMissing() {
        val period = 15 * 60_000L
        val last = 1_000_000L
        assertEquals(Beat.ON_TIME, beatState(period, last, 0, last + period - 1))
        assertEquals(Beat.OVERDUE, beatState(period, last, 0, last + period))
        assertEquals(Beat.OVERDUE, beatState(period, last, 0, last + 2 * period - 1))
        assertEquals(Beat.MISSED_TWICE, beatState(period, last, 0, last + 2 * period))
        assertEquals(Beat.MISSED_TWICE, beatState(period, last, 0, last + quietAfter(period)))
        assertEquals(Beat.MISSING, beatState(period, last, 0, last + quietAfter(period) + 1))
        assertEquals(Beat.WAITING, beatState(period, 0, last, last + period))
    }

    @Test fun onlyNewerBeatsAreCounted() {
        val topic = Topic("https://ntfy.sh", "t", 0, 0, since = 0).beaten(10).beaten(25).beaten(25).beaten(20)
        assertEquals(listOf(25L, 10L, 10L), listOf(topic.lastBeat, topic.prevBeat, topic.firstBeat))
        assertEquals(2, topic.beats)
    }

    @Test fun theAlertAboutOneTopicTakesItsLookButStaysTheAppsOwn() {
        val alert = outageAlert(null, 1, "quiet", 10, "Missing heartbeat", about = "a")
        assertEquals(listOf("a", OWN_TOPIC), listOf(alert.look, alert.topicId))
        // Something else failing as well: it is about no single topic any more.
        assertEquals(OWN_TOPIC, outageAlert(alert, 2, "more", 20).look)
    }

    @Test fun anyMessageCountsForItsOwnTopicOnly() {
        val topics = listOf("a", "b").map { Topic("https://ntfy.sh", it, 0, 0, since = 0) }
        val next = State(topics, emptyList()).alive(topics[0].id, 10)
        assertEquals(listOf(10L, 0L), next.topics.map { it.lastBeat })
    }

    @Test fun theShortLineSaysWhenTheNextBeatIsDue() {
        val hour = 3_600_000L
        assertEquals(BeatDue(BeatDue.Kind.MINUTES, 12), beatDue(15 * 60_000, 0, 3 * 60_000 + 1))
        assertEquals(BeatDue(BeatDue.Kind.MINUTES, 1), beatDue(15 * 60_000, 0, 15 * 60_000 - 1))
        assertEquals(BeatDue(BeatDue.Kind.OVERDUE, 0), beatDue(15 * 60_000, 0, 15 * 60_000))
        assertEquals(BeatDue(BeatDue.Kind.HOURS, 24), beatDue(24 * hour, 0, 1))
    }

    @Test fun onlyTheLowestPriorityIsASignOfLife() {
        assertTrue(isHeartbeat(1, listOf("heartbeat")))
        assertFalse(isHeartbeat(4, listOf("heartbeat")))
        assertFalse(isHeartbeat(1, listOf("other")))
    }

    @Test fun theWorstReasonDecides() {
        val health = assess(stream(Timing().gone + 1), device = Device(batteryExempt = false, notifications = false))
        assertEquals(Level.BLIND, health.level)
        assertEquals(3, health.reasons.size)
    }
}
