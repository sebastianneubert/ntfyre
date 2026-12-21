package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Several phones sharing a pretend back channel; who holds the alert afterwards. The phones'
 * clocks differ, the server's stamp is the only one that counts, and each message reaches every
 * phone, its sender included, in the order the server took it.
 */
class BackChannelSimulationTest {
    /** The real time, in seconds. */
    private var real = 1_000L

    private data class Message(val id: Int, val release: Boolean, val by: String, val at: Long, val sentAt: Long)

    private var counter = 0
    private val log = mutableListOf<Message>()

    private inner class Phone(val name: String, val clockOffset: Long) {
        var alert = outageAlert(null, 3, "", real * 1000).copy(key = "t#disk", topicId = "t")
        private val counted = mutableSetOf<Int>()
        private var read = 0
        /** Each action of this phone takes a millisecond more. */
        private var ticks = 0L
        private val clock get() = real * 1000 + clockOffset + ticks

        /** Takes what the server has by now, in its order. */
        fun catchUp() {
            while (read < log.size) receive(log[read++])
        }

        private fun receive(message: Message) {
            if (!counted.add(message.id)) return
            when (alert.judge(message.release, message.by, message.at, message.sentAt)) {
                Verdict.ACK -> alert = alert.acknowledgedBy(message.by, message.at, false, message.sentAt)
                Verdict.RELEASE -> alert = alert.handedBack(message.by, message.at, clock, message.sentAt)
                Verdict.CONFIRM -> alert = alert.confirmed(message.sentAt)
                Verdict.IGNORE -> Unit
            }
        }

        private fun send(release: Boolean, by: String): Message {
            // Takes the message in the second it happens; the server's stamp has no finer grain.
            val message = Message(++counter, release, by, clock, real * 1000)
            log += message
            return message
        }

        fun ack() {
            ticks++
            alert = alert.acknowledgedBy(name, clock, true)
            send(false, name)
        }

        fun release() {
            ticks++
            val by = alert.ackBy
            alert = alert.handedBack(by, clock, clock)
            send(true, by)
        }
    }

    private val anna = Phone("Anna", 0)
    private val ben = Phone("Ben", 2_500)
    private val phones = listOf(anna, ben)

    private fun settle() = phones.forEach { it.catchUp() }

    private fun after(seconds: Long) { real += seconds }

    private fun holders() = phones.map { it.alert.ackBy }

    @Test fun anAckReachesTheOthers() {
        anna.ack(); settle()
        assertEquals(listOf("Anna", "Anna"), holders())
        assertEquals("", anna.alert.takenFrom)
    }

    @Test fun takingOverMovesTheAlert() {
        anna.ack(); settle(); after(5)
        ben.ack(); settle()
        assertEquals(listOf("Ben", "Ben"), holders())
        assertEquals("Anna", anna.alert.takenFrom)
    }

    @Test fun releasingOpensItForEverybody() {
        anna.ack(); settle(); after(5)
        anna.release(); settle()
        assertEquals(listOf(Status.OPEN, Status.OPEN), phones.map { it.alert.status })
    }

    @Test fun anAckIsConfirmedByItsOwnEcho() {
        anna.ack()
        assertEquals(true, anna.alert.awaiting)
        settle()
        assertEquals(false, anna.alert.awaiting)
    }

    @Test fun aRepeatedAckDoesNotBringItBack() {
        anna.ack(); settle(); after(5)
        anna.release(); settle()
        val old = log.first { !it.release }
        phones.forEach { it.catchUpAgain(old) }
        assertEquals(listOf("", ""), holders())
    }

    /** The server may send a message twice; the id is what is counted, not the stamp. */
    private fun Phone.catchUpAgain(message: Message) {
        val before = alert
        // A replay with a new id but an old stamp, as after a reconnect.
        log += message.copy(id = ++counter)
        catchUp()
        assertEquals(before.status, alert.status)
    }

    @Test fun aReleaseByTheFormerHolderChangesNothing() {
        anna.ack(); settle(); after(5)
        ben.ack(); settle(); after(5)
        // Anna's phone lags: its release was typed before it saw Ben's take over.
        log += Message(++counter, true, "Anna", anna.alert.ackAt + 1, real * 1000)
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun aMessageFromAnEarlierRoundIsIgnored() {
        anna.ack()
        val old = log.last()
        after(60)
        ben.alert = outageAlert(null, 3, "", real * 1000).copy(key = "t#disk", topicId = "t")
        ben.catchUp()
        assertEquals(Status.OPEN, ben.alert.status)
        assertNotEquals(old.sentAt, ben.alert.openedAt)
    }

    // Found on two real phones (#107): a clock 2.5 s ahead made a release count as newer than a take over.
    @Test fun aTakeOverRightAfterAReleaseIsNotLostToAClockThatIsAhead() {
        ben.ack(); settle(); after(5)
        ben.release()
        after(0)
        anna.ack()
        settle()
        assertEquals(listOf("Anna", "Anna"), holders())
        assertEquals(listOf(Status.WORKING, Status.WORKING), phones.map { it.alert.status })
    }

    @Test fun theOtherWayRoundToo() {
        anna.ack(); settle(); after(5)
        anna.release()
        ben.ack()
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun twoAcksAtTheSameMomentEndWithTheSameHolderOnBoth() {
        anna.ack()
        ben.ack()
        settle()
        assertEquals(holders()[0], holders()[1])
        assertEquals("Ben", holders()[0])
        assertEquals(listOf(false, false), phones.map { it.alert.awaiting })
    }

    @Test fun twoAcksTheOtherWayRound() {
        ben.ack()
        anna.ack()
        settle()
        assertEquals(listOf("Anna", "Anna"), holders())
    }

    @Test fun aLateAckAfterOwnReleaseIsOlderThanIt() {
        // Ben acks, Anna takes over; before Anna's phone has seen Ben's echo she releases.
        ben.ack(); anna.alert = anna.alert.acknowledgedBy("Ben", ben.alert.ackAt, false, real * 1000); after(5)
        anna.ack(); anna.release(); settle()
        assertEquals(listOf(Status.OPEN, Status.OPEN), phones.map { it.alert.status })
    }

    @Test fun anotherServerOnlySeesAHash() {
        val same = incidentName("https://ntfy.example", "https://ntfy.example", "Disk full")
        val other = incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full")
        assertEquals("Disk full", same)
        assertNotEquals(same, other)
        assertEquals(other, incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full"))
    }
}
