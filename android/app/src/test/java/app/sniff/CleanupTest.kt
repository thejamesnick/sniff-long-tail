package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

/** "Get your SOL back" burns tokens for good, so what it picks and what it signs must be exact. */
class CleanupTest {
    private val owner = "GjJyeC1r2RgkuoCWMyPYkCWSGSGLcz266EaAkLA27AhL"
    private fun acct(n: Int, mint: String, raw: Long, locked: Boolean = false) =
        TokenAccount(Base58.encode(ByteArray(32) { (n + 1).toByte() }), mint, TOKEN_PROGRAM, BigInteger.valueOf(raw), raw / 1e6, 2_039_280, locked)

    @Test fun picksEmptyAndDustOnly() {
        val dust = token(mint = "Dust1111111111111111111111111111111111111111", price = 0.001)
        val good = token(mint = "Good1111111111111111111111111111111111111111", price = 1.0)
        val accounts = listOf(
            acct(1, dust.mint, 1_000_000),          // 1 token × $0.001 → dust
            acct(2, good.mint, 50_000_000),         // 50 × $1 → keep
            acct(3, "Empty111111111111111111111111111111111111111", 0),
            acct(4, SOL_MINT, 0), acct(5, USDC_MINT, 0),
            acct(6, "Lock1111111111111111111111111111111111111111", 0, locked = true),
        )
        val positions = listOf(Position(dust, 1.0, 0.001), Position(good, 50.0, 50.0))
        val picked = Cleanup.candidates(accounts, positions).map { it.account.mint }
        assertEquals(setOf(dust.mint, "Empty111111111111111111111111111111111111111"), picked.toSet())
        assertEquals("Empty111111111111111111111111111111111111111", picked.first())   // empty ones first
    }

    @Test fun burnThenCloseWithExactAmounts() {
        val j = Cleanup.Junk(acct(1, "Dust1111111111111111111111111111111111111111", 1_234_567), token(), 0.1)
        val ixs = decodeIxs(Cleanup.transactions(owner, listOf(j), ByteArray(32)).single())
        assertEquals(2, ixs.size)
        assertEquals(TOKEN_PROGRAM, ixs[0].first)
        assertArrayEquals(byteArrayOf(8) + ByteArray(8) { i -> (1_234_567L ushr (8 * i)).toByte() }, ixs[0].second)   // Burn, exact amount
        assertArrayEquals(byteArrayOf(9), ixs[1].second)                                                                // CloseAccount
    }

    @Test fun emptyAccountIsOnlyClosed() {
        val j = Cleanup.Junk(acct(1, "Empty111111111111111111111111111111111111111", 0), token(), 0.0)
        val ixs = decodeIxs(Cleanup.transactions(owner, listOf(j), ByteArray(32)).single())
        assertEquals(1, ixs.size)
        assertArrayEquals(byteArrayOf(9), ixs[0].second)
    }

    @Test fun eightAccountsPerTransaction() {
        val many = (1..17).map { Cleanup.Junk(acct(it, "Mint$it".padEnd(44, '1'), 0), token(), 0.0) }
        assertEquals(3, Cleanup.transactions(owner, many, ByteArray(32)).size)
    }
}
