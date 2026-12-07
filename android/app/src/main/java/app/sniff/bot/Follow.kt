package app.sniff.bot

import android.content.Context
import android.content.SharedPreferences
import app.sniff.data.TraderBook
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** A wallet you follow (S28): alerts when it trades, and with [copy] the bot buys with it. */
data class Followed(val wallet: String, val name: String, val tag: String, val copy: Boolean, val addedAt: Long)

/** What a followed wallet just did in one transaction. [quoteUsd] is what it paid (buy) or got (sell), in USD. */
data class Move(val wallet: String, val sig: String, val mint: String, val buy: Boolean, val tokenDelta: Double, val quoteUsd: Double)

object Follow {
    /** Tags you can give a wallet. Your own words, not anyone else's labels. */
    val TAGS = listOf("🧠 Smart", "🐋 Whale", "⚡ Sniper", "📣 Influencer", "👀 Watching")

    private lateinit var prefs: SharedPreferences
    var rev by mutableIntStateOf(0); private set

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences("sniff_follow", Context.MODE_PRIVATE)
    }

    fun list(): List<Followed> {
        rev
        if (!::prefs.isInitialized) return emptyList()
        val a = runCatching { JSONArray(prefs.getString("list", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Followed(o.optString("w"), o.optString("n"), o.optString("t", TAGS.last()), o.optBoolean("c"), o.optLong("at"))
        }
    }

    fun get(wallet: String) = list().firstOrNull { it.wallet == wallet }

    fun save(f: Followed) = write(list().filter { it.wallet != f.wallet } + f)
    fun remove(wallet: String) = write(list().filter { it.wallet != wallet })

    private fun write(l: List<Followed>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("w", it.wallet).put("n", it.name).put("t", it.tag).put("c", it.copy).put("at", it.addedAt)) }
        prefs.edit().putString("list", a.toString()).apply(); rev++
    }

    /** Which followed wallet a bot bag was copied from (bag id → wallet), so the bot can sell when they sell. */
    fun copiedFrom(bagId: String): String? = if (::prefs.isInitialized) prefs.getString("copy:$bagId", null) else null
    fun markCopied(bagId: String, wallet: String) { prefs.edit().putString("copy:$bagId", wallet).apply() }

    /** Followed wallets paused because they trade non-stop (bots): no alerts, no copies. */
    fun busy(): Set<String> = run { rev; if (::prefs.isInitialized) prefs.getStringSet("busy", emptySet())!! else emptySet() }
    fun markBusy(wallet: String) { prefs.edit().putStringSet("busy", busy() + wallet).apply(); rev++ }

    // ------------------------------------------------------------------ reading a transaction

    /**
     * [wallet] signed [tx] but the tokens moved in other people's accounts: it relays or routes swaps for others
     * (a service or arb bot), not a person trading their own bag. Pure, unit-tested.
     */
    fun isRelay(tx: JSONObject, wallet: String): Boolean {
        val meta = tx.optJSONObject("meta") ?: return false
        val keys = tx.optJSONObject("transaction")?.optJSONObject("message")?.optJSONArray("accountKeys") ?: return false
        val first = keys.opt(0).let { if (it is JSONObject) it.optString("pubkey") else it?.toString() }
        if (first != wallet) return false
        val amounts = HashMap<Pair<String, String>, Double>()
        fun read(arr: JSONArray?, sign: Int) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val ui = b.optJSONObject("uiTokenAmount") ?: continue
                val v = ui.optString("uiAmountString").toDoubleOrNull() ?: 0.0
                val k = b.optString("owner") to b.optString("mint")
                amounts[k] = (amounts[k] ?: 0.0) + sign * v
            }
        }
        read(meta.optJSONArray("preTokenBalances"), -1); read(meta.optJSONArray("postTokenBalances"), +1)
        val moved = amounts.filterValues { kotlin.math.abs(it) > 0 }
        val ownMemes = moved.keys.any { it.first == wallet && it.second !in TraderBook.QUOTES }
        val othersMints = moved.keys.filter { it.first != wallet }.map { it.second }.toSet()
        return !ownMemes && othersMints.size >= 2
    }

    /**
     * What [wallet] traded in [tx] (getTransaction, jsonParsed). Compares its balances before and after:
     * a meme token up while SOL/USDC went down is a buy, the other way round a sell. Transfers, airdrops and
     * failed transactions return null. Pure, so it's unit-tested on real transaction shapes.
     */
    fun parse(tx: JSONObject, wallet: String, sig: String, solUsd: Double): Move? {
        val meta = tx.optJSONObject("meta") ?: return null
        if (!meta.isNull("err")) return null
        val keys = tx.optJSONObject("transaction")?.optJSONObject("message")?.optJSONArray("accountKeys") ?: return null
        val idx = (0 until keys.length()).firstOrNull { i ->
            val k = keys.opt(i); (if (k is JSONObject) k.optString("pubkey") else k?.toString()) == wallet
        }
        val solDelta = if (idx != null) {
            val pre = meta.optJSONArray("preBalances")?.optLong(idx) ?: 0L
            val post = meta.optJSONArray("postBalances")?.optLong(idx) ?: 0L
            // The network fee isn't part of the trade (the fee payer is the first key).
            (post - pre + if (idx == 0) meta.optLong("fee") else 0L) / 1e9
        } else 0.0

        val change = HashMap<String, Double>()
        fun read(arr: JSONArray?, sign: Int) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                if (b.optString("owner") != wallet) continue
                val ui = b.optJSONObject("uiTokenAmount") ?: continue
                val v = ui.optString("uiAmountString").toDoubleOrNull() ?: ui.optDouble("uiAmount", 0.0).takeIf { !it.isNaN() } ?: 0.0
                change[b.optString("mint")] = (change[b.optString("mint")] ?: 0.0) + sign * v
            }
        }
        read(meta.optJSONArray("preTokenBalances"), -1)
        read(meta.optJSONArray("postTokenBalances"), +1)

        val wsol = change.remove(app.sniff.data.SOL_MINT) ?: 0.0
        val stables = TraderBook.QUOTES.filter { it != app.sniff.data.SOL_MINT }.sumOf { change.remove(it) ?: 0.0 }
        val quoteUsd = (solDelta + wsol) * solUsd + stables
        val (mint, delta) = change.entries.filter { kotlin.math.abs(it.value) > 0 }.maxByOrNull { kotlin.math.abs(it.value) } ?: return null
        // A real trade: token one way, money the other, worth at least ~$1 (skips dust, airdrops, rent moves).
        if (delta > 0 == quoteUsd > 0) return null
        if (kotlin.math.abs(quoteUsd) < 1.0) return null
        return Move(wallet, sig, mint, buy = delta > 0, tokenDelta = delta, quoteUsd = kotlin.math.abs(quoteUsd))
    }
}
