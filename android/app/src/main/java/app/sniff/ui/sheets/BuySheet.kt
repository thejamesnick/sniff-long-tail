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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val QUICK = listOf(0.1, 0.25, 0.5, 1.0)
private val QUICK_USD = listOf(1.0, 2.0, 5.0, 10.0)
/** Rent for a new token account (SPL Token, 165 bytes). Comes back when the account is closed. */
private const val ACCOUNT_RENT_SOL = 0.00204
private const val NETWORK_FEE_SOL = 0.00008   // rough: base fee + priority fee; shown with "~"

/** Quick Buy from a swiped row: same sheet as the token page, with its own live sell check. */
@Composable
fun QuickBuySheet(t: Token, onClose: () -> Unit) {
    LaunchedEffect(t.mint) {
        if (Cache.sells[t.mint]?.fresh(60_000) != true) Cache.sells[t.mint] = Cache.Entry(Safety.sellCheck(Cache.tokens[t.mint] ?: t))
    }
    val tok = Cache.tokens[t.mint] ?: t
    val sellFact = Cache.sells[t.mint]?.value
    LaunchedEffect(t.mint) {
        if (Cache.security[t.mint]?.fresh(10 * 60_000) == true) return@LaunchedEffect
        runCatching { Gecko.security(t.mint) }.getOrNull()?.let { Cache.security[t.mint] = Cache.Entry(it) }
    }
    val sec = Cache.security[t.mint]?.value
    val facts = listOfNotNull(sellFact) + Safety.facts(Safety.merge(tok, sec)) + Safety.extra(sec)
    BuySheet(tok, facts, if (sellFact == null) null else Safety.badge(facts), onClose = onClose)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuySheet(token: Token, facts: List<Fact>, level: Level?, preset: BuyPreset? = null, onClose: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf<TradeStage>(TradeStage.Idle) }
    // While a buy is in flight the sheet can't be swiped away (the result would be lost).
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { stage !is TradeStage.Busy })
    // The amount is typed text (tap the big number), chips just fill it in.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Type in dollars (default) or SOL. Either way the trade is paid in SOL.
    var inUsd by remember { mutableStateOf(preset?.inUsd ?: BuyDefaults.inUsd(ctx)) }
    var solPrice by remember { mutableStateOf(app.portfolio.solPrice) }
    var text by remember { mutableStateOf(preset?.let { if (it.inUsd) Fmt.plain(it.amount) else Fmt.sol(it.amount) } ?: if (inUsd) Fmt.plain(BuyDefaults.usd(ctx)) else Fmt.sol(BuyDefaults.get(ctx))) }
    val typed = text.toDoubleOrNull()?.takeIf { it > 0 } ?: 0.0
    // SOL going into the trade, rounded to 6 decimals so small price ticks don't restart the quote.
    val amount = if (inUsd) solPrice?.let { kotlin.math.round(typed / it * 1e6) / 1e6 } ?: 0.0 else typed
    val newAccount = app.wallet.address != null && app.portfolio.positions != null && app.portfolio.held(token.mint) == null
    val haptic = LocalHapticFeedback.current
    val balance = app.portfolio.sol
    val maxBuy = balance?.let { (it - 0.01).coerceAtLeast(0.0) }      // keep a little SOL for fees
    val tooMuch = balance != null && amount + 0.002 + (if (newAccount) ACCOUNT_RENT_SOL else 0.0) > balance
    var quote by remember { mutableStateOf<Quote?>(null) }
    var route by remember { mutableStateOf<Swap.Route?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    var understood by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    // Extra slippage after a "price moved" failure (0 = your normal setting).
    var minBps by remember { mutableStateOf(0) }
    val danger = level == Level.DANGER
    val dangers = facts.filter { it.level == Level.DANGER }
    val fee = amount * feeBps(app.wallet.network) / 10_000

    LaunchedEffect(Unit) {
        app.portfolio.loadBasics()
        if (app.wallet.address != null && app.portfolio.sol == null) app.portfolio.refresh()
        if (solPrice == null) solPrice = app.portfolio.solPrice ?: runCatching { Jupiter.prices(listOf(SOL_MINT))[SOL_MINT] }.getOrNull()
    }
    // A live, ready-to-sign route, refreshed every 10 s while you look. Swiping signs exactly this
    // (no second trip to Jupiter), so the wallet opens at once and the price can't wander off first.
    LaunchedEffect(amount, retry, minBps, app.wallet.address) {
        quote = null; quoteError = null; route = null
        if (amount <= 0) return@LaunchedEffect
        delay(400)
        while (true) {
            if (stage !is TradeStage.Busy) try {
                val r = liveRoute(app, token, SOL_MINT, token.mint, amount.toRaw(9), minBps)
                route = r
                // Not connected yet: plain quote of what goes into the swap (the amount minus Sniff's fee).
                quote = r?.toQuote() ?: Jupiter.quote(SOL_MINT, token.mint, (amount - fee).toRaw(9)).let { q ->
                    // No wallet yet, so no live route: show the slippage Sniff would ask for (Auto's estimate shows once connected).
                    val bps = Slippage.request(app.wallet.network, token, minBps) ?: 50
                    q.copy(slippageBps = bps, minOutRaw = q.outRaw.multiply(java.math.BigInteger.valueOf((10_000 - bps).toLong())).divide(java.math.BigInteger.valueOf(10_000)))
                }
                quoteError = null
            } catch (e: ApiException) {
                if (e.message == "No route") { quote = null; quoteError = "No pool will sell this token right now." }
                else if (quote == null) quoteError = "Couldn't get a price. Retrying…"
            } catch (e: Swap.SwapException) { quote = null; quoteError = e.message }
            delay(if (quote == null) 3_000 else 10_000)
        }
    }

    ModalBottomSheet(onClose, sheetState = state, containerColor = Sniff.S1, dragHandle = {
        Box(Modifier.padding(top = 10.dp, bottom = 14.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge))
    }) {
        (stage as? TradeStage.Done)?.let { done ->
            BoughtView(token, done, onPortfolio = { onClose(); app.goToPortfolio() }, onClose = onClose)
            return@ModalBottomSheet
        }
        (stage as? TradeStage.Failed)?.let { f ->
            val more = Slippage.more(route?.slippageBps ?: minBps.takeIf { it > 0 } ?: 500)
            TradeFailedView(Side.BUY, f, app.wallet.network, onRetry = { stage = TradeStage.Idle; retry++ }, onClose = onClose,
                onRetryMore = { minBps = more; stage = TradeStage.Idle; retry++ }, moreLabel = Slippage.pct(more))
            return@ModalBottomSheet
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TokenAvatar(token, 36.dp)
                Text("Buy ${token.name}", Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.headlineSmall,
                    color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
                SafetyBadge(level)
            }

            if (danger) {
                Column(
                    Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Danger.copy(alpha = 0.08f))
                        .border(1.5.dp, Sniff.Danger.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(14.dp),
                ) {
                    Text(
                        "Sniff found ${dangers.size} serious problem${if (dangers.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = Sniff.Danger,
                    )
                    dangers.forEach { f ->
                        Row(Modifier.padding(top = 10.dp)) {
                            Icon(f.level.icon(), null, Modifier.size(18.dp), tint = Sniff.Danger)
                            Text(
                                buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(f.title + ". ") }; append(f.why) },
                                Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Text,
                            )
                        }
                    }
                }
            }

            // Pay with
            Row(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sniff.Ink).padding(4.dp)) {
                Row(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(Sniff.S3).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    app.portfolio.solToken?.let { TokenAvatar(it, 24.dp) }
                    Text("Pay with SOL", Modifier.padding(start = 10.dp).weight(1f), style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
                    Text(balance?.let { "Balance ${Fmt.sol(it)}" } ?: if (app.wallet.address != null) "Loading…" else "Not connected", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
                }
            }

            Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // Tap the number to type any amount. " SOL" is drawn as a suffix, so the field keeps its natural width.
                BasicTextField(
                    text, { v -> if (v.length <= 10 && v.matches(Regex(if (inUsd) "^\\d*[.]?\\d{0,2}$" else "^\\d*[.]?\\d{0,6}$"))) text = v },
                    singleLine = true, cursorBrush = SolidColor(Sniff.Orange),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = TNUM, color = Sniff.Cream, textAlign = TextAlign.Center),
                    visualTransformation = if (inUsd) UsdPrefix else SolSuffix,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = if (inUsd) "Amount in dollars" else "Amount in SOL" },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            tooMuch -> "More than your balance"
                            inUsd -> if (solPrice == null) "Getting the SOL price…" else "≈ ${Fmt.sol(amount)} SOL"
                            else -> solPrice?.let { "≈ " + Fmt.usd(amount * it) } ?: " "
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM), color = if (tooMuch) Sniff.Careful else Sniff.Slate,
                    )
                    // Switch what you type in. Keeps the same value.
                    Text(
                        if (inUsd) "Type in SOL" else "Type in $",
                        Modifier.padding(start = 10.dp).clip(RoundedCornerShape(8.dp)).clickable {
                            val p = solPrice ?: return@clickable
                            text = if (inUsd) Fmt.sol(amount) else Fmt.plain(kotlin.math.round(amount * p * 100) / 100)
                            inUsd = !inUsd; BuyDefaults.setInUsd(ctx, inUsd)
                        }.padding(horizontal = 8.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium, color = Sniff.Orange,
                    )
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Chips in the unit you type in; Max is always your SOL minus a little for fees.
                val chips = if (inUsd) QUICK_USD.map { "$" + Fmt.plain(it) to it } else QUICK.map { Fmt.sol(it) to it }
                val maxIn = maxBuy?.takeIf { it > 0 }?.let { m -> if (inUsd) solPrice?.let { kotlin.math.floor(m * it * 100) / 100 } else m }
                (chips + listOfNotNull(maxIn?.let { "Max" to it })).forEach { (label, q) ->
                    val on = kotlin.math.abs(q - typed) < 1e-9
                    Box(
                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) Sniff.OrangeTint else Color.Transparent)
                            .border(1.dp, if (on) Sniff.Orange else Sniff.Edge, RoundedCornerShape(12.dp))
                            .clickable(role = Role.RadioButton) {
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                text = when {
                                    inUsd -> Fmt.plain(q)
                                    label == "Max" -> String.format(java.util.Locale.US, "%.4f", q).trimEnd('0').trimEnd('.')
                                    else -> Fmt.sol(q)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (on) Sniff.Orange else Sniff.Text) }
                }
            }

            // The honest breakdown
            val q = quote
            Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Ink).padding(horizontal = 14.dp, vertical = 4.dp)) {
                fun out(raw: java.math.BigInteger) = "${Fmt.compact(raw.toUi(token.decimals))} ${token.symbol}"
                Line("You get about", q?.let { out(it.outRaw) } ?: quoteError?.let { "—" } ?: "…", strong = true)
                Line("Price impact", q?.impactPct?.let { String.format(java.util.Locale.US, "%.1f%%", it) } ?: "…",
                    color = q?.impactPct?.let { if (it > 10) Sniff.Danger else if (it > 3) Sniff.Careful else null })
                Line("Slippage", q?.let { Slippage.label(app.wallet.network, it.slippageBps, minBps) } ?: "…",
                    color = q?.let { if (it.slippageBps >= 1_000) Sniff.Careful else null })
                Line("Sniff fee (${feeBps(app.wallet.network) / 100.0}%)", "${Fmt.sol(fee)} SOL")
                Line("Network fee", "~${Fmt.sol(NETWORK_FEE_SOL)} SOL")
                // First time holding this token: Solana charges rent for its account (you get it back when it's closed).
                if (newAccount) Line("New token account", "~${Fmt.sol(ACCOUNT_RENT_SOL)} SOL · refundable")
                // Worst case after the slippage we actually send.
                Line("You get at least", q?.let { out(it.minOutRaw) } ?: "…", last = true)
            }
            quoteError?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful) }
            // Tiny buys: the one-time account rent is a big slice. Say so, honestly.
            if (newAccount && amount > 0 && amount < ACCOUNT_RENT_SOL * 20) Text(
                "On a buy this small, the token account (~${solPrice?.let { Fmt.usd(ACCOUNT_RENT_SOL * it) } ?: "${Fmt.sol(ACCOUNT_RENT_SOL)} SOL"}) is a big share. " +
                    "You get it back later with Portfolio → Get your SOL back.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful,
            )

            if (danger) {
                Row(
                    Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(understood, role = Role.Checkbox) { haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); understood = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (understood) Sniff.Danger else Color.Transparent)
                            .border(2.dp, Sniff.Danger, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) { if (understood) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = Sniff.Ink) }
                    Text("I understand I could lose all of this.", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Cream)
                }
            }

            val canBuy = q != null && amount > 0 && !tooMuch && (!danger || understood)
            when (val st = stage) {
                is TradeStage.Busy -> TradeProgress(st)
                else -> {
                    // First buy in Sniff: say how the swipe works, once (it goes away after a trade is recorded).
                    if (Ledger.trades(app.wallet.network, app.wallet.address).isEmpty()) Row(
                        Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sniff.OrangeTint).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NoseMark(18.dp)
                        Text("First buy? Drag the circle all the way right, then approve in your wallet. Nothing moves until you approve.",
                            Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Text)
                    }
                    SwipeToConfirm(
                        label = if (danger) "Swipe to buy anyway" else if (inUsd) "Swipe to buy $" + Fmt.plain(typed) else "Swipe to buy ${Fmt.sol(amount)} SOL",
                        color = if (danger) Sniff.Danger else Sniff.Orange,
                        onColor = if (danger) Sniff.Ink else Sniff.OnOrange,
                        enabled = canBuy,
                        onConfirm = {
                            if (q == null) return@SwipeToConfirm
                            stage = TradeStage.Busy(2, "Approve in your wallet")
                            app.bg.launch {
                                stage = runTrade(app, token, Side.BUY, amount.toRaw(9), route, minBps) { stage = it }
                                haptic.performHapticFeedback(if (stage is TradeStage.Done) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                            }
                        },
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
            if (danger) TextButton(onClose, Modifier.fillMaxWidth().height(48.dp)) { Text("Don't buy", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream) }
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = Sniff.Slate)
                Text("Your wallet will ask you to approve. Sniff never holds your keys.", Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }
        }
    }
}

@Composable
fun Line(label: String, value: String, strong: Boolean = false, last: Boolean = false, color: Color? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
        Text(
            value, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM,
                fontSize = if (strong) 15.sp else 14.sp),
            color = color ?: if (strong) Sniff.Cream else Sniff.Text, textAlign = TextAlign.End, maxLines = 1,
        )
    }
    if (!last) HorizontalDivider(color = Color(0xFF151E28))
}

/** Shows "$" before the typed number, without it being part of the text. */
private object UsdPrefix : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val out = buildAnnotatedString {
            withStyle(SpanStyle(color = Sniff.Slate)) { append("$") }
            append(text.text.ifEmpty { "0" })
        }
        val n = text.text.length
        return androidx.compose.ui.text.input.TransformedText(out, object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + 1
            override fun transformedToOriginal(offset: Int) = (offset - 1).coerceIn(0, n)
        })
    }
}

/** Shows " SOL" after the typed number, in slate, without it being part of the text. */
private object SolSuffix : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val out = buildAnnotatedString {
            append(text.text.ifEmpty { "0" })
            withStyle(SpanStyle(color = Sniff.Slate, fontSize = 24.sp)) { append(" SOL") }
        }
        val n = text.text.length
        return androidx.compose.ui.text.input.TransformedText(out, object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(n)
        })
    }
}

@Composable
private fun BoughtView(token: Token, d: TradeStage.Done, onPortfolio: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ResultBadge(Sniff.Ok)
        Text("Bought. Good sniffing.", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium, color = Sniff.Cream)
        Text("You got ${Fmt.compact(d.tokenAmount)} ${token.symbol}", Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
        Column(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Ink).padding(horizontal = 14.dp, vertical = 4.dp)) {
            Line("Paid", "${Fmt.sol(d.solAmount)} SOL")
            Line("Received", "${Fmt.compact(d.tokenAmount)} ${token.symbol}", strong = true)
            Line("Sniff fee (included)", "${Fmt.sol(d.feeSol)} SOL")
            Line("Network fee", "${Fmt.sol(d.networkFeeSol)} SOL")
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (d.network == Network.FORK) "Transaction · test fork" else "Transaction", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
                CopyAddress(d.signature, color = Sniff.Text)
            }
        }
        ReminderChips(token, Modifier.padding(top = 16.dp).fillMaxWidth())
        PrimaryButton("View in portfolio", onPortfolio, Modifier.padding(top = 20.dp).fillMaxWidth())
        TextButton(onClose, Modifier.fillMaxWidth().height(48.dp)) { Text("Done", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream) }
    }
}
