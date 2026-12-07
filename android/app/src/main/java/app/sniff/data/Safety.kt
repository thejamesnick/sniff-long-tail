package app.sniff.data

import app.sniff.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import java.math.BigInteger

/** Safety checks v1 (docs/05-safety-checks.md). A warning system, not a guarantee. */
enum class Level(val label: String) { OK("Looks OK"), CAREFUL("Careful"), DANGER("Danger"), UNKNOWN("Unknown") }

data class Fact(val level: Level, val title: String, val detail: String, val why: String)

object Safety {
    /** Full results from token pages (with on-chain + sell checks). Lists prefer these over their quick guess. */
    val known = androidx.compose.runtime.mutableStateMapOf<String, Level>()

    /** Every check we can run from token data alone (lists use these; no extra network calls). */
    fun facts(t: Token, now: Long = System.currentTimeMillis()): List<Fact> = buildList {
        add(
            when (t.mintDisabled) {
                true -> Fact(Level.OK, "Creator can't mint more", "revoked", "The supply is fixed. Nobody can print new tokens and water down yours.")
                false -> Fact(Level.DANGER, "Creator can mint more", "not revoked", "The creator can create new tokens at any time, which can crash the price.")
                null -> Fact(Level.UNKNOWN, "Minting not checked", "no data", "We couldn't read the token's mint settings.")
            }
        )
        add(
            when (t.freezeDisabled) {
                true -> Fact(Level.OK, "No one can freeze it", "revoked", "Nobody can lock the tokens in your wallet.")
                false -> Fact(Level.DANGER, "Creator can freeze your tokens", "not revoked", "If they freeze your tokens, you can't sell them.")
                null -> Fact(Level.UNKNOWN, "Freezing not checked", "no data", "We couldn't read the token's freeze settings.")
            }
        )
        val top = t.topHoldersPct
        add(
            when {
                top == null -> Fact(Level.UNKNOWN, "Top holders not checked", "no data", "We couldn't see how the supply is spread.")
                top > 50 -> Fact(Level.DANGER, "Top 10 wallets hold ${top.toInt()}%", "> 50%", "A few wallets own most of it. If they sell, the price can crash.")
                top > 30 -> Fact(Level.CAREFUL, "Top 10 wallets hold ${top.toInt()}%", "> 30%", "A few wallets own a big part. Watch for big sells.")
                else -> Fact(Level.OK, "Top 10 wallets hold ${top.toInt()}%", "spread out", "No small group owns most of it.")
            }
        )
        val liq = t.liquidity
        add(
            when {
                t.onCurve -> Fact(Level.CAREFUL, "Still on the launch curve", Fmt.compactUsd(liq), "It hasn't moved to a normal pool yet. Prices move fast and the curve can empty.")
                liq == null -> Fact(Level.UNKNOWN, "Liquidity not checked", "no data", "We couldn't see how much money is in its pools.")
                liq < 5_000 -> Fact(Level.DANGER, "Very little liquidity", Fmt.compactUsd(liq), "There's little money in the pool. Selling may be impossible or very costly.")
                liq < 25_000 -> Fact(Level.CAREFUL, "Low liquidity", Fmt.compactUsd(liq), "Bigger trades will move the price a lot.")
                else -> Fact(Level.OK, "Liquidity ${Fmt.compactUsd(liq)}", "> \$25K", "Enough money in the pool for normal trades.")
            }
        )
        t.createdAt?.let { created ->
            val young = now - created < 3_600_000
            add(
                if (young) Fact(Level.CAREFUL, "Launched ${Fmt.age(created, now)} ago", "< 1h", "Very new tokens are where most rugs happen.")
                else Fact(Level.OK, "Age ${Fmt.age(created, now)}", "> 1h", "It has been trading for a while.")
            )
        }
        if (t.token2022) add(Fact(Level.CAREFUL, "Uses Token-2022", "extras not checked", "Token-2022 can add transfer fees or hooks. Sniff doesn't check those yet."))
    }

    /** Fill what Jupiter didn't know with CoinGecko's read (Jupiter's own answer wins when it has one). */
    fun merge(t: Token, s: TokenSecurity?): Token = if (s == null) t else t.copy(
        mintDisabled = t.mintDisabled ?: s.mintRevoked,
        freezeDisabled = t.freezeDisabled ?: s.freezeRevoked,
        topHoldersPct = t.topHoldersPct ?: s.top10Pct,
    )

    private fun share(p: Double) = if (p < 0.1) "under 0.1%" else String.format(java.util.Locale.US, if (p < 10) "%.1f%%" else "%.0f%%", p)

    /** Checks only CoinGecko has: honeypot, the creator's share, how many holders. */
    fun extra(s: TokenSecurity?): List<Fact> = buildList {
        if (s == null) return@buildList
        when (s.honeypot) {
            true -> add(Fact(Level.DANGER, "Flagged as a honeypot", "CoinGecko", "CoinGecko flags it as a token you can buy but not sell."))
            false -> add(Fact(Level.OK, "Not a honeypot", "CoinGecko", "CoinGecko checked that people can sell it."))
            null -> {}
        }
        s.creatorPct?.let { p ->
            add(when {
                p > 20 -> Fact(Level.DANGER, "Creator holds ${share(p)}", "> 20%", "The creator still owns a big part and can dump it on buyers.")
                p > 5 -> Fact(Level.CAREFUL, "Creator holds ${share(p)}", "> 5%", "The creator kept a noticeable share. Watch for sells from them.")
                else -> Fact(Level.OK, "Creator holds ${share(p)}", "small", "The creator doesn't hold much of it.")
            })
        }
        s.holders?.let { n ->
            if (n < 100) add(Fact(Level.CAREFUL, "Only $n holders", "< 100", "Very few people hold it. Easy for a few wallets to move the price."))
            else add(Fact(Level.OK, "${Fmt.compact(n.toDouble())} holders", "CoinGecko", "Lots of different wallets hold it."))
        }
    }

    /** Ask Jupiter to sell about $5 back to SOL. No route = nobody can sell it right now. */
    suspend fun sellCheck(t: Token): Fact {
        val price = t.price ?: return Fact(Level.UNKNOWN, "Sell not checked", "no price", "We need a price to test a sell.")
        val amount = (5.0 / price).toRaw(t.decimals).max(BigInteger.ONE)
        return try {
            val q = Jupiter.quote(t.mint, SOL_MINT, amount)
            val impact = q.impactPct ?: 0.0
            when {
                impact > 50 -> Fact(Level.DANGER, "Selling loses most of it", "${impact.toInt()}% impact", "Selling even a little loses most of the value.")
                impact > 10 -> Fact(Level.CAREFUL, "Selling is costly", "${impact.toInt()}% impact", "A small sell already moves the price a lot.")
                else -> Fact(Level.OK, "You can sell it", "quote ok", "We asked for a sell quote and got a fair one.")
            }
        } catch (e: ApiException) {
            if (e.message == "No route") Fact(Level.DANGER, "You can't sell it right now", "no buyers", "No pool will buy this token at the moment. Many rugs look like this.")
            else Fact(Level.UNKNOWN, "Sell not checked", "try again", "We couldn't reach the price service.")
        }
    }

    /** Danger beats Careful beats Unknown beats OK. A check that didn't run never shows "Looks OK". */
    fun badge(facts: List<Fact>): Level = when {
        facts.any { it.level == Level.DANGER } -> Level.DANGER
        facts.any { it.level == Level.CAREFUL } -> Level.CAREFUL
        facts.any { it.level == Level.UNKNOWN } || facts.isEmpty() -> Level.UNKNOWN
        else -> Level.OK
    }
}
