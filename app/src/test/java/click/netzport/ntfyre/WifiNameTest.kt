package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiNameTest {
    private val cache = NameCache()
    private var reads = 0
    private var answer: String? = "home"
    private var now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun name(vararg networks: Long, fresh: Boolean = false, locationOn: Boolean = true) =
        cache.get(networks.toSet(), now, fresh, locationOn) { reads++; answer }

    @Test fun theNameIsReadOnceForAConnectionHoweverOftenItIsAskedFor() {
        repeat(1000) { assertEquals("home", name(1)); now += 30_000 }
        assertEquals(1, reads)
    }

    @Test fun anotherConnectionIsReadAgain() {
        name(1)
        answer = "cafe"
        assertEquals("cafe", name(2))
        assertEquals(2, reads)
    }

    @Test fun aNameThatIsNotThereYetIsTriedAgainSoon() {
        answer = null
        name(1)
        answer = "cafe"
        now += 5_000
        assertEquals(null, name(1))
        now += 5_000
        assertEquals("cafe", name(1))
        assertEquals(2, reads)
    }

    @Test fun aNameThatStaysUnreadableIsOnlyTriedEveryTenMinutes() {
        answer = null
        // Asked every second for an hour: often at first, then six times more.
        repeat(3600) { name(1); now += 1_000 }
        assertEquals(12 + 5, reads)
    }

    @Test fun aNewConnectionStartsTheQuickTriesAnew() {
        answer = null
        name(1)
        now += 60 * minute
        name(1)
        name(2)
        val before = reads
        now += 10_000
        name(2)
        assertEquals(before + 1, reads)
    }

    @Test fun whenLocationComesBackTheNameIsReadAtOnce() {
        answer = null
        name(1, locationOn = false)
        now += 60 * minute
        name(1, locationOn = false)
        now += 1_000
        answer = "home"
        assertEquals(null, name(1, locationOn = false))
        assertEquals("home", name(1, locationOn = true))
    }

    @Test fun ifItIsNotThereYetThenItIsTriedAgainSoon() {
        answer = null
        name(1, locationOn = false)
        now += 60 * minute
        name(1, locationOn = true)
        answer = "home"
        now += 10_000
        assertEquals("home", name(1, locationOn = true))
    }

    @Test fun aKnownNameOutlastsLocationBeingSwitchedOff() {
        name(1)
        answer = null
        now += 60 * minute
        assertEquals("home", name(1, locationOn = false))
        assertEquals("home", name(1, locationOn = true))
        assertEquals(1, reads)
    }

    @Test fun theButtonForTheCurrentNetworkReadsAnew() {
        answer = null
        name(1)
        answer = "home"
        assertEquals("home", name(1, fresh = true))
        assertEquals(2, reads)
    }
}
