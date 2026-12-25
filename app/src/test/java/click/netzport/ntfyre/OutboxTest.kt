package click.netzport.ntfyre

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What waits to be sent over a back channel, see [queued]. */
class OutboxTest {
    private val topic = Topic("https://ntfy.sh", "disk", 0, 0, since = 0, ackTopic = "back")

    private fun alert(name: String, status: Status = Status.OPEN) =
        outageAlert(null, 3, "", 1_000).copy(key = "${topic.id}#$name", topicId = topic.id, status = status)

    private fun message(type: String, alert: Alert, by: String = "Sam", channel: String = "back") =
        Outgoing(topic.server, channel, JSONObject().put("ntfyre", type).put("by", by).toString(), alert.key)

    private fun Outgoing.type() = JSONObject(body).getString("ntfyre")

    private fun State.with(message: Outgoing) = queued(message).state

    // Found in a review: the 201st message pushed out the first, and its alert waited for an echo that never came.
    @Test fun anAckIsNotLostHoweverManyWait() {
        val alerts = List(ALERT_LIMIT) { alert("a$it").acknowledgedBy("Sam", 2_000, mine = true) }
        val state = alerts.fold(State(topics = listOf(topic), alerts = alerts)) { state, alert ->
            state.queued(message("ack", alert)).also { assertEquals(0, it.lost) }.state
        }
        assertEquals(alerts.map { it.key }, state.outbox.map { it.key })
        assertTrue(alerts.all(state::unsent))
    }

    @Test fun theLimitTakesTheOldestOfWhatNoAlertWaitsFor() {
        val open = alert("open").acknowledgedBy("Sam", 2_000, mine = true)
        val closed = alert("closed", Status.DONE)
        val first = message("ack", open)
        val gone = List(OUTBOX_LIMIT) { message("close", alert("gone$it")) }
        val before = State(topics = listOf(topic), alerts = listOf(open, closed), outbox = listOf(first) + gone)

        val (after, lost) = before.queued(message("close", closed))

        assertEquals(1, lost)
        assertEquals(listOf(first) + gone.drop(1) + message("close", closed), after.outbox)
    }

    @Test fun whatWaitsForAChannelNoLongerInUseCountsForTheLimit() {
        val alerts = List(OUTBOX_LIMIT + 1) { alert("a$it") }
        val state = State(topics = listOf(topic), alerts = alerts, outbox = alerts.map { message("ack", it, channel = "old") })
        val (after, lost) = state.queued(message("ack", alerts.first()))
        assertEquals(1, lost)
        assertEquals(alerts.drop(1).map { it.key } + alerts.first().key, after.outbox.map { it.key })
    }

    @Test fun aLaterMessageTakesThePlaceOfTheOnesBeforeIt() {
        val (one, two) = alert("one") to alert("two")
        val start = State(topics = listOf(topic), alerts = listOf(one, two)).with(message("ack", two))
        fun after(vararg types: String) = types.fold(start) { state, type -> state.with(message(type, one)) }.outbox.drop(1).map { it.type() }
        assertEquals(listOf("ack", "release"), after("ack", "release"))
        assertEquals(listOf("ack"), after("ack", "release", "ack"))
        assertEquals(listOf("ack", "release"), after("ack", "release", "ack", "release"))
        assertEquals(listOf("ack", "release", "close"), after("ack", "ack", "release", "close"))
        assertEquals(listOf("ack", "close"), after("ack", "release", "ack", "close"))
    }

    /** Applies what the server hands on, as the app does. */
    private fun Alert.read(stream: List<Outgoing>) = stream.fold(this) { alert, message ->
        val by = JSONObject(message.body).getString("by")
        when (alert.judge(message.type(), by)) {
            Verdict.ACK -> alert.acknowledgedBy(by, 3_000, false)
            Verdict.RELEASE -> alert.handedBack(by, 3_000, 3_000)
            Verdict.CONFIRM -> alert.confirmed()
            Verdict.CLOSE -> alert.closedByOther(by, 3_000)
            Verdict.IGNORE -> alert
        }
    }

    /** Muted while its own messages are still under way: they come back and must not end the mute, nor be waited for ever after. */
    @Test fun aMuteOutlastsTheEchoOfTheOwnMessages() {
        val acked = alert("a").acknowledgedBy("Sam", 2_000, true)
        val released = acked.handedBack("Sam", 2_100, 2_100, true)
        val sent = listOf(message("ack", acked), message("release", acked))
        listOf(FOREVER, 9_000L).forEach { until ->
            listOf(acked to sent.take(1), released to sent, released to sent.drop(1)).forEach { (alert, stream) ->
                val muted = alert.changedTo(Status.MUTED, until, "Sam", 2_200)
                val after = muted.read(stream)
                assertEquals("$until ${stream.size}", muted.copy(awaiting = false), after)
                // Once it is open again, others can take it.
                assertEquals(Verdict.ACK, after.woken(9_000).judge("ack", "Alex"))
            }
        }
    }

    /** Everything one phone can do without a connection, up to six steps, whoever held the alert before. */
    @Test fun theOthersEndUpTheSameAsWithEveryMessageSent() {
        val fresh = alert("a")
        val starts = listOf(fresh, fresh.acknowledgedBy("Alex", 2_000, false), fresh.acknowledgedBy("Sam", 2_000, false))
        var compared = 0
        fun go(start: Alert, mine: Alert, sent: List<Outgoing>, state: State) {
            if (sent.isNotEmpty()) {
                val (all, fewer) = start.read(sent) to start.read(state.outbox)
                assertEquals("$sent", all.status to all.ackBy, fewer.status to fewer.ackBy)
                // This phone agrees with them, and waits for nothing once its own messages have come back.
                val echoed = mine.read(state.outbox)
                assertEquals("$sent", all.status to all.ackBy, echoed.status to echoed.ackBy)
                assertEquals("$sent", false, echoed.awaiting)
                compared++
            }
            if (sent.size == 6 || mine.status == Status.DONE) return
            fun step(type: String, by: String, next: Alert) = message(type, mine, by).let {
                go(start, next, sent + it, state.copy(alerts = listOf(next)).with(it))
            }
            step("ack", "Sam", mine.acknowledgedBy("Sam", 2_500, true))
            if (mine.status == Status.WORKING) step("release", mine.ackBy, mine.handedBack(mine.ackBy, 2_500, 2_500, true))
            step("close", "Sam", mine.changedTo(Status.DONE, 0, "Sam", 2_500))
        }
        starts.forEach { go(it, it, emptyList(), State(topics = listOf(topic), alerts = listOf(it))) }
        assertTrue("compared $compared", compared > 100)
    }
}
