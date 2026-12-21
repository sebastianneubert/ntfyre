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
    }

    @Test fun askedOnlyIfSwitchedOnAndOnceADay() {
        val on = State(checkUpdates = true, updateCheckedAt = 1_000)
        assertFalse(Updates.due(State(updateCheckedAt = 0), 10 * Updates.EVERY_MILLIS))
        assertFalse(Updates.due(on, 1_000 + Updates.EVERY_MILLIS - 1))
        assertTrue(Updates.due(on, 1_000 + Updates.EVERY_MILLIS))
    }
}
