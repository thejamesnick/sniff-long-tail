package app.sniff.ui.screens

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.bot.Bag
import app.sniff.bot.Bot
import app.sniff.bot.BotLog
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortfolioScreen(pad: PaddingValues, onOpen: (Token) -> Unit) {
    val app = LocalApp.current
    val wallet = app.wallet
    val model = app.portfolio
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(false) }
    var openRow by remember { mutableStateOf<String?>(null) }
    var sellFor by remember { mutableStateOf<Token?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var buyFor by remember { mutableStateOf<Token?>(null) }
    var showActivity by remember { mutableStateOf(false) }
    var showSmall by remember { mutableStateOf(false) }
    var cleanup by remember { mutableStateOf<List<Cleanup.Junk>?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(wallet.address, wallet.network) {
        model.bind(wallet.address, wallet.network)   // keeps balances when you just switch tabs
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (wallet.address != null) { model.refresh(); delay(12_000) }
        }
    }

    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 } }
    val total = model.totalUsd
    Column(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
    // Pinned top bar. Once the big total scrolls away, it shows in the bar.
    Column(Modifier.fillMaxWidth().background(Sniff.Ink).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Portfolio", style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
            TotalInBar(scrolled && total != null, total)
            Spacer(Modifier.weight(1f))
            NetworkPill(wallet.network)
            if (wallet.address != null) IconButton({ showActivity = true }) { Icon(Icons.Rounded.History, "Activity", tint = Sniff.Text) }
            IconButton({ settings = true }) { Icon(Icons.Rounded.Tune, "Settings", tint = Sniff.Text) }
        }
        HorizontalDivider(color = if (scrolled) Sniff.Line else Color.Transparent)
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        if (wallet.address == null) {
            item {
                EmptyState("Connect to see your tokens", "Sniff reads your balances. Your keys stay in your wallet.") {
                    PrimaryButton(if (connecting) "Opening your wallet…" else "Connect wallet", {
                        connecting = true
                        scope.launch {
                            try { wallet.connect() } catch (e: Exception) { app.snackbar.showSnackbar(e.message ?: "Couldn't connect") }
                            connecting = false
                        }
                    }, enabled = !connecting, icon = Icons.Rounded.AccountBalanceWallet)
                }
            }
            return@LazyColumn
        }
        // Couldn't load and nothing to show yet: say why, offer Retry.
        if (model.sol == null && model.error != null) {
            item {
                EmptyState(
                    "Can't load your balances",
                    if (wallet.network == Network.FORK) "${model.error}. Start the test fork on your Mac (Surfpool on port 18899), then retry."
                    else "${model.error}. Check your connection and retry.",
                ) {
                    TextButton({ scope.launch { model.retry() } }) { Text("Retry", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
                }
            }
            return@LazyColumn
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Total value", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                if (total == null) Skeleton(200.dp, 44.dp, 10.dp, Modifier.padding(vertical = 8.dp))
                else Text(usdBig(total), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Cream)
                // Had data before but this refresh failed: keep the numbers, say they may be old.
                if (model.error != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't update. Showing your last balances.", style = MaterialTheme.typography.bodySmall, color = Sniff.Careful)
                    TextButton({ scope.launch { model.retry() } }) { Text("Retry", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
                } else {
                    // P/L across everything Sniff knows the cost of: open positions + what you already sold.
                    val trades = Ledger.trades(wallet.network, wallet.address)
                    val open = model.positions.orEmpty().mapNotNull { Ledger.pnl(wallet.network, wallet.address, it.token.mint, it.amount, it.token.price) }
                    val realized = trades.map { it.mint }.distinct().sumOf { Ledger.position(wallet.network, wallet.address, it)?.realizedUsd ?: 0.0 }
                    if (trades.isEmpty()) Text(
                        "Profit and loss appear after your first buy in Sniff.",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Dim,
                    ) else Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        val openUsd = open.sumOf { it.usd }
                        if (open.isNotEmpty()) {
                            Text("Open ", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                            Text(signedUsd(openUsd), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (openUsd >= 0) Sniff.Up else Sniff.Down)
                            Text("   ", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Sold ", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                        Text(signedUsd(realized), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (realized >= 0) Sniff.Up else Sniff.Down)
                    }
                }
            }
        }
        // Connected but nothing to trade with: show how to add SOL (the #1 first-day dead end).
        if (model.sol != null && model.sol!! < 0.01 && model.positions?.isEmpty() == true) item { AddSolCard(wallet.address!!) }
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CashCard("SOL", model.sol?.let { Fmt.sol(it) }, model.solToken, Modifier.weight(1f))
                // Sniff trades with SOL; USDC only shows up when you actually hold some.
                if ((model.usdc ?: 0.0) > 0) CashCard("USDC", model.usdc?.let { Fmt.sol(it) }, model.usdcToken, Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)) {
                Text("Tokens", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
                Text("Value", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
            }
        }
        if (model.positions == null) items(3) { SkeletonTokenRow() }
        val list = model.positions
        if (list != null && list.isEmpty()) item { EmptyState("No tokens yet", "Find one on Trending.") }
        list?.let { all ->
            // Worth $1+ up top. Dust and no-price tokens fold away under "Small balances".
            val (main, small) = all.partition { (it.valueUsd ?: 0.0) >= Cleanup.SMALL_USD }
            val row: @Composable (Position) -> Unit = { p ->
                PositionRow(p, openRow == p.token.mint, { o -> openRow = if (o) p.token.mint else null },
                    onTap = { if (openRow != null) openRow = null else onOpen(p.token) },
                    onSell = { openRow = null; sellFor = p.token }, onBuy = { openRow = null; buyFor = p.token })
            }
            if (main.isEmpty() && small.isNotEmpty()) item(key = "nomain") {
                Text("Nothing worth $1 or more right now.", Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
            }
            items(main, key = { p -> p.token.mint }) { p -> row(p) }
            if (small.isNotEmpty()) {
                item(key = "smallhdr") {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { showSmall = !showSmall }.padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Small balances · ${small.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Sniff.Slate)
                        Text(Fmt.usd(small.sumOf { it.valueUsd ?: 0.0 }), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
                        Icon(if (showSmall) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (showSmall) "Hide" else "Show",
                            Modifier.padding(start = 6.dp).size(20.dp), tint = Sniff.Slate)
                    }
                }
                if (showSmall) items(small, key = { p -> p.token.mint }) { p -> row(p) }
            }
            // Old accounts still holding rent: offer it back.
            val junk = Cleanup.candidates(model.accounts, all, model::known)
            if (junk.isNotEmpty()) item(key = "cleanup") {
                GetSolBackCard(junk) { cleanup = junk }
            }
        }
        // The bot trades from its own wallet, so its tokens aren't in the list above. Show them here too.
        val botBags = if (Bot.enabled && Bot.real) Bot.bags().filter { it.open } else emptyList()
        if (botBags.isNotEmpty()) {
            item(key = "bothdr") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Bot wallet", style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
                        Text("${botBags.size} token${if (botBags.size == 1) "" else "s"} the bot holds", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                    }
                    Text(Fmt.usd(botBags.sumOf { it.valueUsd() }), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Cream)
                }
            }
            items(botBags, key = { "bot" + it.id }) { b -> BotBagRow(b) { Cache.tokens[b.mint]?.let(onOpen) } }
        }
    }
    }

    sellFor?.let { t -> SellSheet(t, onClose = { sellFor = null }) }
    buyFor?.let { t -> QuickBuySheet(t, onClose = { buyFor = null }) }
    cleanup?.let { j -> CleanupSheet(j, onClose = { cleanup = null }) }
    if (showActivity) ActivitySheet(onOpen = { t -> showActivity = false; onOpen(t) }, onClose = { showActivity = false })

    if (settings) {
        ModalBottomSheet({ settings = false }, containerColor = Sniff.S1) {
            SettingsSheet { settings = false }
        }
    }
}

private fun usdBig(v: Double): AnnotatedString = buildAnnotatedString {
    val s = Fmt.usd(v)
    val dot = s.lastIndexOf('.')
    if (dot < 0) append(s) else { append(s.substring(0, dot)); withStyle(SpanStyle(color = Sniff.Slate)) { append(s.substring(dot)) } }
}

/** One token the bot holds: what it's worth now and how it's doing. */
@Composable
private fun BotBagRow(b: Bag, onTap: () -> Unit) {
    val tok = Cache.tokens[b.mint]
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = tok != null, onClick = onTap).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tok != null) TokenAvatar(tok, 40.dp)
        else Box(Modifier.size(40.dp).clip(CircleShape).background(Sniff.S2), contentAlignment = Alignment.Center) {
            Text(b.symbol.take(2).uppercase(), style = MaterialTheme.typography.labelMedium, color = Sniff.Cream)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(b.symbol, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Bot · ${String.format(java.util.Locale.US, "%.2f", b.multiple)}x · ${Fmt.age(b.boughtAt)} ago", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.usd(b.valueUsd()), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Cream)
            val p = b.pnlUsd()
            Text(signedUsd(p), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = if (p >= 0) Sniff.Up else Sniff.Down)
        }
    }
}

@Composable
fun NetworkPill(n: Network) {
    if (BuildConfig.SHOTS || BuildConfig.STORE) return   // store builds are mainnet only; screenshots stay clean
    val c = if (n == Network.FORK) Sniff.Orange else Sniff.Cream
    Box(Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(n.label, style = MaterialTheme.typography.labelSmall, color = c)
    }
}

@Composable
private fun CashCard(label: String, value: String?, token: Token?, modifier: Modifier) {
    Row(modifier.card().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (token != null) TokenAvatar(token, 32.dp) else Box(Modifier.size(32.dp).shimmer(16.dp))
        Column(Modifier.padding(start = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
            if (value == null) Skeleton(56.dp, 14.dp, 6.dp, Modifier.padding(top = 4.dp))
            else Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM), color = Sniff.Text)
        }
    }
}


@Composable
private fun TotalInBar(show: Boolean, total: Double?) {
    AnimatedVisibility(show, enter = fadeIn(), exit = fadeOut()) {
        Text(" · " + Fmt.usd(total ?: 0.0), style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate)
    }
}

fun signedUsd(v: Double) = (if (v >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(v))


/** Shown when the wallet has (almost) no SOL: what to do, and the address to send to. */
@Composable
private fun AddSolCard(address: String) {
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Sniff.OrangeTint)
            .border(1.dp, Sniff.Orange.copy(alpha = 0.35f), RoundedCornerShape(18.dp)).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NoseMark(22.dp)
            Text("Add SOL to start sniffing", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
        }
        Text(
            "Send SOL from an exchange or another wallet to your address below. Keep about 0.01 SOL extra for network fees.",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Text,
        )
        Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Sniff.Ink).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Your address", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            CopyAddress(address, color = Sniff.Cream)
        }
        Text("Only send SOL on Solana. Other networks can lose your money.", Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
    }
}

/** One holding. Swipe left: Sell (cream) or Buy more (orange). Tap: token page. */
@Composable
private fun PositionRow(p: Position, open: Boolean, onOpenChange: (Boolean) -> Unit, onTap: () -> Unit, onSell: () -> Unit, onBuy: () -> Unit) {
    val wallet = LocalApp.current.wallet
    val pnl = Ledger.pnl(wallet.network, wallet.address, p.token.mint, p.amount, p.token.price)
    SwipeActions(
        open = open, onOpenChange = onOpenChange,
        actions = listOf(SwipeAction("Sell", Sniff.Cream, Sniff.Ink, onSell), SwipeAction("Buy", Sniff.Orange, Sniff.OnOrange, onBuy)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 70.dp).clickable(onClick = onTap).padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TokenAvatar(p.token)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(p.token.name, style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${Fmt.compact(p.amount)} ${p.token.symbol}", style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM), color = Sniff.Slate, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(p.valueUsd?.let { v -> Fmt.usd(v) } ?: "Unknown", style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM),
                    color = if (p.valueUsd == null) Sniff.Slate else Sniff.Text)
                // Since your buy when Sniff knows it; otherwise the token's 24h move.
                if (pnl != null) Text(
                    (if (pnl.usd >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(pnl.usd)) + " · " + Fmt.pct(pnl.pct),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TNUM), color = if (pnl.usd >= 0) Sniff.Up else Sniff.Down,
                ) else Row {
                    ChangeText(p.token.change24h)
                    Text(" 24h", style = MaterialTheme.typography.labelSmall, color = Sniff.Dim)
                }
            }
        }
    }
    HorizontalDivider(Modifier.padding(start = 76.dp), color = Sniff.Divider)
}

/** "Get your SOL back": shown when old token accounts still hold rent. */
@Composable
private fun GetSolBackCard(junk: List<Cleanup.Junk>, onClick: () -> Unit) {
    val sol = junk.sumOf { it.account.lamports } / 1e9
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().card().clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Savings, null, Modifier.size(20.dp), tint = Sniff.Orange)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Get ${Fmt.sol(sol)} SOL back", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text("${junk.size} old token account${if (junk.size == 1) "" else "s"} still hold it. Close them in one swipe.",
                style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = Sniff.Slate)
    }
}
