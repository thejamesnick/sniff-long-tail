package app.sniff.trade

import app.sniff.*
import app.sniff.data.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.util.Base64
import org.json.JSONObject

/**
 * Real swaps (S11): Jupiter Swap API v2 `/build` gives raw instructions; we compile a v0 transaction with
 * Jupiter's lookup tables, add nothing else, check every program is one we expect, and hand it to the
 * wallet to sign. Sniff's fee goes in through `platformFeeBps` + `feeAccount`.
 */
object Swap {
    /** Programs a Jupiter swap may touch. Anything else → refuse to ask the user to sign. */
    private val ALLOWED_PROGRAMS = setOf(
        "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4",   // Jupiter aggregator
        "ComputeBudget111111111111111111111111111111",
        "11111111111111111111111111111111",              // System
        "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",   // SPL Token
        "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb",   // Token-2022
        "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL",  // Associated token accounts
    )

    /** Pools that work on our fork (prop AMMs keep stale prices there; see the Step 0 report). */
    // No Whirlpool on the fork: its pools reject swaps when the fork clock is behind mainnet's (error 6022).
    private const val FORK_DEXES = "Raydium,Raydium CLMM,Raydium CP,Meteora DLMM,Meteora DAMM v2,Pump.fun Amm,Pump.fun"

    class SwapException(message: String) : Exception(message)

    data class Built(val tx: ByteArray, val outRaw: BigInteger, val minOutRaw: BigInteger, val slippageBps: Int)

    internal class Meta(val key: String, var signer: Boolean, var writable: Boolean)
    internal class Ix(val program: String, val accounts: List<Triple<String, Boolean, Boolean>>, val data: ByteArray)

    /**
     * A live, ready-to-sign route: Jupiter's instructions plus exactly what it pays out (Sniff's fee already
     * taken out). The sheets keep one fresh while open, so swiping only adds a blockhash and opens the wallet.
     */
    class Route internal constructor(
        val inMint: String, val outMint: String, val amountRaw: BigInteger, val taker: String,
        val outRaw: BigInteger, val minOutRaw: BigInteger, val slippageBps: Int, val impactPct: Double?,
        internal val ixs: List<Ix>, internal val alts: List<Pair<String, List<String>>>, val at: Long = System.currentTimeMillis(),
    ) {
        /** Still good to sign: same trade, under [maxAgeMs] old. */
        fun fresh(inMint: String, outMint: String, amountRaw: BigInteger, taker: String, maxAgeMs: Long = 20_000) =
            this.inMint == inMint && this.outMint == outMint && this.amountRaw == amountRaw && this.taker == taker &&
                System.currentTimeMillis() - at < maxAgeMs
    }

    /** Ask Jupiter for a route ([urgent] = a trade is waiting on it, so it skips the queue). */
    suspend fun route(
        inMint: String, outMint: String, amountRaw: BigInteger, taker: String, slippageBps: Int?,
        feeAccount: String?, fork: Boolean, urgent: Boolean = false,
    ): Route {
        val q = buildString {
            append("/swap/v2/build?inputMint=$inMint&outputMint=$outMint&amount=$amountRaw&taker=$taker")
            // null = Jupiter's real-time slippage estimate (RTSE), chosen per token at quote time.
            append("&slippageBps=${slippageBps ?: "rtse"}&maxBytes=1180")
            if (feeAccount != null && SNIFF_FEE_BPS > 0) append("&platformFeeBps=$SNIFF_FEE_BPS&feeAccount=$feeAccount")
            if (fork) append("&dexes=" + java.net.URLEncoder.encode(FORK_DEXES, "UTF-8"))
        }
        val o = try { Net.jup(q, urgent) as JSONObject } catch (e: ApiException) {
            if (e.message?.contains("route", true) == true || e.message?.contains("quote", true) == true) throw ApiException("No route")
            throw e
        }
        fun ixOf(j: JSONObject) = Ix(
            j.getString("programId"),
            j.getJSONArray("accounts").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Triple(it.getString("pubkey"), it.getBoolean("isSigner"), it.getBoolean("isWritable")) } },
            Base64.getDecoder().decode(j.getString("data")),
        )
        fun list(k: String): List<Ix> = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { ixOf(a.getJSONObject(it)) } } ?: emptyList()
        val swapIx = o.optJSONObject("swapInstruction") ?: throw ApiException("No route")
        val ixs = list("computeBudgetInstructions") + list("setupInstructions") + listOf(ixOf(swapIx)) +
            listOfNotNull(o.optJSONObject("cleanupInstruction")?.let { ixOf(it) }) + list("otherInstructions")

        val unexpected = ixs.map { it.program }.toSet() - ALLOWED_PROGRAMS
        if (unexpected.isNotEmpty()) throw SwapException("The swap used an unexpected program, so Sniff stopped it.")

        val alts = o.optJSONObject("addressesByLookupTableAddress")?.let { m ->
            m.keys().asSequence().map { k -> k to m.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } } }.toList()
        } ?: emptyList()
        val out = o.optString("outAmount").toBigIntegerOrNull() ?: BigInteger.ZERO
        if (out.signum() == 0) throw ApiException("No route")
        return Route(
            inMint, outMint, amountRaw, taker, out,
            o.optString("otherAmountThreshold").toBigIntegerOrNull() ?: BigInteger.ZERO,
            o.optInt("slippageBps", slippageBps ?: 0),
            o.optString("priceImpactPct").toDoubleOrNull()?.let { kotlin.math.abs(it) * 100 },
            ixs, alts,
        )
    }

    /** The unsigned transaction for [r]. Blockhash goes in last: it only lives about a minute (35 s on the fork). */
    fun compile(r: Route, blockhash: ByteArray, cuLimit: Int? = null, maxPriorityLamports: Long? = null): ByteArray {
        // A tiny trade shouldn't pay a big priority fee: cap the per-unit price so the whole fee stays under the ceiling.
        val cap = if (maxPriorityLamports != null) minOf(MAX_CU_PRICE, maxPriorityLamports * 1_000_000L / (cuLimit ?: 200_000).coerceAtLeast(1)) else MAX_CU_PRICE
        // Jupiter sends only the compute-unit price. Cap it (estimates can spike), and when we know how much the
        // swap really uses, add a limit too: smaller asks land faster and the priority fee is paid on fewer units.
        val ixs = r.ixs.map { ix ->
            if (ix.program == COMPUTE_BUDGET && ix.data.isNotEmpty() && ix.data[0] == 3.toByte() && ix.data.size >= 9) {
                val price = (0 until 8).fold(0L) { acc, i -> acc or ((ix.data[1 + i].toLong() and 0xff) shl (8 * i)) }
                if (price > cap) Ix(ix.program, ix.accounts, byteArrayOf(3) + le(cap, 8)) else ix
            } else ix
        }.let { l -> if (cuLimit != null) listOf(Ix(COMPUTE_BUDGET, emptyList(), byteArrayOf(2) + le(cuLimit.toLong(), 4))) + l else l }
        val tx = compileV0(r.taker, ixs, r.alts, blockhash)
        if (tx.size > 1232) throw SwapException("This route is too big for one transaction. Try a smaller amount.")
        return tx
    }

    /** Solana v0 message with address lookup tables, wrapped in an unsigned transaction (one signature slot). */
    internal fun compileV0(payer: String, ixs: List<Ix>, alts: List<Pair<String, List<String>>>, blockhash: ByteArray): ByteArray {
        val metas = LinkedHashMap<String, Meta>()
        fun add(k: String, s: Boolean, w: Boolean) { metas.getOrPut(k) { Meta(k, false, false) }.also { it.signer = it.signer || s; it.writable = it.writable || w } }
        add(payer, true, true)
        val programs = ixs.map { it.program }.toSet()
        ixs.forEach { ix -> ix.accounts.forEach { (k, s, w) -> add(k, s, w) }; add(ix.program, false, false) }

        // Keys that can come from a lookup table: not a signer, not a program being called.
        val altIndex = HashMap<String, Pair<Int, Int>>()  // key → (table, index in table)
        alts.forEachIndexed { t, (_, addrs) -> addrs.forEachIndexed { i, a -> altIndex.putIfAbsent(a, t to i) } }
        val static = metas.values.filter { it.signer || it.key in programs || it.key !in altIndex }
        val looked = metas.values.filter { it !in static }

        val signersW = static.filter { it.signer && it.writable }.sortedBy { if (it.key == payer) 0 else 1 }
        val signersR = static.filter { it.signer && !it.writable }
        val nonW = static.filter { !it.signer && it.writable }
        val nonR = static.filter { !it.signer && !it.writable }
        val staticKeys = signersW + signersR + nonW + nonR

        // Per table: writable indexes, then readonly indexes. Loaded keys are numbered after all static keys:
        // every table's writable keys first, then every table's readonly keys.
        val tableW = alts.indices.map { t -> looked.filter { it.writable && altIndex[it.key]!!.first == t } }
        val tableR = alts.indices.map { t -> looked.filter { !it.writable && altIndex[it.key]!!.first == t } }
        val order = ArrayList<String>().apply {
            addAll(staticKeys.map { it.key }); tableW.forEach { l -> addAll(l.map { it.key }) }; tableR.forEach { l -> addAll(l.map { it.key }) }
        }
        val pos = order.withIndex().associate { it.value to it.index }

        val m = ByteArrayOutputStream()
        m.write(0x80)                                         // version 0
        m.write(signersW.size + signersR.size)
        m.write(signersR.size)
        m.write(nonR.size)
        compact(m, staticKeys.size); staticKeys.forEach { m.write(Base58.decode(it.key)) }
        m.write(blockhash)
        compact(m, ixs.size)
        ixs.forEach { ix ->
            m.write(pos.getValue(ix.program))
            compact(m, ix.accounts.size); ix.accounts.forEach { m.write(pos.getValue(it.first)) }
            compact(m, ix.data.size); m.write(ix.data)
        }
        val used = alts.indices.filter { tableW[it].isNotEmpty() || tableR[it].isNotEmpty() }
        compact(m, used.size)
        used.forEach { t ->
            m.write(Base58.decode(alts[t].first))
            compact(m, tableW[t].size); tableW[t].forEach { m.write(altIndex[it.key]!!.second) }
            compact(m, tableR[t].size); tableR[t].forEach { m.write(altIndex[it.key]!!.second) }
        }
        val msg = m.toByteArray()
        return ByteArrayOutputStream().apply { compact(this, 1); write(ByteArray(64)); write(msg) }.toByteArray()
    }

    private fun compact(out: ByteArrayOutputStream, v: Int) {
        var n = v
        while (true) {
            val b = n and 0x7f
            n = n ushr 7
            if (n == 0) { out.write(b); return }
            out.write(b or 0x80)
        }
    }

    private const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
    /** Max priority price we'll pay, in micro-lamports per compute unit (~0.001 SOL on a 200K-unit swap). */
    private const val MAX_CU_PRICE = 5_000_000L
    private fun le(v: Long, n: Int) = ByteArray(n) { i -> (v ushr (8 * i)).toByte() }

    /** True when a failure means the price moved past the slippage limit. */
    fun isSlippage(raw: String?): Boolean {
        val r = raw.orEmpty()
        return r.contains("6001") || r.contains("0x1771") || r.contains("SlippageToleranceExceeded", true)
    }

    /** Turn an RPC/program failure into plain words (docs/04-screens.md copy rules). */
    fun explain(raw: String?): String {
        val r = raw.orEmpty()
        return when {
            isSlippage(r) -> "The price moved more than your slippage allows."
            r.contains("insufficient", true) || r.contains("0x1\"") -> "Not enough SOL for this buy and its fees."
            r.contains("blockhash", true) -> "Took too long. Try again."
            r.contains("declined", true) || r.contains("said no", true) -> "You declined in your wallet."
            r.contains("No route") -> "No pool will trade this right now."
            else -> "The swap didn't go through. Nothing was spent."
        }
    }
}

/** Raw-base58 helper shared by Swap and Wallet. */
fun Base58.decode(input: String): ByteArray {
    val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    var n = BigInteger.ZERO
    for (c in input) n = n.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(alphabet.indexOf(c).also { require(it >= 0) }.toLong()))
    val bytes = n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
    val zeros = input.takeWhile { it == '1' }.length
    val body = if (n == BigInteger.ZERO) ByteArray(0) else bytes
    return ByteArray(zeros) + body
}
