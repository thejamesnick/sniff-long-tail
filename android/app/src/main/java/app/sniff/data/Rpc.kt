package app.sniff.data

import app.sniff.trade.decode
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * A small Solana RPC client: no wallet, no Activity. The connected wallet ([Wallet]) and the bot wallet
 * (which trades with the screen off) both use it. Balances are read at "confirmed", so they're right
 * straight after a trade lands.
 */
class Rpc(val url: String, val fork: Boolean) {
    constructor(n: Network) : this(n.rpcUrl, n == Network.FORK)

    suspend fun call(method: String, params: Any): Any = withContext(Dispatchers.IO) {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method).put("params", params)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 6_000; readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { throw ApiException("HTTP ${conn.responseCode}") }
            json.optJSONObject("error")?.let { throw ApiException(it.optString("message", "RPC error")) }
            json.get("result")
        } catch (e: java.io.IOException) {
            throw ApiException(if (fork) "Test fork isn't running" else "No connection")
        } finally {
            conn.disconnect()
        }
    }

    /** A confirmed transaction, parsed (balances before/after per account). Null if the node doesn't have it yet. */
    suspend fun transaction(sig: String): JSONObject? =
        call("getTransaction", JSONArray().put(sig).put(JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed").put("maxSupportedTransactionVersion", 1))) as? JSONObject

    /** A token's ticker from the node's asset index (Helius DAS), for tokens too new for Jupiter's search. */
    suspend fun assetSymbol(mint: String): String? = runCatching {
        (call("getAsset", JSONObject().put("id", mint)) as? JSONObject)?.optJSONObject("content")?.optJSONObject("metadata")
            ?.optString("symbol")?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    suspend fun latestBlockhash(): ByteArray =
        Base58.decode(((call("getLatestBlockhash", JSONArray().put(JSONObject().put("commitment", "confirmed"))) as JSONObject)
            .getJSONObject("value")).getString("blockhash"))

    /** Send a signed transaction (preflight on, so obvious failures come back right away). Returns the signature. */
    suspend fun send(tx: ByteArray): String = call("sendTransaction", JSONArray()
        .put(java.util.Base64.getEncoder().encodeToString(tx))
        .put(JSONObject().put("encoding", "base64").put("preflightCommitment", "confirmed").put("maxRetries", 3))) as String

    /** Simulates an unsigned transaction. Returns (error or null, compute units used). */
    suspend fun simulate(tx: ByteArray): Pair<String?, Long?> {
        val v = (call("simulateTransaction", JSONArray()
            .put(java.util.Base64.getEncoder().encodeToString(tx))
            .put(JSONObject().put("encoding", "base64").put("sigVerify", false).put("replaceRecentBlockhash", true).put("commitment", "confirmed"))) as JSONObject)
            .getJSONObject("value")
        val err = if (v.isNull("err")) null else v.get("err").toString() + " " + (v.optJSONArray("logs")?.let { l -> (0 until l.length()).joinToString(" ") { l.optString(it) }.takeLast(600) } ?: "")
        return err to v.optLong("unitsConsumed").takeIf { it > 0 }
    }

    /** Waits for "confirmed". Returns null when it landed, or the on-chain error text. */
    suspend fun awaitConfirmed(sig: String, timeoutMs: Long = 40_000): String? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val v = (call("getSignatureStatuses", JSONArray().put(JSONArray().put(sig)).put(JSONObject().put("searchTransactionHistory", true))) as JSONObject)
                .getJSONArray("value").optJSONObject(0)
            if (v != null) {
                if (!v.isNull("err")) return v.get("err").toString()
                val st = v.optString("confirmationStatus")
                if (st == "confirmed" || st == "finalized") return null
            }
            kotlinx.coroutines.delay(400)
        }
        return "not confirmed in time"
    }

    /** One token's exact balance in base units (for "sell 100%" without dust or rounding). */
    suspend fun tokenBalanceRaw(owner: String, mint: String): BigInteger {
        val r = call("getTokenAccountsByOwner", JSONArray().put(owner).put(JSONObject().put("mint", mint)).put(JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed"))) as JSONObject
        val list = r.getJSONArray("value")
        return (0 until list.length()).map {
            list.getJSONObject(it).getJSONObject("account").getJSONObject("data").getJSONObject("parsed").getJSONObject("info")
                .getJSONObject("tokenAmount").optString("amount").toBigIntegerOrNull() ?: BigInteger.ZERO
        }.fold(BigInteger.ZERO, BigInteger::add)
    }

    /** One token's balance (all accounts for that mint), in UI units. */
    suspend fun tokenBalance(owner: String, mint: String): Double {
        val r = call("getTokenAccountsByOwner", JSONArray().put(owner).put(JSONObject().put("mint", mint)).put(JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed"))) as JSONObject
        val list = r.getJSONArray("value")
        return (0 until list.length()).sumOf {
            list.getJSONObject(it).getJSONObject("account").getJSONObject("data").getJSONObject("parsed").getJSONObject("info")
                .getJSONObject("tokenAmount").optString("uiAmountString").toDoubleOrNull() ?: 0.0
        }
    }

    suspend fun solBalance(addr: String): Double =
        ((call("getBalance", JSONArray().put(addr).put(JSONObject().put("commitment", "confirmed"))) as JSONObject).getLong("value")).toDouble() / 1e9

    /** Every token account the wallet owns (both token programs), including empty ones. */
    suspend fun tokenAccounts(addr: String): List<TokenAccount> {
        val out = mutableListOf<TokenAccount>()
        for (program in listOf(TOKEN_PROGRAM, TOKEN_2022_PROGRAM)) {
            val r = call("getTokenAccountsByOwner", JSONArray().put(addr).put(JSONObject().put("programId", program))
                .put(JSONObject().put("encoding", "jsonParsed").put("commitment", "confirmed"))) as JSONObject
            val list = r.getJSONArray("value")
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val acct = item.getJSONObject("account")
                val info = acct.getJSONObject("data").getJSONObject("parsed").getJSONObject("info")
                val amt = info.getJSONObject("tokenAmount")
                // Token-2022 transfer fees held back in the account block closing it.
                val withheld = info.optJSONArray("extensions")?.let { ex ->
                    (0 until ex.length()).map { ex.getJSONObject(it) }.firstOrNull { it.optString("extension") == "transferFeeAmount" }
                        ?.optJSONObject("state")?.optString("withheldAmount")?.toBigIntegerOrNull()
                } ?: BigInteger.ZERO
                out += TokenAccount(
                    item.getString("pubkey"), info.getString("mint"), program,
                    amt.optString("amount").toBigIntegerOrNull() ?: BigInteger.ZERO,
                    amt.optString("uiAmountString").toDoubleOrNull() ?: 0.0,
                    acct.optLong("lamports"),
                    info.optString("state") == "frozen" || withheld.signum() > 0 || info.optBoolean("isNative"),
                )
            }
        }
        return out
    }

}
