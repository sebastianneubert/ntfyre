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

    private val berlin = TimeZone.getTimeZone("Europe/Berlin")
    private fun local(text: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = berlin }.parse(text)!!.time
    private fun inBerlin(time: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss zzz", Locale.US).apply { timeZone = berlin }.format(time)

    @Test fun whenTheClocksGoBackTomorrowMorningIsStillEightOClockOnTheWall() {
        TimeZone.setDefault(berlin)
        // Night to 25 October 2026: 3:00 becomes 2:00. From 22:00 to 8:00 are 11 hours, not 10.
        val morning = Alerts.tomorrowMorning(local("2026-10-24 22:00:00"))
        assertEquals("2026-10-25 08:00:00 CET", inBerlin(morning))
        assertEquals(11 * 3_600_000L, morning - local("2026-10-24 22:00:00"))
    }

    @Test fun whenTheClocksGoForwardTomorrowMorningIsStillEightOClockOnTheWall() {
        TimeZone.setDefault(berlin)
        // Night to 29 March 2026: 2:00 becomes 3:00. From 22:00 to 8:00 are 9 hours, not 10.
        val morning = Alerts.tomorrowMorning(local("2026-03-28 22:00:00"))
        assertEquals("2026-03-29 08:00:00 CEST", inBerlin(morning))
        assertEquals(9 * 3_600_000L, morning - local("2026-03-28 22:00:00"))
    }

    @Test fun inTheRepeatedHourTheMorningIsThisMorning() {
        TimeZone.setDefault(berlin)
        // 2:30 happens twice on 25 October 2026, first in summer time, then in winter time.
        val first = 1_792_888_200_000L  // 2026-10-25 00:30 UTC = 02:30 CEST
        val second = first + 3_600_000L // 01:30 UTC = 02:30 CET
        assertEquals("2026-10-25 08:00:00 CET", inBerlin(Alerts.tomorrowMorning(first)))
        assertEquals("2026-10-25 08:00:00 CET", inBerlin(Alerts.tomorrowMorning(second)))
    }
}
