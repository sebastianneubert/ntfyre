package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiNameTest {
    private val cache = NameCache()
    private var reads = 0
    private var answer: String? = "home"
    private var now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun name(vararg networks: Long, fresh: Boolean = false) =
        cache.get(networks.toSet(), now, fresh) { reads++; answer }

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

    @Test fun aNameThatCouldNotBeReadIsTriedAgainLaterNotEveryTime() {
        answer = null
        name(1)
        now += 9 * minute
        name(1)
        assertEquals(1, reads)
        answer = "home"
        now += minute
        assertEquals("home", name(1))
        assertEquals(2, reads)
    }

    @Test fun theButtonForTheCurrentNetworkReadsAnew() {
        answer = null
        name(1)
        answer = "home"
        assertEquals("home", name(1, fresh = true))
        assertEquals(2, reads)
    }
}
