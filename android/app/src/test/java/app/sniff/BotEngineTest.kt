package app.sniff

import app.sniff.bot.*
import org.junit.Assert.*
import org.junit.Test

class BotEngineTest {
    private val now = 10 * DAY
    private val min = 60_000L
    private val costs = Costs(feeBps = 0, solUsd = 200.0)

    /** A young curve token that should pass every gate. */
    private fun good(mint: String = "A", name: String = mint, mcap: Double = 50_000.0, ageMin: Long = 30) = token(
        mint = mint, name = name, mcap = mcap, price = 0.00005, liquidity = 20_000.0, createdAt = now - ageMin * min,
        launchpad = "pump.fun", graduated = false, topHoldersPct = 15.0,
    ).copy(change5m = 3.0, change1h = 80.0, traders1h = 150, organicScore = 40.0)

    @Test fun picksAGoodEarlyCurveToken() {
        assertEquals(listOf("A"), Engine.pick(listOf(good()), Rules(), emptyList(), 20.0, costs.rentUsd, now).map { it.mint })
    }

    @Test fun skipsUnsafeLateSpikedOrDumpingTokens() {
        val r = Rules()
        val bad = listOf(
            good("mintable").copy(mintDisabled = false),
            good("whales").copy(topHoldersPct = 60.0),
            good("late", mcap = 2_000_000.0),
            good("old", ageMin = 7 * 60),
            good("spiked").copy(change1h = 900.0),
            good("dumping").copy(change5m = -8.0),
            good("ghost").copy(traders1h = 3),
        )
        assertTrue(Engine.pick(bad, r, emptyList(), 20.0, costs.rentUsd, now).isEmpty())
        assertTrue(Engine.pick(listOf(good()), r.copy(curve = false), emptyList(), 20.0, costs.rentUsd, now).isEmpty())
    }

    @Test fun degenModeLetsFastMoversThroughButNotInstantRugs() {
        val wild = listOf(good("spiked").copy(change1h = 900.0), good("whales").copy(topHoldersPct = 45.0), good("ghost").copy(traders1h = 3))
        val degen = Rules(degen = true)
        assertEquals(3, Engine.pick(wild, degen, emptyList(), 20.0, costs.rentUsd, now).size)
        assertTrue(Engine.pick(listOf(good("mintable").copy(mintDisabled = false), good("freeze").copy(freezeDisabled = false)), degen, emptyList(), 20.0, costs.rentUsd, now).isEmpty())
    }

    @Test fun respectsBudgetSlotsAndNeverRebuysOrCopycats() {
        val pool = (1..10).map { good("T$it", mcap = 20_000.0 + it * 1000) }
        // $3 left with $1 bags + ~$0.41 rent → 2 buys.
        assertEquals(2, Engine.pick(pool, Rules(), emptyList(), 3.0, costs.rentUsd, now).size)
        assertEquals(3, Engine.pick(pool, Rules(maxBags = 3), emptyList(), 100.0, costs.rentUsd, now).size)
        val (bag, _) = Paper.buy(good("T1"), 1.0, costs, now)
        val copy = good("T1b", name = "T1")
        val picked = Engine.pick(listOf(good("T1"), copy, good("T2")), Rules(), listOf(bag), 20.0, costs.rentUsd, now).map { it.mint }
        assertEquals(listOf("T2"), picked)
    }

    @Test fun laddersOutAt2x10x50x() {
        val r = Rules()
        val t = good()
        var (b, _) = Paper.buy(t, 1.0, costs, now)
        val p0 = b.entryPrice
        var cash = 0.0
        fun at(x: Double) { Engine.decide(b, p0 * x, t, r, now).forEach { s -> val (nb, c) = Paper.sell(b, s, p0 * x, costs, now); b = nb; cash += c } }
        at(1.5); assertEquals(0, b.hits)
        at(2.1); assertEquals(1, b.hits); assertEquals(0.5, b.qty / b.qty0, 1e-9)
        at(12.0); assertEquals(2, b.hits); assertEquals(0.25, b.qty / b.qty0, 1e-9)
        at(55.0); assertFalse(b.open); assertEquals("Hit 50x", b.reason)
        assertTrue("got rent back", cash > b.proceedsUsd)
        // $1 → about half at 2x, quarter at 12x, quarter at 55x ≈ $17, minus 2% curve slippage each way.
        assertEquals(17.4, b.proceedsUsd, 1.0)
    }

    @Test fun jumpingPastTwoTargetsSellsBoth() {
        val t = good(); val (b, _) = Paper.buy(t, 1.0, costs, now)
        val sells = Engine.decide(b, b.entryPrice * 11, t, Rules(), now)
        assertEquals(listOf("Hit 2x", "Hit 10x"), sells.map { it.reason })
    }

    @Test fun stopLossTrailingTimeStopAndRugAlarm() {
        val r = Rules(); val t = good()
        val (b, _) = Paper.buy(t, 1.0, costs, now)
        assertEquals("Stop-loss −60%", Engine.decide(b, b.entryPrice * 0.39, t, r, now).single().reason)
        assertTrue(Engine.decide(b, b.entryPrice * 0.5, t, r, now).isEmpty())
        // After 2x, a 40% fall from the top sells the rest.
        val after = b.copy(hits = 1, qty = b.qty0 / 2, peak = b.entryPrice * 8)
        assertTrue(Engine.decide(after, b.entryPrice * 4.7, t, r, now).single().reason.startsWith("Trailing"))
        assertTrue(Engine.decide(after, b.entryPrice * 5, t, r, now).isEmpty())
        // 24h without a 2x.
        assertTrue(Engine.decide(b, b.entryPrice, t, r, now + 25 * 3_600_000L).single().reason.startsWith("Time stop"))
        // Creator can suddenly mint: sell everything.
        assertTrue(Engine.decide(b, b.entryPrice, t.copy(mintDisabled = false), r, now).single().reason.startsWith("Rug alarm"))
        // Off switches.
        val off = r.copy(stopLossPct = 0, timeStopHours = 0)
        assertTrue(Engine.decide(b, b.entryPrice * 0.1, t, off, now + 99 * 3_600_000L).isEmpty())
    }

    @Test fun roundMarketCapsKeepTheirZeros() {
        assertEquals("$300K", app.sniff.ui.Fmt.compactUsd(300_000.0))
        assertEquals("$100K", app.sniff.ui.Fmt.compactUsd(100_000.0))
        assertEquals("$2.5M", app.sniff.ui.Fmt.compactUsd(2_500_000.0))
        assertEquals("$41.2K", app.sniff.ui.Fmt.compactUsd(41_200.0))
        assertEquals("$10K", app.sniff.ui.Fmt.compactUsd(10_000.0))
    }

    @Test fun tinyPricesKeepTheirZerosAsPlainText() {
        assertEquals("$0.0₄482", app.sniff.ui.Fmt.priceText(0.0000482))
        assertEquals("$1.25", app.sniff.ui.Fmt.priceText(1.25))
    }

    @Test fun moonbagRidesForever() {
        val r = Rules(targets = listOf(SellTarget(2.0, 50), SellTarget(10.0, 25)), trailPct = 0)
        assertEquals(25, r.moonbagPct)
        val t = good(); var (b, _) = Paper.buy(t, 1.0, costs, now)
        Engine.decide(b, b.entryPrice * 100, t, r, now).forEach { b = Paper.sell(b, it, b.entryPrice * 100, costs, now).first }
        assertTrue(b.open); assertEquals(0.25, b.qty / b.qty0, 1e-9)
    }
}
