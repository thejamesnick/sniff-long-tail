package app.sniff.data

import app.sniff.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class Position(val token: Token, val amount: Double, val valueUsd: Double?)

/** The connected wallet's SOL + tokens with live prices. Shared by Portfolio, Token page and Buy sheet. */
class PortfolioModel(private val wallet: Wallet) {
    var sol by mutableStateOf<Double?>(null); private set
    var solPrice by mutableStateOf<Double?>(null); private set
    var positions by mutableStateOf<List<Position>?>(null); private set
    var usdc by mutableStateOf<Double?>(null); private set
    /** Every token account, empty ones too (for "Get your SOL back"). */
    var accounts by mutableStateOf<List<TokenAccount>>(emptyList()); private set
    var error by mutableStateOf<String?>(null); private set
    private val meta = mutableMapOf<String, Token>()
    /** SOL and USDC token info (real icons come from Jupiter's token list, like every other coin). */
    var solToken by mutableStateOf<Token?>(null); private set
    var usdcToken by mutableStateOf<Token?>(null); private set

    val totalUsd: Double?
        get() {
            val s = sol ?: return null
            val sp = solPrice ?: return null
            return s * sp + (usdc ?: 0.0) + (positions ?: emptyList()).sumOf { it.valueUsd ?: 0.0 }
        }

    /** SOL/USDC token info for icons, even before a wallet is connected. */
    suspend fun loadBasics() {
        if (solToken != null && usdcToken != null) return
        runCatching { Jupiter.search("$SOL_MINT,$USDC_MINT") }.getOrNull()?.forEach { meta[it.mint] = it }
        solToken = meta[SOL_MINT]; usdcToken = meta[USDC_MINT]
    }

    /** Manual retry: drop the error so the screen shows loading again, then fetch. */
    suspend fun retry() { error = null; refresh() }

    /** Name, symbol and icon for any mint the wallet has an account for. */
    fun known(mint: String): Token? = meta[mint]

    fun held(mint: String) = positions?.firstOrNull { it.token.mint == mint }

    fun reset() { sol = null; positions = null; error = null; accounts = emptyList() }

    private var boundTo: Pair<String?, Network>? = null
    /** Clears balances only when the wallet or network really changed, not on every visit. */
    fun bind(address: String?, network: Network) {
        if (boundTo != (address to network)) { boundTo = address to network; reset() }
    }

    suspend fun refresh() {
        val addr = wallet.address ?: run { reset(); return }
        try {
            val s = wallet.solBalance(addr)
            val accts = wallet.tokenAccounts(addr)
            val hs = holdingsOf(accts).filter { it.mint != SOL_MINT }
            // Empty accounts too, so "Get your SOL back" can show real names.
            val missing = (listOf(SOL_MINT, USDC_MINT) + accts.map { it.mint }).distinct().filter { it !in meta }
            if (missing.isNotEmpty()) Jupiter.search(missing.take(100).joinToString(",")).forEach { meta[it.mint] = it }
            val prices = Jupiter.prices(listOf(SOL_MINT) + hs.map { it.mint })
            sol = s
            accounts = accts
            solToken = meta[SOL_MINT]; usdcToken = meta[USDC_MINT]
            usdc = hs.firstOrNull { it.mint == USDC_MINT }?.amount ?: 0.0
            solPrice = prices[SOL_MINT] ?: solPrice
            positions = hs.filter { it.mint != USDC_MINT }.map { h ->
                val t = meta[h.mint] ?: Token(h.mint, Fmt.shortAddress(h.mint), "?", null, 6, null, null, null, null, null, null, false, null, null, null, false, null, null)
                val p = prices[h.mint] ?: t.price
                Position(t.copy(price = p), h.amount, p?.let { it * h.amount })
            }.sortedByDescending { it.valueUsd ?: -1.0 }
            error = null
        } catch (e: ApiException) {
            error = e.message
        }
    }
}
