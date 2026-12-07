package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Average cost, realized and open P/L (Ledger). Money maths: must never drift. */
class PnlMathTest {
    private fun buy(t: Long, tokens: Double, usd: Double?) = TradeRecord(Side.BUY, t, "M", "M", tokens, 0.0, usd, "b$t")
    private fun sell(t: Long, tokens: Double, usd: Double?) = TradeRecord(Side.SELL, t, "M", "M", tokens, 0.0, usd, "s$t")

    @Test fun noTradesMeansUnknown() = assertNull(positionOf(emptyList(), "M"))

    @Test fun averageCostAcrossTwoBuys() {
        val p = positionOf(listOf(buy(1, 100.0, 10.0), buy(2, 100.0, 30.0)), "M")!!
        assertEquals(200.0, p.tracked, 1e-9)
        assertEquals(40.0, p.costUsd, 1e-9)
        assertEquals(0.2, p.avgPriceUsd!!, 1e-9)
    }

    @Test fun sellingHalfRealizesProfitOnHalfTheCost() {
        val p = positionOf(listOf(buy(1, 100.0, 10.0), sell(2, 50.0, 15.0)), "M")!!
        assertEquals(10.0, p.realizedUsd, 1e-9)   // got 15 for tokens that cost 5
        assertEquals(50.0, p.tracked, 1e-9)
        assertEquals(5.0, p.costUsd, 1e-9)
    }

    @Test fun tokensFromOutsideSniffDontCountAsProfit() {
        // Bought 100 in Sniff, then sold 150 (50 came from elsewhere): only 100 have a known cost.
        val p = positionOf(listOf(buy(1, 100.0, 10.0), sell(2, 150.0, 30.0)), "M")!!
        assertEquals(10.0, p.realizedUsd, 1e-9)   // 20 for the known 100, minus their cost 10
        assertEquals(0.0, p.tracked, 1e-9)
    }

    @Test fun tradesWithoutUsdAreSkipped() {
        val p = positionOf(listOf(buy(1, 100.0, null), buy(2, 100.0, 10.0)), "M")!!
        assertEquals(100.0, p.tracked, 1e-9)
    }

    @Test fun otherTokensAreIgnored() {
        val other = TradeRecord(Side.BUY, 1, "X", "X", 5.0, 0.0, 5.0, "x")
        assertNull(positionOf(listOf(other), "M"))
    }

    @Test fun openPnlUsesOnlyKnownTokens() {
        val p = positionOf(listOf(buy(1, 100.0, 10.0)), "M")
        val pnl = pnlOf(p, held = 300.0, priceUsd = 0.2)!!   // holds 300 but Sniff knows the cost of 100
        assertEquals(10.0, pnl.usd, 1e-9)
        assertEquals(100.0, pnl.pct, 1e-9)
    }

    @Test fun noPriceMeansNoPnl() = assertNull(pnlOf(positionOf(listOf(buy(1, 100.0, 10.0)), "M"), 100.0, null))
}
