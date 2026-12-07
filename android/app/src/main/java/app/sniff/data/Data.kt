package app.sniff.data

import app.sniff.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

const val SOL_MINT = "So11111111111111111111111111111111111111112"
const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
private const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

/** Sniff's fee on every trade (S3/S11). Taken by Jupiter `/build` platformFeeBps into our fee account. */
const val SNIFF_FEE_BPS = 80

class ApiException(message: String) : Exception(message)

/** Plain HTTP + JSON. Jupiter calls are spaced out to respect its rate limit (0.5 req/s without a key). */
object Net {
    private val jupLock = Mutex()
    private var lastJup = 0L
    private val jupGapMs = if (BuildConfig.JUPITER_API_KEY.isBlank()) 2_050L else 1_050L

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): Any = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Sniff/0.1 (Android)")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONTokener(text).nextValue() }.getOrNull()
            if (code == 429) throw ApiException("busy")
            if (code !in 200..299) {
                throw ApiException((json as? JSONObject)?.optString("error")?.takeIf { it.isNotBlank() } ?: "HTTP $code")
            }
            json ?: throw ApiException("bad response")
        } catch (e: java.io.IOException) {
            throw ApiException("No connection")
        } finally {
            conn.disconnect()
        }
    }

    /** Trades waiting on Jupiter. While any wait, everything else (prices, feeds, alerts) holds back. */
    private val urgentWaiting = java.util.concurrent.atomic.AtomicInteger(0)

    suspend fun jup(path: String, urgent: Boolean = false): Any {
        val headers = BuildConfig.JUPITER_API_KEY.takeIf { it.isNotBlank() }?.let { mapOf("x-api-key" to it) } ?: emptyMap()
        if (urgent) urgentWaiting.incrementAndGet()
        try { repeat(2) { attempt ->
            if (!urgent) while (urgentWaiting.get() > 0) delay(100)
            jupLock.withLock {
                val wait = lastJup + jupGapMs - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                lastJup = System.currentTimeMillis()
            }
            try {
                return get("https://api.jup.ag$path", headers)
            } catch (e: ApiException) {
                if (e.message != "busy" || attempt == 1) throw e
                delay(2_500)
            }
        } } finally { if (urgent) urgentWaiting.decrementAndGet() }
        throw ApiException("busy")
    }
}

data class Token(
    val mint: String,
    val name: String,
    val symbol: String,
    val icon: String?,
    val decimals: Int,
    val price: Double?,
    val mcap: Double?,
    val liquidity: Double?,
    val holders: Int?,
    val createdAt: Long?,
    val launchpad: String?,
    val graduated: Boolean,
    val mintDisabled: Boolean?,
    val freezeDisabled: Boolean?,
    val topHoldersPct: Double?,
    val token2022: Boolean,
    val change24h: Double?,
    val volume24h: Double?,
    /** Price change over the last 5 minutes / 1 hour (%), and traders in the last hour. Used by the bot. */
    val change5m: Double? = null,
    val change1h: Double? = null,
    val traders1h: Int? = null,
    /** Jupiter's 0–100 score for real (not wash) trading. */
    val organicScore: Double? = null,
) {
    /** Still on a launchpad bonding curve (e.g. Pump.fun), no normal pool yet. */
    val onCurve get() = launchpad != null && !graduated

    companion object {
        fun from(o: JSONObject): Token {
            val audit = o.optJSONObject("audit")
            val s24 = o.optJSONObject("stats24h")
            val s5 = o.optJSONObject("stats5m")
            val s1 = o.optJSONObject("stats1h")
            fun JSONObject.d(k: String) = if (has(k) && !isNull(k)) optDouble(k).takeIf { !it.isNaN() } else null
            fun JSONObject.b(k: String) = if (has(k) && !isNull(k)) optBoolean(k) else null
            fun time(s: String?) = s?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            return Token(
                mint = o.getString("id"),
                name = o.optString("name").ifBlank { "Unnamed" },
                symbol = o.optString("symbol").ifBlank { "?" },
                icon = o.optString("icon").takeIf { it.startsWith("http") },
                decimals = o.optInt("decimals", 6),
                price = o.d("usdPrice"),
                mcap = o.d("mcap") ?: o.d("fdv"),
                liquidity = o.d("liquidity"),
                holders = if (o.has("holderCount") && !o.isNull("holderCount")) o.optInt("holderCount") else null,
                createdAt = time(o.optJSONObject("firstPool")?.optString("createdAt")) ?: time(o.optString("createdAt")),
                launchpad = o.optString("launchpad").takeIf { it.isNotBlank() && it != "null" },
                graduated = o.has("graduatedPool") && !o.isNull("graduatedPool"),
                mintDisabled = audit?.b("mintAuthorityDisabled"),
                freezeDisabled = audit?.b("freezeAuthorityDisabled"),
                topHoldersPct = audit?.d("topHoldersPercentage"),
                token2022 = o.optString("tokenProgram") == TOKEN_2022,
                change24h = s24?.d("priceChange"),
                volume24h = s24?.let { (it.d("buyVolume") ?: 0.0) + (it.d("sellVolume") ?: 0.0) }?.takeIf { it > 0 },
                change5m = s5?.d("priceChange"),
                change1h = s1?.d("priceChange"),
                traders1h = s1?.takeIf { it.has("numTraders") && !it.isNull("numTraders") }?.optInt("numTraders"),
                organicScore = o.d("organicScore"),
            )
        }
    }
}

enum class Feed(val label: String) { HOT("Hot"), NEW("New"), GAINERS("Gainers"), VOLUME("Volume") }

data class Quote(val inRaw: BigInteger, val outRaw: BigInteger, val minOutRaw: BigInteger, val slippageBps: Int, val impactPct: Double?)

object Jupiter {
    private fun tokens(json: Any): List<Token> =
        (json as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { runCatching { Token.from(a.getJSONObject(it)) }.getOrNull() } }
            ?: emptyList()

    suspend fun feed(feed: Feed): List<Token> = when (feed) {
        Feed.HOT -> tokens(Net.jup("/tokens/v2/toptrending/1h?limit=50"))
        Feed.NEW -> tokens(Net.jup("/tokens/v2/recent?limit=60")).filter { (it.liquidity ?: 0.0) > 0 }
        Feed.GAINERS -> tokens(Net.jup("/tokens/v2/toptrending/24h?limit=100"))
            .filter { (it.change24h ?: 0.0) > 0 }.sortedByDescending { it.change24h }
        Feed.VOLUME -> tokens(Net.jup("/tokens/v2/toptraded/24h?limit=50"))
    }

    /** Tokens with the most real (organic) trading in the last hour: the pool for "Rising fast". */
    suspend fun organic(): List<Token> = tokens(Net.jup("/tokens/v2/toporganicscore/1h?limit=100"))

    /** Name, symbol or mint address. Several mints can be joined with commas. */
    suspend fun search(query: String): List<Token> =
        tokens(Net.jup("/tokens/v2/search?query=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")))

    suspend fun prices(mints: List<String>): Map<String, Double> {
        if (mints.isEmpty()) return emptyMap()
        val o = Net.jup("/price/v3?ids=" + mints.distinct().take(50).joinToString(",")) as? JSONObject ?: return emptyMap()
        return o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.optDouble("usdPrice")?.takeIf { !it.isNaN() }?.let { k to it } }.toMap()
    }

    /** A price quote (no wallet needed). Throws ApiException("No route") when nobody can trade it. */
    suspend fun quote(inMint: String, outMint: String, amountRaw: BigInteger): Quote {
        val o = Net.jup("/swap/v2/order?inputMint=$inMint&outputMint=$outMint&amount=$amountRaw") as JSONObject
        val err = o.optString("error").ifBlank { null }
        val out = o.optString("outAmount").toBigIntegerOrNull()
        if (out == null || out.signum() == 0) throw ApiException(if (err == null || err.contains("quote", true) || err.contains("route", true)) "No route" else err)
        val impact = o.optDouble("priceImpact").takeIf { !it.isNaN() }
            ?: o.optString("priceImpactPct").toDoubleOrNull()?.times(100)
        return Quote(
            inRaw = amountRaw, outRaw = out,
            minOutRaw = o.optString("otherAmountThreshold").toBigIntegerOrNull() ?: out,
            slippageBps = o.optInt("slippageBps", 0),
            impactPct = impact?.let { kotlin.math.abs(it) },
        )
    }
}

fun BigInteger.toUi(decimals: Int): Double = BigDecimal(this).movePointLeft(decimals).toDouble()
fun Double.toRaw(decimals: Int): BigInteger = BigDecimal(this).movePointRight(decimals).setScale(0, RoundingMode.DOWN).toBigInteger()

// ---------------------------------------------------------------- on-chain facts

data class MintInfo(val mintDisabled: Boolean, val freezeDisabled: Boolean, val token2022: Boolean)

/** Mint and freeze authority straight from the chain (docs/05-safety-checks.md checks 1 and 2). */
object Chain {
    private val RPC = BuildConfig.RPC_MAINNET

    /** Does this account exist on chain? null = couldn't ask (offline, RPC error). */
    suspend fun accountExists(rpc: String, address: String): Boolean? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "getAccountInfo")
            .put("params", JSONArray().put(address).put(JSONObject().put("encoding", "base64").put("dataSlice", JSONObject().put("offset", 0).put("length", 0))))
        val conn = (URL(rpc).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 6_000; readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return@withContext null
            val r = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("result") ?: return@withContext null
            !r.isNull("value")
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    suspend fun mintInfo(mint: String): MintInfo? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "getAccountInfo")
            .put("params", JSONArray().put(mint).put(JSONObject().put("encoding", "jsonParsed")))
        val conn = (URL(RPC).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 6_000; readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return@withContext null
            val v = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("result")?.optJSONObject("value")
                ?: return@withContext null
            val info = v.optJSONObject("data")?.optJSONObject("parsed")?.optJSONObject("info") ?: return@withContext null
            MintInfo(info.isNull("mintAuthority"), info.isNull("freezeAuthority"), v.optString("owner") == TOKEN_2022)
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}

// ---------------------------------------------------------------- charts (GeckoTerminal OHLCV)

enum class Range(val label: String, val timeframe: String, val aggregate: Int, val limit: Int) {
    M15("15m", "minute", 1, 15), H1("1h", "minute", 1, 60), H6("6h", "minute", 5, 72),
    D1("24h", "minute", 15, 96), D7("7d", "hour", 2, 84),
}

object Gecko {
    private val pools = mutableMapOf<String, String?>()

    /**
     * Where Solana DEX data comes from: CoinGecko's onchain API through Sniff's proxy (it holds the key),
     * or GeckoTerminal's free API when no proxy is set. Same paths and same answers either way.
     */
    val BASE: String = app.sniff.BuildConfig.DATA_PROXY.trimEnd('/').takeIf { it.startsWith("http") }
        ?.let { "$it/onchain/networks/solana" } ?: "https://api.geckoterminal.com/api/v2/networks/solana"
    val viaCoinGecko get() = app.sniff.BuildConfig.DATA_PROXY.startsWith("http")
    /** Attribution, shown wherever this data is. */
    val credit get() = if (viaCoinGecko) "Data by CoinGecko" else "Data by GeckoTerminal (CoinGecko)"

    private suspend fun pool(mint: String): String? = pools.getOrPut(mint) {
        val o = Net.get("$BASE/tokens/$mint/pools?page=1") as JSONObject
        o.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("attributes")?.optString("address")?.takeIf { it.isNotBlank() }
    }

    /** Close prices with their time (epoch seconds), oldest first. */
    suspend fun candles(mint: String, range: Range): List<Pair<Long, Double>> {
        val p = pool(mint) ?: return emptyList()
        val o = Net.get("$BASE/pools/$p/ohlcv/${range.timeframe}?aggregate=${range.aggregate}&limit=${range.limit}&currency=usd&token=$mint") as JSONObject
        val list = o.optJSONObject("data")?.optJSONObject("attributes")?.optJSONArray("ohlcv_list") ?: return emptyList()
        return (0 until list.length()).map { list.getJSONArray(it) }.sortedBy { it.getLong(0) }.map { it.getLong(0) to it.getDouble(4) }
    }

    suspend fun closes(mint: String, range: Range): List<Double> = candles(mint, range).map { it.second }

    /** CoinGecko's security read on a token (mint/freeze authority, honeypot, holders, creator's share). */
    suspend fun security(mint: String): TokenSecurity? =
        TokenSecurity.parse(Net.get("$BASE/tokens/$mint/info") as JSONObject)
}

/** What CoinGecko knows about a token's safety. Null fields = it doesn't know. */
data class TokenSecurity(
    val mintRevoked: Boolean?, val freezeRevoked: Boolean?, val honeypot: Boolean?,
    val top10Pct: Double?, val holders: Long?, val creatorPct: Double?, val score: Double?,
) {
    companion object {
        private fun yesNo(v: String?) = when (v?.lowercase()) { "yes", "true" -> true; "no", "false" -> false; else -> null }
        private fun num(o: JSONObject?, k: String) = o?.opt(k)?.toString()?.toDoubleOrNull()

        /** Pure: reads `/onchain/networks/solana/tokens/{mint}/info`. Unit-tested. */
        fun parse(o: JSONObject): TokenSecurity? {
            val a = o.optJSONObject("data")?.optJSONObject("attributes") ?: return null
            val h = a.optJSONObject("holders")
            return TokenSecurity(
                mintRevoked = yesNo(a.optString("mint_authority", ""))?.not(),
                freezeRevoked = yesNo(a.optString("freeze_authority", ""))?.not(),
                honeypot = yesNo(a.optString("is_honeypot", "")),
                top10Pct = num(h?.optJSONObject("distribution_percentage"), "top_10"),
                holders = h?.opt("count")?.toString()?.toLongOrNull(),
                creatorPct = num(a, "developer_holding_percentage"),
                score = num(a, "gt_score"),
            )
        }
    }
}

// ---------------------------------------------------------------- app-wide cache

/**
 * Keeps what we already loaded for the whole app session, so moving between screens shows data
 * instantly and only refreshes in the background when it's old (stale-while-revalidate).
 */
object Cache {
    class Entry<T>(val value: T, val at: Long = System.currentTimeMillis()) {
        fun fresh(maxAgeMs: Long) = System.currentTimeMillis() - at < maxAgeMs
    }
    val feeds = androidx.compose.runtime.mutableStateMapOf<Feed, Entry<List<Token>>>()
    var organic by androidx.compose.runtime.mutableStateOf<Entry<List<Token>>?>(null)
    /** Freshest copy of each token we've seen anywhere (lists, search, token page). */
    val tokens = androidx.compose.runtime.mutableStateMapOf<String, Token>()
    val mintInfo = mutableMapOf<String, Entry<MintInfo>>()
    val sells = androidx.compose.runtime.mutableStateMapOf<String, Entry<Fact>>()
    val security = androidx.compose.runtime.mutableStateMapOf<String, Entry<TokenSecurity?>>()
    val candles = mutableMapOf<Pair<String, Range>, Entry<List<Pair<Long, Double>>>>()

    fun remember(list: List<Token>) = list.forEach { tokens[it.mint] = it }
}
