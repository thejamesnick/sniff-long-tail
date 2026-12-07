package app.sniff.trade

import app.sniff.*
import app.sniff.data.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import java.math.BigInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class Side { BUY, SELL }

// ---------------------------------------------------------------- trade history + cost basis (on this phone)

data class TradeRecord(
    val side: Side, val time: Long, val mint: String, val symbol: String,
    val tokenAmount: Double, val sol: Double, val usd: Double?, val signature: String,
)

/**
 * What you paid for what you still hold (average cost), and what you made on what you sold.
 * Only trades made in Sniff are known. Tokens that arrived some other way show P/L as unknown.
 */
data class Position2(val tracked: Double, val costUsd: Double, val realizedUsd: Double) {
    val avgPriceUsd: Double? get() = if (tracked > 0) costUsd / tracked else null
}

/** P/L of a holding given its live price. Null when we don't know what was paid. */
data class Pnl(val usd: Double, val pct: Double)

object Ledger {
    private lateinit var prefs: SharedPreferences
    /** Bumped on every write so screens recompose. */
    var rev by mutableIntStateOf(0); private set

    fun init(context: Context) { prefs = context.getSharedPreferences("sniff_ledger", Context.MODE_PRIVATE) }
    fun bump() { rev++ }

    private fun key(n: Network, wallet: String) = "trades:${n.name}:$wallet"

    fun trades(n: Network, wallet: String?): List<TradeRecord> {
        if (wallet == null || !::prefs.isInitialized) return emptyList()
        rev // read for recomposition
        val a = runCatching { JSONArray(prefs.getString(key(n, wallet), "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            TradeRecord(
                Side.valueOf(it.getString("side")), it.getLong("time"), it.getString("mint"), it.optString("symbol"),
                it.getDouble("tokens"), it.getDouble("sol"), if (it.isNull("usd")) null else it.optDouble("usd"), it.getString("sig"),
            )
        }
    }

    fun record(n: Network, wallet: String, t: TradeRecord) {
        val a = runCatching { JSONArray(prefs.getString(key(n, wallet), "[]")) }.getOrDefault(JSONArray())
        a.put(JSONObject().put("side", t.side.name).put("time", t.time).put("mint", t.mint).put("symbol", t.symbol)
            .put("tokens", t.tokenAmount).put("sol", t.sol).put("usd", t.usd ?: JSONObject.NULL).put("sig", t.signature))
        prefs.edit().putString(key(n, wallet), a.toString()).apply()
        rev++
    }

    /** Every token traded in Sniff on this phone, with any wallet ("Since you sniffed" is shared by all wallets). */
    fun tradedMints(n: Network): Set<String> {
        if (!::prefs.isInitialized) return emptySet()
        return prefs.all.keys.filter { it.startsWith("trades:${n.name}:") }
            .flatMap { k -> trades(n, k.removePrefix("trades:${n.name}:")) }.map { it.mint }.toSet()
    }

    /** Average-cost position for one token, rebuilt from the trade list. */
    fun position(n: Network, wallet: String?, mint: String): Position2? = positionOf(trades(n, wallet), mint)

    /** P/L on the part of [held] that Sniff knows the cost of. */
    fun pnl(n: Network, wallet: String?, mint: String, held: Double, priceUsd: Double?): Pnl? =
        pnlOf(position(n, wallet, mint), held, priceUsd)
}

/** Average-cost position for [mint] from a trade list. Pure maths, unit-tested (PnlMathTest). */
fun positionOf(trades: List<TradeRecord>, mint: String): Position2? {
    val ts = trades.filter { it.mint == mint }.sortedBy { it.time }
    if (ts.isEmpty()) return null
    var held = 0.0; var cost = 0.0; var realized = 0.0
    ts.forEach { t ->
        val usd = t.usd ?: return@forEach
        if (t.side == Side.BUY) { held += t.tokenAmount; cost += usd }
        else if (held > 0) {
            // Only the part of this sale that Sniff knows the cost of counts (the rest came from elsewhere).
            val knownSold = minOf(t.tokenAmount, held)
            val usdKnown = usd * knownSold / t.tokenAmount
            val removed = cost * knownSold / held
            realized += usdKnown - removed; cost -= removed; held -= knownSold
        }
    }
    return Position2(held, cost, realized)
}

/** P/L of [held] tokens at [priceUsd], counting only the part whose cost is known. */
fun pnlOf(p: Position2?, held: Double, priceUsd: Double?): Pnl? {
    if (p == null || priceUsd == null || p.tracked <= 0 || p.costUsd <= 0) return null
    val known = minOf(held, p.tracked)
    val cost = p.costUsd * known / p.tracked
    val value = known * priceUsd
    return Pnl(value - cost, (value / cost - 1) * 100)
}

// ---------------------------------------------------------------- one engine for buys and sells

/** How a trade that didn't succeed ended. Each one looks different, so nobody mistakes one for another. */
enum class Outcome {
    /** You said no in the wallet. Nothing was spent. Neutral grey. */
    CANCELLED,
    /** The swap ran and was rejected (price moved, pool changed). Red. */
    FAILED,
    /** Couldn't even start (no connection, no pool, wallet trouble). Red. */
    ERROR,
    /** Sent, but the network hasn't answered yet. It may still land. Orange, still checking. */
    PENDING,
}

sealed interface TradeStage {
    data object Idle : TradeStage
    data class Busy(val step: Int, val text: String) : TradeStage
    /** [tokenAmount] tokens in (buy) or out (sell); [solAmount] SOL paid (buy) or received (sell). */
    data class Done(
        val side: Side, val tokenAmount: Double, val solAmount: Double, val feeSol: Double,
        val signature: String, val network: Network, val networkFeeSol: Double, val realizedUsd: Double?,
    ) : TradeStage
    /** [feeSpent] = it reached the chain and failed there, so the small network fee was used. */
    data class Failed(
        val message: String, val outcome: Outcome = Outcome.FAILED, val signature: String? = null, val feeSpent: Boolean = false,
        /** The price moved past the slippage limit: offer a retry with more room. */
        val priceMoved: Boolean = false,
        /** The wallet was sending it: we can't say nothing was spent. */
        val unsure: Boolean = false,
    ) : TradeStage
}

/** The fee account set in this build, before any check. */
internal fun configuredFeeAccount(n: Network): String? = when (n) {
    Network.FORK -> BuildConfig.FEE_ACCOUNT_FORK
    Network.MAINNET -> BuildConfig.FEE_ACCOUNT_MAINNET
}.takeIf { it.isNotBlank() }

/** The fee account a trade uses: only once [FeeCheck] has seen it exist on chain (a missing one makes Jupiter's swap fail). */
internal fun feeAccountFor(n: Network): String? = configuredFeeAccount(n)?.takeIf { FeeCheck.ok(n) }

/**
 * S26: every build charges the fee, but Jupiter can only pay it into a SOL token account that exists.
 * At start Sniff looks the account up once per network; until it exists, trades run with no fee and the
 * screens say 0%. Once seen it's remembered, so the fee turns on by itself after NJ creates the account.
 */
object FeeCheck {
    private val seen = androidx.compose.runtime.mutableStateMapOf<Network, Boolean>()
    private var prefs: SharedPreferences? = null
    private fun key(n: Network) = "fee_ok_${n.name}_${configuredFeeAccount(n)}"

    fun ok(n: Network): Boolean = seen[n] ?: (prefs?.getBoolean(key(n), false) == true)

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.getSharedPreferences("sniff", Context.MODE_PRIVATE)
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { Network.entries.forEach { refresh(it) } }
    }

    suspend fun refresh(n: Network) {
        if (ok(n)) return
        val acct = configuredFeeAccount(n) ?: return
        val exists = Chain.accountExists(n.rpcUrl, acct) ?: return   // network error: try again next start
        seen[n] = exists
        if (exists) prefs?.edit()?.putBoolean(key(n), true)?.apply()
    }
}

/** The fee this build really charges: 0 until the fee account exists on chain (see [FeeCheck]). */
fun feeBps(n: Network): Int = if (feeAccountFor(n) == null) 0 else SNIFF_FEE_BPS

/**
 * Slippage (S22). Auto (default) = Jupiter's real-time estimate (RTSE), but never below a safety floor for
 * risky tokens, because Sniff lands trades through a normal RPC (a little slower than Jupiter's own app):
 * under 24 h old → at least 5%, under $1M liquidity → at least 3%, established tokens → Jupiter's number.
 * Or the user picks a fixed 1 / 3 / 5 / 10%. The test fork's pools lag mainnet, so it always gets 15%+.
 */
object Slippage {
    private var prefs: android.content.SharedPreferences? = null
    /** null = Auto, else fixed bps. */
    var choice by mutableStateOf<Int?>(null); private set
    val CHOICES = listOf(100, 300, 500, 1000)

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("sniff", Context.MODE_PRIVATE)
        choice = prefs!!.getInt("slippage_bps", 0).takeIf { it > 0 }
    }
    fun set(bps: Int?) { choice = bps; prefs?.edit()?.putInt("slippage_bps", bps ?: 0)?.apply() }

    fun isAuto(n: Network) = choice == null && !(n == Network.FORK && !BuildConfig.SHOTS)

    fun floorBps(t: Token, now: Long = System.currentTimeMillis()): Int = when {
        t.createdAt == null || now - t.createdAt < 86_400_000L -> 500
        (t.liquidity ?: 0.0) < 1_000_000 -> 300
        else -> 0
    }

    /** What to ask Jupiter for (null = its live estimate). [minBps] = a retry asked for more room. */
    fun request(n: Network, t: Token, minBps: Int = 0): Int? {
        if (n == Network.FORK && !BuildConfig.SHOTS) return maxOf(1_500, minBps)
        choice?.let { return maxOf(it, minBps) }
        return maxOf(floorBps(t), minBps).takeIf { it > 0 }
    }

    /** "Auto · 0.5%", "Up to 3%". */
    fun label(n: Network, bps: Int, minBps: Int = 0) = (if (isAuto(n) && minBps == 0) "Auto · " else "Up to ") + pct(bps)
    fun pct(bps: Int) = (bps / 100.0).let { p -> if (p % 1.0 == 0.0) "${p.toInt()}%" else "$p%" }
    /** More room for a retry after the price moved: double it, at least 3%, at most 25%. */
    fun more(bps: Int) = (bps * 2).coerceIn(300, 2_500)
}

/** Keep a fresh route for a trade the user is looking at (sheets call this every ~10 s while open). */
suspend fun liveRoute(app: AppContext, token: Token, inMint: String, outMint: String, amountRaw: java.math.BigInteger, minBps: Int = 0): Swap.Route? {
    val addr = app.wallet.address ?: return null
    val n = app.wallet.network
    return Swap.route(inMint, outMint, amountRaw, addr, Slippage.request(n, token, minBps), feeAccountFor(n), fork = n == Network.FORK)
}

fun Swap.Route.toQuote() = Quote(amountRaw, outRaw, minOutRaw, slippageBps, impactPct)

/**
 * Route → wallet signs (Seed Vault) → Sniff sends → wait for "confirmed" → measure what really moved → save it.
 * [route] is the live route the sheet was showing; when it's still fresh we skip asking Jupiter again, so the
 * wallet opens right away and the price you saw is the price you sign.
 * [amountRaw] = SOL lamports for a buy, token base units for a sell.
 */
suspend fun runTrade(
    app: AppContext, token: Token, side: Side, amountRaw: BigInteger, route: Swap.Route?, minBps: Int = 0, onStage: (TradeStage) -> Unit,
): TradeStage {
    val w = app.wallet
    var phase = "start"
    return try {
        val addr = w.address ?: w.connect()
        val (inMint, outMint) = if (side == Side.BUY) SOL_MINT to token.mint else token.mint to SOL_MINT
        val n = w.network
        val (r, tokBefore, solBefore) = kotlinx.coroutines.coroutineScope {
            val tok = async { runCatching { w.tokenBalance(addr, token.mint) }.getOrDefault(0.0) }
            val sol = async { w.solBalance(addr) }
            val r = route?.takeIf { it.fresh(inMint, outMint, amountRaw, addr) } ?: run {
                onStage(TradeStage.Busy(1, "Getting the latest price…"))
                Swap.route(inMint, outMint, amountRaw, addr, Slippage.request(n, token, minBps), feeAccountFor(n), fork = n == Network.FORK, urgent = true)
            }
            Triple(r, tok.await(), sol.await())
        }
        // Dry run first (no wallet yet): a trade that would fail is caught here and costs nothing, and the units it
        // really uses become the compute limit. If the dry run itself can't run, sign without a limit as before.
        val bh = w.latestBlockhash()
        val (simErr, units) = runCatching { w.simulate(Swap.compile(r, bh)) }.getOrDefault(null to null)
        if (simErr != null) {
            android.util.Log.w("Sniff", "${side.name.lowercase()} dry run failed: $simErr")
            return TradeStage.Failed(Swap.explain(simErr) + " Nothing was spent.", Outcome.FAILED, priceMoved = Swap.isSlippage(simErr))
        }
        val tx = Swap.compile(r, bh, units?.let { ((it * 1.2).toLong() + 1_000).coerceAtMost(1_400_000).toInt() })
        onStage(TradeStage.Busy(2, "Approve in your wallet"))
        phase = "sign"
        val ok = w.approve(addr, listOf(tx)).firstOrNull()
        onStage(TradeStage.Busy(3, "Sending…"))
        phase = "send"
        val byWallet = ok?.signed == null
        val sig = if (byWallet) ok?.signature ?: return TradeStage.Failed("Your wallet didn't confirm sending it. Check your wallet's activity before trying again.", Outcome.ERROR, unsure = true)
        else try { w.send(ok!!.signed!!) } catch (e: ApiException) {
            // Rejected before it reached the chain: the simulation failed, nothing was spent.
            android.util.Log.w("Sniff", "${side.name.lowercase()} rejected: ${e.message}")
            if (e.message == "Test fork isn't running") return TradeStage.Failed("The test fork isn't running on your Mac.", Outcome.ERROR)
            return TradeStage.Failed(Swap.explain(e.message), Outcome.FAILED, priceMoved = Swap.isSlippage(e.message))
        }
        phase = "confirm"
        onStage(TradeStage.Busy(4, "Confirming…"))
        var err = w.awaitConfirmed(sig, 30_000)
        if (err == "not confirmed in time") {
            // Don't guess. Say it's still going and keep checking until its blockhash can no longer land.
            onStage(TradeStage.Failed("The network is slow. Sniff is still checking, so don't trade again yet.", Outcome.PENDING, sig))
            err = w.awaitConfirmed(sig, 90_000)
            // A wallet may have swapped in a newer blockhash, so we can't promise that its transaction is dead.
            if (err == "not confirmed in time" && byWallet) return TradeStage.Failed("It hasn't landed yet. Check your wallet's activity before trying again.", Outcome.ERROR, sig, unsure = true)
            if (err == "not confirmed in time") return TradeStage.Failed("It didn't land in time, so it can't go through now. Nothing was spent.", Outcome.FAILED, sig)
        }
        err?.let {
            android.util.Log.w("Sniff", "${side.name.lowercase()} failed on-chain: $it")
            return TradeStage.Failed(Swap.explain(it), Outcome.FAILED, sig, feeSpent = true, priceMoved = Swap.isSlippage(it))
        }
        val (tokAfter, solAfter) = kotlinx.coroutines.coroutineScope {
            val t = async { runCatching { w.tokenBalance(addr, token.mint) }.getOrDefault(tokBefore) }
            val s = async { runCatching { w.solBalance(addr) }.getOrDefault(solBefore) }
            t.await() to s.await()
        }
        val solUsd = app.portfolio.solPrice ?: runCatching { Jupiter.prices(listOf(SOL_MINT))[SOL_MINT] }.getOrNull()
        val done = if (side == Side.BUY) {
            val paid = amountRaw.toUi(9)
            val got = tokAfter - tokBefore
            Ledger.record(n, addr, TradeRecord(Side.BUY, System.currentTimeMillis(), token.mint, token.symbol, got, paid, solUsd?.let { paid * it }, sig))
            // Network fee = what left beyond the amount (never negative: closing temp accounts can refund rent).
            TradeStage.Done(Side.BUY, got, paid, paid * feeBps(n) / 10_000, sig, n, ((solBefore - solAfter) - paid).coerceAtLeast(0.0), null)
        } else {
            val sold = tokBefore - tokAfter
            val received = (solAfter - solBefore).coerceAtLeast(0.0)
            val before = Ledger.position(n, addr, token.mint)
            Ledger.record(n, addr, TradeRecord(Side.SELL, System.currentTimeMillis(), token.mint, token.symbol, sold, received, solUsd?.let { received * it }, sig))
            val after = Ledger.position(n, addr, token.mint)
            val realized = if (before != null && after != null && before.costUsd > 0) after.realizedUsd - before.realizedUsd else null
            // Sniff's fee came out of the SOL before it reached you: gross ≈ received / (1 − fee).
            val fee = received / (1 - feeBps(n) / 10_000.0) - received
            TradeStage.Done(Side.SELL, sold, received, fee, sig, n, 0.0, realized)
        }
        // Show the result now; balances catch up in the background.
        app.bg.launch { runCatching { app.portfolio.refresh() } }
        done
    } catch (e: Wallet.WalletException) {
        val m = e.message.orEmpty()
        if (e.unsure) TradeStage.Failed("$m. It may have been sent: check your wallet's activity before trying again.", Outcome.ERROR, unsure = true)
        else if (e.declined) TradeStage.Failed("You cancelled in your wallet. Nothing was spent.", Outcome.CANCELLED)
        else TradeStage.Failed(if (phase == "sign") "$m. Nothing was spent." else m.ifBlank { "Wallet error" }, Outcome.ERROR)
    } catch (e: Swap.SwapException) {
        TradeStage.Failed(e.message ?: "Couldn't build the swap", Outcome.ERROR)
    } catch (e: ApiException) {
        android.util.Log.w("Sniff", "${side.name.lowercase()} failed ($phase): ${e.message}")
        TradeStage.Failed(when (e.message) {
            "Test fork isn't running" -> "The test fork isn't running on your Mac."
            "No connection" -> "No internet connection. Nothing was spent."
            "No route" -> "No pool will trade this right now. Nothing was spent."
            else -> "Couldn't reach the network. Nothing was spent."
        }, Outcome.ERROR)
    }
}
