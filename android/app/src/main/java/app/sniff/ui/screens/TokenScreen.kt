package app.sniff.ui.screens

import app.sniff.bot.Bot

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.sheets.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TokenScreen(initial: Token, onBack: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    val haptic = LocalHapticFeedback.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Start from whatever we already know (instant), then refresh in the background.
    var token by remember { mutableStateOf(Cache.tokens[initial.mint] ?: initial) }
    var sell by remember { mutableStateOf(Cache.sells[initial.mint]?.value) }
    var range by rememberSaveable { mutableStateOf(Range.D1) }
    var closes by remember { mutableStateOf<List<Pair<Long, Double>>?>(null) }
    var scrub by remember { mutableStateOf<Int?>(null) }
    var chartError by remember { mutableStateOf(false) }
    var buying by remember { mutableStateOf(false) }
    var buyPreset by remember { mutableStateOf<BuyPreset?>(null) }
    var selling by remember { mutableStateOf(false) }
    var sharePnl by remember { mutableStateOf<PnlShare?>(null) }

    // Fresh token data + the live sell check (refreshed while open).
    LaunchedEffect(initial.mint) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Mint/freeze don't change often: apply the cached chain read right away.
            Cache.mintInfo[initial.mint]?.value?.let { m -> token = token.copy(mintDisabled = m.mintDisabled, freezeDisabled = m.freezeDisabled, token2022 = m.token2022 || token.token2022) }
            while (true) {
                val sellAge = System.currentTimeMillis() - (Cache.sells[initial.mint]?.at ?: 0L)
                if (sellAge < 20_000) delay(20_000 - sellAge)
                runCatching { Jupiter.search(initial.mint).firstOrNull { it.mint == initial.mint } }.getOrNull()?.let { token = it }
                val m = Cache.mintInfo[initial.mint]?.takeIf { it.fresh(10 * 60_000) }?.value
                    ?: Chain.mintInfo(initial.mint)?.also { Cache.mintInfo[initial.mint] = Cache.Entry(it) }
                m?.let { token = token.copy(mintDisabled = it.mintDisabled, freezeDisabled = it.freezeDisabled, token2022 = it.token2022 || token.token2022) }
                Cache.tokens[initial.mint] = token
                sell = Safety.sellCheck(token).also { Cache.sells[initial.mint] = Cache.Entry(it) }
            }
        }
    }
    LaunchedEffect(initial.mint, range) {
        val key = initial.mint to range
        val cached = Cache.candles[key]
        closes = cached?.value; chartError = false
        if (cached?.fresh(60_000) == true) return@LaunchedEffect
        try { closes = Gecko.candles(initial.mint, range).also { Cache.candles[key] = Cache.Entry(it) } } catch (e: ApiException) { if (closes == null) chartError = true }
    }

    LaunchedEffect(initial.mint) {
        if (Cache.security[initial.mint]?.fresh(10 * 60_000) == true) return@LaunchedEffect
        runCatching { Gecko.security(initial.mint) }.getOrNull()?.let { Cache.security[initial.mint] = Cache.Entry(it) }
    }
    val sec = Cache.security[initial.mint]?.value
    val facts = remember(token, sell, sec) { listOfNotNull(sell) + Safety.facts(Safety.merge(token, sec)) + Safety.extra(sec) }
    val level = if (sell == null) null else Safety.badge(facts)
    LaunchedEffect(level) { level?.let { Safety.known[initial.mint] = it } }
    // First time you open a token, remember where it was (Sniffed, S23).
    LaunchedEffect(initial.mint) { Sniffed.record(initial) }
    val held = app.portfolio.held(token.mint)

    Box(Modifier.fillMaxSize().background(Sniff.Ink).clickable(enabled = false) {}) {
        val listState = rememberLazyListState()
        val pastHeader by remember { derivedStateOf { listState.firstVisibleItemIndex >= 2 } }
        Column(Modifier.fillMaxSize()) {
        // Pinned bar. Name + live price slide in once the big header scrolls away.
        Column(Modifier.fillMaxWidth().background(Sniff.Ink).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Sniff.Text) }
                Box(Modifier.weight(1f)) { CollapsedTitle(pastHeader, token) }
                Box(Modifier.padding(end = 4.dp)) { SafetyBadgeIf(pastHeader, level) }
                IconButton({ uri.openUri("https://solscan.io/token/${token.mint}") }) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open in Solscan", tint = Sniff.Text)
                }
            }
            HorizontalDivider(color = if (pastHeader) Sniff.Line else Color.Transparent)
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 120.dp)) {
            item {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    TokenAvatar(token, 56.dp)
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(token.name, style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(token.symbol, style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
                            Text(" · ", color = Sniff.Slate)
                            CopyAddress(token.mint)
                        }
                    }
                }
            }
            item {
                // While your finger is on the chart, this shows that point's price, change and time.
                val c = closes
                val at = scrub?.let { i -> c?.getOrNull(i) }
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), verticalAlignment = Alignment.Bottom) {
                    if (at == null) FlashingPrice(token.price, MaterialTheme.typography.displaySmall, Sniff.Cream)
                    else Text(Fmt.price(at.second), style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = TNUM), color = Sniff.Cream, maxLines = 1)
                    val first = c?.firstOrNull()?.second
                    val change = if (at != null && first != null && first > 0) (at.second / first - 1) * 100 else token.change24h
                    Box(Modifier.padding(start = 12.dp, bottom = 8.dp)) { ChangeText(change, MaterialTheme.typography.titleSmall) }
                    Text(if (at != null) " · " + chartTime(at.first, range) else " · 24h", Modifier.padding(bottom = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = Sniff.Slate, maxLines = 1)
                }
            }
            // "You sniffed this 3h ago at $47K. Now $1.2M": only after a while, and not for tokens you bought.
            Sniffed.get(token.mint)?.let { seen ->
                val now = token.price ?: return@let
                val bought = token.mint in Ledger.tradedMints(app.wallet.network)
                val pct = seen.changePct(now)
                val v = SeenVerdict.of(pct, bought) ?: return@let
                if (System.currentTimeMillis() - seen.at < 10 * 60_000 && kotlin.math.abs(pct) < 5) return@let
                item { SniffedLine(seen, token, pct, v) { sharePnl = seenShare(token, seen, pct, v) } }
            }
            item {
                // Your own trades in this time range, placed on the nearest candle.
                val c = closes
                val marks = if (c.isNullOrEmpty()) emptyList() else Ledger.trades(app.wallet.network, app.wallet.address)
                    .filter { it.mint == token.mint && it.time / 1000 >= c.first().first }
                    .map { t -> c.indexOfLast { it.first <= t.time / 1000 }.coerceAtLeast(0) to t.side }
                PriceChart(c?.map { it.second }, chartError, scrub, marks) { scrub = it }
            }
            item { Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Range.entries.forEach { r ->
                        val on = r == range
                        Box(
                            Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Sniff.S3 else Color.Transparent)
                                .clickable(role = Role.Tab) { range = r },
                            contentAlignment = Alignment.Center,
                        ) { Text(r.label, style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Cream else Sniff.Slate) }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.CenterEnd) { DataCredit() }
            } }
            if (held != null) item {
                val pos = Ledger.position(app.wallet.network, app.wallet.address, token.mint)
                val pnl = Ledger.pnl(app.wallet.network, app.wallet.address, token.mint, held.amount, token.price)
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth().card().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("You hold", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                        Text("${Fmt.compact(held.amount)} ${token.symbol} · ${held.valueUsd?.let { Fmt.usd(it) } ?: "Unknown"}",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM), color = Sniff.Text)
                        pos?.avgPriceUsd?.let { Text(buildAnnotatedString { append("Avg buy "); append(Fmt.price(it)) },
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate) }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (pnl != null) "Since you bought" else "Bought outside Sniff", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                        if (pnl != null) Text(signedUsd(pnl.usd) + " · " + Fmt.pct(pnl.pct), style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM),
                            color = if (pnl.usd >= 0) Sniff.Up else Sniff.Down)
                        else Text("P/L unknown", style = MaterialTheme.typography.titleSmall, color = Sniff.Slate)
                    }
                    if (pnl != null) SharePnlButton { sharePnl = PnlShare(token, pnl.pct, pnl.usd, sold = false) }
                }
                ReminderChips(token, Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth().card().padding(14.dp))
            }
            // Market cap & co. first (what people check first), then the safety detail.
            item { Stats(token) }
            item { SniffFacts(facts, level) }
        }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Sniff.Ink), endY = 60f))
                .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (held != null) Button(
                { selling = true },
                Modifier.weight(1f).height(56.dp), shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(Sniff.S3, Sniff.Cream),
            ) { Text("Sell", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp)) }
            // Bag Bot (personal/dev builds): buy one bag with the bot's (paper) budget, no wallet.
            if (Bot.enabled && Bot.started) {
                val botCtx = androidx.compose.ui.platform.LocalContext.current
                val inBot = Bot.bags().any { it.mint == token.mint && it.open }
                var botBusy by remember { mutableStateOf(false) }
                Button(
                    {
                        // Real money: the bot wallet buys on chain, which takes a few seconds.
                        botBusy = true
                        app.bg.launch {
                            val msg = Bot.addBag(botCtx, Cache.tokens[token.mint] ?: token) ?: ("Added ${token.symbol} to the bot" + if (Bot.real) "" else " (paper)")
                            botBusy = false
                            app.snackbar.showSnackbar(msg)
                        }
                    },
                    Modifier.height(56.dp), shape = RoundedCornerShape(28.dp), enabled = !inBot && !botBusy,
                    colors = ButtonDefaults.buttonColors(Sniff.S3, Sniff.Cream),
                ) { Text(if (botBusy) "Buying…" else if (inBot) "In bot" else "Bot +" + Fmt.usd(Bot.rules().bagUsd).removeSuffix(".00"), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) }
            }
            PrimaryButton("Buy", { buying = true }, Modifier.weight(1f))
        }
    }

    if (buying) BuySheet(token, facts, level, preset = buyPreset, onClose = { buying = false; buyPreset = null })
    if (selling) SellSheet(token, onClose = { selling = false })
    sharePnl?.let { sp -> PnlShareSheet(sp) { sharePnl = null } }
    // Opened from a sell reminder: go straight to the Sell sheet once we know you hold it.
    LaunchedEffect(app.autoSellMint, held != null) {
        if (app.autoSellMint == initial.mint && held != null) { app.autoSellMint = null; selling = true }
    }
    // Opened from a notification's Buy button: straight to the Buy sheet with that amount.
    LaunchedEffect(app.autoBuy) {
        val (mint, preset) = app.autoBuy ?: return@LaunchedEffect
        if (mint == initial.mint) { app.autoBuy = null; buyPreset = preset; buying = true }
    }
}

@Composable
private fun CollapsedTitle(show: Boolean, token: Token) {
    AnimatedVisibility(show, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TokenAvatar(token, 28.dp)
            Column(Modifier.padding(start = 10.dp)) {
                Text(token.name, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FlashingPrice(token.price, MaterialTheme.typography.labelMedium, Sniff.Slate)
                    Box(Modifier.padding(start = 6.dp)) { ChangeText(token.change24h, MaterialTheme.typography.labelMedium) }
                }
            }
        }
    }
}

@Composable
private fun SafetyBadgeIf(show: Boolean, level: Level?) {
    AnimatedVisibility(show, enter = fadeIn(), exit = fadeOut()) { SafetyBadge(level) }
}

@Composable
private fun PriceChart(closes: List<Double>?, error: Boolean, scrub: Int?, marks: List<Pair<Int, Side>>, onScrub: (Int?) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Box(Modifier.fillMaxWidth().height(180.dp).padding(top = 12.dp), contentAlignment = Alignment.Center) {
        when {
            error -> Text("Chart didn't load", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            closes == null -> Text("Loading chart…", style = MaterialTheme.typography.bodySmall, color = Sniff.Dim)
            closes.size < 2 -> Text("Not enough trades for a chart yet", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            else -> {
                var last by remember { mutableStateOf<Int?>(null) }
                fun pick(x: Float, width: Int) {
                    val i = ((x / width.coerceAtLeast(1)) * (closes.size - 1)).roundToInt().coerceIn(0, closes.lastIndex)
                    if (i != last) { last = i; haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); onScrub(i) }
                }
                Canvas(
                    Modifier.fillMaxSize()
                        .semantics { contentDescription = "Price chart. Press and slide to see past prices." + if (marks.isNotEmpty()) " Your ${marks.size} trades are marked." else "" }
                        // Press anywhere to see that point; slide sideways to move along the line.
                        .pointerInput(closes) {
                            detectTapGestures(onPress = { o ->
                                pick(o.x, size.width)
                                tryAwaitRelease()
                                last = null; onScrub(null)
                            })
                        }
                        .pointerInput(closes) {
                            detectHorizontalDragGestures(
                                onDragStart = { o -> pick(o.x, size.width) },
                                onDragEnd = { last = null; onScrub(null) },
                                onDragCancel = { last = null; onScrub(null) },
                            ) { change, _ -> change.consume(); pick(change.position.x, size.width) }
                        },
                ) {
                    val lo = closes.min(); val hi = closes.max()
                    val span = (hi - lo).takeIf { it > 0 } ?: (hi * 0.01).coerceAtLeast(1e-18)
                    val top = 10f; val h = size.height - 20f
                    fun pt(i: Int) = Offset(size.width * i / (closes.size - 1), top + (h * (1 - (closes[i] - lo) / span)).toFloat())
                    for (g in 1..3) drawLine(Sniff.Divider, Offset(0f, size.height * g / 4), Offset(size.width, size.height * g / 4), 1f)
                    val line = Path().apply { closes.indices.forEach { i -> val p = pt(i); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
                    val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                    drawPath(fill, Brush.verticalGradient(listOf(Sniff.Cream.copy(alpha = 0.15f), Color.Transparent)))
                    val s = scrub
                    if (s == null) {
                        drawPath(line, Sniff.Cream, style = Stroke(width = 2.2.dp.toPx(), join = StrokeJoin.Round))
                        drawCircle(Sniff.Cream, 4.dp.toPx(), pt(closes.lastIndex))
                    } else {
                        // Past the finger the line dims, like a playhead.
                        val p = pt(s)
                        clipRect(right = p.x) { drawPath(line, Sniff.Cream, style = Stroke(width = 2.2.dp.toPx(), join = StrokeJoin.Round)) }
                        clipRect(left = p.x) { drawPath(line, Sniff.Cream.copy(alpha = 0.3f), style = Stroke(width = 2.2.dp.toPx(), join = StrokeJoin.Round)) }
                        drawLine(Sniff.Slate.copy(alpha = 0.6f), Offset(p.x, 0f), Offset(p.x, size.height), 1.dp.toPx())
                        drawCircle(Sniff.Orange.copy(alpha = 0.25f), 11.dp.toPx(), p)
                        drawCircle(Sniff.Orange, 5.dp.toPx(), p)
                    }
                    // Your buys (orange) and sells (cream) on the line.
                    marks.forEach { (i, side) ->
                        val p = pt(i).let { o -> Offset(o.x.coerceIn(9.dp.toPx(), size.width - 9.dp.toPx()), o.y) }
                        drawCircle(Sniff.Ink, 7.dp.toPx(), p)
                        drawCircle(if (side == Side.BUY) Sniff.Orange else Sniff.Cream, 7.dp.toPx(), p, style = Stroke(2.5.dp.toPx()))
                    }
                }
            }
        }
    }
}

@Composable
private fun SniffFacts(facts: List<Fact>, level: Level?) {
    var open by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp).fillMaxWidth().card(20.dp).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NoseMark(22.dp)
            Text("Sniff Facts", Modifier.padding(start = 9.dp).weight(1f), style = MaterialTheme.typography.titleMedium.copy(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp), color = Sniff.Cream)
            SafetyBadge(level, large = true)
        }
        Spacer(Modifier.height(6.dp))
        if (level == null) {
            Text("Checking if you can sell it…", Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
            HorizontalDivider(color = Color(0xFF1A2531))
        }
        facts.forEachIndexed { i, f ->
            if (i > 0) HorizontalDivider(color = Color(0xFF1A2531))
            Column(
                Modifier.fillMaxWidth().clickable { open = if (open == f.title) null else f.title }.animateContentSize(),
            ) {
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(f.level.icon(), f.level.label, Modifier.size(19.dp), tint = f.level.color())
                    Text(f.title, Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = Sniff.Text)
                    Text(f.detail, style = MonoStyle.copy(fontSize = 12.sp), color = Sniff.Slate)
                }
                if (open == f.title) Text(f.why, Modifier.padding(start = 31.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }
        }
        HorizontalDivider(color = Color(0xFF1A2531))
        Text("Checks help spot common scams. They can't catch everything. Holder and creator data by CoinGecko.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
    }
}

@Composable
private fun Stats(t: Token) {
    val cells = listOf(
        "Market cap" to Fmt.compactUsd(t.mcap), "Liquidity" to Fmt.compactUsd(t.liquidity),
        "24h volume" to Fmt.compactUsd(t.volume24h), "Holders" to (t.holders?.let { Fmt.compact(it.toDouble()) } ?: "—"),
        "Age" to Fmt.age(t.createdAt), "Launched on" to launchpadName(t.launchpad),
    )
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().card()) {
        cells.chunked(3).forEachIndexed { r, row ->
            if (r > 0) HorizontalDivider(color = Sniff.Line)
            Row {
                row.forEach { (k, v) ->
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 11.dp)) {
                        Text(k, style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                        Text(v, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM), color = Sniff.Text, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun launchpadName(id: String?): String = when {
    id == null -> "—"
    id.contains("pump", true) -> "Pump.fun"
    id.contains("launchlab", true) -> "LaunchLab"
    id.contains("bags", true) -> "Bags"
    id.contains("moonshot", true) -> "Moonshot"
    id.contains("boop", true) -> "Boop"
    id.contains("dbc", true) || id.contains("meteora", true) -> "Meteora"
    else -> id.substringBefore('.').replaceFirstChar { it.uppercase() }
}

private fun chartTime(epochSec: Long, range: Range): String {
    val pattern = if (range == Range.D7) "EEE h:mm a" else "h:mm a"
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(java.util.Date(epochSec * 1000))
}

/** The "since you sniffed" line on a token page. */
@Composable
private fun SniffedLine(seen: Seen, token: Token, pct: Double, v: SeenVerdict, onShare: () -> Unit) {
    val c = verdictColor(v)
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.copy(alpha = 0.10f))
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NoseMark(18.dp, c)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(v.title, style = MaterialTheme.typography.labelLarge, color = c)
            Text(
                "You sniffed it ${Fmt.age(seen.at)} ago at " + (seen.mcap?.let { "MC ${Fmt.compactUsd(it)}" } ?: Fmt.priceText(seen.price)) +
                    ". Now " + (token.mcap?.takeIf { seen.mcap != null }?.let { Fmt.compactUsd(it) } ?: Fmt.priceText(token.price)) + " (${Fmt.pct(pct)}).",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM), color = Sniff.Text,
            )
        }
        SharePnlButton(onShare)
    }
}
