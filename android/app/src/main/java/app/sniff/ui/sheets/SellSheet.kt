package app.sniff.ui.sheets

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val PCTS = listOf(25, 50, 100)

/**
 * Sell sheet (docs/04-screens.md §6): 25 / 50 / 100%, the same honest breakdown as buying, profit on the
 * part you sell. Never blocked by a safety warning: getting out must always be possible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SellSheet(token: Token, onClose: () -> Unit, startPct: Int = 50) {
    val app = LocalApp.current
    val w = app.wallet
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var stage by remember { mutableStateOf<TradeStage>(TradeStage.Idle) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { stage !is TradeStage.Busy })
    var pct by remember { mutableIntStateOf(startPct) }
    var balanceRaw by remember { mutableStateOf<BigInteger?>(null) }
    var quote by remember { mutableStateOf<Quote?>(null) }
    var route by remember { mutableStateOf<Swap.Route?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    // Extra slippage after a "price moved" failure (0 = your normal setting).
    var minBps by remember { mutableIntStateOf(0) }
    val solPrice = app.portfolio.solPrice

    // Exact on-chain balance, so 100% sells everything (no dust, no rounding over).
    LaunchedEffect(w.address, stage is TradeStage.Done) {
        val a = w.address ?: return@LaunchedEffect
        balanceRaw = runCatching { w.tokenBalanceRaw(a, token.mint) }.getOrNull()
    }
    val sellRaw = balanceRaw?.let { if (pct == 100) it else it.multiply(BigInteger.valueOf(pct.toLong())).divide(BigInteger.valueOf(100)) }
    val sellUi = sellRaw?.toUi(token.decimals) ?: 0.0
    // Live, ready-to-sign route (Sniff's fee already out), refreshed every 10 s. Swiping signs exactly this.
    LaunchedEffect(sellRaw, retry, minBps, w.address) {
        quote = null; quoteError = null; route = null
        val raw = sellRaw ?: return@LaunchedEffect
        if (raw.signum() <= 0) return@LaunchedEffect
        delay(300)
        while (true) {
            if (stage !is TradeStage.Busy) try {
                val r = liveRoute(app, token, token.mint, SOL_MINT, raw, minBps)
                route = r; quote = r?.toQuote(); quoteError = null
            } catch (e: ApiException) {
                if (e.message == "No route") { quote = null; quoteError = "noroute" } else if (quote == null) quoteError = "Couldn't get a price. Retrying…"
            } catch (e: Swap.SwapException) { quote = null; quoteError = e.message }
            delay(if (quote == null) 3_000 else 10_000)
        }
    }

    ModalBottomSheet(onClose, sheetState = state, containerColor = Sniff.S1, dragHandle = {
        Box(Modifier.padding(top = 10.dp, bottom = 14.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge))
    }) {
        (stage as? TradeStage.Done)?.let { d -> SoldView(token, d, onClose); return@ModalBottomSheet }
        (stage as? TradeStage.Failed)?.let { f ->
            val more = Slippage.more(route?.slippageBps ?: minBps.takeIf { it > 0 } ?: 500)
            TradeFailedView(Side.SELL, f, w.network, onRetry = { stage = TradeStage.Idle; retry++ }, onClose = onClose,
                onRetryMore = { minBps = more; stage = TradeStage.Idle; retry++ }, moreLabel = Slippage.pct(more))
            return@ModalBottomSheet
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TokenAvatar(token, 36.dp)
                Text("Sell ${token.name}", Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.headlineSmall,
                    color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val heldUi = balanceRaw?.toUi(token.decimals)
            val heldUsd = heldUi?.let { h -> token.price?.let { h * it } }
            val pnlAll = heldUi?.let { Ledger.pnl(w.network, w.address, token.mint, it, token.price) }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (heldUi == null) "Checking your balance…" else "You hold ${Fmt.compact(heldUi)} ${token.symbol}" + (heldUsd?.let { " · ${Fmt.usd(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate,
                )
                pnlAll?.let { Box(Modifier.padding(start = 6.dp)) { ChangeText(it.pct, MaterialTheme.typography.bodyMedium) } }
            }

            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PCTS.forEach { p ->
                    val on = p == pct
                    Box(
                        Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (on) Sniff.Cream else Sniff.Ink)
                            .border(1.dp, if (on) Sniff.Cream else Sniff.Line, RoundedCornerShape(14.dp))
                            .clickable(role = Role.RadioButton) { if (p != pct) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); pct = p },
                        contentAlignment = Alignment.Center,
                    ) { Text("$p%", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp), color = if (on) Sniff.Ink else Sniff.Text) }
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    buildAnnotatedString { append(Fmt.compact(sellUi)); withStyle(SpanStyle(color = Sniff.Slate, fontSize = 22.sp)) { append(" ${token.symbol}") } },
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = TNUM), color = Sniff.Cream, maxLines = 1,
                )
                Text(token.price?.let { "≈ " + Fmt.usd(sellUi * it) } ?: " ", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }

            val q = quote
            if (quoteError == "noroute") {
                Row(
                    Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Danger.copy(alpha = 0.08f))
                        .border(1.5.dp, Sniff.Danger.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(14.dp),
                ) {
                    Icon(Icons.Rounded.WarningAmber, null, Modifier.size(18.dp), tint = Sniff.Danger)
                    Text(
                        "Can't sell right now: no pool will buy this token. This often means the pool was emptied. Sniff will keep checking.",
                        Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Text,
                    )
                }
            } else {
                // Sniff's fee comes out of the SOL you receive; the route's numbers are already after it.
                val get = q?.outRaw?.toUi(9)
                val fee = get?.let { it / (1 - feeBps(w.network) / 10_000.0) - it }
                val slip = q?.slippageBps
                val least = q?.minOutRaw?.toUi(9)
                val pos = Ledger.position(w.network, w.address, token.mint)
                // Profit only on the part Sniff knows the cost of (tokens from elsewhere have no known cost).
                val knownSold = pos?.let { minOf(sellUi, it.tracked) } ?: 0.0
                val partial = pos != null && sellUi > pos.tracked * 1.001
                val profit = if (pos != null && knownSold > 0 && pos.costUsd > 0 && get != null && solPrice != null && sellUi > 0) {
                    get * solPrice * (knownSold / sellUi) - pos.costUsd * (knownSold / pos.tracked)
                } else null
                Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Ink).padding(horizontal = 14.dp, vertical = 4.dp)) {
                    Line("You get about", get?.let { "${Fmt.sol(it)} SOL" } ?: "…", strong = true)
                    Line("Price impact", q?.impactPct?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "…",
                        color = q?.impactPct?.let { if (it > 10) Sniff.Danger else if (it > 3) Sniff.Careful else null })
                    Line("Slippage", slip?.let { Slippage.label(w.network, it, minBps) } ?: "…")
                    Line("Sniff fee (${feeBps(w.network) / 100.0}%)", fee?.let { "${Fmt.sol(it)} SOL" } ?: "…")
                    Line("Network fee", "~0.00008 SOL")
                    Line("You get at least", least?.let { "${Fmt.sol(it)} SOL" } ?: "…", last = profit == null)
                    if (profit != null) Line((if (profit >= 0) "Profit" else "Loss") + if (partial) " (part bought in Sniff)" else " on this part",
                        (if (profit >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(profit)), last = true, color = if (profit >= 0) Sniff.Up else Sniff.Down)
                }
                quoteError?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful) }
            }

            when (val st = stage) {
                is TradeStage.Busy -> TradeProgress(st, Sniff.Cream)
                else -> {
                    // Sell is cream, never orange: it must never look like a buy. Never blocked by safety checks.
                    SwipeToConfirm(
                        label = if (pct == 100) "Swipe to sell all" else "Swipe to sell $pct%",
                        color = Sniff.Cream, onColor = Sniff.Ink,
                        enabled = q != null && sellRaw != null && sellRaw.signum() > 0,
                        onConfirm = {
                            val raw = sellRaw ?: return@SwipeToConfirm
                            if (q == null) return@SwipeToConfirm
                            stage = TradeStage.Busy(2, "Approve in your wallet")
                            app.bg.launch {
                                stage = runTrade(app, token, Side.SELL, raw, route, minBps) { stage = it }
                                haptic.performHapticFeedback(if (stage is TradeStage.Done) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                            }
                        },
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = Sniff.Slate)
                Text("Your wallet will ask you to approve. Sniff never holds your keys.", Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }
        }
    }
}

@Composable
private fun SoldView(token: Token, d: TradeStage.Done, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ResultBadge(Sniff.Ok)
        Text("Sold.", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium, color = Sniff.Cream)
        Text("${Fmt.sol(d.solAmount)} SOL is back in your wallet", Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
        Column(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Ink).padding(horizontal = 14.dp, vertical = 4.dp)) {
            Line("Sold", "${Fmt.compact(d.tokenAmount)} ${token.symbol}")
            Line("Received", "${Fmt.sol(d.solAmount)} SOL", strong = true)
            Line("Sniff fee (taken out)", "${Fmt.sol(d.feeSol)} SOL")
            d.realizedUsd?.let { r ->
                Line(if (r >= 0) "Profit on this sale" else "Loss on this sale", (if (r >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(r)),
                    color = if (r >= 0) Sniff.Up else Sniff.Down)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (d.network == Network.FORK) "Transaction · test fork" else "Transaction", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
                CopyAddress(d.signature, color = Sniff.Text)
            }
        }
        val wallet = LocalApp.current.wallet.address
        val share = remember(d.signature) { soldPnl(token, d, wallet) }
        var sharing by remember { mutableStateOf(false) }
        if (share != null) PrimaryButton("Share your P&L", { sharing = true }, Modifier.padding(top = 20.dp).fillMaxWidth(),
            icon = androidx.compose.material.icons.Icons.Rounded.IosShare)
        androidx.compose.material3.TextButton(onClose, Modifier.padding(top = if (share != null) 4.dp else 20.dp).fillMaxWidth().height(52.dp)) {
            Text("Done", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
        }
        if (sharing && share != null) PnlShareSheet(share) { sharing = false }
    }
}
