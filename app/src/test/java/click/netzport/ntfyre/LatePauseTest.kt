package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatePauseTest {
    @Test fun aPauseAboutAsLongAsMeantIsNotWorthALine() {
        assertNull(latePause(planned = 60_000, actual = 61_000))
        assertNull(latePause(planned = 300_000, actual = 419_000))
    }

    @Test fun aPauseThatSleptAlongSaysBothTimes() {
        assertEquals("paused 1200 s instead of 300 s", latePause(planned = 300_000, actual = 1_200_000))
    }
}
