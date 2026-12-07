package app.sniff.bot

import app.sniff.data.ApiException
import app.sniff.data.Network
import app.sniff.data.Rpc
import app.sniff.data.SOL_MINT
import app.sniff.trade.Slippage
import app.sniff.trade.Swap
import app.sniff.trade.feeAccountFor
import android.content.Context
import java.math.BigInteger

/**
 * Real trades from the bot wallet (S27). Same route as a trade by hand: Jupiter `/build` with Sniff's 0.8% fee,
 * the program check in [Swap], a dry run first (a trade that would fail costs nothing), then the bot wallet
 * signs, Sniff sends and waits for "confirmed", and reads what really moved.
 */
object Live {
    /** Always left in the bot wallet for network fees, so it can still sell what it holds. */
    const val RESERVE_SOL = 0.01
    /** What a new token account locks (comes back when the bot closes it after a full sell). */
    const val RENT_SOL = 0.00203928
    private const val SYSTEM = "11111111111111111111111111111111"
    private const val BASE_FEE_LAMPORTS = 5_000L

    /** What really moved: token change (raw and UI), SOL change (+ in, − out). */
    class Fill(val sig: String, val tokenRaw: BigInteger, val token: Double, val sol: Double, val newAccount: Boolean)

    class Fail(message: String, val priceMoved: Boolean = false) : Exception(message)

    /** Young meme tokens move fast: start at 10% (15% on a launch curve or the test fork), one retry with more room. */
    fun slippageBps(n: Network, onCurve: Boolean) = if (n == Network.FORK || onCurve) 1_500 else 1_000

    /**
     * Priority fee ceiling for a trade worth [sizeSol]: 2% of a buy, 3% of a sell (getting out matters more), never
     * under 20,000 lamports (~$0.003) so it still lands. A $0.50 buy pays at most ~1 cent, not ~14 cents.
     */
    fun priorityCap(sizeSol: Double, buy: Boolean): Long =
        maxOf(20_000L, Math.round(sizeSol * 1e9 * if (buy) 0.02 else 0.03))

    suspend fun swap(context: Context, n: Network, mint: String, buy: Boolean, amountRaw: BigInteger, onCurve: Boolean, sizeSol: Double? = null): Fill {
        val owner = BotWallet.address ?: throw Fail("No bot wallet")
        val rpc = Rpc(n)
        val (inMint, outMint) = if (buy) SOL_MINT to mint else mint to SOL_MINT
        try {
            val tokBefore = rpc.tokenBalanceRaw(owner, mint)
            val tokBeforeUi = rpc.tokenBalance(owner, mint)
            val solBefore = rpc.solBalance(owner)
            var bps = slippageBps(n, onCurve)
            for (attempt in 0..1) {
                val r = Swap.route(inMint, outMint, amountRaw, owner, bps, feeAccountFor(n), fork = n == Network.FORK, urgent = true)
                val bh = rpc.latestBlockhash()
                val (simErr, units) = runCatching { rpc.simulate(Swap.compile(r, bh)) }.getOrDefault(null to null)
                if (simErr != null) {
                    if (Swap.isSlippage(simErr) && attempt == 0) { bps = Slippage.more(bps); continue }
                    throw Fail(Swap.explain(simErr), Swap.isSlippage(simErr))
                }
                val cu = units?.let { ((it * 1.2).toLong() + 1_000).coerceAtMost(1_400_000).toInt() }
                val capL = (sizeSol ?: if (buy) amountRaw.toDouble() / 1e9 else null)?.let { priorityCap(it, buy) }
                val sig = rpc.send(BotWallet.signTx(context, Swap.compile(r, bh, cu, capL)))
                var err = rpc.awaitConfirmed(sig, 45_000)
                // We signed it with this blockhash ourselves, so once that expires (~1–1.5 min) it can't land any more.
                if (err == "not confirmed in time") err = rpc.awaitConfirmed(sig, 60_000)
                if (err == "not confirmed in time") throw Fail("It didn't land in time.")
                if (err != null) throw Fail(Swap.explain(err), Swap.isSlippage(err))
                val tokAfter = rpc.tokenBalanceRaw(owner, mint)
                val tokAfterUi = rpc.tokenBalance(owner, mint)
                val solAfter = rpc.solBalance(owner)
                return Fill(sig, tokAfter - tokBefore, tokAfterUi - tokBeforeUi, solAfter - solBefore, buy && tokBefore.signum() == 0)
            }
            throw Fail("The price moved too fast.", true)
        } catch (e: ApiException) {
            throw Fail(when (e.message) {
                "Test fork isn't running" -> "The test fork isn't running."
                "No connection" -> "No internet connection."
                "No route" -> "No pool will trade this right now."
                else -> Swap.explain(e.message)
            }, Swap.isSlippage(e.message))
        } catch (e: Swap.SwapException) {
            throw Fail(e.message ?: "Couldn't build the swap")
        }
    }

    /** Close the bot wallet's empty token accounts ([mint] only, or all) to get their rent back. Returns SOL back. */
    suspend fun closeEmpty(context: Context, n: Network, mint: String? = null): Double {
        val owner = BotWallet.address ?: return 0.0
        val rpc = Rpc(n)
        val empty = rpc.tokenAccounts(owner).filter { it.amountRaw.signum() == 0 && !it.locked && (mint == null || it.mint == mint) }
        if (empty.isEmpty()) return 0.0
        var back = 0.0
        for (chunk in empty.chunked(8)) {
            val ixs = chunk.map { a -> Swap.Ix(a.program, listOf(Triple(a.address, false, true), Triple(owner, false, true), Triple(owner, true, false)), byteArrayOf(9)) }
            val tx = Swap.compileV0(owner, ixs, emptyList(), rpc.latestBlockhash())
            val sig = rpc.send(BotWallet.signTx(context, tx))
            if (rpc.awaitConfirmed(sig, 45_000) == null) back += chunk.sumOf { it.lamports } / 1e9
        }
        return back
    }

    /** A plain SOL transfer [from] → [to], unsigned (the payer signs). */
    fun transferTx(from: String, to: String, lamports: Long, blockhash: ByteArray): ByteArray =
        Swap.compileV0(from, listOf(Swap.Ix(SYSTEM, listOf(Triple(from, true, true), Triple(to, false, true)), le(2, 4) + le(lamports, 8))), emptyList(), blockhash)

    /**
     * Send the bot wallet's SOL to [to] (your wallet or any address). [amountSol] null = everything it can. With bags
     * still open it keeps [RESERVE_SOL] so it can sell them; sending everything also closes empty token accounts
     * first (their rent comes back). Returns SOL sent.
     */
    suspend fun withdraw(context: Context, n: Network, to: String, keepReserve: Boolean, amountSol: Double? = null): Double {
        val owner = BotWallet.address ?: throw Fail("No bot wallet")
        if (to == owner) throw Fail("That's the bot wallet itself.")
        val rpc = Rpc(n)
        try {
            if (!keepReserve && amountSol == null) runCatching { closeEmpty(context, n) }
            val most = Math.round(rpc.solBalance(owner) * 1e9) - BASE_FEE_LAMPORTS - if (keepReserve) Math.round(RESERVE_SOL * 1e9) else 0L
            if (most <= 0) throw Fail("Nothing to withdraw.")
            val lamports = if (amountSol == null) most else Math.round(amountSol * 1e9)
            if (lamports <= 0) throw Fail("Enter an amount.")
            if (lamports > most) throw Fail(if (keepReserve) "That's more than you can send. The bot keeps ${RESERVE_SOL} SOL to sell its bags." else "That's more than the bot wallet has.")
            val sig = rpc.send(BotWallet.signTx(context, transferTx(owner, to, lamports, rpc.latestBlockhash())))
            val err = rpc.awaitConfirmed(sig, 60_000)
            if (err != null) throw Fail(if (err == "not confirmed in time") "It didn't land in time. Check the balance before trying again." else "The transfer failed.")
            return lamports / 1e9
        } catch (e: ApiException) {
            throw Fail(if (e.message == "No connection") "No internet connection." else "Couldn't reach the network.")
        }
    }

    private fun le(v: Long, n: Int) = ByteArray(n) { i -> (v ushr (8 * i)).toByte() }
}
