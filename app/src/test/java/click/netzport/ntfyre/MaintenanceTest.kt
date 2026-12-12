package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceTest {
    private val topic = Topic("https://ntfy.sh", "t", 0, 0, since = 0)

    private fun alert(id: String, time: Long, status: Status = Status.DONE, mutedUntil: Long = 0) =
        Alert("${topic.id}#$id", topic.id, id, "", 3, time * 1000, 1, status, mutedUntil, id)

    private fun State.receive(id: String, time: Long, status: Status = Status.DONE): State {
        val state = received(topic.id, Message(id, id, time, id, "", 3), time * 1000).state
        return state.copy(alerts = state.alerts.map { if (it.lastId == id) it.copy(status = status) else it })
    }

    /** "since=" includes its own second: the server sends these again after every reconnect. */
    private fun State.replayed(id: String) =
        received(topic.id, Message(id, id, 200, id, "", 3), 0).state === this

    @Test fun cleanedAlertsDoNotComeBackOnReconnect() {
        val cleaned = State(topics = listOf(topic)).receive("old", 100).receive("a", 200).receive("b", 200).withoutClosed()
        assertTrue(cleaned.alerts.isEmpty())
        assertEquals(200, cleaned.topics.single().since)
        assertTrue(cleaned.replayed("a"))
        assertTrue(cleaned.replayed("b"))
        assertFalse(cleaned.replayed("new"))
        assertTrue(cleaned.received(topic.id, Message("a", "a", 200, "a", "", 3), 0).ring == null)
    }

    /** Two senders at once: the server may deliver the older second last. */
    @Test fun messagesArrivingOutOfOrderAreAllRemembered() {
        val cleaned = State(topics = listOf(topic)).receive("later", 201).receive("earlier", 200).withoutClosed()
        assertTrue(cleaned.replayed("later"))
        assertTrue(cleaned.replayed("earlier"))
    }

    @Test fun alertsStoredByAnEarlierVersionDoNotComeBackEither() {
        val stored = State(topics = listOf(topic.copy(since = 200)), alerts = listOf(alert("a", 200)))
        assertTrue(stored.withoutClosed().replayed("a"))
    }

    @Test fun onlyClosedAlertsAreRemoved() {
        val kept = listOf(
            alert("open", 1, Status.OPEN),
            alert("working", 2, Status.WORKING),
            alert("snoozed", 3, Status.MUTED, 1_000),
            alert("forever", 4, Status.MUTED, FOREVER),
        )
        assertEquals(kept, State(topics = listOf(topic), alerts = kept + alert("done", 5)).withoutClosed().alerts)
    }

    @Test fun onlyTheSecondAskedForIsRemembered() {
        assertEquals(mapOf("b" to 200L), topic.heard("a", 100).heard("b", 200).seen)
    }

    @Test fun resettingTheStatisticsKeepsAlertsAndTopics() {
        val before = State(topics = listOf(topic), alerts = listOf(alert("a", 1)), history = listOf(Event(1, 3, topic.id)))
        val after = before.withStatsReset()
        assertEquals(before.copy(history = emptyList(), alerts = before.alerts.map { it.copy(uncounted = true) }), after)
    }

    /** No clocks are compared: only what was there at the reset stays out of the response times. */
    @Test fun whatIsRaisedAfterAResetCountsAgain() {
        val reset = State(topics = listOf(topic)).receive("a", 100).withStatsReset()
        assertTrue(reset.alerts.single().uncounted)
        assertFalse(reset.receive("b", 50).alerts.first { it.lastId == "b" }.uncounted)
        // The same title again after closing is a new round.
        val again = reset.received(topic.id, Message("a2", "a2", 300, "a", "", 3), 0).state
        assertFalse(again.alerts.single().uncounted)
    }
}
