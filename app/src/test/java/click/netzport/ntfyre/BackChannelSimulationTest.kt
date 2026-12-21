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
    private data class Message(val type: String, val by: String, val at: Long, val round: Long, val fresh: Boolean, val sentAt: Long)

    private val stream = mutableListOf<Message>()
    private val round = 1_000_000L

    /** What the server stamps: the same moment for everybody, later for each message. */
    private var served = round
    private fun stamp() = ++served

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
            when (alert.roundOf(message.round, message.fresh, message.sentAt)) {
                Round.PAST -> return
                Round.COMING -> return
                Round.CURRENT -> Unit
            }
            when (alert.judge(message.type, message.by)) {
                Verdict.CLOSE -> alert = alert.closedByOther(message.by, clock)
                Verdict.ACK -> alert = alert.acknowledgedBy(message.by, message.at, false)
                Verdict.RELEASE -> alert = alert.handedBack(message.by, message.at, clock)
                Verdict.CONFIRM -> alert = alert.confirmed()
                Verdict.IGNORE -> Unit
            }
        }

        fun ack() {
            val at = clock
            alert = alert.acknowledgedBy(name, at, true)
            stream += Message("ack", name, at, alert.openedAt, alert.reopened, stamp())
        }

        fun release() {
            val by = alert.ackBy
            val at = clock
            alert = alert.handedBack(by, at, at, true)
            stream += Message("release", by, at, alert.openedAt, alert.reopened, stamp())
        }

        fun close() {
            val at = clock
            alert = alert.changedTo(Status.DONE, 0, name, at)
            stream += Message("close", name, at, alert.openedAt, alert.reopened, stamp())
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
        stream += Message("release", "Anna", anna.alert.ackAt + 1, round, false, stamp())
        settle()
        assertEquals(listOf("Ben", "Ben"), holders())
    }

    @Test fun aMessageFromAnEarlierRoundIsIgnored() {
        anna.ack()
        ben.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t", reopened = true)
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
        val later = Phone("Dan", 0)
        later.alert = outageAlert(null, 3, "", round - 1000).copy(key = "t#disk", topicId = "t")
        // A sender that saw a round begin which this phone has not seen yet: its messages wait.
        assertEquals(Round.COMING, later.alert.roundOf(round + 5_000, true, served))
    }

    @Test fun aCloseReachesTheOthers() {
        anna.ack(); settle()
        ben.close(); settle()
        assertEquals(listOf(Status.DONE, Status.DONE), phones.map { it.alert.status })
        assertEquals("Ben", anna.alert.closedBy)
    }

    @Test fun aCloseEndsWhatAnotherPhoneAcknowledgedBeforeItSawTheClose() {
        anna.close()
        ben.ack()
        settle()
        assertEquals(listOf(Status.DONE, Status.DONE), phones.map { it.alert.status })
        assertEquals(listOf(false, false), phones.map { it.alert.awaiting })
    }

    @Test fun aCloseFromAnEarlierRoundDoesNotCloseTheNewOne() {
        anna.close()
        // Ben saw the alert come back: his round began after the close was sent.
        ben.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t", reopened = true)
        ben.catchUp()
        assertEquals(Status.OPEN, ben.alert.status)
    }

    @Test fun aPhoneThatLearnedTheAlertLaterStillGetsTheAcksOfTheOthers() {
        val late = Phone("Cleo", 0)
        // It first saw the alert long after the others, and never saw it come back.
        late.alert = outageAlert(null, 3, "", round + 600_000).copy(key = "t#disk", topicId = "t")
        anna.ack()
        late.catchUp()
        assertEquals("Anna", late.alert.ackBy)
    }

    // Found in the review: a phone first sees the alert in its new round, then a stale message of the old round comes.
    @Test fun aStaleFreshCloseDoesNotCloseTheNewRoundOfAPhoneThatSawItFirst() {
        anna.alert = anna.alert.copy(reopened = true)
        anna.close()
        val late = Phone("Cleo", 0)
        late.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t")
        late.catchUp()
        assertEquals(Status.OPEN, late.alert.status)
    }

    @Test fun aStaleFreshAckIsNotTakenOverEither() {
        anna.alert = anna.alert.copy(reopened = true)
        anna.ack()
        val late = Phone("Cleo", 0)
        late.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t")
        late.catchUp()
        assertEquals("", late.alert.ackBy)
    }

    @Test fun theOthersGetTheAcksOfAPhoneThatLearnedTheAlertLater() {
        val late = Phone("Cleo", 0)
        late.alert = outageAlert(null, 3, "", round + 600_000).copy(key = "t#disk", topicId = "t")
        late.ack()
        settle()
        assertEquals(listOf("Cleo", "Cleo"), holders())
    }

    @Test fun aMessageFromBeforeTheAlertCameBackIsPastForAPhoneThatSawItCome() {
        val seen = Phone("Dan", 0)
        seen.alert = outageAlert(null, 3, "", round + 60_000).copy(key = "t#disk", topicId = "t", reopened = true)
        assertEquals(Round.PAST, seen.alert.roundOf(0, false, round))
        assertEquals(Round.CURRENT, seen.alert.roundOf(0, false, round + 61_000))
    }

    @Test fun anotherServerOnlySeesAHash() {
        val same = incidentName("https://ntfy.example", "https://ntfy.example", "Disk full")
        val other = incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full")
        assertEquals("Disk full", same)
        assertNotEquals(same, other)
        assertEquals(other, incidentName("https://ntfy.example", "https://ntfy.sh", "Disk full"))
    }
}
