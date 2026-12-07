package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** The transaction we hand to the wallet must be byte-exact. These decode what compile() produces. */
class SwapTest {
    private val payer = "GjJyeC1r2RgkuoCWMyPYkCWSGSGLcz266EaAkLA27AhL"
    private val cb = "ComputeBudget111111111111111111111111111111"
    private val sys = "11111111111111111111111111111111"
    private val other = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"

    /** Minimal v0 message reader: header, static keys, instructions (program index + data). */
    private class Msg(val signers: Int, val keys: List<String>, val ixs: List<Pair<String, ByteArray>>)
    private fun decode(tx: ByteArray): Msg {
        var i = 0
        fun cu(): Int { var v = 0; var s = 0; while (true) { val b = tx[i++].toInt() and 0xff; v = v or ((b and 0x7f) shl s); if (b < 0x80) return v; s += 7 } }
        val sigs = cu(); i += 64 * sigs
        assertEquals(0x80, tx[i++].toInt() and 0xff)          // v0
        val signers = tx[i++].toInt(); i += 2
        val keys = (0 until cu()).map { Base58.encode(tx.copyOfRange(i, i + 32)).also { i += 32 } }
        i += 32                                                  // blockhash
        val ixs = (0 until cu()).map {
            val prog = keys[tx[i++].toInt() and 0xff]
            val n = cu(); i += n
            val d = cu(); val data = tx.copyOfRange(i, i + d); i += d
            prog to data
        }
        return Msg(signers, keys, ixs)
    }

    private fun route(ixs: List<Swap.Ix>) = Swap.Route("a", "b", BigInteger.ONE, payer, BigInteger.ONE, BigInteger.ONE, 50, null, ixs, emptyList())

    @Test fun base58RoundTrip() {
        val bytes = Base58.decode(payer)
        assertEquals(32, bytes.size)
        assertEquals(payer, Base58.encode(bytes))
        assertEquals(sys, Base58.encode(ByteArray(32)))
    }

    @Test fun payerIsFirstAndOnlySigner() {
        val m = decode(Swap.compileV0(payer, listOf(Swap.Ix(sys, listOf(Triple(other, false, true)), byteArrayOf(1))), emptyList(), ByteArray(32)))
        assertEquals(1, m.signers)
        assertEquals(payer, m.keys[0])
    }

    @Test fun computeLimitIsAddedFirst() {
        val price = Swap.Ix(cb, emptyList(), byteArrayOf(3) + le(2_000, 8))
        val m = decode(Swap.compile(route(listOf(price)), ByteArray(32), cuLimit = 250_000))
        assertEquals(2, m.ixs.size)
        assertEquals(cb, m.ixs[0].first)
        assertArrayEquals(byteArrayOf(2) + le(250_000, 4), m.ixs[0].second)
        assertArrayEquals(byteArrayOf(3) + le(2_000, 8), m.ixs[1].second)   // normal price untouched
    }

    @Test fun spikedPriorityPriceIsCapped() {
        val price = Swap.Ix(cb, emptyList(), byteArrayOf(3) + le(900_000_000, 8))
        val m = decode(Swap.compile(route(listOf(price)), ByteArray(32)))
        assertArrayEquals(byteArrayOf(3) + le(5_000_000, 8), m.ixs[0].second)
    }

    @Test(expected = Swap.SwapException::class) fun oversizedTransactionIsRefused() {
        val big = (0 until 60).map { Swap.Ix(sys, listOf(Triple(Base58.encode(ByteArray(32) { b -> (it + b + 1).toByte() }), false, true)), ByteArray(8)) }
        Swap.compile(route(big), ByteArray(32))
    }

    @Test fun slippageErrorsAreRecognised() {
        assertTrue(Swap.isSlippage("""{"InstructionError":[3,{"Custom":6001}]}"""))
        assertTrue(Swap.isSlippage("custom program error: 0x1771"))
        assertFalse(Swap.isSlippage("insufficient funds"))
        assertEquals("The price moved more than your slippage allows.", Swap.explain("Custom 6001"))
        assertEquals("Not enough SOL for this buy and its fees.", Swap.explain("insufficient lamports"))
    }

    private fun le(v: Long, n: Int) = ByteArray(n) { i -> (v ushr (8 * i)).toByte() }
}
