package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Badges, alert rules and meme tiers: what users see as "safe" must follow the documented rules. */
class SafetyAndRulesTest {
    private val now = 100 * DAY

    @Test fun cleanTokenLooksOk() = assertEquals(Level.OK, Safety.badge(Safety.facts(token(createdAt = now - 2 * DAY), now)))
    @Test fun mintAuthorityIsDanger() = assertEquals(Level.DANGER, Safety.badge(Safety.facts(token(mintDisabled = false), now)))
    @Test fun freezeAuthorityIsDanger() = assertEquals(Level.DANGER, Safety.badge(Safety.facts(token(freezeDisabled = false), now)))
    @Test fun whalesOverHalfIsDanger() = assertEquals(Level.DANGER, Safety.badge(Safety.facts(token(topHoldersPct = 60.0), now)))
    @Test fun lowLiquidityIsCareful() = assertEquals(Level.CAREFUL, Safety.badge(Safety.facts(token(liquidity = 10_000.0, createdAt = now - 2 * DAY), now)))
    @Test fun unknownDataNeverLooksOk() = assertEquals(Level.UNKNOWN, Safety.badge(Safety.facts(token(mintDisabled = null, createdAt = now - 2 * DAY), now)))
    @Test fun brandNewIsCareful() = assertEquals(Level.CAREFUL, Safety.badge(Safety.facts(token(createdAt = now - 60_000), now)))
    @Test fun noFactsIsUnknown() = assertEquals(Level.UNKNOWN, Safety.badge(emptyList()))

    @Test fun safeLaunchRule() {
        val t = token(createdAt = now - 10 * 60_000, mcap = 40_000.0, topHoldersPct = 20.0)
        assertTrue(Watch.matchesRule(Rule.SAFE_LAUNCHES, t, now))
        assertFalse(Watch.matchesRule(Rule.SAFE_LAUNCHES, t.copy(mintDisabled = false), now))
        assertFalse(Watch.matchesRule(Rule.SAFE_LAUNCHES, t.copy(createdAt = now - 2 * 3_600_000), now))
    }

    @Test fun fastMoverRule() {
        val t = token(createdAt = now - DAY, mcap = 200_000.0, change24h = 400.0)
        assertTrue(Watch.matchesRule(Rule.FAST_MOVERS, t, now))
        assertFalse(Watch.matchesRule(Rule.FAST_MOVERS, t.copy(change24h = 50.0), now))
        assertFalse(Watch.matchesRule(Rule.FAST_MOVERS, t.copy(freezeDisabled = false), now))
    }

    @Test fun memeTiers() {
        assertEquals(MemeTier.RUGGED, MemeTier.of(-95.0))
        assertEquals(MemeTier.DOWN_BAD, MemeTier.of(-40.0))
        assertEquals(MemeTier.SCRATCH, MemeTier.of(-8.0))
        assertEquals(MemeTier.EVEN, MemeTier.of(2.0))
        assertEquals(MemeTier.UP, MemeTier.of(50.0))
        assertEquals(MemeTier.MOON, MemeTier.of(300.0))
        assertEquals(MemeTier.LEGEND, MemeTier.of(1_500.0))
    }

    @Test fun numberFormats() {
        assertEquals("5", Fmt.plain(5.0))
        assertEquals("2.5", Fmt.plain(2.5))
        assertEquals("1.25", Fmt.plain(1.25))
        assertEquals("ABCD…WXYZ", Fmt.shortAddress("ABCDEFGHIJKLMNOPQRSTUVWXYZ"))
    }
}
