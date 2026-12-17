package click.netzport.ntfyre

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class DateStyleTest {
    private val zone = TimeZone.getDefault()

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    @After fun back() = TimeZone.setDefault(zone)

    // Thursday 17 December 2026, 21:05 UTC.
    private val evening = 1_797_541_500_000L
    private val yesterday = evening - 24 * 3_600_000L

    @Test fun theFormatsAreTheOnesOfTheSettings() {
        assertEquals(dateStyles.size, dateFormats.size)
        assertEquals("17.12.2026 - 21:05 UTC", moment(evening, 0))
        assertEquals("2026-12-17 21:05 UTC", moment(evening, 1))
    }

    @Test fun theClockFollowsTheChosenFormat() {
        assertEquals("21:05", clock(evening, 0, evening))
        assertTrue(clock(evening, 3, evening).startsWith("9:05"))
        assertEquals("Wed 21:05", clock(yesterday, 0, evening))
        assertTrue(clock(yesterday, 3, evening).startsWith("Wed 9:05"))
    }

    @Test fun aWeekLabelFollowsTheChosenFormat() {
        assertEquals("Thu 17.12.", weekday(evening, 0))
        assertEquals("Thu 12-17", weekday(evening, 1))
        assertEquals("Thu 12/17", weekday(evening, 3))
        assertEquals("Thu 17 Dec", weekday(evening, 4))
    }

    @Test fun aTimeOfDayFollowsTheChosenFormat() {
        assertEquals("21:05", timeOfDay(evening, 2))
        assertTrue(timeOfDay(evening, 3).startsWith("9:05"))
    }
}
