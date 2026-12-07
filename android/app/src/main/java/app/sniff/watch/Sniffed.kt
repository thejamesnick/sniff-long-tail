package app.sniff.watch

import app.sniff.data.Token
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * "Sniffed" (S23): the first time you open a token, Sniff remembers its price and market cap. Later the token
 * page and the Watch tab show what happened since: missed the moon, faded, or dodged a rug.
 * Kept on this phone only (wiped by "Delete Sniff's data").
 */
data class Seen(val mint: String, val name: String, val symbol: String, val icon: String?, val at: Long, val price: Double, val mcap: Double?)

enum class SeenVerdict(val title: String) {
    MISSED_MOON("Missed the moon"), FADED("Faded"), DODGED("Dodged a rug"), FLAT("Still around");

    companion object {
        /** What happened since you first sniffed it. null when you bought it (your P/L tells that story). */
        fun of(pct: Double, bought: Boolean): SeenVerdict? = when {
            bought -> null
            pct >= 100 -> MISSED_MOON
            pct >= 20 -> FADED
            pct <= -50 -> DODGED
            else -> FLAT
        }
    }
}

/** % change since you first sniffed it. */
fun Seen.changePct(nowPrice: Double): Double = (nowPrice / price - 1) * 100

object Sniffed {
    private var prefs: SharedPreferences? = null
    private const val MAX = 300
    var rev by mutableIntStateOf(0); private set

    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("sniff_seen", Context.MODE_PRIVATE) }

    /** Remember the first sighting only; later visits never overwrite it. */
    fun record(t: Token, now: Long = System.currentTimeMillis()) {
        val p = prefs ?: return
        val price = t.price?.takeIf { it > 0 } ?: return
        if (p.contains(t.mint)) return
        val o = JSONObject().put("n", t.name).put("s", t.symbol).put("i", t.icon ?: "").put("t", now).put("p", price)
        t.mcap?.let { o.put("m", it) }
        val e = p.edit().putString(t.mint, o.toString())
        // Keep the newest MAX sightings.
        if (p.all.size >= MAX) all().sortedBy { it.at }.take(p.all.size - MAX + 1).forEach { e.remove(it.mint) }
        e.apply(); rev++
    }

    fun get(mint: String): Seen? { rev; return prefs?.getString(mint, null)?.let { parse(mint, it) } }

    fun all(): List<Seen> { rev; return prefs?.all.orEmpty().mapNotNull { (k, v) -> (v as? String)?.let { parse(k, it) } } }

    fun bump() { rev++ }

    private fun parse(mint: String, s: String): Seen? = runCatching {
        val o = JSONObject(s)
        Seen(mint, o.optString("n"), o.optString("s"), o.optString("i").ifBlank { null }, o.getLong("t"), o.getDouble("p"),
            if (o.has("m")) o.getDouble("m") else null)
    }.getOrNull()
}
