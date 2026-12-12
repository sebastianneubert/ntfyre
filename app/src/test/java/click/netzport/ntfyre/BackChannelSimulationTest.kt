package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Several phones sharing a pretend back channel; who holds the alert afterwards. */
class BackChannelSimulationTest {
    private var now = 1_000_000L

    private data class Message(val release: Boolean, val by: String, val at: Long)

    private inner class Phone(val name: String) {
        var alert = outageAlert(null, 3, "", now).copy(key = "t#disk", topicId = "t")

        fun receive(message: Message) {
            when (alert.judge(message.release, message.by, message.at, now)) {
                Verdict.ACK -> alert = alert.acknowledgedBy(message.by, message.at, false)
                Verdict.RELEASE -> alert = alert.handedBack(message.by, message.at, now)
                Verdict.IGNORE -> Unit
            }
        }

        fun ack(): Message {
            now += 1_000
            alert = alert.acknowledgedBy(name, now, true)
            return Message(false, name, now)
        }

        fun release(): Message {
            now += 1_000
            val message = Message(true, alert.ackBy, now)
            alert = alert.handedBack(alert.ackBy, now, now)
            return message
        }
    }

    private val anna = Phone("Anna")
    private val ben = Phone("Ben")

    /** The server hands every message to everybody, the sender included. */
    private fun publish(message: Message) = listOf(anna, ben).forEach { it.receive(message) }

    private fun holders() = listOf(anna, ben).map { it.alert.ackBy }

    @Test fun anAckReachesTheOthers() {
        publish(anna.ack())
        assertEquals(listOf("Anna", "Anna"), holders())
        assertEquals("", anna.alert.takenFrom)
    }

    @Test fun takingOverMovesTheAlert() {
        publish(anna.ack())
        publish(ben.ack())
        assertEquals(listOf("Ben", "Ben"), holders())
        assertEquals("Anna", anna.alert.takenFrom)
    }

    @Test fun releasingOpensItForEverybody() {
        publish(anna.ack())
        publish(anna.release())
        assertEquals(listOf(Status.OPEN, Status.OPEN), listOf(anna, ben).map { it.alert.status })
    }

    @Test fun aLateOrRepeatedAckDoesNotBringItBack() {
        val ack = anna.ack()
        publish(ack)
        publish(anna.release())
        publish(ack)
        assertEquals(listOf("", ""), holders())
    }

    @Test fun aReleaseByTheFormerHolderChangesNothing() {
        publish(anna.ack())
        val late = Message(true, "Anna", now + 5_000)
        publish(ben.ack())
        publish(late)
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun aMessageFromAnEarlierRoundIsIgnored() {
        val old = anna.ack()
        now += 60_000
        ben.alert = outageAlert(null, 3, "", now).copy(key = "t#disk", topicId = "t")
        now = old.at
        ben.receive(old)
        assertEquals(Status.OPEN, ben.alert.status)
    }

    @Test fun anotherServerOnlySeesAHash() {
        val same = incidentName("https://ntfy.example", "https://ntfy.example", "Disk full")
        val other = incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full")
        assertEquals("Disk full", same)
        assertNotEquals(same, other)
        assertEquals(other, incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full"))
    }
}
