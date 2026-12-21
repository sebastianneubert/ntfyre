package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Several phones sharing a pretend back channel; who holds the alert afterwards. The stream is
 * the one history: the server takes each message once, in an order, and every phone reads them in
 * that order, its own included. The clocks of the phones differ and play no part.
 */
class BackChannelSimulationTest {
    private data class Message(val release: Boolean, val by: String, val at: Long, val round: Long)

    private val stream = mutableListOf<Message>()
    private val round = 1_000_000L

    private inner class Phone(val name: String, val clockOffset: Long) {
        var alert = outageAlert(null, 3, "", round).copy(key = "t#disk", topicId = "t")
        private var read = 0
        private var ticks = 0L
        private val clock get() = round + clockOffset + ticks++

        /** Reads what the server has by now, in its order. */
        fun catchUp() {
            while (read < stream.size) receive(stream[read++])
        }

        private fun receive(message: Message) {
            when (alert.roundOf(message.round)) {
                Round.PAST -> return
                Round.COMING -> return
                Round.CURRENT -> Unit
            }
            when (alert.judge(message.release, message.by)) {
                Verdict.ACK -> alert = alert.acknowledgedBy(message.by, message.at, false)
                Verdict.RELEASE -> alert = alert.handedBack(message.by, message.at, clock)
                Verdict.CONFIRM -> alert = alert.confirmed()
                Verdict.IGNORE -> Unit
            }
        }

        fun ack() {
            val at = clock
            alert = alert.acknowledgedBy(name, at, true)
            stream += Message(false, name, at, alert.openedAt)
        }

        fun release() {
            val by = alert.ackBy
            val at = clock
            alert = alert.handedBack(by, at, at, true)
            stream += Message(true, by, at, alert.openedAt)
        }
    }

    private val anna = Phone("Anna", 0)
    private val ben = Phone("Ben", 2_500)
    private val phones = listOf(anna, ben)

    private fun settle() = phones.forEach { it.catchUp() }

    private fun holders() = phones.map { it.alert.ackBy }

    @Test fun anAckReachesTheOthers() {
        anna.ack(); settle()
        assertEquals(listOf("Anna", "Anna"), holders())
        assertEquals("", anna.alert.takenFrom)
    }

    @Test fun takingOverMovesTheAlert() {
        anna.ack(); settle()
        ben.ack(); settle()
        assertEquals(listOf("Ben", "Ben"), holders())
        assertEquals("Anna", anna.alert.takenFrom)
    }

    @Test fun releasingOpensItForEverybody() {
        anna.ack(); settle()
        anna.release(); settle()
        assertEquals(listOf(Status.OPEN, Status.OPEN), phones.map { it.alert.status })
    }

    @Test fun anAckIsConfirmedByItsOwnEcho() {
        anna.ack()
        assertEquals(true, anna.alert.awaiting)
        settle()
        assertEquals(false, anna.alert.awaiting)
    }

    @Test fun readingTheStreamAgainChangesNothing() {
        anna.ack(); settle()
        anna.release(); settle()
        // A phone that lost its place and reads everything again ends where it was.
        val fresh = Phone("Cleo", 0)
        fresh.catchUp()
        assertEquals(Status.OPEN, fresh.alert.status)
        assertEquals(listOf("", ""), holders())
    }

    @Test fun aReleaseByTheFormerHolderChangesNothing() {
        anna.ack(); settle()
        ben.ack(); settle()
        // Anna's phone lags: its release was typed before it saw Ben's take over.
        stream += Message(true, "Anna", anna.alert.ackAt + 1, round)
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun aMessageFromAnEarlierRoundIsIgnored() {
        anna.ack()
        ben.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t")
        ben.catchUp()
        assertEquals(Status.OPEN, ben.alert.status)
    }

    // Found on two real phones (#107): a clock 2.5 s ahead made a release count as newer than a take over.
    @Test fun aTakeOverRightAfterAReleaseIsNotLostToAClockThatIsAhead() {
        ben.ack(); settle()
        ben.release()
        anna.ack()
        settle()
        assertEquals(listOf("Anna", "Anna"), holders())
        assertEquals(listOf(Status.WORKING, Status.WORKING), phones.map { it.alert.status })
    }

    @Test fun theOtherWayRoundToo() {
        anna.ack(); settle()
        anna.release()
        ben.ack()
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun twoAcksAtTheSameMomentEndWithTheSameHolderOnBoth() {
        anna.ack()
        ben.ack()
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
        assertEquals(listOf(false, false), phones.map { it.alert.awaiting })
    }

    @Test fun twoAcksTheOtherWayRound() {
        ben.ack()
        anna.ack()
        settle()
        assertEquals(listOf("Anna", "Anna"), holders())
    }

    @Test fun anAckThatCameBeforeTheOwnReleaseIsOlderThanIt() {
        // Ben holds it; Anna takes over and releases at once, before her phone has read any of it.
        ben.ack(); anna.alert = anna.alert.acknowledgedBy("Ben", ben.alert.ackAt, false)
        anna.ack(); anna.release(); settle()
        assertEquals(listOf(Status.OPEN, Status.OPEN), phones.map { it.alert.status })
    }

    @Test fun aMessageOfALaterRoundWaitsForTheAlert() {
        anna.ack()
        val later = Phone("Dan", 0)
        later.alert = outageAlert(null, 3, "", round - 1000).copy(key = "t#disk", topicId = "t")
        later.catchUp()
        assertEquals(Round.COMING, later.alert.roundOf(round))
        assertEquals(Status.OPEN, later.alert.status)
    }

    @Test fun anotherServerOnlySeesAHash() {
        val same = incidentName("https://ntfy.example", "https://ntfy.example", "Disk full")
        val other = incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full")
        assertEquals("Disk full", same)
        assertNotEquals(same, other)
        assertEquals(other, incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full"))
    }
}
