package click.netzport.ntfyre

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class ClockTest {
    private val zone = TimeZone.getDefault()
    private val source = Clock.source

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    @After fun back() { TimeZone.setDefault(zone); Clock.source = source }

    private fun at(text: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(text)!!.time
    private fun show(time: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(time)

    @Test fun theClockFollowsItsSource() {
        Clock.source = TimeSource { 42L }
        assertEquals(42L, Clock.now())
    }

    @Test fun tomorrowMorningIsEightOClockOnTheNextDayWithoutSeconds() {
        Clock.source = TimeSource { at("2026-12-17 21:05:37.412") }
        assertEquals("2026-12-18 08:00:00.000", show(Alerts.tomorrowMorning()))
    }

    @Test fun inTheSmallHoursTomorrowMorningIsThisMorning() {
        assertEquals("2026-12-17 08:00:00.000", show(Alerts.tomorrowMorning(at("2026-12-17 03:30:10.001"))))
        assertEquals("2026-12-17 08:00:00.000", show(Alerts.tomorrowMorning(at("2026-12-17 04:59:59.999"))))
    }

    @Test fun fromFiveOnItIsTheNextDay() {
        assertEquals("2026-12-18 08:00:00.000", show(Alerts.tomorrowMorning(at("2026-12-17 05:00:00.000"))))
        assertEquals("2027-01-01 08:00:00.000", show(Alerts.tomorrowMorning(at("2026-12-31 23:59:59.999"))))
    }
}
