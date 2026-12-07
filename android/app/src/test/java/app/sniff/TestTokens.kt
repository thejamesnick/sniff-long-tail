package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*

/** A token with safe defaults; override only what a test cares about. */
fun token(
    mint: String = "Mint1111111111111111111111111111111111111111",
    name: String = "Test", symbol: String = "TEST", decimals: Int = 6, price: Double? = 1.0,
    mcap: Double? = 1_000_000.0, liquidity: Double? = 2_000_000.0, createdAt: Long? = 0L,
    mintDisabled: Boolean? = true, freezeDisabled: Boolean? = true, topHoldersPct: Double? = 10.0,
    token2022: Boolean = false, change24h: Double? = 0.0, launchpad: String? = null, graduated: Boolean = true,
) = Token(mint, name, symbol, null, decimals, price, mcap, liquidity, 1000, createdAt, launchpad, graduated,
    mintDisabled, freezeDisabled, topHoldersPct, token2022, change24h, null)

const val DAY = 86_400_000L

/** Reads the instructions (program, data) out of a v0 transaction made by Swap.compileV0. */
fun decodeIxs(tx: ByteArray): List<Pair<String, ByteArray>> {
    var i = 0
    fun cu(): Int { var v = 0; var s = 0; while (true) { val b = tx[i++].toInt() and 0xff; v = v or ((b and 0x7f) shl s); if (b < 0x80) return v; s += 7 } }
    val sigs = cu(); i += 64 * sigs + 1 + 3
    val keys = (0 until cu()).map { Base58.encode(tx.copyOfRange(i, i + 32)).also { i += 32 } }
    i += 32
    return (0 until cu()).map {
        val prog = keys[tx[i++].toInt() and 0xff]
        val n = cu(); i += n
        val d = cu(); val data = tx.copyOfRange(i, i + d); i += d
        prog to data
    }
}
