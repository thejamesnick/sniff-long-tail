package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Test

/** Auto slippage floors and the retry rule (S22). Runs as a test-fork-capable build, so FORK always gets 15%. */
class SlippageTest {
    private val now = 100 * DAY
    @After fun reset() = Slippage.set(null)

    @Test fun newTokensGetAtLeastFivePercent() = assertEquals(500, Slippage.floorBps(token(createdAt = now - 3_600_000), now))
    @Test fun unknownAgeIsTreatedAsNew() = assertEquals(500, Slippage.floorBps(token(createdAt = null), now))
    @Test fun smallPoolsGetAtLeastThreePercent() = assertEquals(300, Slippage.floorBps(token(createdAt = now - 30 * DAY, liquidity = 200_000.0), now))
    @Test fun bigTokensUseJupitersEstimate() = assertEquals(0, Slippage.floorBps(token(createdAt = now - 30 * DAY, liquidity = 5_000_000.0), now))

    @Test fun autoOnMainnetForBigTokenAsksForRtse() =
        assertNull(Slippage.request(Network.MAINNET, token(createdAt = System.currentTimeMillis() - 30 * DAY, liquidity = 5_000_000.0)))

    @Test fun fixedChoiceWins() {
        Slippage.set(100)
        assertEquals(100, Slippage.request(Network.MAINNET, token(createdAt = null)))
    }

    @Test fun retryRaisesTheMinimum() = assertEquals(1_000, Slippage.request(Network.MAINNET, token(createdAt = null), minBps = 1_000))

    @Test fun forkAlwaysGetsFifteenPercent() {
        Slippage.set(100)
        assertEquals(1_500, Slippage.request(Network.FORK, token()))
    }

    @Test fun moreDoublesWithinLimits() {
        assertEquals(300, Slippage.more(50))
        assertEquals(1_000, Slippage.more(500))
        assertEquals(2_500, Slippage.more(2_000))
    }

    @Test fun labels() {
        assertEquals("0.5%", Slippage.pct(50))
        assertEquals("3%", Slippage.pct(300))
        assertEquals("Auto · 0.5%", Slippage.label(Network.MAINNET, 50))
        assertEquals("Up to 3%", Slippage.label(Network.MAINNET, 300, minBps = 300))
    }
}
