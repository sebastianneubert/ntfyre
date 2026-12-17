package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTest {
    private fun alert(key: String, status: Status = Status.OPEN, priority: Int = 3, time: Long = 0, mutedUntil: Long = 0, closedAt: Long = 0, about: String = "") =
        outageAlert(null, priority, "", time).copy(key = key, status = status, mutedUntil = mutedUntil, closedAt = closedAt, about = about)

    private fun keys(alerts: List<Alert>, wanted: Status) = shownAlerts(alerts, wanted).map { it.key }

    @Test fun openAlertsWaitFirstThenWorkedOnThenMuted() {
        val alerts = listOf(
            alert("muted-late", Status.MUTED, mutedUntil = 900),
            alert("working", Status.WORKING, priority = 5),
            alert("muted-soon", Status.MUTED, mutedUntil = 100),
            alert("waiting-low", priority = 2),
            alert("waiting-high", priority = 4),
        )
        assertEquals(listOf("waiting-high", "waiting-low", "working", "muted-soon", "muted-late"), keys(alerts, Status.OPEN))
    }

    @Test fun closedAlertsComeNewestFirst() {
        val alerts = listOf(
            alert("old", Status.DONE, closedAt = 10),
            alert("new", Status.DONE, closedAt = 30),
            alert("middle", Status.DONE, closedAt = 20),
        )
        assertEquals(listOf("new", "middle", "old"), keys(alerts, Status.DONE))
    }

    @Test fun anAlertMutedForeverCountsAsClosed() {
        val alerts = listOf(alert("forever", Status.MUTED, mutedUntil = FOREVER), alert("open"))
        assertEquals(listOf("open"), keys(alerts, Status.OPEN))
        assertEquals(listOf("forever"), keys(alerts, Status.DONE))
    }

    private fun topic(name: String, server: String) =
        Topic(server = server, name = name, color = 0, symbol = 0, since = 0)

    @Test fun aServerThatRefusesIsAskedForOnceWhateverTheNumberOfTopics() {
        val topics = listOf(topic("a", "https://one"), topic("b", "https://one"), topic("c", "https://two"), topic("d", "https://three"))
        val errors = mapOf(topics[0].id to 401, topics[1].id to 403, topics[2].id to 500)
        assertEquals(listOf("https://one"), refusedServers(topics, errors))
        assertEquals(emptyList<String>(), refusedServers(topics, emptyMap()))
    }

    @Test fun aRefusedLoginAndAQuietSenderWithItsOwnAlertAreNotMentionedAgain() {
        val health = Health(
            reasons = listOf(
                Reason(Cause.REFUSED, listOf("t1")),
                Reason(Cause.SENDER_QUIET, listOf("t2")),
                Reason(Cause.SENDER_QUIET, listOf("t3")),
                Reason(Cause.BATTERY),
            ),
        )
        val alerts = listOf(alert("t2#heartbeat", about = "t2"))
        assertEquals(
            listOf(Reason(Cause.SENDER_QUIET, listOf("t3")), Reason(Cause.BATTERY)),
            unsaidProblems(health, alerts),
        )
    }

    @Test fun aClosedAlertDoesNotSilenceItsSender() {
        val health = Health(reasons = listOf(Reason(Cause.SENDER_QUIET, listOf("t2"))))
        val alerts = listOf(alert("t2#heartbeat", Status.DONE, about = "t2"))
        assertEquals(health.reasons, unsaidProblems(health, alerts))
    }
}
