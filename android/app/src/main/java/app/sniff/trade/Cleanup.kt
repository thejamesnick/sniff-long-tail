package app.sniff.trade

import app.sniff.*
import app.sniff.data.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.math.BigInteger
import kotlinx.coroutines.launch

/**
 * "Get your SOL back" (S16). Every token account locks ~0.002 SOL of rent. Dead and dust tokens pile up,
 * so Sniff offers to burn what's left in them (worth under $1) and close the accounts, which returns
 * that SOL to the wallet. Free: no Sniff fee. Only the System-free token programs' own Burn + CloseAccount.
 */
object Cleanup {
    const val SMALL_USD = 1.0
    private const val PER_TX = 8
    const val MAX_TX = 3

    data class Junk(val account: TokenAccount, val token: Token, val valueUsd: Double?) {
        val empty get() = account.amountRaw.signum() == 0
    }

    /** Accounts worth closing: empty, or under $1 (or no price at all). Never SOL, USDC, or locked accounts. */
    fun candidates(accounts: List<TokenAccount>, positions: List<Position>?, known: (String) -> Token? = { null }): List<Cleanup.Junk> {
        val byMint = positions.orEmpty().associateBy { it.token.mint }
        return accounts.filter { !it.locked && it.mint != SOL_MINT && it.mint != USDC_MINT }.mapNotNull { a ->
            val p = byMint[a.mint]
            val price = p?.token?.price
            val value = price?.let { it * a.amount }
            if (a.amountRaw.signum() == 0 || value == null || value < SMALL_USD) {
                val token = p?.token ?: known(a.mint) ?: Cache.tokens[a.mint] ?: unknownToken(a.mint)
                Junk(a, token, if (a.amountRaw.signum() == 0) 0.0 else value)
            } else null
        }.sortedWith(compareBy<Junk> { !it.empty }.thenBy { it.valueUsd ?: 0.0 })
    }

    fun max() = PER_TX * MAX_TX

    /** Burn (if anything's left) + close, [PER_TX] accounts per transaction. The rent goes back to [owner]. */
    fun transactions(owner: String, junk: List<Cleanup.Junk>, blockhash: ByteArray): List<ByteArray> =
        junk.chunked(PER_TX).map { chunk ->
            val ixs = chunk.flatMap { j ->
                val a = j.account
                buildList {
                    if (a.amountRaw.signum() > 0) add(Swap.Ix(a.program,
                        listOf(Triple(a.address, false, true), Triple(a.mint, false, true), Triple(owner, true, false)),
                        byteArrayOf(8) + u64(a.amountRaw)))
                    add(Swap.Ix(a.program,
                        listOf(Triple(a.address, false, true), Triple(owner, false, true), Triple(owner, true, false)),
                        byteArrayOf(9)))
                }
            }
            Swap.compileV0(owner, ixs, emptyList(), blockhash)
        }

    private fun u64(v: BigInteger): ByteArray {
        val be = v.toByteArray().let { if (it.size > 8) it.copyOfRange(it.size - 8, it.size) else it }
        return ByteArray(8) { i -> if (i < be.size) be[be.size - 1 - i] else 0 }
    }

    private fun unknownToken(mint: String) =
        Token(mint, Fmt.shortAddress(mint), "?", null, 6, null, null, null, null, null, null, false, null, null, null, false, null, null)
}
