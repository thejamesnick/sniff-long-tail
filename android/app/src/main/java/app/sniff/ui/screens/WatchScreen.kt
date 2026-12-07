package app.sniff.ui.screens

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.bot.Follow
import app.sniff.bot.WalletWatch
import app.sniff.ui.sheets.*
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Ask for notification permission the first time something is watched (Android 13+). */
@Composable
fun rememberNotifyPermission(): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** 2x · 5x · −30% · −50% toggles for one token (on the token page and the Bought screen). */
@Composable
fun ReminderChips(token: Token, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val haptic = LocalHapticFeedback.current
    val ask = rememberNotifyPermission()
    val avg = Ledger.position(app.wallet.network, app.wallet.address, token.mint)?.avgPriceUsd
    Watch.rev
    Column(modifier) {
        Text(if (avg != null) "Ping me to sell, from my buy price" else "Ping me to sell, from today's price",
            style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            REMINDER_PRESETS.forEach { (label, mult) ->
                val on = Watch.reminderFor(token.mint, label) != null
                val c = if (mult > 1) Sniff.Up else Sniff.Down
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) c.copy(alpha = 0.16f) else Color.Transparent)
                        .border(1.dp, if (on) c else Sniff.Edge, RoundedCornerShape(12.dp))
                        .clickable(role = Role.Checkbox) {
                            haptic.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                            if (!on) ask()
                            Watch.toggle(ctx, token, label, mult, avg)
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) c else Sniff.Text) }
            }
        }
    }
}

/** A match plus the same-name tokens hidden behind it (copycats ride a trending name). */
private data class Found(val match: Match, val copycats: Int)

private fun nameKey(n: String) = n.lowercase().filter { it.isLetterOrDigit() }

@Composable
fun WatchScreen(pad: PaddingValues, onOpen: (Token) -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val ask = rememberNotifyPermission()
    val haptic = LocalHapticFeedback.current
    Watch.rev
    // Ticks the "2m ago" labels.
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(15_000); value = System.currentTimeMillis() } }
    val reminders = Watch.reminders().sortedWith(compareBy<Reminder> { it.firedAt == null }.thenByDescending { it.firedAt ?: it.created })
    // Newest first; one row per name, the rest counted as copycats.
    val hidden = Watch.hidden()
    val found = Watch.matches().filter { it.mint !in hidden }.sortedByDescending { it.time }.groupBy { nameKey(it.name) }
        .map { (_, l) -> Found(l.first(), l.size - 1) }.sortedByDescending { it.match.time }.take(12)
    var info by remember { mutableStateOf<Rule?>(null) }
    var openRow by remember { mutableStateOf<String?>(null) }
    var buyFor by remember { mutableStateOf<Token?>(null) }
    fun open(mint: String) { (Cache.tokens[mint])?.let(onOpen) }

    // "Since you sniffed" (S23): tokens you opened but didn't buy, with what happened since.
    val traded = Ledger.tradedMints(app.wallet.network)
    val sniffed = Sniffed.all().filter { now - it.at >= 10 * 60_000 && it.mint !in traded }
        .sortedByDescending { it.at }.take(50)
    var sniffedPrices by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    LaunchedEffect(sniffed.map { it.mint }.joinToString()) {
        if (sniffed.isNotEmpty()) runCatching { Jupiter.prices(sniffed.map { it.mint }) }.getOrNull()?.let { sniffedPrices = it }
    }
    val sniffedRows = sniffed.mapNotNull { s -> sniffedPrices[s.mint]?.let { p -> Triple(s, s.changePct(p), SeenVerdict.of(s.changePct(p), false)!!) } }
        .sortedByDescending { it.second }.take(8)
    var shareSeen by remember { mutableStateOf<PnlShare?>(null) }

    // After a restart the cache is empty: fetch the found tokens so rows show picture, price and MC.
    val missing = (found.map { it.match.mint } + reminders.map { it.mint }).filter { it !in Cache.tokens }
    LaunchedEffect(missing.joinToString()) {
        if (missing.isNotEmpty()) runCatching { Cache.remember(Jupiter.search(missing.take(50).joinToString(","))) }
    }

    // Top traders (S28): the best wallets, follow them, copy them.
    var traders by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (traders) { TopTradersPage(pad, onOpen) { traders = false }; return }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
        item {
            Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Watch", style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
            }
        }
        item {
            val following = Follow.list()
            Row(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp).fillMaxWidth().card().clickable(role = Role.Button) { traders = true }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Top traders", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                    Text(
                        if (following.isEmpty()) "The wallets making the most on meme coins. Follow them for live pings."
                        else "Following ${following.size}" + following.count { it.copy }.let { if (it > 0) " · bot copying $it" else "" } +
                            if (WalletWatch.connected) " · live" else "",
                        style = MaterialTheme.typography.bodySmall, color = Sniff.Slate,
                    )
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Slate)
            }
        }
        // Your reminders first (they're about money you already have), only when there are some.
        if (reminders.isNotEmpty()) {
            item { SectionHeader("Sell reminders") }
            items(reminders, key = { it.id }) { r -> ReminderRow(r, now, onOpen = { open(r.mint) }, onSell = { app.autoSellMint = r.mint; open(r.mint) }) }
        }
        item { SectionHeader("Alerts") }
        item {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().card()) {
                Rule.entries.forEachIndexed { i, rule ->
                    val on = Watch.ruleOn(rule)
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Switch) {
                            haptic.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                            if (!on) ask(); Watch.setRule(ctx, rule, !on)
                        }.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(rule.title, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                                Icon(Icons.Rounded.Info, "What ${rule.title} means", Modifier.padding(start = 4.dp).size(28.dp)
                                    .clip(RoundedCornerShape(14.dp)).clickable { info = if (info == rule) null else rule }.padding(6.dp), tint = Sniff.Slate)
                            }
                            Text(if (info == rule) rule.blurb else rule.short, style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                        }
                        Switch(on, null, Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(checkedTrackColor = Sniff.Orange, checkedThumbColor = Sniff.OnOrange,
                            uncheckedTrackColor = Sniff.S3, uncheckedThumbColor = Sniff.Slate, uncheckedBorderColor = Sniff.Edge))
                    }
                    if (i < Rule.entries.lastIndex) HorizontalDivider(color = Sniff.Line)
                }
            }
        }
        item { SectionHeader("Found for you") }
        val anyOn = Rule.entries.any { Watch.ruleOn(it) }
        if (found.isEmpty()) item {
            Text(
                if (anyOn) "Nothing yet. Sniff checks every minute while it's open, and about every 15 minutes when it's closed."
                else "Turn on an alert and matching tokens show up here.",
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate,
            )
        }
        // Tokens that have since died (no price or down 95%+) fold into one line: honest, not clutter.
        fun dead(t: Token?) = t != null && (t.price == null || (t.change24h ?: 0.0) <= -95)
        val gone = found.filter { dead(Cache.tokens[it.match.mint]) }
        items(found - gone.toSet(), key = { it.match.mint }) { f ->
            val t = Cache.tokens[f.match.mint]
            if (t == null) Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).shimmer(22.dp))
                Text(f.match.name, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else SwipeActions(
                open = openRow == t.mint, onOpenChange = { o -> openRow = if (o) t.mint else null },
                actions = listOf(
                    SwipeAction("Hide", Sniff.S3, Sniff.Cream) { openRow = null; Watch.hide(t.mint) },
                    SwipeAction("Buy", Sniff.Orange, Sniff.OnOrange) { openRow = null; buyFor = t },
                ),
            ) {
                Column {
                    TokenRow(t, Safety.known[t.mint] ?: Safety.badge(Safety.facts(t, now)), now) { if (openRow != null) openRow = null else onOpen(t) }
                    Text(
                        "${f.match.rule.title} · ${Fmt.age(f.match.time, now)} ago" + if (f.copycats > 0) " · ${f.copycats} copycat${if (f.copycats == 1) "" else "s"} hidden" else "",
                        Modifier.padding(start = 76.dp, end = 16.dp, bottom = 10.dp).offset(y = (-6).dp),
                        style = MaterialTheme.typography.labelSmall, color = Sniff.Orange, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(start = 76.dp), color = Sniff.Divider)
        }
        if (sniffedRows.isNotEmpty()) {
            item { SectionHeader("Since you sniffed", "Tokens you looked at but didn't buy.") }
            items(sniffedRows, key = { "seen" + it.first.mint }) { (seen, pct, v) ->
                val t = Cache.tokens[seen.mint] ?: Token(seen.mint, seen.name, seen.symbol, seen.icon, 6, sniffedPrices[seen.mint], null, null, null,
                    null, null, false, null, null, null, false, null, null)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { Cache.tokens.putIfAbsent(t.mint, t); onOpen(Cache.tokens[t.mint]!!) }
                        .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TokenAvatar(t, 40.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(seen.name, style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Sniffed ${Fmt.age(seen.at, now)} ago" + (seen.mcap?.let { " at MC ${Fmt.compactUsd(it)}" } ?: ""),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM), color = Sniff.Slate, maxLines = 1)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Fmt.pct(pct), style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM), color = if (pct >= 0) Sniff.Up else Sniff.Down)
                        Text(v.title, style = MaterialTheme.typography.labelSmall, color = verdictColor(v))
                    }
                    SharePnlButton { shareSeen = seenShare(t, seen, pct, v) }
                }
            }
        }
        if (gone.isNotEmpty()) item {
            Text("${gone.size} earlier match${if (gone.size == 1) " has" else "es have"} died since. Even safe-looking launches often do.",
                Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
        if (reminders.isEmpty()) item {
            Text("Tip: on a token you hold, tap 2x or −30% and Sniff pings you when it's time to sell.",
                Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
        } else item { Box(Modifier.height(32.dp)) }
    }
    buyFor?.let { t -> QuickBuySheet(t, onClose = { buyFor = null }) }
    shareSeen?.let { sp -> PnlShareSheet(sp) { shareSeen = null } }
}

@Composable
private fun ReminderRow(r: Reminder, now: Long, onOpen: () -> Unit, onSell: () -> Unit) {
    val tok = Cache.tokens[r.mint]
    val cur = tok?.price
    val progress = cur?.let { p -> ((p - r.basePrice) / (r.target - r.basePrice)).coerceIn(0.0, 1.0) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(enabled = tok != null, onClick = onOpen).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tok?.let { TokenAvatar(it, 40.dp) } ?: Box(Modifier.size(40.dp).shimmer(20.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("${r.name} · ${r.label}" + if (r.fromBuy) " from buy" else "", style = MaterialTheme.typography.titleSmall,
                color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.firedAt != null) Text("Hit ${Fmt.age(r.firedAt, now)} ago", style = MaterialTheme.typography.labelMedium, color = Sniff.Orange)
            else {
                Text(androidx.compose.ui.text.buildAnnotatedString { append("Target "); append(Fmt.price(r.target)); append(" · now "); append(Fmt.price(cur)) },
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate, maxLines = 1)
                progress?.let { p ->
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) {
                        Box(Modifier.fillMaxWidth(p.toFloat()).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (r.above) Sniff.Up else Sniff.Down))
                    }
                }
            }
        }
        if (r.firedAt != null && tok != null) TextButton(onSell) { Text("Sell", color = Sniff.Cream, style = MaterialTheme.typography.labelLarge) }
        IconButton({ Watch.remove(r.id) }) { Icon(Icons.Rounded.Close, "Remove reminder", tint = Sniff.Slate) }
    }
}
