package app.sniff

import app.sniff.watch.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Since you sniffed" verdicts (S23). */
class SniffedTest {
    private val seen = Seen("M", "Test", "TEST", null, 0L, price = 0.01, mcap = 50_000.0)

    @Test fun changeSinceSniffed() {
        assertEquals(2_400.0, seen.changePct(0.25), 1e-9)
        assertEquals(-80.0, seen.changePct(0.002), 1e-9)
    }

    @Test fun verdicts() {
        assertEquals(SeenVerdict.MISSED_MOON, SeenVerdict.of(2_400.0, bought = false))
        assertEquals(SeenVerdict.MISSED_MOON, SeenVerdict.of(100.0, bought = false))
        assertEquals(SeenVerdict.FADED, SeenVerdict.of(35.0, bought = false))
        assertEquals(SeenVerdict.FLAT, SeenVerdict.of(5.0, bought = false))
        assertEquals(SeenVerdict.FLAT, SeenVerdict.of(-30.0, bought = false))
        assertEquals(SeenVerdict.DODGED, SeenVerdict.of(-80.0, bought = false))
    }

    @Test fun boughtTokensHaveNoVerdict() = assertNull(SeenVerdict.of(500.0, bought = true))
}
