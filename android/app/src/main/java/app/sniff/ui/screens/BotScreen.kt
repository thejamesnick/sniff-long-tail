package app.sniff.ui.screens

import app.sniff.LocalApp
import app.sniff.bot.*
import app.sniff.data.*
import app.sniff.ui.*
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bag Bot tab (docs/17-bag-bot.md). Paper mode (pretend money, live prices, honest costs) or real money from the
 * bot wallet (S27).
 * Not started → the rules form with Start. Started → status, results, bags, log.
 */
@Composable
fun BotScreen(pad: PaddingValues, open: (Token) -> Unit) {
    Bot.rev
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    if (guide) BotGuideSheet { guide = false }
    // Tick the clock so "last check 8s ago" stays honest.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }

    val app = LocalApp.current
    if (!Bot.started) {
        // Real money only (NJ: "take away paper money"). Phantom-style setup: intro → save words → add money → rules.
        var newWords by remember { mutableStateOf<List<String>?>(null) }
        var importing by remember { mutableStateOf(false) }
        var stage by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("fund") }
        var confirmReal by remember { mutableStateOf<Rules?>(null) }
        BotWallet.rev
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
            when {
                newWords != null -> BackupFlow(newWords!!) { newWords = null; stage = "fund" }
                importing -> { androidx.activity.compose.BackHandler { importing = false }; ImportFlow(onCancel = { importing = false }) { importing = false; stage = "fund" } }
                !BotWallet.exists -> BotIntro(onCreate = { newWords = BotWallet.create(ctx) }, onImport = { importing = true })
                !BotWallet.backedUp -> { val w = remember { BotWallet.revealWords(ctx) }; if (w != null) BackupFlow(w) { stage = "fund" } }
                stage == "fund" -> FundStep(app, app.wallet.network) { stage = "rules" }
                else -> {
                    androidx.activity.compose.BackHandler { stage = "fund" }
                    StepTop(3, onBack = { stage = "fund" })
                    Text("Set your rules", Modifier.fillMaxWidth().padding(bottom = 12.dp), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    RulesForm(Bot.rules(), startLabel = "Start Sniff Bot", modifier = Modifier.weight(1f), real = true, onHelp = { guide = true }) { r -> confirmReal = r }
                }
            }
        }
        confirmReal?.let { r ->
            AlertDialog(
                { confirmReal = null }, containerColor = Sniff.S2,
                title = { Text("Start with real money?", color = Sniff.Cream) },
                text = { Text("The bot will buy and sell by itself with the SOL in the bot wallet, ${Fmt.usd(r.bagUsd)} per token, no cap. Meme tokens can go to zero. You can pause it any time.", color = Sniff.Text) },
                confirmButton = { TextButton({ confirmReal = null; Bot.start(ctx, r, realMoney = true, network = app.wallet.network) }) { Text("Start", color = Sniff.Orange) } },
                dismissButton = { TextButton({ confirmReal = null }) { Text("Not yet", color = Sniff.Text) } },
            )
        }
        return
    }
    if (editing) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
            // Title centred on the screen, Cancel on the left (NJ: titles in the middle).
            Box(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                TextButton({ editing = false }, Modifier.align(Alignment.CenterStart)) { Text("Cancel", color = Sniff.Slate) }
                Text("Bot settings", style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
            }
            androidx.activity.compose.BackHandler { editing = false }
            RulesForm(Bot.rules(), startLabel = "Save", modifier = Modifier.weight(1f), editing = true, onHelp = { guide = true },
                extra = { SettingsExtras(app, onReset = { editing = false }) }) { r -> Bot.saveRules(r); editing = false }
        }
        return
    }

    var chatView by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (chatView) {
        androidx.activity.compose.BackHandler { chatView = false }
        ChatView(pad, open, onDashboard = { chatView = false }, onEdit = { chatView = false; editing = true }); return
    }

    val bags = Bot.bags()
    val openBags = bags.filter { it.open }.sortedByDescending { it.multiple }
    val closed = bags.filter { !it.open }.sortedByDescending { it.closedAt }
    val log = Bot.log()
    val rules = Bot.rules()
    val scope = rememberCoroutineScope()
    var showBags by remember { mutableStateOf(false) }
    var showWallet by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
        item {
            // Clean header (NJ): chat, wallet and settings are icons; the extras live behind them.
            Header(paper = !Bot.real) {
                IconButton({ chatView = true }) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.Chat, "Sniff Bot chat", tint = Sniff.Cream) }
                if (Bot.real) IconButton({ showWallet = true }) { Icon(androidx.compose.material.icons.Icons.Rounded.AccountBalanceWallet, "Bot wallet", tint = Sniff.Cream) }
                IconButton({ editing = true }) { Icon(androidx.compose.material.icons.Icons.Rounded.Settings, "Bot settings", tint = Sniff.Cream) }
            }
        }
        item { StatusCard(now, onPause = { Bot.pause(ctx) }, onResume = { Bot.resume(ctx) }, onEdit = { editing = true }) }
        item { BackgroundHint() }
        item { ResultsRow(bags, rules) }

        // Bags live in a pop-up so the dashboard stays clean (NJ).
        item {
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().card().clickable(role = Role.Button) { showBags = true }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Bags & history", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                    Text(
                        "${openBags.size} open · ${closed.size} closed" + if (openBags.isEmpty() && Bot.running && rules.autoBuy) " · watching ${Bot.watching} new launches" else "",
                        style = MaterialTheme.typography.bodySmall, color = Sniff.Slate,
                    )
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Slate)
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showWallet) BotWalletSheet(app, Bot.net, openBags.size, started = true) { showWallet = false }
    if (showBags) BagsSheet(openBags, closed, log, rules, now, onClose = { showBags = false },
        onOpen = { b -> showBags = false; open(Cache.tokens[b.mint] ?: b.asToken()) },
        onSell = { b -> scope.launch { Bot.sellNow(ctx, b.id) } })

}

/** The extras that used to clutter the Bot tab, now at the bottom of Bot settings (NJ). */
@Composable
private fun SettingsExtras(app: app.sniff.AppContext, onReset: () -> Unit) {
    val ctx = LocalContext.current
    val openBags = Bot.bags().count { it.open }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmSellAll by remember { mutableStateOf(false) }
    var sellingAll by remember { mutableStateOf(false) }
    Text(if (Bot.real) "Wallet and bags" else "Paper run", Modifier.padding(start = 4.dp, top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
    if (Bot.real) RecoveryPhraseRow()
    if (!Bot.real) TextButton({ Bot.addFunds(Bot.rules().budgetUsd) }) { Text("Add ${Fmt.usd(Bot.rules().budgetUsd)} pretend money", color = Sniff.Orange) }
    if (Bot.real && openBags > 0) TextButton({ confirmSellAll = true }, enabled = !sellingAll) {
        Text(if (sellingAll) "Selling…" else "Sell all $openBags bags now", color = Sniff.Orange)
    }
    if (Bot.canReset) TextButton({ confirmReset = true }) { Text("Stop and start over", color = Sniff.Danger) }
    else Hint("To start over, sell the open bags first.")

    if (confirmReset) AlertDialog(
        { confirmReset = false }, containerColor = Sniff.S2,
        title = { Text("Start over?", color = Sniff.Cream) },
        text = { Text(if (Bot.real) "This stops the bot and clears its log. The bot wallet and its SOL stay." else "This stops the bot and clears its bags and log. It's only pretend money.", color = Sniff.Text) },
        confirmButton = { TextButton({ confirmReset = false; Bot.reset(ctx); onReset() }) { Text("Start over", color = Sniff.Danger) } },
        dismissButton = { TextButton({ confirmReset = false }) { Text("Keep it", color = Sniff.Text) } },
    )
    if (confirmSellAll) AlertDialog(
        { confirmSellAll = false }, containerColor = Sniff.S2,
        title = { Text("Sell all $openBags bags?", color = Sniff.Cream) },
        text = { Text("The bot sells everything it holds now, at the live price, one by one.", color = Sniff.Text) },
        confirmButton = { TextButton({ confirmSellAll = false; sellingAll = true; app.bg.launch { Bot.sellAll(ctx); sellingAll = false } }) { Text("Sell all", color = Sniff.Danger) } },
        dismissButton = { TextButton({ confirmSellAll = false }) { Text("Keep them", color = Sniff.Text) } },
    )
}

@Composable
private fun Header(paper: Boolean, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Bot", style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
        if (paper) Text(
            "PAPER", Modifier.padding(start = 10.dp).clip(RoundedCornerShape(6.dp)).background(Sniff.OrangeTint).padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp), color = Sniff.Orange,
        )
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun StatusCard(now: Long, onPause: () -> Unit, onResume: () -> Unit, onEdit: () -> Unit) {
    val worth = Bot.worth(); val dep = Bot.deposited
    val pnl = worth - dep; val pct = if (dep > 0) pnl / dep * 100 else 0.0
    val running = Bot.running
    val last = Bot.lastTick
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().card().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (running) Sniff.Ok else Sniff.Slate))
            Text(
                if (running) "Running" + (if (last > 0) " · checked ${Fmt.age(last, now)} ago" else " · starting") else "Paused",
                Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.labelMedium, color = Sniff.Slate,
            )
        }
        Text(Fmt.usd(worth), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = Sniff.Cream)
        Text(
            (if (pnl >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(pnl)) + "  (" + Fmt.pct(pct) + ")  from ${Fmt.usd(dep)}" + if (Bot.real) " put in" else " pretend money",
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = if (pnl >= 0) Sniff.Up else Sniff.Down,
        )
        if (!Bot.real) Text("Cash left " + Fmt.usd(Bot.cash), Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate)
        Spacer(Modifier.height(14.dp))
        if (running) OutlinedButton(onPause, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(24.dp)) { Text("Pause", color = Sniff.Text) }
        else PrimaryButton("Resume", onResume, Modifier.fillMaxWidth())
    }
}

/** Asks for the two things the bot needs to keep going with the screen off. */
@Composable
private fun BackgroundHint() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.lifecycle.addObserver(o); onDispose { lifecycle.lifecycle.removeObserver(o) }
    }
    tick
    val notes = ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val battery = BotService.unrestricted(ctx)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    if (notes && battery) return
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.S2).padding(16.dp)) {
        Text("Keep the bot going with the screen off", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
        Text("Without these, Android pauses it to save battery and you won't hear what it did.", Modifier.padding(top = 2.dp, bottom = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        if (!battery) TextButton({
            @Suppress("BatteryLife")
            runCatching { ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))) }
        }) { Text("Let Sniff run in the background", color = Sniff.Orange) }
        if (!notes) TextButton({ ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Turn on notifications", color = Sniff.Orange) }
    }
}

@Composable
private fun ResultsRow(bags: List<Bag>, r: Rules) {
    if (bags.isEmpty()) return
    // How many bags ever reached each target (by their best price).
    val counts = r.targets.map { t -> bags.count { it.peak >= it.entryPrice * t.x } }
    val best = bags.maxByOrNull { it.peak / it.entryPrice }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth().card().padding(vertical = 14.dp)) {
        Stat("Bags", bags.size.toString(), Modifier.weight(1f))
        r.targets.forEachIndexed { i, t -> Stat("Hit ${Engine.fmtX(t.x)}", counts[i].toString(), Modifier.weight(1f)) }
        best?.let { Stat("Best", Engine.fmtX(Math.round(it.peak / it.entryPrice * 10) / 10.0), Modifier.weight(1f)) }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), color = Sniff.Cream)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Sniff.Slate)
    }
}

private fun rulesLine(r: Rules) = buildString {
    append(Fmt.usd(r.bagUsd)); append(" each · MC "); append(Fmt.compactUsd(r.minMc)); append("–"); append(Fmt.compactUsd(r.maxMc))
    append(" · sell "); append(r.targets.joinToString(", ") { "${it.sellPct}% at ${Engine.fmtX(it.x)}" })
    if (r.stopLossPct > 0) append(" · stop −${r.stopLossPct}%")
    if (r.degen) append(" · degen")
}

private fun Bag.asToken() = Token(mint, name, symbol, icon, 6, last, lastMc, null, null, null, null, !onCurve, null, null, null, false, null, null)

@Composable
private fun BagRow(b: Bag, r: Rules, onOpen: () -> Unit, onSell: (() -> Unit)?) {
    val x = b.multiple
    val next = r.targets.getOrNull(b.hits)
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TokenAvatar(b.asToken(), 40.dp)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(b.symbol, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("MC ${Fmt.compactUsd(b.entryMc)} → ${Fmt.compactUsd(b.lastMc)}" + if (b.onCurve) " · curve" else "",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                val p = b.pnlUsd()
                Text(if (b.open) Engine.fmtX(Math.round(x * 100) / 100.0) else (b.reason ?: "Closed"),
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (!b.open) Sniff.Slate else if (x >= 1) Sniff.Up else Sniff.Down, maxLines = 1)
                Text((if (p >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(p)), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (p >= 0) Sniff.Up else Sniff.Down)
            }
        }
        if (b.open) {
            // Progress toward the next target, on a log scale so 1x→2x and 2x→10x both read fairly.
            val from = if (b.hits == 0) 1.0 else r.targets[b.hits - 1].x
            val to = next?.x
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (to != null) {
                    val f = ((Math.log(x.coerceAtLeast(0.01)) - Math.log(from)) / (Math.log(to) - Math.log(from))).toFloat().coerceIn(0f, 1f)
                    LinearProgressIndicator({ f }, Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)), color = Sniff.Orange, trackColor = Sniff.S3, drawStopIndicator = {})
                    Text("next ${Engine.fmtX(to)}" + (b.entryMc?.let { " (MC ${Fmt.compactUsd(it * to)})" } ?: ""), Modifier.padding(start = 10.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate)
                } else Text("Moonbag: riding forever", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Sniff.Slate)
                if (onSell != null) Text("Sell now", Modifier.padding(start = 12.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onSell)
                    .border(1.dp, Sniff.Edge, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Text)
            }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = Sniff.Divider)
}

@Composable
private fun LogRow(l: BotLog, now: Long) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(if (l.buy) "BUY" else "SELL", Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (l.buy) Sniff.Orange else Sniff.Up)
        Column(Modifier.weight(1f)) {
            Text("${l.symbol} · ${l.text}", style = MaterialTheme.typography.bodySmall, color = Sniff.Text)
            Text(Fmt.age(l.time, now) + " ago" + (l.usd?.let { " · " + Fmt.usd(it) } ?: ""), style = MaterialTheme.typography.labelSmall, color = Sniff.Slate)
        }
    }
}

// ---------------------------------------------------------------- rules form

private data class Preset(val name: String, val blurb: String, val targets: List<SellTarget>)
private val PRESETS = listOf(
    Preset("Lottery tickets", "Half at 2x, quarter at 10x, rest at 50x", listOf(SellTarget(2.0, 50), SellTarget(10.0, 25), SellTarget(50.0, 25))),
    Preset("Quick flips", "Half at 2x, rest at 3x", listOf(SellTarget(2.0, 50), SellTarget(3.0, 50))),
    Preset("6x and 10x", "Half at 6x, rest at 10x ($50K → $300K / $500K)", listOf(SellTarget(6.0, 50), SellTarget(10.0, 50))),
    Preset("Moon or bust", "Half at 10x, quarter at 50x, keep a quarter", listOf(SellTarget(10.0, 50), SellTarget(50.0, 25))),
)

/** Every bot setting, all editable. Numbers are typed; presets just fill the targets. */
@Composable
private fun RulesForm(
    initial: Rules, startLabel: String, modifier: Modifier, editing: Boolean = false, real: Boolean = Bot.real,
    top: (@Composable () -> Unit)? = null, extra: (@Composable () -> Unit)? = null, onHelp: () -> Unit, onDone: (Rules) -> Unit,
) {
    var budget by remember { mutableStateOf(Fmt.plain(initial.budgetUsd)) }
    var bag by remember { mutableStateOf(Fmt.plain(initial.bagUsd)) }
    var maxBags by remember { mutableStateOf(initial.maxBags.toString()) }
    var daily by remember { mutableStateOf(initial.dailyBuys.toString()) }
    var minMc by remember { mutableStateOf(Fmt.plain(initial.minMc / 1000)) }
    var maxMc by remember { mutableStateOf(Fmt.plain(initial.maxMc / 1000)) }
    var maxAge by remember { mutableStateOf(initial.maxAgeHours.toString()) }
    var stop by remember { mutableStateOf(initial.stopLossPct.toString()) }
    var trail by remember { mutableStateOf(initial.trailPct.toString()) }
    var timeStop by remember { mutableStateOf(initial.timeStopHours.toString()) }
    var autoBuy by remember { mutableStateOf(initial.autoBuy) }
    var curve by remember { mutableStateOf(initial.curve) }
    var degen by remember { mutableStateOf(initial.degen) }
    // Basics first; everything else is in the "More settings" pop-up so it doesn't feel technical (NJ).
    var more by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(PRESETS.none { it.targets == initial.targets }) }
    val targets = remember { mutableStateListOf<Pair<String, String>>().apply { addAll(initial.targets.map { Fmt.plain(it.x) to it.sellPct.toString() }) } }

    fun d(s: String) = s.trim().replace(",", ".").toDoubleOrNull()
    fun i(s: String) = s.trim().toIntOrNull()
    val parsedTargets = targets.mapNotNull { (x, p) -> val xx = d(x); val pp = i(p); if (xx != null && xx > 1 && pp != null && pp in 1..100) SellTarget(xx, pp) else null }.sortedBy { it.x }
    val problem = when {
        !real && (d(budget) ?: 0.0) <= 0 -> "Set a budget."
        (d(bag) ?: 0.0) <= 0 -> "Set how much per token."
        !real && (d(bag) ?: 0.0) > (d(budget) ?: 0.0) -> "Per token can't be more than the budget."
        (d(minMc) ?: -1.0) < 0 || (d(maxMc) ?: 0.0) <= (d(minMc) ?: 0.0) -> "Max market cap must be above the min."
        parsedTargets.size != targets.size -> "Each target needs an x above 1 and a % from 1 to 100."
        parsedTargets.sumOf { it.sellPct } > 100 -> "Targets sell more than 100%."
        else -> null
    }
    val moonbag = 100 - parsedTargets.sumOf { it.sellPct }
    val bagUsd = d(bag) ?: 0.0
    val rent = Bot.costs.rentUsd

    Column(modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            top?.invoke()
            Column(Modifier.padding(horizontal = 16.dp).padding(top = if (top != null) 12.dp else 0.dp)) {
            // A way in for first-timers: the guide explains every word on this page.
            Row(
                Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sniff.OrangeTint)
                    .clickable(role = Role.Button, onClick = onHelp).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(if (editing) "How the bot works" else "New to the bot? Start here", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                    Text("What it does, and what these words mean. 1 minute.", style = MaterialTheme.typography.bodySmall, color = Sniff.Text)
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Orange)
            }
            if (!editing && !real) Hint("It practises with pretend money on live prices, so you can see if your rules work before any real money.")

            Group("Money") {
                if (!real) Field("Budget", budget, { budget = it }, "$", Modifier.weight(1f), decimal = true)
                Field("Per token", bag, { bag = it }, "$", Modifier.weight(1f), decimal = true)
            }
            if (real) Hint("No cap: the bot can use everything in its wallet, minus ${Live.RESERVE_SOL} SOL it keeps for fees. Each new token also holds ~${Fmt.usd(rent)} for its token account, which comes back when it's sold.")
            else if (bagUsd > 0) Hint("Room for about ${((d(budget) ?: 0.0) / (bagUsd + rent)).toInt()} tokens. Each one also holds ~${Fmt.usd(rent)} for its token account, which comes back when it's sold.")

            Text("When to sell", Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PRESETS.forEach { p ->
                    val on = !custom && p.targets == parsedTargets
                    Chip(p.name, on) { custom = false; targets.clear(); targets.addAll(p.targets.map { Fmt.plain(it.x) to it.sellPct.toString() }) }
                }
                Chip("Custom", custom) { custom = true }
            }
            Hint(planText(parsedTargets, moonbag) + " 2x means the token's worth doubled since the bot bought it.")
            if (custom) {
                targets.forEachIndexed { idx, (x, p) ->
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Field("Sell %", p, { targets[idx] = x to it }, "%", Modifier.weight(1f), suffix = true)
                        Text("at", Modifier.padding(horizontal = 8.dp), color = Sniff.Slate)
                        Field("Price", x, { targets[idx] = it to p }, "x", Modifier.weight(1f), decimal = true, suffix = true)
                        IconButtonText("✕") { targets.removeAt(idx) }
                    }
                }
                if (targets.size < 5) TextButton({ targets.add("5" to "25") }) { Text("+ Add target", color = Sniff.Orange) }
            }

            Text("Buying", Modifier.padding(start = 4.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            SwitchRow("Auto-buy", "The bot picks new tokens for you. Off: you add them yourself from a token page or the chat.", autoBuy) { autoBuy = it }
            SwitchRow("Degen mode", "Lets fast, wild movers through. Only blocks tokens that can be rugged straight away. More winners, more losers.", degen) { degen = it }

            Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { more = true }.padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("More settings", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                    Text("Limits, cutting losses, which tokens to buy. The defaults are fine to start.", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Orange)
            }
            extra?.invoke()
            Spacer(Modifier.height(16.dp))
            }
        }
        if (more) MoreSettingsSheet({ more = false }) {
                Group("Limits") {
                    Field("Max bags at once", maxBags, { maxBags = it }, null, Modifier.weight(1f))
                    Field("Max buys a day", daily, { daily = it }, null, Modifier.weight(1f))
                }

                Text("Cut losses (0 = off)", Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                Row {
                    Field("Stop-loss", stop, { stop = it }, "−%", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Field("Trailing", trail, { trail = it }, "−%", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Field("Give up after", timeStop, { timeStop = it }, "h", Modifier.weight(1f), suffix = true)
                }
                Hint("Stop-loss: sell if it drops this much from what you paid. Trailing: after the first target, sell the rest if it falls this much from its top. Give up: sell if nothing's happened after this many hours. A rug alarm always sells at once.")

                Text("Which tokens", Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                Row {
                    Field("Min MC", minMc, { minMc = it }, "\$K", Modifier.weight(1f), decimal = true, suffix = true)
                    Spacer(Modifier.width(8.dp))
                    Field("Max MC", maxMc, { maxMc = it }, "\$K", Modifier.weight(1f), decimal = true, suffix = true)
                    Spacer(Modifier.width(8.dp))
                    Field("Max age", maxAge, { maxAge = it }, "h", Modifier.weight(1f), suffix = true)
                }
                Hint("MC is market cap: what the whole token is worth. Small MC = early and risky. Max age: only buy tokens younger than this.")
                SwitchRow("Buy on the launch curve", "Tokens still on pump.fun's bonding curve, before they list on a normal market. Earliest, and riskiest.", curve) { curve = it }
        }
        Column(Modifier.fillMaxWidth().background(Sniff.Ink).padding(horizontal = 16.dp, vertical = 12.dp)) {
            problem?.let { Text(it, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful) }
            PrimaryButton(startLabel, {
                onDone(Rules(
                    budgetUsd = d(budget)!!, bagUsd = d(bag)!!, maxBags = (i(maxBags) ?: 12).coerceAtLeast(1), dailyBuys = (i(daily) ?: 20).coerceAtLeast(1),
                    autoBuy = autoBuy, curve = curve, minMc = d(minMc)!! * 1000, maxMc = d(maxMc)!! * 1000, maxAgeHours = (i(maxAge) ?: 6).coerceAtLeast(1),
                    targets = parsedTargets, stopLossPct = (i(stop) ?: 0).coerceIn(0, 99), trailPct = (i(trail) ?: 0).coerceIn(0, 99),
                    timeStopHours = (i(timeStop) ?: 0).coerceAtLeast(0), degen = degen,
                ))
            }, Modifier.fillMaxWidth(), enabled = problem == null)
        }
    }
}

/** "More settings" as a pop-up, not more scrolling (NJ). Edits go straight into the form behind it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreSettingsSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
        Text("More settings", Modifier.fillMaxWidth().padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.86f).navigationBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), content = content)
            PrimaryButton("Done", onClose, Modifier.padding(16.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(label, Modifier.padding(end = 8.dp).clip(RoundedCornerShape(18.dp)).background(if (on) Sniff.OrangeTint else Sniff.S2)
        .border(1.dp, if (on) Sniff.Orange else Sniff.Line, RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Cream else Sniff.Text)
}

/** "Sells 50% at 2x, 25% at 10x and keeps 25%." in plain words. */
private fun planText(t: List<SellTarget>, moonbag: Int): String {
    if (t.isEmpty()) return "No sell targets: it only sells on a stop."
    val parts = t.map { "${it.sellPct}% at ${Engine.fmtX(it.x)}" }
    val list = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    return "Sells $list" + if (moonbag in 1..99) ", and keeps $moonbag% in case it moons." else "."
}

/** The 1-minute guide: what the bot does, step by step, and what the words mean (NJ: "feels a bit technical"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotGuideSheet(onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Text("How the bot works", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, color = Sniff.Cream,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text("Lots of tiny bets on new tokens. Most go to zero, a few fly. The bot sells the flyers in steps so they pay for the rest.",
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            listOf(
                "Fund the bot wallet" to "Put in what you're OK losing, and pick how much per token (say \$1). It keeps a little SOL for fees.",
                "It finds new tokens" to "About once a minute it looks at fresh launches. If one passes your checks, it buys a small bag.",
                "It sells in steps" to "For example half at 2x (your money back), a quarter at 10x, the rest at 50x. You pick the plan.",
                "It cuts losers" to "If a token dumps or looks like a rug, it sells so one bad token can't eat your budget.",
                "You stay in charge" to "See every bag in Bags & history, sell any time, or pause. In Sniff Bot chat, paste a token address to buy it.",
            ).forEachIndexed { i, (t, b) ->
                Row(Modifier.padding(top = 14.dp)) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
                    }
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(t, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                        Text(b, style = MaterialTheme.typography.bodyMedium, color = Sniff.Text)
                    }
                }
            }
            Text("What the words mean", Modifier.padding(top = 28.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
            listOf(
                "MC (market cap)" to "What the whole token is worth. \$50K is tiny and early.",
                "2x, 10x, 50x" to "How many times its value grew since the bot bought. \$1 at 10x is \$10.",
                "Bag" to "One token the bot is holding.",
                "Stop-loss" to "Sell if it drops this much from what you paid.",
                "Trailing" to "After a win, sell the rest if it falls this much from its top.",
                "Moonbag" to "A small part it never sells, in case the token keeps going.",
                "Launch curve" to "pump.fun's starting market, before a token lists on a normal one.",
                "Degen mode" to "Fewer safety checks. Catches wild movers, and more rugs.",
                "Rug" to "When the people behind a token take the money and run.",
            ).forEach { (t, b) ->
                Column(Modifier.padding(top = 10.dp)) {
                    Text(t, style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
                    Text(b, style = MaterialTheme.typography.bodyMedium, color = Sniff.Text)
                }
            }
            Text("Keep Sniff allowed to run in the background, or the bot stops when the screen is off. Meme tokens are very risky: only use money you can lose.",
                Modifier.padding(top = 24.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            PrimaryButton("Got it", onClose, Modifier.fillMaxWidth().padding(bottom = 16.dp))
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable RowScope.() -> Unit) {
    Text(title, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, unit: String?, modifier: Modifier, decimal: Boolean = false, suffix: Boolean = false) {
    OutlinedTextField(
        value, { v -> if (v.length <= 9 && v.all { it.isDigit() || (decimal && (it == '.' || it == ',')) }) onChange(v) }, modifier,
        label = { Text(label, maxLines = 1) }, singleLine = true, shape = RoundedCornerShape(12.dp),
        prefix = if (unit != null && !suffix) ({ Text(unit, color = Sniff.Slate) }) else null,
        suffix = if (unit != null && suffix) ({ Text(unit, color = Sniff.Slate) }) else null,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sniff.Orange, unfocusedBorderColor = Sniff.Line, focusedLabelColor = Sniff.Orange,
            unfocusedLabelColor = Sniff.Slate, cursorColor = Sniff.Orange, focusedTextColor = Sniff.Cream, unfocusedTextColor = Sniff.Text),
    )
}

@Composable
private fun IconButtonText(text: String, onClick: () -> Unit) {
    Box(Modifier.padding(start = 4.dp).size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = Sniff.Slate)
    }
}

@Composable
private fun SwitchRow(title: String, body: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Switch) { onChange(!on) }.padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
        Switch(on, null, Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(checkedTrackColor = Sniff.Orange, checkedThumbColor = Sniff.OnOrange,
            uncheckedTrackColor = Sniff.S3, uncheckedThumbColor = Sniff.Slate, uncheckedBorderColor = Sniff.Edge))
    }
}

// ---------------------------------------------------------------- chat (Telegram-bot style)

@Composable
private fun ChatView(pad: PaddingValues, open: (Token) -> Unit, onDashboard: () -> Unit, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val msgs = Bot.chat().ifEmpty { listOf(Chat.help(Bot.rules()).copy(id = -1)) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(msgs.size, busy) { if (msgs.isNotEmpty()) list.animateScrollToItem(msgs.size - 1 + if (busy) 1 else 0) }
    fun send(text: String) {
        if (text == "cmd:edit") { onEdit(); return }
        busy = true
        scope.launch { runCatching { Bot.handle(ctx, text.removePrefix("cmd:"), open) }; busy = false }
    }
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val bottom = maxOf(pad.calculateBottomPadding(), ime)
    val worth = Bot.worth(); val pnl = worth - Bot.deposited

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = bottom)) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButtonText("←", onDashboard)
            NoseMark(28.dp)
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text("Sniff Bot", style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
                Text((if (Bot.running) "online · " else "paused · ") + if (Bot.real) "real money" else "paper money", style = MaterialTheme.typography.labelSmall, color = Sniff.Slate)
            }
            Text(Fmt.usd(worth) + "  " + Chat.pnl(pnl), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (pnl >= 0) Sniff.Up else Sniff.Down)
        }
        HorizontalDivider(color = Sniff.Divider)
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp)) {
            items(msgs, key = { it.id }) { m -> Bubble(m, onButton = ::send) }
            if (busy) item { Text("…", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = Sniff.Slate) }
        }
        // Telegram-style: type "/" and the commands pop up above the box.
        if (input.startsWith("/") && !input.contains(' ')) {
            val cmds = listOf(
                "/positions" to "Your open bags", "/pnl" to "How it's going", "/rules" to "What I buy and when I sell",
                (if (Bot.running) "/pause" to "Stop buying and selling" else "/resume" to "Start again"), "/help" to "What I can do",
            ).filter { it.first.startsWith(input.lowercase()) }
            Column(Modifier.fillMaxWidth().background(Sniff.S1)) {
                HorizontalDivider(color = Sniff.Line)
                cmds.forEach { (c, what) ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { send(c); input = "" }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text(c, Modifier.width(120.dp), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = Sniff.Orange)
                        Text(what, style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Sniff.S1).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it }, Modifier.weight(1f), placeholder = { Text("Paste a CA or type /help", color = Sniff.Dim) },
                singleLine = true, shape = RoundedCornerShape(24.dp), textStyle = MaterialTheme.typography.bodyMedium.copy(color = Sniff.Text),
                trailingIcon = if (input.isEmpty()) ({
                    Text("Paste", Modifier.padding(end = 6.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) {
                        clip.getText()?.text?.trim()?.let { input = it }
                    }.padding(horizontal = 8.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
                }) else null,
                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { if (input.isNotBlank() && !busy) { send(input); input = "" } }),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sniff.Orange, unfocusedBorderColor = Sniff.Line, cursorColor = Sniff.Orange),
            )
            Box(
                Modifier.padding(start = 8.dp).size(48.dp).clip(CircleShape).background(if (input.isNotBlank() && !busy) Sniff.Orange else Sniff.S3)
                    .clickable(enabled = input.isNotBlank() && !busy, role = Role.Button, onClickLabel = "Send") { send(input); input = "" },
                contentAlignment = Alignment.Center,
            ) { Icon(androidx.compose.material.icons.Icons.AutoMirrored.Rounded.Send, "Send", tint = if (input.isNotBlank()) Sniff.OnOrange else Sniff.Dim, modifier = Modifier.size(22.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bubble(m: ChatMsg, onButton: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Column(
                Modifier.fillMaxWidth(if (m.mine) 0.75f else 0.9f).wrapContentWidth(if (m.mine) Alignment.End else Alignment.Start)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (m.mine) 16.dp else 4.dp, bottomEnd = if (m.mine) 4.dp else 16.dp))
                    .background(if (m.mine) Sniff.OrangeTint else Sniff.S1).padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                m.title?.let { Text(it, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream) }
                Text(m.text, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = Sniff.Text)
            }
        }
        if (m.buttons.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(0.9f).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            m.buttons.forEach { b ->
                val buy = b.action.startsWith("buy:"); val sell = b.action.startsWith("sell:")
                Text(b.label, Modifier.clip(RoundedCornerShape(10.dp)).background(if (buy) Sniff.Orange else Sniff.S2)
                    .border(1.dp, if (buy) Sniff.Orange else if (sell) Sniff.Edge else Sniff.Line, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { onButton(b.action) }.padding(horizontal = 14.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = if (buy) Sniff.OnOrange else Sniff.Text)
            }
        }
    }
}

/** Open bags, closed bags and the bot's log, in a pop-up sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BagsSheet(openBags: List<Bag>, closed: List<Bag>, log: List<BotLog>, r: Rules, now: Long, onClose: () -> Unit, onOpen: (Bag) -> Unit, onSell: (Bag) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
        Text("Bags & history", Modifier.fillMaxWidth().padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            listOf("Open (${openBags.size})", "Closed (${closed.size})", "History").forEachIndexed { i, label ->
                val on = tab == i
                Text(label, Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Sniff.OrangeTint else Sniff.S2)
                    .border(1.dp, if (on) Sniff.Orange else Sniff.Line, RoundedCornerShape(18.dp)).clickable(role = Role.Tab) { tab = i }
                    .padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Cream else Sniff.Text)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(0.86f).navigationBarsPadding()) {
            when (tab) {
                0 -> {
                    if (openBags.isEmpty()) item { Text("No open bags.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate) }
                    items(openBags, key = { it.id }) { b -> BagRow(b, r, onOpen = { onOpen(b) }, onSell = { onSell(b) }) }
                }
                1 -> {
                    if (closed.isEmpty()) item { Text("Nothing closed yet.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate) }
                    items(closed, key = { it.id }) { b -> BagRow(b, r, onOpen = { onOpen(b) }, onSell = null) }
                }
                else -> {
                    if (log.isEmpty()) item { Text("Nothing yet.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate) }
                    items(log.take(100), key = { it.time.toString() + it.mint + it.text }) { l -> LogRow(l, now) }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
