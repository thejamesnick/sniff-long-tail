package app.sniff

import app.sniff.watch.BuyPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuyPresetTest {
    @Test fun roundTripsDollarsAndSol() {
        assertEquals(BuyPreset(true, 5.0), BuyPreset.decode(BuyPreset(true, 5.0).encode()))
        assertEquals(BuyPreset(false, 0.25), BuyPreset.decode(BuyPreset(false, 0.25).encode()))
    }

    @Test fun rejectsJunk() {
        assertNull(BuyPreset.decode("1.0"))          // old format, no unit
        assertNull(BuyPreset.decode("usd:-3"))
        assertNull(BuyPreset.decode("usd:abc"))
        assertNull(BuyPreset.decode("eur:5"))
    }
}
