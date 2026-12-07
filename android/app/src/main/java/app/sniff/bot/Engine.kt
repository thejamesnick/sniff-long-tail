package app.sniff.bot

import app.sniff.data.Level
import app.sniff.data.Safety
import app.sniff.data.Token

/**
 * Bag Bot rules and decisions (docs/17-bag-bot.md). Pure: no network, no storage, so it's unit-tested.
 * Every number is a setting the user can change.
 */

/** Sell [sellPct]% of the original bag when the price reaches [x] times the buy price. */
data class SellTarget(val x: Double, val sellPct: Int)

data class Rules(
    val budgetUsd: Double = 20.0,
    val bagUsd: Double = 1.0,
    val maxBags: Int = 12,
    val dailyBuys: Int = 20,
    val autoBuy: Boolean = true,
    /** Buy tokens still on the pump.fun-style launch curve. */
    val curve: Boolean = true,
    val minMc: Double = 15_000.0,
    val maxMc: Double = 300_000.0,
    val minAgeMin: Int = 2,
    val maxAgeHours: Int = 6,
    /** Skip tokens already up more than this in the last hour (don't buy the top of a spike). */
    val maxPump1hPct: Double = 400.0,
    val maxTopHoldersPct: Double = 30.0,
    val targets: List<SellTarget> = listOf(SellTarget(2.0, 50), SellTarget(10.0, 25), SellTarget(50.0, 25)),
    /** Sell everything when down this much from the buy. 0 = off. */
    val stopLossPct: Int = 60,
    /** After the first target, sell the rest if it falls this much from its highest price. 0 = off. */
    val trailPct: Int = 40,
    /** Sell if no target was hit after this long. 0 = off. */
    val timeStopHours: Int = 24,
    /**
     * Degen mode (NJ): fast movers often fail the strict checks before they run. Degen only blocks instant rugs
     * (creator can mint or freeze, nasty Token-2022) and lets everything else through: any spike, top holders
     * up to 50%, thin pools, no minimum trading.
     */
    val degen: Boolean = false,
) {
    /** What's left after the targets rides forever ("moonbag"). */
    val moonbagPct get() = (100 - targets.sumOf { it.sellPct }).coerceAtLeast(0)
}

/** One token the bot bought. Amounts are in tokens; [qty] is what's left. */
data class Bag(
    val id: String, val mint: String, val symbol: String, val name: String, val icon: String?,
    val onCurve: Boolean,
    val entryPrice: Double, val entryMc: Double?, val entryLiq: Double?,
    val costUsd: Double, val rentUsd: Double,
    val qty0: Double, val qty: Double,
    val peak: Double, val last: Double, val lastMc: Double?,
    /** How many targets (in order) were already sold. */
    val hits: Int,
    val proceedsUsd: Double,
    val boughtAt: Long,
    val closedAt: Long? = null, val reason: String? = null,
    val missing: Int = 0,
) {
    val open get() = closedAt == null
    val multiple get() = if (entryPrice > 0) last / entryPrice else 0.0
    /** Worth now if sold (before costs) plus what was already taken out. */
    fun valueUsd(): Double = qty * last
    /** Result so far: taken out + still held − cost. */
    fun pnlUsd(): Double = proceedsUsd + valueUsd() - costUsd
}

/** A sell the rules ask for: [pctOfOriginal] of the first bag size, or everything left when [all]. */
data class Sell(val pctOfOriginal: Int, val all: Boolean, val reason: String, val targetIndex: Int? = null)

object Engine {
    /** The bot's own safety gate. It can't use the "Looks OK" badge: every young or curve token is Careful. */
    fun safe(t: Token, r: Rules, now: Long): Boolean {
        if (t.mintDisabled != true || t.freezeDisabled != true || t.token2022) return false
        if (r.degen) return (t.topHoldersPct ?: 0.0) <= 50.0
        if ((t.topHoldersPct ?: 100.0) > r.maxTopHoldersPct) return false
        if (!t.onCurve && (t.liquidity ?: 0.0) < 10_000) return false
        return Safety.facts(t, now).none { it.level == Level.DANGER }
    }

    fun early(t: Token, r: Rules, now: Long): Boolean {
        val mc = t.mcap ?: return false
        val created = t.createdAt ?: return false
        val ageMin = (now - created) / 60_000.0
        if (t.onCurve && !r.curve) return false
        return mc in r.minMc..r.maxMc && ageMin >= r.minAgeMin && ageMin <= r.maxAgeHours * 60.0
    }

    /** People are buying: going up now, not already a giant spike, some real trading. */
    fun interest(t: Token, r: Rules): Boolean {
        val m5 = t.change5m; val h1 = t.change1h
        if (r.degen) return (m5 ?: 0.0) > -10 && (h1 ?: t.change24h ?: 0.0) > 0
        if (m5 != null && m5 < 0) return false
        if (h1 != null && (h1 <= 0 || h1 > r.maxPump1hPct)) return false
        if (h1 == null && (t.change24h ?: 0.0) <= 0) return false
        t.organicScore?.let { if (it < 10) return false }
        t.traders1h?.let { if (it < 20) return false }
        return true
    }

    /** "Rising fast" score: market cap per hour alive. */
    fun score(t: Token, now: Long): Double {
        val hours = ((now - (t.createdAt ?: now)) / 3_600_000.0).coerceAtLeast(0.25)
        return (t.mcap ?: 0.0) / hours
    }

    private fun nameKey(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Tokens to buy now, best first, within the limits. Never a token (or a copycat name) the bot already bought.
     * [cashUsd] is what the bot can still spend; [rentUsd] the account cost per new token.
     */
    fun pick(pool: List<Token>, r: Rules, bags: List<Bag>, cashUsd: Double, rentUsd: Double, now: Long): List<Token> {
        if (!r.autoBuy) return emptyList()
        val dayAgo = now - 86_400_000L
        val slots = minOf(
            r.maxBags - bags.count { it.open },
            r.dailyBuys - bags.count { it.boughtAt > dayAgo },
            ((cashUsd) / (r.bagUsd + rentUsd)).toInt(),
        )
        if (slots <= 0) return emptyList()
        val had = bags.map { it.mint }.toSet()
        val names = bags.map { nameKey(it.name) }.toMutableSet()
        return pool.distinctBy { it.mint }
            .filter { it.mint !in had && it.price != null && safe(it, r, now) && early(it, r, now) && interest(it, r) }
            .sortedByDescending { score(it, now) }
            .filter { names.add(nameKey(it.name)) }
            .take(slots)
    }

    /**
     * What to sell for one open bag at [price]. [token] is fresh data (null if we couldn't get it).
     * Order: rug alarm → stop-loss → targets → trailing stop → time stop.
     */
    fun decide(b: Bag, price: Double, token: Token?, r: Rules, now: Long): List<Sell> {
        if (!b.open || b.qty <= 0) return emptyList()
        // Rug alarm: Danger flag, or (after the curve) half the pool's money gone.
        if (token != null) {
            val danger = Safety.facts(token, now).any { it.level == Level.DANGER && !it.title.contains("liquidity", true) }
            val drained = !token.onCurve && !b.onCurve && b.entryLiq != null && token.liquidity != null && token.liquidity < b.entryLiq * 0.5
            if (danger || drained) return listOf(Sell(100, true, if (danger) "Rug alarm: danger flag" else "Rug alarm: liquidity halved"))
        }
        if (r.stopLossPct > 0 && price <= b.entryPrice * (1 - r.stopLossPct / 100.0)) return listOf(Sell(100, true, "Stop-loss −${r.stopLossPct}%"))

        val out = mutableListOf<Sell>()
        var hits = b.hits
        while (hits < r.targets.size && price >= b.entryPrice * r.targets[hits].x) {
            val t = r.targets[hits]
            val last = hits == r.targets.lastIndex && r.moonbagPct == 0
            out += Sell(t.sellPct, last, "Hit ${fmtX(t.x)}", hits)
            hits++
        }
        if (out.isNotEmpty()) return out

        val peak = maxOf(b.peak, price)
        if (r.trailPct > 0 && b.hits > 0 && price <= peak * (1 - r.trailPct / 100.0)) return listOf(Sell(100, true, "Trailing stop: −${r.trailPct}% from top"))
        if (r.timeStopHours > 0 && b.hits == 0 && now - b.boughtAt >= r.timeStopHours * 3_600_000L) return listOf(Sell(100, true, "Time stop: no ${fmtX(r.targets.firstOrNull()?.x ?: 2.0)} in ${r.timeStopHours}h"))
        return emptyList()
    }

    fun fmtX(x: Double) = if (x == Math.floor(x)) "${x.toInt()}x" else "${x}x"
}

/**
 * Pretend trades for paper mode, with honest costs: Sniff's fee, a slippage guess,
 * the network fee, and the token-account rent that comes back when a bag closes.
 */
data class Costs(val feeBps: Int, val solUsd: Double) {
    val rentUsd get() = 0.00204 * solUsd
    val networkUsd get() = 0.0001 * solUsd
    fun slip(curve: Boolean) = if (curve) 0.02 else 0.01
}

object Paper {
    /** Buy [usd] of [t]. Returns the bag and the total cash it takes (bag + rent + network fee). */
    fun buy(t: Token, usd: Double, c: Costs, now: Long): Pair<Bag, Double> {
        val price = t.price!!
        val qty = usd * (1 - c.feeBps / 10_000.0 - c.slip(t.onCurve)) / price
        val bag = Bag(
            id = "${t.mint}:$now", mint = t.mint, symbol = t.symbol, name = t.name, icon = t.icon, onCurve = t.onCurve,
            entryPrice = price, entryMc = t.mcap, entryLiq = t.liquidity,
            costUsd = usd + c.networkUsd, rentUsd = c.rentUsd, qty0 = qty, qty = qty,
            peak = price, last = price, lastMc = t.mcap, hits = 0, proceedsUsd = 0.0, boughtAt = now,
        )
        return bag to (usd + c.rentUsd + c.networkUsd)
    }

    /** Apply one sell at [price]. Returns the new bag and the cash it gives back (rent included when it closes). */
    fun sell(b: Bag, s: Sell, price: Double, c: Costs, now: Long): Pair<Bag, Double> {
        val qty = if (s.all) b.qty else minOf(b.qty, b.qty0 * s.pctOfOriginal / 100.0)
        val gross = qty * price * (1 - c.feeBps / 10_000.0 - c.slip(b.onCurve))
        val net = (gross - c.networkUsd).coerceAtLeast(0.0)
        val left = (b.qty - qty).let { if (it < b.qty0 * 1e-6) 0.0 else it }
        val closes = left == 0.0
        val nb = b.copy(
            qty = left, proceedsUsd = b.proceedsUsd + net, last = price,
            hits = if (s.targetIndex != null) s.targetIndex + 1 else b.hits,
            closedAt = if (closes) now else null, reason = if (closes) s.reason else b.reason,
        )
        return nb to (net + if (closes) b.rentUsd else 0.0)
    }
}
