package app.sniff.bot

import app.sniff.BuildConfig
import app.sniff.MainActivity
import app.sniff.R
import app.sniff.data.*
import app.sniff.ui.Fmt
import app.sniff.watch.Watch
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** One line in the bot's log. */
data class BotLog(val time: Long, val mint: String, val symbol: String, val text: String, val usd: Double?, val buy: Boolean)

/**
 * Bag Bot state and the loop's work (docs/17-bag-bot.md). Two modes:
 * - paper: pretend money, live prices, honest costs;
 * - real (S27): the bot wallet ([BotWallet]) trades by itself through [Live], with Sniff's 0.8% fee. No spending cap
 *   (NJ): it can use everything in the bot wallet except [Live.RESERVE_SOL].
 * Stored on the phone; nothing leaves it.
 */
object Bot {
    private lateinit var prefs: SharedPreferences
    /** Bumped on every change so Compose screens re-read. */
    var rev by mutableIntStateOf(0); private set
    const val CHANNEL_RUN = "sniff_bot_running"
    const val CHANNEL_TRADES = "sniff_bot_trades"

    /** Only builds for the owner's phone and the test lab get the bot. Never the store build. */
    val enabled get() = BuildConfig.BOT

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("sniff_bot", Context.MODE_PRIVATE)
        app.sniff.trade.FeeCheck.init(context.applicationContext)   // paper costs match what a real trade would pay
        BotWallet.init(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RUN, "Bot running", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shows while the bot is watching your bags"; setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_TRADES, "Bot trades", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Every buy and sell the bot makes"
        })
    }

    // ------------------------------------------------------------------ state

    val started get() = run { rev; prefs.getBoolean("started", false) }
    val running get() = run { rev; prefs.getBoolean("running", false) }
    val cash get() = run { rev; prefs.getFloat("cash", 0f).toDouble() }
    val deposited get() = run { rev; prefs.getFloat("deposited", 0f).toDouble() }
    val startedAt get() = run { rev; prefs.getLong("startedAt", 0L) }
    val lastTick get() = run { rev; prefs.getLong("lastTick", 0L) }
    val solUsd get() = run { rev; prefs.getFloat("solUsd", 150f).toDouble() }
    val ticks get() = run { rev; prefs.getInt("ticks", 0) }

    /** Real money from the bot wallet (else paper). Set when a run starts. */
    val real get() = run { rev; prefs.getBoolean("real", false) }
    /** Where a real run trades: mainnet on the personal build, the test fork on dev builds. */
    val net: Network get() = run { rev; Network.entries.getOrElse(prefs.getInt("net", Network.MAINNET.ordinal)) { Network.MAINNET } }

    val costs get() = Costs(feeBps = app.sniff.trade.feeBps(if (real) net else Network.MAINNET), solUsd = solUsd)
    private val reserveUsd get() = if (real) Live.RESERVE_SOL * solUsd else 0.0

    fun rules(): Rules {
        rev
        val o = runCatching { JSONObject(prefs.getString("rules", "{}")!!) }.getOrDefault(JSONObject())
        val d = Rules()
        val targets = o.optJSONArray("targets")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { SellTarget(it.getDouble("x"), it.getInt("pct")) } } ?: d.targets
        return Rules(
            budgetUsd = o.optDouble("budget", d.budgetUsd), bagUsd = o.optDouble("bag", d.bagUsd),
            maxBags = o.optInt("maxBags", d.maxBags), dailyBuys = o.optInt("daily", d.dailyBuys),
            autoBuy = o.optBoolean("autoBuy", d.autoBuy), curve = o.optBoolean("curve", d.curve),
            minMc = o.optDouble("minMc", d.minMc), maxMc = o.optDouble("maxMc", d.maxMc),
            minAgeMin = o.optInt("minAge", d.minAgeMin), maxAgeHours = o.optInt("maxAge", d.maxAgeHours),
            maxPump1hPct = o.optDouble("maxPump", d.maxPump1hPct), maxTopHoldersPct = o.optDouble("maxTop", d.maxTopHoldersPct),
            targets = targets, stopLossPct = o.optInt("stop", d.stopLossPct), trailPct = o.optInt("trail", d.trailPct),
            timeStopHours = o.optInt("timeStop", d.timeStopHours), degen = o.optBoolean("degen", d.degen),
        )
    }

    fun saveRules(r: Rules) {
        val t = JSONArray(); r.targets.forEach { t.put(JSONObject().put("x", it.x).put("pct", it.sellPct)) }
        val o = JSONObject().put("budget", r.budgetUsd).put("bag", r.bagUsd).put("maxBags", r.maxBags).put("daily", r.dailyBuys)
            .put("autoBuy", r.autoBuy).put("curve", r.curve).put("minMc", r.minMc).put("maxMc", r.maxMc)
            .put("minAge", r.minAgeMin).put("maxAge", r.maxAgeHours).put("maxPump", r.maxPump1hPct).put("maxTop", r.maxTopHoldersPct)
            .put("targets", t).put("stop", r.stopLossPct).put("trail", r.trailPct).put("timeStop", r.timeStopHours).put("degen", r.degen)
        prefs.edit().putString("rules", o.toString()).apply(); rev++
    }

    fun bags(): List<Bag> {
        rev
        val a = runCatching { JSONArray(prefs.getString("bags", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            fun dn(k: String) = if (it.has(k) && !it.isNull(k)) it.getDouble(k) else null
            Bag(
                it.getString("id"), it.getString("mint"), it.optString("symbol"), it.optString("name"), it.optString("icon").ifBlank { null },
                it.optBoolean("curve"), it.getDouble("entry"), dn("entryMc"), dn("entryLiq"), it.getDouble("cost"), it.getDouble("rent"),
                it.getDouble("qty0"), it.getDouble("qty"), it.getDouble("peak"), it.getDouble("last"), dn("lastMc"), it.getInt("hits"),
                it.getDouble("proceeds"), it.getLong("bought"), if (it.has("closed")) it.getLong("closed") else null,
                it.optString("reason").ifBlank { null }, it.optInt("missing"),
            )
        }
    }

    private fun saveBags(list: List<Bag>) {
        val a = JSONArray()
        list.forEach { b ->
            a.put(JSONObject().put("id", b.id).put("mint", b.mint).put("symbol", b.symbol).put("name", b.name).put("icon", b.icon ?: "")
                .put("curve", b.onCurve).put("entry", b.entryPrice).put("entryMc", b.entryMc ?: JSONObject.NULL).put("entryLiq", b.entryLiq ?: JSONObject.NULL)
                .put("cost", b.costUsd).put("rent", b.rentUsd).put("qty0", b.qty0).put("qty", b.qty).put("peak", b.peak).put("last", b.last)
                .put("lastMc", b.lastMc ?: JSONObject.NULL).put("hits", b.hits).put("proceeds", b.proceedsUsd).put("bought", b.boughtAt)
                .put("reason", b.reason ?: "").put("missing", b.missing).apply { b.closedAt?.let { put("closed", it) } })
        }
        prefs.edit().putString("bags", a.toString()).apply()
    }

    fun log(): List<BotLog> {
        rev
        val a = runCatching { JSONArray(prefs.getString("log", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            BotLog(it.getLong("t"), it.optString("mint"), it.optString("sym"), it.optString("text"), if (it.has("usd")) it.getDouble("usd") else null, it.optBoolean("buy"))
        }
    }

    private fun addLog(new: List<BotLog>) {
        if (new.isEmpty()) return
        val a = JSONArray()
        (new.reversed() + log()).take(200).forEach { l ->
            a.put(JSONObject().put("t", l.time).put("mint", l.mint).put("sym", l.symbol).put("text", l.text).put("buy", l.buy).apply { l.usd?.let { put("usd", it) } })
        }
        prefs.edit().putString("log", a.toString()).apply()
    }

    /** The chat (Telegram-style view of the bot). */
    fun chat(): List<ChatMsg> { rev; return Chat.messages(prefs) }
    fun post(m: ChatMsg) { Chat.add(prefs, listOf(m)); rev++ }

    /** Cash + what open bags would sell for now (after costs) + their account rent. */
    fun worth(): Double {
        val c = costs
        return cash + bags().filter { it.open }.sumOf { b -> b.qty * b.last * (1 - c.feeBps / 10_000.0 - c.slip(b.onCurve)) + b.rentUsd }
    }

    // ------------------------------------------------------------------ controls

    /**
     * Start a fresh run with [r]. Paper: pretend money = the budget. Real: the money is whatever is in the bot
     * wallet; the first pass reads its balance (and later passes spot deposits you send to it).
     */
    fun start(context: Context, r: Rules, realMoney: Boolean = false, network: Network = Network.MAINNET) {
        require(!realMoney || BotWallet.exists) { "No bot wallet" }
        saveRules(r)
        val startCash = if (realMoney) 0f else r.budgetUsd.toFloat()
        prefs.edit().putBoolean("started", true).putBoolean("running", true)
            .putBoolean("real", realMoney).putInt("net", network.ordinal).putFloat("expSol", -1f)
            .putFloat("cash", startCash).putFloat("deposited", startCash)
            .putLong("startedAt", System.currentTimeMillis()).putString("bags", "[]").putString("log", "[]").putString("chat", "[]").putInt("ticks", 0).apply()
        rev++
        post(Chat.help(r, realMoney))
        BotService.start(context)
    }

    fun pause(context: Context) { prefs.edit().putBoolean("running", false).apply(); rev++; BotService.stop(context) }
    fun resume(context: Context) { prefs.edit().putBoolean("running", true).apply(); rev++; BotService.start(context) }

    /** Real runs can only start over with no open bags (they're real tokens in the bot wallet). */
    val canReset get() = !real || bags().none { it.open }

    /** Wipe the run: bags, log, chat. Never the bot wallet itself (that's [BotWallet], kept apart). */
    fun reset(context: Context) {
        if (!canReset) return
        BotService.stop(context)
        prefs.edit().clear().apply(); rev++
    }

    /** Add more pretend money to the budget (paper only; real money is sent to the bot wallet). */
    fun addFunds(usd: Double) {
        if (real) return
        prefs.edit().putFloat("cash", (cash + usd).toFloat()).putFloat("deposited", (deposited + usd).toFloat()).apply(); rev++
    }

    /** Sell one bag now ("Sell now" on its row). */
    suspend fun sellNow(context: Context, id: String) = sellPart(context, id, 100)

    /** Sell [pct]% of the first bag size (100 = all that's left), at the live price. */
    suspend fun sellPart(context: Context, id: String, pct: Int) {
        lock.withLock {
            val b = bags().firstOrNull { it.id == id && it.open } ?: return
            val price = runCatching { Jupiter.prices(listOf(b.mint))[b.mint] }.getOrNull() ?: b.last
            apply(context, listOf(b.copy(last = price) to listOf(Sell(pct, pct >= 100, "Sold by you"))), byHand = true)
        }
    }

    /** Sell every open bag now ("Sell all" on the Bot tab). */
    suspend fun sellAll(context: Context) = lock.withLock {
        val open = bags().filter { it.open }
        if (open.isEmpty()) return@withLock
        val prices = runCatching { Jupiter.prices(open.map { it.mint }) }.getOrDefault(emptyMap())
        apply(context, open.map { b -> b.copy(last = prices[b.mint] ?: b.last) to listOf(Sell(100, true, "Sold by you")) }, byHand = true)
    }

    /** Buy a bag of a token by hand ("Bot +$1" on a token page, Buy buttons in the chat). Returns an error or null. */
    suspend fun addBag(context: Context, t: Token, usd: Double = rules().bagUsd): String? = lock.withLock {
        if (t.price == null) return@withLock "No price right now."
        val c = costs
        if (bags().any { it.mint == t.mint && it.open }) return@withLock "The bot already holds ${t.symbol}."
        if (real) {
            refreshSol(); syncWallet(context)
            if (cash - reserveUsd < usd + c.rentUsd + c.networkUsd) return@withLock "Not enough SOL in the bot wallet (${Fmt.usd(cash)}). Add money first."
            return@withLock try { liveBuy(context, t, usd, "by hand"); null } catch (e: Live.Fail) { e.message ?: "The buy didn't go through." }
        }
        if (cash < usd + c.rentUsd + c.networkUsd) return@withLock "Not enough left in the bot's budget (${Fmt.usd(cash)} cash)."
        val now = System.currentTimeMillis()
        val (bag, spend) = Paper.buy(t, usd, c, now)
        saveBags(bags() + bag)
        prefs.edit().putFloat("cash", (cash - spend).toFloat()).apply()
        addLog(listOf(BotLog(now, t.mint, t.symbol, "Bought ${Fmt.usd(usd)} by hand at MC ${Fmt.compactUsd(t.mcap)}", usd, true)))
        rev++
        null
    }

    // ------------------------------------------------------------------ real money (S27)

    /**
     * Read the bot wallet's SOL. Anything that changed since our own last trade is money you sent in (or took out):
     * it counts toward "deposited" so P&L stays honest, and the chat says so.
     */
    private suspend fun syncWallet(context: Context) {
        val addr = BotWallet.address ?: return
        val bal = runCatching { app.sniff.data.Rpc(net).solBalance(addr) }.getOrNull() ?: return
        val px = solUsd
        val exp = prefs.getFloat("expSol", -1f).toDouble()
        val e = prefs.edit()
        if (exp < 0) e.putFloat("deposited", (bal * px).toFloat())
        else if (kotlin.math.abs(bal - exp) >= 0.001) {
            val d = bal - exp
            e.putFloat("deposited", (deposited + d * px).toFloat())
            Chat.add(prefs, listOf(Chat.msg(null, if (d > 0) "Got ${fmtSol(d)} SOL (${Fmt.usd(d * px)}). I'll use it by your rules." else "${fmtSol(-d)} SOL left the bot wallet.")))
        }
        e.putFloat("expSol", bal.toFloat()).putFloat("cash", (bal * px).toFloat()).apply()
        rev++
    }

    /** After our own trade: the new balance is expected, not a deposit. */
    private suspend fun settle() {
        val addr = BotWallet.address ?: return
        val bal = runCatching { app.sniff.data.Rpc(net).solBalance(addr) }.getOrNull() ?: return
        prefs.edit().putFloat("expSol", bal.toFloat()).putFloat("cash", (bal * solUsd).toFloat()).apply()
    }

    /** Called after you withdraw from the screen: the SOL that left isn't a loss. */
    suspend fun afterWithdraw(sol: Double) = lock.withLock {
        prefs.edit().putFloat("deposited", (deposited - sol * solUsd).toFloat()).apply()
        settle(); rev++
    }

    private fun fmtSol(v: Double) = String.format(java.util.Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')

    /** Mints whose buy just failed: not retried for 30 min, so a broken token doesn't eat fees every minute. */
    private val skip = HashMap<String, Long>()
    private val failNoted = HashMap<String, Long>()

    private suspend fun liveBuy(context: Context, t: Token, usd: Double, how: String?): Bag {
        val f = try { buySwap(context, t, usd) } catch (e: Live.Fail) { settle(); throw e }
        settle()
        return recordBuy(t, f, how)
    }

    /** The network half of a buy: no saving, so several can run at once. */
    private suspend fun buySwap(context: Context, t: Token, usd: Double): Live.Fill {
        val lamports = java.math.BigInteger.valueOf(Math.round(usd / solUsd * 1e9))
        val f = try { Live.swap(context, net, t.mint, buy = true, amountRaw = lamports, onCurve = t.onCurve) }
            catch (e: Live.Fail) { synchronized(skip) { skip[t.mint] = System.currentTimeMillis() }; throw e }
        if (f.token <= 0) throw Live.Fail("The buy landed but no tokens arrived.")
        return f
    }

    /** The saving half of a buy (one at a time). */
    private fun recordBuy(t: Token, f: Live.Fill, how: String?): Bag {
        val px = solUsd
        val now = System.currentTimeMillis()
        val spent = (-f.sol).coerceAtLeast(0.0)
        val rentSol = if (f.newAccount) Live.RENT_SOL else 0.0
        val bag = Bag(
            id = "${t.mint}:$now", mint = t.mint, symbol = t.symbol, name = t.name, icon = t.icon, onCurve = t.onCurve,
            entryPrice = t.price ?: (spent * px / f.token), entryMc = t.mcap, entryLiq = t.liquidity,
            costUsd = ((spent - rentSol) * px).coerceAtLeast(0.0), rentUsd = rentSol * px,
            qty0 = f.token, qty = f.token, peak = t.price ?: 0.0, last = t.price ?: 0.0, lastMc = t.mcap,
            hits = 0, proceedsUsd = 0.0, boughtAt = now,
        )
        saveBags(bags() + bag)
        addLog(listOf(BotLog(now, t.mint, t.symbol, "Bought ${Fmt.usd(spent * px)}" + (how?.let { " $it" } ?: "") + " at MC ${Fmt.compactUsd(t.mcap)}" + if (t.onCurve) " (on curve)" else "", spent * px, true)))
        rev++
        return bag
    }

    /** One real sell. Returns the new bag and the USD that came back. */
    private suspend fun liveSell(context: Context, b: Bag, s: Sell): Pair<Bag, Double> {
        val owner = BotWallet.address ?: throw Live.Fail("No bot wallet")
        val now = System.currentTimeMillis()
        val have = app.sniff.data.Rpc(net).tokenBalanceRaw(owner, b.mint)
        if (have.signum() == 0) {
            // Moved out of the bot wallet by hand: nothing to sell, close the bag.
            return b.copy(qty = 0.0, closedAt = now, reason = "Tokens left the bot wallet") to 0.0
        }
        val want = if (s.all) b.qty else minOf(b.qty, b.qty0 * s.pctOfOriginal / 100.0)
        val all = s.all || want >= b.qty * 0.999
        val raw = if (all) have else java.math.BigDecimal(have).multiply(java.math.BigDecimal(want / b.qty)).toBigInteger().max(java.math.BigInteger.ONE)
        val f = Live.swap(context, net, b.mint, buy = false, amountRaw = raw, onCurve = b.onCurve, sizeSol = b.last * want / solUsd)
        val px = solUsd
        val got = f.sol.coerceAtLeast(0.0)
        if (all) runCatching { Live.closeEmpty(context, net, b.mint) }
        settle()
        val sold = (-f.token).coerceAtLeast(0.0)
        val left = if (all) 0.0 else (b.qty - sold).coerceAtLeast(0.0)
        val closes = left == 0.0
        return b.copy(
            qty = left, proceedsUsd = b.proceedsUsd + got * px,
            hits = if (s.targetIndex != null) s.targetIndex + 1 else b.hits,
            closedAt = if (closes) now else null, reason = if (closes) s.reason else b.reason,
        ) to got * px
    }

    // ------------------------------------------------------------------ the loop

    /** The service and the backup worker can both call tick: one at a time, so nothing sells twice. */
    private val lock = kotlinx.coroutines.sync.Mutex()
    private var lastScan = 0L
    private var lastSol = 0L

    /**
     * One pass: refresh open bags and sell what the rules say, then (about every 30 s) look for new bags.
     * Jupiter allows ~1 call every 2 s without a key, so a pass uses 1–3 calls.
     */
    suspend fun tick(context: Context) = lock.withLock { tickLocked(context) }

    private suspend fun tickLocked(context: Context) {
        if (!::prefs.isInitialized) init(context)
        if (!running) return
        val now = System.currentTimeMillis()
        refreshSol(now)
        val r = rules()
        if (real) syncWallet(context)

        // 1. Open bags: fresh token data in one call (price, liquidity, flags).
        val open = bags().filter { it.open }
        if (open.isNotEmpty()) {
            val fresh = runCatching { Jupiter.search(open.joinToString(",") { it.mint }) }.getOrNull()?.associateBy { it.mint }
            if (fresh != null) {
                Cache.remember(fresh.values.toList())
                val work = open.map { b ->
                    val t = fresh[b.mint]; val p = t?.price
                    if (p == null) {
                        // Gone from every list for ~30 min (180 passes): count it as dead.
                        val nb = b.copy(missing = b.missing + 1)
                        nb to if (nb.missing >= 180) listOf(Sell(100, true, "Token gone: no price")) else emptyList()
                    } else {
                        val nb = b.copy(last = p, lastMc = t.mcap ?: b.lastMc, peak = maxOf(b.peak, p), missing = 0)
                        nb to Engine.decide(nb, p, t, r, now)
                    }
                }
                apply(context, work)
            }
        }

        // 2. New bags, about every 30 s.
        if (r.autoBuy && now - lastScan > 30_000) {
            lastScan = now
            val pool = buildList {
                addAll(watchLaunches(r, now))
                addAll(runCatching { Jupiter.organic() }.getOrDefault(emptyList()))
            }
            Cache.remember(pool)
            val c = costs
            val skipped = synchronized(skip) { skip.entries.removeIf { now - it.value > 30 * 60_000L }; skip.keys.toSet() }
            val picks = Engine.pick(pool.filter { it.mint !in skipped }, r, bags(), cash - reserveUsd - c.networkUsd, c.rentUsd, now)
            if (picks.isNotEmpty() && real) {
                // All picks at once: each buy waits ~1–15 s to land, so one after another was slow. Only as many as
                // the wallet can pay for, and the swaps run together; saving happens after, one at a time.
                val fit = ((cash - reserveUsd) / (r.bagUsd + c.rentUsd + c.networkUsd)).toInt().coerceAtLeast(0)
                val go = picks.take(fit)
                val fills = kotlinx.coroutines.coroutineScope {
                    go.map { t -> async { t to runCatching { buySwap(context, t, r.bagUsd) } } }.awaitAll()
                }
                settle()
                val new = mutableListOf<Bag>()
                for ((t, res) in fills) res.fold({ new += recordBuy(t, it, null) }, { e ->
                    android.util.Log.w("Sniff", "bot buy ${t.symbol} failed: ${e.message}")
                })
                new.forEach { b -> post(boughtMsg(b, r)) }
                if (new.isNotEmpty()) notify(context, "Bot bought ${new.joinToString { it.symbol }}", new.joinToString("\n") { "${it.symbol}: ${Fmt.usd(it.costUsd)} at MC ${Fmt.compactUsd(it.entryMc)}" }, new.first().mint)
            } else if (picks.isNotEmpty()) {
                var cashNow = cash
                val logs = mutableListOf<BotLog>()
                val new = picks.mapNotNull { t ->
                    val (bag, spend) = Paper.buy(t, r.bagUsd, c, now)
                    if (spend > cashNow) return@mapNotNull null
                    cashNow -= spend
                    logs += BotLog(now, t.mint, t.symbol, "Bought ${Fmt.usd(r.bagUsd)} at MC ${Fmt.compactUsd(t.mcap)}" + if (t.onCurve) " (on curve)" else "", r.bagUsd, true)
                    bag
                }
                saveBags(bags() + new)
                prefs.edit().putFloat("cash", cashNow.toFloat()).apply()
                addLog(logs)
                new.forEach { b -> post(boughtMsg(b, r)) }
                if (new.isNotEmpty()) notify(context, "Bot bought ${new.joinToString { it.symbol }}", logs.joinToString("\n") { "${it.symbol}: ${it.text}" }, new.first().mint)
            }
        }
        prefs.edit().putLong("lastTick", now).putInt("ticks", ticks + 1).apply()
        rev++
    }

    /**
     * Jupiter's lists show tokens either brand new (under ~2 min, ~$2K market cap) or hours old, never the
     * "a few minutes old and climbing" ones the bot wants. So the bot remembers every launch it sees and
     * looks them all up again each minute (100 per call). Dead ones are dropped after 20 minutes.
     */
    private suspend fun watchLaunches(r: Rules, now: Long): List<Token> {
        val seen = runCatching { JSONObject(prefs.getString("launches", "{}")!!) }.getOrDefault(JSONObject())
        runCatching { Jupiter.feed(Feed.NEW) }.getOrNull()?.forEach { if (!seen.has(it.mint)) seen.put(it.mint, now) }
        val maxAge = r.maxAgeHours * 3_600_000L
        val mints = seen.keys().asSequence().toList().filter { now - seen.getLong(it) < maxAge }
            .sortedByDescending { seen.getLong(it) }.take(100)
        val fresh = if (mints.isEmpty()) emptyList() else runCatching { Jupiter.search(mints.joinToString(",")) }.getOrDefault(emptyList())
        val byMint = fresh.associateBy { it.mint }
        // Keep: still young, and either recent (<20 min since we saw it) or worth something ($3K+).
        val keep = JSONObject()
        mints.forEach { m ->
            val t = byMint[m]; val firstSeen = seen.getLong(m)
            if (now - firstSeen < 20 * 60_000L || (t?.mcap ?: 0.0) >= 3_000) keep.put(m, firstSeen)
        }
        prefs.edit().putString("launches", keep.toString()).putInt("watching", keep.length()).apply()
        return fresh
    }

    private fun boughtMsg(b: Bag, r: Rules) = Chat.msg("Auto-bought ${b.symbol}", "${Fmt.usd(if (real) b.costUsd else r.bagUsd)} at MC ${Fmt.compactUsd(b.entryMc)}" + (if (b.onCurve) " (on curve)" else "") +
        ".\nNext: sell ${r.targets.firstOrNull()?.let { "${it.sellPct}% at ${Engine.fmtX(it.x)} (MC ${Fmt.compactUsd((b.entryMc ?: 0.0) * it.x)})" } ?: "by your rules"}.\n\n${b.mint}",
        Chat.sellButtons(b) + ChatButton("Open", "open:${b.mint}"))

    private suspend fun refreshSol(now: Long = System.currentTimeMillis()) {
        if (now - lastSol <= 5 * 60_000) return
        runCatching { Jupiter.prices(listOf(SOL_MINT))[SOL_MINT] }.getOrNull()?.let { prefs.edit().putFloat("solUsd", it.toFloat()).apply(); lastSol = now }
    }

    /** How many fresh launches the bot is keeping an eye on. */
    val watching get() = run { rev; prefs.getInt("watching", 0) }

    /** Apply sells (pretend or real) and store updated bags. */
    private suspend fun apply(context: Context, work: List<Pair<Bag, List<Sell>>>, byHand: Boolean = false) {
        val now = System.currentTimeMillis()
        val c = costs
        var cashNow = cash
        val logs = mutableListOf<BotLog>()
        val updated = work.associate { (bag, sells) ->
            var b = bag
            sells.forEach { s ->
                if (!b.open) return@forEach
                val (nb, back) = if (!real) Paper.sell(b, s, b.last, c, now) else try { liveSell(context, b, s) } catch (e: Live.Fail) {
                    // Keep the bag and try again next pass. Say so at most every 10 min per bag (always when you asked).
                    android.util.Log.w("Sniff", "bot sell ${b.symbol} failed: ${e.message}")
                    if (s.reason.startsWith("Token gone")) { b = b.copy(qty = 0.0, closedAt = now, reason = "Token dead: no one will buy it"); return@forEach }
                    if (byHand || now - (failNoted[b.id] ?: 0L) > 10 * 60_000L) {
                        failNoted[b.id] = now
                        post(Chat.msg("Couldn't sell ${b.symbol}", "${s.reason}: ${e.message} I'll keep trying.", Chat.sellButtons(b)))
                    }
                    return@forEach
                }
                cashNow += back
                val pct = if (s.all) "the rest" else "${s.pctOfOriginal}%"
                logs += BotLog(now, b.mint, b.symbol, "${s.reason}: sold $pct at ${if (b.multiple >= 1) Engine.fmtX(Math.round(b.multiple * 10) / 10.0) else Fmt.pct((b.multiple - 1) * 100)} (MC ${Fmt.compactUsd(b.lastMc)})", nb.proceedsUsd - b.proceedsUsd, false)
                b = nb
            }
            b.id to b
        }
        saveBags(bags().map { updated[it.id] ?: it })
        if (!real) prefs.edit().putFloat("cash", cashNow.toFloat()).apply()
        addLog(logs)
        logs.forEach { l ->
            notify(context, "Bot sold ${l.symbol}", l.text + " · got ${Fmt.usd(l.usd)}", l.mint)
            val b = updated.values.firstOrNull { it.mint == l.mint }
            post(Chat.msg("Sold ${l.symbol}", l.text + "\nGot ${Fmt.usd(l.usd)}." + (b?.let { if (it.open) " Still holding ${Math.round(it.qty / it.qty0 * 100)}%." else " Closed: ${Chat.pnl(it.pnlUsd())} on this bag." } ?: ""),
                b?.takeIf { it.open }?.let { Chat.sellButtons(it) }.orEmpty()))
        }
        rev++
    }

    fun solPrice() = if (::prefs.isInitialized) solUsd else 150.0

    // ------------------------------------------------------------------ followed wallets (S28)

    /** A followed wallet traded: tell you in the chat (and a notification), and copy it if you turned that on. */
    suspend fun onMove(context: Context, m: Move) {
        if (!::prefs.isInitialized) init(context)
        val f = Follow.get(m.wallet) ?: return
        // Builds without the bot (store): just the notification, it opens the token page.
        if (!enabled) {
            val sym = runCatching { Jupiter.search(m.mint).firstOrNull { it.mint == m.mint } }.getOrNull()?.also { Cache.remember(listOf(it)) }?.symbol ?: nameOf(m.mint)
            notify(context, "🔔 ${Fmt.shortAddress(f.wallet)} ${if (m.buy) "bought" else "sold"} $sym", Fmt.usd(m.quoteUsd), m.mint, buy = m.buy); return
        }
        val t = runCatching { Jupiter.search(m.mint).firstOrNull { it.mint == m.mint } }.getOrNull()
        if (t != null) Cache.remember(listOf(t))
        val sym = t?.symbol ?: nameOf(m.mint)
        val mark = "🔔"
        val r = rules()
        val held = bags().firstOrNull { it.open && it.mint == m.mint }
        val mc = t?.mcap?.let { " at MC ${Fmt.compactUsd(it)}" } ?: ""
        if (m.buy) {
            val head = "${Fmt.shortAddress(f.wallet)} bought $sym"
            val copied = if (f.copy && real && running && t != null && held == null) copy(context, f, t, r) else null
            val note = when (copied) { null -> ""; "ok" -> "\nCopied: the bot bought ${Fmt.usd(r.bagUsd)}."; else -> "\nDidn't copy: $copied." }
            val buttons = if (held != null || copied == "ok") emptyList()
                else listOf(0.5, 1.0, 5.0).map { ChatButton("Buy ${Fmt.usd(it).removeSuffix(".00")}", "buy:${m.mint}:$it") } + ChatButton("Open", "open:${m.mint}")
            post(Chat.msg("$mark $head", "${Fmt.usd(m.quoteUsd)}$mc$note", buttons))
            notify(context, "$mark $head", Fmt.usd(m.quoteUsd) + mc + if (copied == "ok") " · copied ${Fmt.usd(r.bagUsd)}" else "", m.mint,
                buy = held == null && copied != "ok")
        } else {
            val head = "${Fmt.shortAddress(f.wallet)} sold $sym"
            // The bot copied this buy from them: follow them out.
            if (held != null && f.copy && Follow.copiedFrom(held.id) == m.wallet && real && running) {
                sellNow(context, held.id)
                val after = bags().firstOrNull { it.id == held.id }
                post(Chat.msg("$mark $head", "${Fmt.usd(m.quoteUsd)}$mc\n" + if (after?.open == false) "The bot sold its ${held.symbol} too." else "The bot tried to sell its ${held.symbol} too but it didn't go through.",
                    after?.takeIf { it.open }?.let { Chat.sellButtons(it) }.orEmpty()))
            } else post(Chat.msg("$mark $head", "${Fmt.usd(m.quoteUsd)}$mc" + if (held != null) "\nThe bot holds ${held.symbol}." else "", held?.let { Chat.sellButtons(it) }.orEmpty()))
            notify(context, "$mark $head", Fmt.usd(m.quoteUsd) + mc, m.mint)
        }
    }

    /** Demo/screenshot builds only: the ping you'd get when the first followed trader buys [mint]. */
    suspend fun demoPing(context: Context, mint: String) {
        if (!app.sniff.BuildConfig.SHOTS) return
        if (!::prefs.isInitialized) init(context)
        val f = Follow.list().firstOrNull() ?: return
        val t = runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }.getOrNull()
        val sym = t?.symbol ?: nameOf(mint)
        val mc = t?.mcap?.let { " at MC ${Fmt.compactUsd(it)}" } ?: ""
        notify(context, "\uD83D\uDD14 ${Fmt.shortAddress(f.wallet)} bought $sym", Fmt.usd(412.0) + mc, mint, buy = true, demo = true)
    }

    /** A ticker for a token too new for Jupiter's search: the node's asset index, else the short address. */
    private suspend fun nameOf(mint: String): String =
        app.sniff.data.Rpc(app.sniff.data.Network.MAINNET).assetSymbol(mint)?.take(12) ?: Fmt.shortAddress(mint)

    /** One copy buy. Returns "ok", or why it didn't buy. */
    private suspend fun copy(context: Context, f: Followed, t: Token, r: Rules): String = lock.withLock {
        val now = System.currentTimeMillis()
        if (bags().any { it.open && it.mint == t.mint }) return@withLock "the bot already holds it"
        if (bags().count { it.open } >= r.maxBags) return@withLock "the bot is at its max of ${r.maxBags} tokens"
        if (t.onCurve && !r.curve) return@withLock "it's still on the launch curve (off in your rules)"
        if (!Engine.safe(t, r, now)) return@withLock "it failed the safety checks"
        val c = costs
        if (cash - reserveUsd < r.bagUsd + c.rentUsd + c.networkUsd) return@withLock "not enough SOL in the bot wallet"
        try {
            val b = liveBuy(context, t, r.bagUsd, "copying ${Fmt.shortAddress(f.wallet)}")
            Follow.markCopied(b.id, f.wallet); "ok"
        } catch (e: Live.Fail) { (e.message ?: "the buy failed").trimEnd('.').replaceFirstChar { it.lowercase() } }
    }

    private fun notify(context: Context, title: String, body: String, mint: String, buy: Boolean = false, demo: Boolean = false) {
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(Watch.EXTRA_MINT, mint); putExtra(Watch.EXTRA_ACTION, "open")
        }
        val id = (title + body).hashCode()
        val pi = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL_TRADES)
            .setSmallIcon(R.drawable.ic_nose).setColor(0xFFFF873C.toInt())
            .setContentTitle(if (real || demo) title else "$title (paper)").setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi).setAutoCancel(true)
            .let { if (buy) Watch.addBuyButtons(it, context, id, mint) else it }.build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }
}
