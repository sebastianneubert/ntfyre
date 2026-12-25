package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun aLaterReleaseIsNews() {
        assertEquals("0.10.1", newerVersion("0.10.1", "0.10.0"))
        assertEquals("0.10.0", newerVersion("v0.10.0", "0.9.1"))
        assertEquals("1.0.0", newerVersion("1.0.0", "0.99.99"))
    }

    @Test fun theSameOrAnEarlierOneIsNot() {
        assertNull(newerVersion("0.10.0", "0.10.0"))
        assertNull(newerVersion("0.9.1", "0.10.0"))
        assertNull(newerVersion("0.10.0", "1.0.0"))
    }

    @Test fun numbersAreComparedNotText() {
        assertNull(newerVersion("0.9.0", "0.10.0"))
        assertEquals("0.10.0", newerVersion("0.10.0", "0.9.0"))
    }

    @Test fun aDevelopmentBuildCountsByItsNumbers() {
        assertNull(newerVersion("0.10.0", "0.10.0-3-gabc1234"))
        assertEquals("0.10.1", newerVersion("0.10.1", "0.10.0-3-gabc1234"))
    }

    @Test fun somethingThatIsNotAVersionIsNotNews() {
        assertNull(newerVersion("nightly", "0.10.0"))
        assertNull(newerVersion("0.10.1", "unknown"))
        assertNull(newerVersion("99999999999999999999.0.0", "0.10.0"))
    }

    @Test fun askedOnlyIfSwitchedOnAndOnceADay() {
        val on = State(checkUpdates = true, updateCheckedAt = 1_000)
        assertFalse(Updates.due(State(updateCheckedAt = 0), 10 * Updates.EVERY_MILLIS))
        assertFalse(Updates.due(on, 1_000 + Updates.EVERY_MILLIS - 1))
        assertTrue(Updates.due(on, 1_000 + Updates.EVERY_MILLIS))
    }

    @Test fun aClockSetBackDoesNotStopTheAsking() {
        assertTrue(Updates.due(State(checkUpdates = true, updateCheckedAt = 5_000), 4_999))
        assertFalse(Updates.due(State(updateCheckedAt = 5_000), 4_999))
    }

    @Test fun theNoticeIsGoneOnceTheVersionIsInstalled() {
        val state = State(checkUpdates = true, newVersion = "0.10.1")
        assertEquals("0.10.1", state.newsOver("0.10.0"))
        assertNull(state.newsOver("0.10.1"))
        assertNull(state.newsOver("0.11.0"))
        assertNull(State(checkUpdates = true).newsOver("0.10.0"))
    }

    @Test fun askingOnceSaysWhatCameOfIt() {
        assertEquals(Answer.Newer("0.10.1"), answerTo("v0.10.1", "0.10.0"))
        assertEquals(Answer.Latest, answerTo("0.10.0", "0.10.0"))
        assertEquals(Answer.Latest, answerTo("0.10.0", "0.10.0-3-gabc1234"))
    }

    @Test fun withoutAnAnswerNothingIsClaimed() {
        assertEquals(Answer.Unknown, answerTo(null, "0.10.0"))
        assertEquals(Answer.Unknown, answerTo("nightly", "0.10.0"))
        assertEquals(Answer.Unknown, answerTo("0.10.1", ""))
    }

    @Test fun aVersionSentAwayStaysAwayButNotTheNextOne() {
        val state = State(checkUpdates = true, newVersion = "0.10.1", updateDismissed = "0.10.1")
        assertNull(state.newsOver("0.10.0"))
        assertEquals("0.10.2", state.copy(newVersion = "0.10.2").newsOver("0.10.0"))
        assertNull(state.copy(checkUpdates = false, updateDismissed = "").newsOver("0.10.0"))
    }
}
