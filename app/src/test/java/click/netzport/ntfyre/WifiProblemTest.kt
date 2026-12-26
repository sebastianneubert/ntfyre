package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is said when "only reachable at home" cannot work. */
class WifiProblemTest {
    private val nothing = WifiAccess(precise = false, approximate = false, always = false, locationOn = false)

    private fun problem(access: WifiAccess = WifiAccess(), home: String = "home", onWifi: Boolean = true, ssid: String? = "home") =
        wifiProblem(listOf(home), access, onWifi, ssid)

    @Test fun nothingIsMissingWhileNoServerIsAtHome() {
        assertNull(wifiProblem(emptyList(), nothing, onWifi = true, ssid = null))
    }

    @Test fun nothingIsMissingAtHomeOrElsewhere() {
        assertNull(problem())
        assertNull(problem(ssid = "cafe"))
        assertNull(problem(onWifi = false, ssid = null))
    }

    @Test fun oneThingIsNamedAtATimeInTheOrderTheyAreSolved() {
        assertEquals(Cause.WIFI_NAME, problem(nothing, ssid = null))
        assertEquals(Cause.WIFI_APPROXIMATE, problem(nothing.copy(approximate = true), ssid = null))
        assertEquals(Cause.WIFI_NAME, problem(nothing.copy(approximate = true, precise = true), ssid = null))
        assertEquals(Cause.LOCATION_OFF, problem(WifiAccess(locationOn = false), ssid = null))
        assertEquals(Cause.WIFI_UNREADABLE, problem(ssid = null))
    }

    @Test fun locationSwitchedOffIsSaidBeforeItMatters() {
        // The name is known from before, or there is no Wi-Fi at all: the next one would go unnoticed.
        assertEquals(Cause.LOCATION_OFF, problem(WifiAccess(locationOn = false)))
        assertEquals(Cause.LOCATION_OFF, problem(WifiAccess(locationOn = false), onWifi = false, ssid = null))
    }

    @Test fun aHomeWithoutANameIsSaid() {
        assertEquals(Cause.WIFI_UNSET, problem(home = ""))
        assertEquals(Cause.WIFI_UNSET, wifiProblem(listOf("home", " "), WifiAccess(), onWifi = false, ssid = null))
    }

    @Test fun itIsListedAmongTheProblemsAndKeepsNoAlertFromRinging() {
        val health = Health.assess(emptyList(), Device(wifi = Reason(Cause.LOCATION_OFF)), 0, 0)
        assertEquals(listOf(Reason(Cause.LOCATION_OFF)), health.reasons)
        assertEquals(Level.DEGRADED, health.level)
    }
}
