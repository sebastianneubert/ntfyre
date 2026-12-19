package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryTest {
    @Test
    fun `the oldest entries go first`() {
        assertEquals(listOf("b", "c"), appended(listOf("a", "b"), "c", max = 2))
    }

    @Test
    fun `an entry stays one line`() {
        assertEquals(listOf("failed: no route"), appended(emptyList(), "failed: no\nroute", max = 2))
    }
}
