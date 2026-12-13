package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class LookTest {
    @Test fun theRainbowShowsEveryColorOnce() {
        assertEquals(palette.indices.toList(), rainbow.sorted())
        assertEquals(palette.size, palette.toSet().size)
    }

    @Test fun theDefaultIconIsOfferedFirstAndEveryIconOnce() {
        assertEquals(R.drawable.sym_ntfyre, icons[DEFAULT_ICON])
        assertEquals(DEFAULT_ICON, iconOrder.first())
        assertEquals(icons.indices.toList(), iconOrder.sorted())
    }

    @Test fun anIconNobodyChoseBecomesTheDefault() {
        val seed = "t".hashCode().mod(1000)
        assertEquals(DEFAULT_ICON, Topic("https://ntfy.sh", "t", seed, seed, since = 0).withPlainLook().symbol)
    }

    @Test fun topicsKeepTheirLookWhenTheListsGrow() {
        val old = Topic("https://ntfy.sh", "t", color = 937, symbol = 937, since = 0).withPlainLook()
        assertEquals(937 % 7, old.color)
        assertEquals(937 % 28, old.symbol)
    }
}
