package app.sniff.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sniff's own Top traders (S28), free: no paid data API. Every few minutes Sniff reads the latest trades on the
 * hottest meme pools (GeckoTerminal's public API: wallet, buy/sell, USD), keeps a running book per wallet and
 * token, and ranks the wallets by profit. Bots and sandwich wallets are filtered out. The list only knows tokens
 * Sniff watched, and gets better the longer Sniff runs (it collects while the app is open or the bot runs).
 */
object Traders {
    private val GECKO get() = Gecko.BASE
    /** How often a full round runs, and the gap between calls (GeckoTerminal allows ~30 a minute; ~13 here leaves room for charts). */
    private const val ROUND_MS = 3 * 60_000L
    private const val GAP_MS = 4_500L
    /** Through Sniff's proxy (CoinGecko paid plan) calls can come faster. */
    private val gap get() = if (Gecko.viaCoinGecko) 1_200L else GAP_MS
    private const val POOLS = 20
    /** How many leading wallets get their all-time stats checked per round (bot check + trader page). */
    private const val CHECK = 25

    private lateinit var file: File
    val book = TraderBook()
    private val lock = Mutex()
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Bumped after every round so screens refresh. */
    var rev by androidx.compose.runtime.mutableIntStateOf(0); private set
    var lastRound = 0L; private set

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.applicationContext.filesDir, "traders.json")
        runCatching { if (file.exists()) book.load(JSONObject(file.readText())) }
            .onFailure { android.util.Log.w("SniffTraders", "couldn't read the book, starting fresh") }
        lastRound = book.lastRound
    }

    /** Collect while the process lives (safe to call again). */
    fun start(context: Context) {
        init(context)
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                val wait = book.lastRound + ROUND_MS - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                runCatching { round() }.onFailure { android.util.Log.w("SniffTraders", "round failed: ${it.message}") }
                book.lastRound = System.currentTimeMillis()
            }
        }
    }

    /** Run a round now (the Refresh button). */
    suspend fun refresh(): Unit { runCatching { round() } }

    private suspend fun round(): Unit = lock.withLock {
        val pools = runCatching { trending() }.getOrDefault(emptyList())
        val cg = Gecko.viaCoinGecko
        for ((pool, mint, symbol) in pools) {
            delay(gap)
            runCatching { Net.get("$GECKO/pools/$pool/trades?trade_volume_in_usd_greater_than=10") as JSONObject }.getOrNull()
                ?.let { o -> synchronized(book) { book.addGecko(o, pool, mint, symbol) } }
            if (!cg) continue
            // CoinGecko's real profit per wallet on this token (Analyst plan), not just the trades we happened to see.
            delay(gap)
            runCatching { Net.get("$GECKO/tokens/$mint/top_traders?sort=realized_pnl_usd_desc&traders=50") as JSONObject }.getOrNull()
                ?.let { o -> synchronized(book) { book.addCgTraders(o, mint, symbol, System.currentTimeMillis()) } }
        }
        if (cg) checkLeaders()
        lastRound = System.currentTimeMillis()
        val saved = synchronized(book) { book.prune(lastRound); book.lastRound = lastRound; book.save().toString() }
        withContext(Dispatchers.IO) { runCatching { file.writeText(saved) } }
        rev++
    }

    /**
     * All-time Solana totals for the wallets near the top (once a day each): drops bots that have traded thousands
     * of tokens, and gives the trader page a real all-time profit.
     */
    private suspend fun checkLeaders() {
        val now = System.currentTimeMillis()
        val root = Gecko.BASE.substringBefore("/networks/solana")
        val todo = synchronized(book) {
            book.rank(7 * 86_400_000L, now, limit = CHECK * 2).map { it.wallet }
                .filter { (book.walletPnl[it]?.at ?: 0L) < now - 86_400_000L }.take(CHECK)
        }
        for (w in todo) {
            delay(gap)
            runCatching { Net.get("$root/wallets/$w/pnl?networks=solana&per_page=1") as JSONObject }.getOrNull()
                ?.let { o -> synchronized(book) { book.addWalletPnl(o, w, now) } }
        }
    }

    /** The hottest Solana pools right now, meme side only: (pool, token mint, symbol). */
    private suspend fun trending(): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        for (page in 1..2) {
            if (page > 1) delay(gap)
            val o = Net.get("$GECKO/trending_pools?page=$page") as JSONObject
            val a = o.optJSONArray("data") ?: break
            for (i in 0 until a.length()) {
                val p = a.optJSONObject(i) ?: continue
                val mint = p.optJSONObject("relationships")?.optJSONObject("base_token")?.optJSONObject("data")?.optString("id")?.removePrefix("solana_") ?: continue
                if (mint in TraderBook.QUOTES) continue
                val at = p.optJSONObject("attributes") ?: continue
                val sym = at.optString("name").substringBefore(" /").trim().ifBlank { mint.take(4) }
                at.optString("base_token_price_usd").toDoubleOrNull()?.let { synchronized(book) { book.price(mint, sym, it) } }
                out += Triple(at.optString("address"), mint, sym)
            }
        }
        return out.distinctBy { it.second }.take(POOLS)
    }

    /** The live watcher saw [wallet] trade non-stop: keep it off the list from now on. */
    fun markBot(wallet: String) = synchronized(book) { book.bots += wallet; rev++ }

    fun top(days: Int, now: Long = System.currentTimeMillis()) = synchronized(book) { book.rank(days * 86_400_000L, now) }
    fun profile(wallet: String) = synchronized(book) { book.profile(wallet) }
    /** How many wallets and tokens Sniff has seen, and since when. */
    fun stats() = synchronized(book) { Triple(book.wallets.size, book.tokens.size, book.since) }
}

/**
 * The running book: what each wallet bought and sold of each token, and what Sniff last saw each token at.
 * Pure (no Android, no network), so the scoring is unit-tested.
 */
class TraderBook {
    class Pos(var buyUsd: Double = 0.0, var buyTok: Double = 0.0, var sellUsd: Double = 0.0, var sellTok: Double = 0.0,
              var firstAt: Long = 0, var lastAt: Long = 0, var buys: Int = 0, var sells: Int = 0) {
        val left get() = (buyTok - sellTok).coerceAtLeast(0.0)
        /** Profit on this token: what came back + what's left at [price] − what it cost. Null if we never saw a buy. */
        fun pnl(price: Double?): Double? {
            if (buyTok <= 0) return null
            val soldCost = buyUsd * (sellTok.coerceAtMost(buyTok) / buyTok)
            val leftCost = buyUsd - soldCost
            return (sellUsd - soldCost) + (if (left > 0 && price != null) left * price - leftCost else 0.0)
        }
    }
    class Rec(val time: Long, val mint: String, val buy: Boolean, val usd: Double, val sig: String)
    /** CoinGecko's numbers for one wallet on one token (`/tokens/{mint}/top_traders`): real, not sampled. */
    class CgPos(val realized: Double, val unrealized: Double, val buyUsd: Double, val sellUsd: Double,
                val buys: Int, val sells: Int, val balance: Double, val at: Long) {
        val pnl get() = realized + unrealized
    }
    /** A wallet's all-time Solana totals from CoinGecko (`/onchain/wallets/{w}/pnl`). */
    class WalletPnl(val realized: Double, val unrealized: Double, val tokens: Int, val at: Long)
    class W(val addr: String) {
        var firstSeen = 0L; var lastSeen = 0L; var trades = 0
        val pos = HashMap<String, Pos>()
        val cg = HashMap<String, CgPos>()
        val recent = ArrayDeque<Rec>()
    }
    class Tok(val symbol: String, var price: Double, var at: Long)

    class Trader(val wallet: String, val pnl: Double, val winRate: Double?, val tokens: Int, val trades: Int, val lastTrade: Long, val avgHoldSecs: Long?)
    class Position(val mint: String, val symbol: String, val value: Double?, val pnl: Double?, val lastTrade: Long)
    class Trade(val sig: String, val time: Long, val buy: Boolean, val mint: String, val symbol: String, val usd: Double)
    class Profile(val trader: Trader?, val holding: List<Position>, val trades: List<Trade>, val seenSince: Long, val allTime: WalletPnl? = null)

    val wallets = HashMap<String, W>()
    val tokens = HashMap<String, Tok>()
    val walletPnl = HashMap<String, WalletPnl>()
    /** Newest trade time already read per pool, so a round only adds what's new. */
    private val poolSeen = HashMap<String, Long>()
    var lastRound = 0L
    var since = 0L; private set

    fun price(mint: String, symbol: String, usd: Double, at: Long = System.currentTimeMillis()) {
        val t = tokens[mint]
        if (t == null) tokens[mint] = Tok(symbol, usd, at) else { t.price = usd; t.at = at }
    }

    fun add(wallet: String, mint: String, buy: Boolean, usd: Double, tok: Double, time: Long, sig: String) {
        if (usd <= 0 || tok <= 0) return
        if (since == 0L || time < since) since = time
        val w = wallets.getOrPut(wallet) { W(wallet).also { it.firstSeen = time } }
        w.firstSeen = minOf(w.firstSeen, time); w.lastSeen = maxOf(w.lastSeen, time); w.trades++
        val p = w.pos.getOrPut(mint) { Pos(firstAt = time) }
        if (buy) { p.buyUsd += usd; p.buyTok += tok; p.buys++ } else { p.sellUsd += usd; p.sellTok += tok; p.sells++ }
        p.firstAt = minOf(p.firstAt, time); p.lastAt = maxOf(p.lastAt, time)
        // Keep the 12 newest (trades can arrive out of order across pools).
        w.recent.add(Rec(time, mint, buy, usd, sig))
        if (w.recent.size > 12) w.recent.remove(w.recent.minBy { it.time })
    }

    /** One GeckoTerminal `/pools/{pool}/trades` reply. Skips trades already read and ones it flags as odd. */
    fun addGecko(o: JSONObject, pool: String, mint: String, symbol: String) {
        val a = o.optJSONArray("data") ?: return
        val seen = poolSeen[pool] ?: 0L
        var newest = seen
        for (i in 0 until a.length()) {
            val t = a.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            if (t.optBoolean("is_anomalous")) continue
            val time = runCatching { java.time.Instant.parse(t.optString("block_timestamp")).toEpochMilli() }.getOrNull() ?: continue
            if (time <= seen) continue
            newest = maxOf(newest, time)
            val buy = t.optString("kind") == "buy"
            val tokAddr = if (buy) t.optString("to_token_address") else t.optString("from_token_address")
            if (tokAddr != mint) continue
            val amount = (if (buy) t.optString("to_token_amount") else t.optString("from_token_amount")).toDoubleOrNull() ?: continue
            val usd = t.optString("volume_in_usd").toDoubleOrNull() ?: continue
            (if (buy) t.optString("price_to_in_usd") else t.optString("price_from_in_usd")).toDoubleOrNull()?.let { price(mint, symbol, it, time) }
            add(t.optString("tx_from_address"), mint, buy, usd, amount, time, t.optString("tx_hash"))
        }
        poolSeen[pool] = newest
        if (mint !in tokens) price(mint, symbol, 0.0)
    }

    /** One CoinGecko `/tokens/{mint}/top_traders` reply: each wallet's real profit on [mint]. */
    fun addCgTraders(o: JSONObject, mint: String, symbol: String, now: Long) {
        val a = o.optJSONObject("data")?.optJSONObject("attributes")?.optJSONArray("traders") ?: return
        if (mint !in tokens) price(mint, symbol, 0.0, now)
        fun n(t: JSONObject, k: String) = t.opt(k)?.toString()?.toDoubleOrNull() ?: 0.0
        for (i in 0 until a.length()) {
            val t = a.optJSONObject(i) ?: continue
            val addr = t.optString("address").takeIf { it.length in 32..44 } ?: continue
            val buyUsd = n(t, "total_buy_usd")
            if (buyUsd <= 0) continue
            if (since == 0L || now < since) since = now
            val w = wallets.getOrPut(addr) { W(addr).also { it.firstSeen = now } }
            w.lastSeen = maxOf(w.lastSeen, now)
            w.cg[mint] = CgPos(n(t, "realized_pnl_usd"), n(t, "unrealized_pnl_usd"), buyUsd, n(t, "total_sell_usd"),
                t.optInt("total_buy_count"), t.optInt("total_sell_count"), n(t, "token_balance"), now)
        }
    }

    /** One CoinGecko `/onchain/wallets/{w}/pnl` reply. */
    fun addWalletPnl(o: JSONObject, wallet: String, now: Long) {
        val a = o.optJSONObject("data")?.optJSONObject("attributes") ?: return
        fun n(k: String) = a.opt(k)?.toString()?.toDoubleOrNull() ?: 0.0
        walletPnl[wallet] = WalletPnl(n("total_realized_pnl_usd"), n("total_unrealized_pnl_usd"), a.optInt("total_tokens"), now)
    }

    /**
     * Not a person trading: more than ~2 trades a minute on average over a real stretch, or a sandwich pattern
     * (buys and sells the same token in the same minute, again and again).
     */
    /** Wallets the live watcher caught trading non-stop: always bots, whatever the sample says. */
    val bots = HashSet<String>()

    fun isBot(w: W): Boolean {
        if (w.addr in bots) return true
        // A person doesn't trade thousands of different tokens, or hundreds of times on one token.
        if ((walletPnl[w.addr]?.tokens ?: 0) > BOT_TOKENS) return true
        if (w.cg.values.any { it.buys + it.sells > 150 }) return true
        val mins = (w.lastSeen - w.firstSeen) / 60_000.0
        if (w.trades >= 40 && w.trades / mins.coerceAtLeast(5.0) > 2.0) return true
        val sandwiches = w.pos.values.count { it.buys > 0 && it.sells > 0 && it.lastAt - it.firstAt < 60_000 && it.buys + it.sells >= 4 }
        return sandwiches >= 2
    }

    /** Profit per token: CoinGecko's real number when we have it, else our own sampled estimate. */
    private fun score(w: W, from: Long): Trader? {
        val ps = w.pos.filter { it.value.lastAt >= from && it.value.buyTok > 0 }
        val cs = w.cg.filter { it.value.at >= from }
        val mints = ps.keys + cs.keys
        if (mints.size < 2) return null
        if (mints.sumOf { m -> cs[m]?.buyUsd ?: ps.getValue(m).buyUsd } < 50) return null
        if (isBot(w)) return null
        val pnls = mints.map { m -> cs[m]?.pnl ?: ps.getValue(m).pnl(tokens[m]?.price?.takeIf { it > 0 }) ?: 0.0 }
        val decided = pnls.filter { kotlin.math.abs(it) >= 1.0 }
        val holds = ps.values.filter { it.sells > 0 }.map { (it.lastAt - it.firstAt) / 1000 }
        val trades = mints.sumOf { m -> cs[m]?.let { it.buys + it.sells } ?: ps.getValue(m).let { it.buys + it.sells } }
        return Trader(w.addr, pnls.sum(), if (decided.isEmpty()) null else decided.count { it > 0 } * 100.0 / decided.size,
            mints.size, trades, w.lastSeen, if (holds.isEmpty()) null else holds.average().toLong())
    }

    /** Best wallets by profit on tokens they traded in the last [windowMs]. */
    fun rank(windowMs: Long, now: Long, limit: Int = 50): List<Trader> =
        wallets.values.mapNotNull { score(it, now - windowMs) }.filter { it.pnl > 0 }.sortedByDescending { it.pnl }.take(limit)

    fun profile(wallet: String): Profile {
        val w = wallets[wallet] ?: return Profile(null, emptyList(), emptyList(), since)
        val own = w.pos.filter { it.value.left > 0 && it.key !in w.cg }.map { (m, p) ->
            val t = tokens[m]; val px = t?.price?.takeIf { it > 0 }
            Position(m, t?.symbol ?: m.take(4), px?.let { p.left * it }, p.pnl(px), p.lastAt)
        }
        val fromCg = w.cg.filter { it.value.balance > 0 }.map { (m, c) ->
            val t = tokens[m]; val px = t?.price?.takeIf { it > 0 }
            Position(m, t?.symbol ?: m.take(4), px?.let { c.balance * it }, c.pnl, maxOf(c.at, w.pos[m]?.lastAt ?: 0))
        }
        val holding = (own + fromCg).sortedByDescending { it.value ?: 0.0 }
        val trades = w.recent.sortedByDescending { it.time }.map { Trade(it.sig, it.time, it.buy, it.mint, tokens[it.mint]?.symbol ?: it.mint.take(4), it.usd) }
        return Profile(score(w, 0), holding, trades, since, walletPnl[wallet])
    }

    /** Keep a week, and at most ~4,000 wallets (one-off small traders go first). */
    fun prune(now: Long) {
        val cut = now - 7 * 86_400_000L
        wallets.values.removeAll { it.lastSeen < cut }
        wallets.values.forEach { w -> w.pos.values.removeAll { it.lastAt < cut }; w.cg.values.removeAll { it.at < cut } }
        if (wallets.size > 4_000) {
            wallets.values.sortedWith(compareBy<W> { it.pos.size }.thenBy { it.pos.values.sumOf { p -> p.buyUsd } }.thenBy { it.lastSeen })
                .take(wallets.size - 4_000).map { it.addr }.forEach { wallets.remove(it) }
        }
        val used = wallets.values.flatMap { it.pos.keys + it.cg.keys }.toSet()
        tokens.keys.retainAll(used)
        walletPnl.keys.retainAll(wallets.keys)
        if (since < cut) since = cut
    }

    // ------------------------------------------------------------------ saving

    fun save(): JSONObject {
        val ws = JSONArray()
        wallets.values.forEach { w ->
            val ps = JSONObject()
            w.pos.forEach { (m, p) -> ps.put(m, JSONArray().put(p.buyUsd).put(p.buyTok).put(p.sellUsd).put(p.sellTok).put(p.firstAt).put(p.lastAt).put(p.buys).put(p.sells)) }
            val rs = JSONArray(); w.recent.forEach { r -> rs.put(JSONArray().put(r.time).put(r.mint).put(r.buy).put(r.usd).put(r.sig)) }
            val cs = JSONObject()
            w.cg.forEach { (m, c) -> cs.put(m, JSONArray().put(c.realized).put(c.unrealized).put(c.buyUsd).put(c.sellUsd).put(c.buys).put(c.sells).put(c.balance).put(c.at)) }
            ws.put(JSONObject().put("a", w.addr).put("f", w.firstSeen).put("l", w.lastSeen).put("n", w.trades).put("p", ps).put("r", rs).put("c", cs))
        }
        val ts = JSONObject(); tokens.forEach { (m, t) -> ts.put(m, JSONArray().put(t.symbol).put(t.price).put(t.at)) }
        val pools = JSONObject(); poolSeen.forEach { (k, v) -> pools.put(k, v) }
        val wp = JSONObject(); walletPnl.forEach { (k, v) -> wp.put(k, JSONArray().put(v.realized).put(v.unrealized).put(v.tokens).put(v.at)) }
        return JSONObject().put("v", 1).put("wp", wp).put("bots", JSONArray(bots.toList())).put("w", ws).put("t", ts).put("pools", pools).put("last", lastRound).put("since", since)
    }

    fun load(o: JSONObject) {
        val ws = o.optJSONArray("w") ?: JSONArray()
        for (i in 0 until ws.length()) {
            val j = ws.optJSONObject(i) ?: continue
            val w = W(j.optString("a")).apply { firstSeen = j.optLong("f"); lastSeen = j.optLong("l"); trades = j.optInt("n") }
            j.optJSONObject("p")?.let { ps -> ps.keys().forEach { m -> ps.optJSONArray(m)?.let { a ->
                w.pos[m] = Pos(a.optDouble(0), a.optDouble(1), a.optDouble(2), a.optDouble(3), a.optLong(4), a.optLong(5), a.optInt(6), a.optInt(7))
            } } }
            j.optJSONArray("r")?.let { rs -> for (k in 0 until rs.length()) rs.optJSONArray(k)?.let { r ->
                w.recent.addLast(Rec(r.optLong(0), r.optString(1), r.optBoolean(2), r.optDouble(3), r.optString(4)))
            } }
            j.optJSONObject("c")?.let { cs -> cs.keys().forEach { m -> cs.optJSONArray(m)?.let { a ->
                w.cg[m] = CgPos(a.optDouble(0), a.optDouble(1), a.optDouble(2), a.optDouble(3), a.optInt(4), a.optInt(5), a.optDouble(6), a.optLong(7))
            } } }
            wallets[w.addr] = w
        }
        o.optJSONObject("wp")?.let { wp -> wp.keys().forEach { k -> wp.optJSONArray(k)?.let { a ->
            walletPnl[k] = WalletPnl(a.optDouble(0), a.optDouble(1), a.optInt(2), a.optLong(3))
        } } }
        o.optJSONObject("t")?.let { ts -> ts.keys().forEach { m -> ts.optJSONArray(m)?.let { a -> tokens[m] = Tok(a.optString(0), a.optDouble(1), a.optLong(2)) } } }
        o.optJSONObject("pools")?.let { ps -> ps.keys().forEach { k -> poolSeen[k] = ps.optLong(k) } }
        lastRound = o.optLong("last"); since = o.optLong("since")
        o.optJSONArray("bots")?.let { a -> for (i in 0 until a.length()) bots += a.optString(i) }
    }

    companion object {
        /** More different tokens than this in a wallet's life (CoinGecko's count) = a bot, not a person. */
        const val BOT_TOKENS = 3_000

        /** SOL, wrapped SOL and the big stables: what people pay with, not what they're betting on. */
        val QUOTES = setOf(
            "So11111111111111111111111111111111111111111", SOL_MINT,
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
        )
    }
}
