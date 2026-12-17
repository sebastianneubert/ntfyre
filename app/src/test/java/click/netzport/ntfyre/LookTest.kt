package click.netzport.ntfyre

import org.junit.Assert.assertEquals
import org.junit.Test

class LookTest {
    @Test fun fiveRowsOfDistinctColors() {
        assertEquals(6, shades.size)
        assertEquals(shades.flatten().size, shades.flatten().toSet().size)
        assertEquals(true, shades.flatten().all { it in palette.indices })
        assertEquals(palette.size, palette.toSet().size)
    }

    /** Topics store the index, so the first colors must stay where they were. */
    @Test fun aColorWithoutARowStillHasItsRowToShow() {
        val pink = palette.indexOf(0xFFEC4899)
        assertEquals(true, shades.none { pink in it })
        assertEquals(true, pink in rowOf(pink)!!)
    }

    @Test fun theMainColorsKeepTheirIndexes() {
        assertEquals(listOf(0xFFEAB308, 0xFF16A34A, 0xFF3B82F6, 0xFFEF4444), palette.take(4))
        // Fire orange comes first and is what a new topic starts with.
        assertEquals(0xFFFF864D, palette[DEFAULT_COLOR])
        assertEquals(DEFAULT_COLOR, shades.first()[2])
    }

    @Test fun newTopicsStartWithTheNtfyreTone() {
        assertEquals(R.string.tone_ntfyre, tones[DEFAULT_TONE].first)
    }

    @Test fun everyToneIsOfferedOnceAndTheOneOfTheAppFirst() {
        assertEquals(tones.indices.toList(), toneOrder.sorted())
        assertEquals(DEFAULT_TONE, toneOrder.first())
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
