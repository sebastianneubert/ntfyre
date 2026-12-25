package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class RefusalTest {
    private val minute = 60_000L

    @Test fun everyRefusalDoublesThePauseUpToAnHour() {
        var now = 0L
        var last: Refusal? = null
        val pauses = List(8) {
            refusal(last, Reply(403), 1, now).also { last = it }.let { next -> (next.until - now).also { now = next.until } / minute }
        }
        assertEquals(listOf(1L, 2, 4, 8, 16, 32, 60, 60), pauses)
    }

    @Test fun theServerMayAskForMoreButNotForMoreThanAnHour() {
        assertEquals(5 * minute, refusal(null, Reply(429, retryAfter = 300), 1, 0).until)
        assertEquals(minute, refusal(null, Reply(429, retryAfter = 1), 1, 0).until)
        assertEquals(minute, refusal(null, Reply(429, retryAfter = -5), 1, 0).until)
        assertEquals(60 * minute, refusal(null, Reply(429, retryAfter = Long.MAX_VALUE), 1, 0).until)
    }

    @Test fun aNewLoginEndsThePauseAndStartsAfresh() {
        val refused = refusal(refusal(null, Reply(401), 1, 0), Reply(401), 1, minute)
        assertEquals(true, refused.holds(refused.until - 1, 1))
        assertEquals(false, refused.holds(refused.until, 1))
        assertEquals(false, refused.holds(minute, 2))
        assertEquals(minute, refusal(refused, Reply(401), 2, 0).wait)
    }
}
