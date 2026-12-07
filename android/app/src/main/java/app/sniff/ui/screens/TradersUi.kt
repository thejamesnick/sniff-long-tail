package app.sniff.ui.screens

import app.sniff.*
import app.sniff.bot.Bot
import app.sniff.bot.Follow
import app.sniff.bot.Followed
import app.sniff.bot.WalletWatch
import app.sniff.data.*
import app.sniff.ui.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.launch

/** Most wallets you can follow at once (one live subscription each). */
private const val MAX_FOLLOW = 20

private fun Double.signedUsd() = (if (this >= 0) "+" else "−") + Fmt.compactUsd(kotlin.math.abs(this)).let { if (kotlin.math.abs(this) < 1000) Fmt.usd(kotlin.math.abs(this)) else it }

private fun hold(secs: Long?): String = when {
    secs == null || secs <= 0 -> "—"
    secs < 60 -> "${secs}s"
    secs < 3_600 -> "${secs / 60}m"
    secs < 86_400 -> "${secs / 3_600}h ${secs % 3_600 / 60}m"
    else -> "${secs / 86_400}d ${secs % 86_400 / 3_600}h"
}

/** Top traders (S28): the best wallets by profit, the ones you follow, and a page per wallet. */
@Composable
fun TopTradersPage(pad: PaddingValues, open: (Token) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Follow.rev
    Traders.rev
    var days by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(1) }
    var selected by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val board = remember(days, Traders.rev) { Traders.top(days) }
    val (seenWallets, seenTokens, since) = remember(Traders.rev) { Traders.stats() }

    selected?.let { w -> TraderPage(pad, w, open) { selected = null }; return }

    val following = Follow.list()
    // Header stays put while the list scrolls (NJ).
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
    var showFollowing by remember { mutableStateOf(false) }
    PageTop("Top traders", onBack) {
        // Followed wallets live in their own pop-up, not mixed into the leaderboard (NJ).
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(if (following.isNotEmpty()) Sniff.OrangeTint else Sniff.S2)
                .clickable(role = Role.Button) { showFollowing = true }.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (following.isNotEmpty()) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone, null, Modifier.size(16.dp),
                tint = if (following.isNotEmpty()) Sniff.Orange else Sniff.Slate)
            Text(" ${following.size}", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (following.isNotEmpty()) Sniff.Orange else Sniff.Text)
        }
    }
    if (showFollowing) FollowingSheet(following, onClose = { showFollowing = false }) { w -> showFollowing = false; selected = w }
    LazyColumn(Modifier.weight(1f)) {
        item {
            Text(
                "The wallets making the most on meme coins, " + (if (Gecko.viaCoinGecko) "ranked by real profit from CoinGecko" else "found by Sniff from live trades") + ". Follow one to hear the second it trades" +
                    if (Bot.enabled) ", or let the bot copy its buys." else ".",
                Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate,
            )
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Best by profit", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
                listOf(1 to "1D", 7 to "7D").forEach { (d, label) -> Pill(label, days == d) { days = d } }
            }
        }
        if (board.isEmpty()) item {
            EmptyState("Sniff is watching", if (seenWallets == 0) "It's reading live trades on the hottest meme coins. The first traders show up in a few minutes. Keep Sniff open" +
                (if (Bot.enabled) " or the bot running." else ".") else "Seen $seenWallets wallets on $seenTokens tokens so far. A wallet shows up here once it has traded 2+ tokens at a profit.")
        } else itemsIndexedSafe(board) { i, t ->
            LeaderRow(i + 1, t, following = following.any { it.wallet == t.wallet },
                onBell = { if (following.none { it.wallet == t.wallet } && following.size < MAX_FOLLOW) Follow.save(newFollow(t.wallet, null)) else Follow.remove(t.wallet) },
            ) { selected = t.wallet }
        }
        item { Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)) { DataCredit() } }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (if (Gecko.viaCoinGecko) "Ranked by Sniff from CoinGecko profit data: $seenWallets wallets on $seenTokens hot tokens" else "Found by Sniff from $seenWallets wallets on $seenTokens tokens") + (if (since > 0) " since ${Fmt.age(since)} ago" else "") +
                        (if (Traders.lastRound > 0) " · updated ${Fmt.age(Traders.lastRound)} ago" else "") +
                        "",
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim,
                )
                TextButton({ if (!refreshing) scope.launch { refreshing = true; Traders.refresh(); refreshing = false } }, enabled = !refreshing) {
                    Text(if (refreshing) "Updating…" else "Update", color = Sniff.Orange)
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedSafe(list: List<TraderBook.Trader>, row: @Composable (Int, TraderBook.Trader) -> Unit) {
    items(list.size, key = { "t" + list[it].wallet }) { i -> row(i, list[i]) }
}

private fun newFollow(wallet: String, name: String?) =
    Followed(wallet, name ?: "Trader ${wallet.take(4)}", Follow.TAGS.first(), copy = false, addedAt = System.currentTimeMillis())

@Composable
private fun PageTop(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().background(Sniff.Ink).height(60.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        IconButton(onBack, Modifier.align(Alignment.CenterStart)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Sniff.Cream) }
        trailing?.let { Box(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)) { it() } }
        Text(title, style = MaterialTheme.typography.titleLarge, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 56.dp))
    }
}

@Composable
private fun SectionTitle(title: String, right: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Sniff.Cream)
        right?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Sniff.Slate) }
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier.padding(start = 6.dp).clip(RoundedCornerShape(50)).background(if (on) Sniff.OrangeTint else Color.Transparent)
            .border(1.dp, if (on) Sniff.Orange else Sniff.Line, RoundedCornerShape(50)).clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Orange else Sniff.Text,
    )
}

/** A wallet's picture, or a colour block with its first letters. */
@Composable
private fun WalletAvatar(wallet: String, image: String?, size: Dp = 40.dp) {
    val colors = listOf(Color(0xFFFFB37A) to Color(0xFFFF6A3D), Color(0xFFC8F0FF) to Color(0xFF5AA9FF), Color(0xFFE3D7FF) to Color(0xFF9479F0), Color(0xFFFFF2B8) to Color(0xFFF2C84B))
    val (a, b) = colors[(wallet.hashCode() and 0x7fffffff) % colors.size]
    val fallback = @Composable {
        Box(Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(a, b))), contentAlignment = Alignment.Center) {
            Text(wallet.take(2), color = Sniff.Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (image == null) fallback() else SubcomposeAsyncImage(
        model = image, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape).background(Sniff.S2), loading = { fallback() }, error = { fallback() },
    )
}

@Composable
private fun LeaderRow(rank: Int, t: TraderBook.Trader, following: Boolean, onBell: () -> Unit, onTap: () -> Unit) {
    val f = Follow.get(t.wallet)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(onClick = onTap).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$rank", Modifier.width(26.dp), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (rank <= 3) Sniff.Orange else Sniff.Slate)
        WalletAvatar(t.wallet, null)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(Fmt.shortAddress(t.wallet), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(t.winRate?.let { "Win ${Math.round(it)}%" }, "${t.tokens} tokens", "active ${Fmt.age(t.lastTrade)} ago").joinToString(" · "),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Slate, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(t.pnl.signedUsd(), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (t.pnl >= 0) Sniff.Up else Sniff.Down)
        IconButton(onBell) {
            Icon(if (following) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone, if (following) "Stop following" else "Follow", tint = if (following) Sniff.Orange else Sniff.Slate)
        }
    }
}

/** The wallets you follow, in a pop-up of their own. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FollowingSheet(list: List<Followed>, onClose: () -> Unit, onOpen: (String) -> Unit) {
    ModalBottomSheet(onClose, containerColor = Sniff.S1) {
        Text("Following", Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = TextAlign.Center)
        Text(
            if (list.isEmpty()) "" else if (WalletWatch.connected) "Live: you'll get a ping when they trade." else "Connecting…",
            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center,
        )
        if (list.isEmpty()) EmptyState("Not following anyone", "Tap the bell on a top trader to get a ping when they buy or sell.")
        else LazyColumn(Modifier.padding(bottom = 24.dp)) {
            items(list, key = { "f" + it.wallet }) { f -> FollowedRow(f) { onOpen(f.wallet) } }
        }
    }
}

@Composable
private fun FollowedRow(f: Followed, onTap: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().card().clickable(onClick = onTap).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WalletAvatar(f.wallet, null, 36.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(Fmt.shortAddress(f.wallet), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
        }
        val paused = f.wallet in Follow.busy()
        Text(
            if (paused) "Paused: bot" else if (f.copy) "Copying" else "Following",
            Modifier.clip(RoundedCornerShape(50)).background(if (f.copy) Sniff.OrangeTint else Sniff.S3).padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = if (f.copy) Sniff.Orange else Sniff.Text,
        )
    }
}

// ---------------------------------------------------------------- one trader

@Composable
private fun TraderPage(pad: PaddingValues, wallet: String, open: (Token) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Follow.rev
    Traders.rev
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val profile = remember(wallet, Traders.rev) { Traders.profile(wallet) }
    val f = Follow.get(wallet)
    val s = profile.trader
    val name = Fmt.shortAddress(wallet)
    val openMint: (String) -> Unit = { mint ->
        Cache.tokens[mint]?.let(open) ?: scope.launch {
            runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }.getOrNull()?.let { Cache.remember(listOf(it)); open(it) }
                ?: app.snackbar.showSnackbar("Couldn't open that token right now.")
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = pad.calculateBottomPadding())) {
    PageTop(name, onBack)
    LazyColumn(Modifier.weight(1f)) {
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                WalletAvatar(wallet, null, 64.dp)
                Box(Modifier.padding(top = 8.dp)) { CopyAddress(wallet) }
            }
        }
        item { Column {
            val pnl = s?.pnl
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Profit", pnl?.signedUsd() ?: "—", if ((pnl ?: 0.0) >= 0) Sniff.Up else Sniff.Down, Modifier.weight(1f))
                Stat("Win rate", s?.winRate?.let { "${Math.round(it)}%" } ?: "—", Sniff.Cream, Modifier.weight(1f))
                Stat("Tokens", s?.tokens?.toString() ?: "—", Sniff.Cream, Modifier.weight(1f))
                Stat("Avg hold", hold(s?.avgHoldSecs), Sniff.Cream, Modifier.weight(1f))
            }
            // Their whole Solana history, from CoinGecko (not just the tokens Sniff watched).
            profile.allTime?.let { a ->
                val total = a.realized + a.unrealized
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().card(12.dp).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("All time on Solana", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                        Text("${Fmt.compact(a.tokens.toDouble())} tokens traded · ${a.realized.signedUsd()} taken out",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Dim)
                    }
                    Text(total.signedUsd(), style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM),
                        color = if (total >= 0) Sniff.Up else Sniff.Down)
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp), contentAlignment = Alignment.CenterEnd) { DataCredit() }
            }
        } }
        item { FollowCard(wallet, f, defaultName = null) }

        item { SectionTitle("Holding now", profile.holding.sumOf { it.value ?: 0.0 }.takeIf { it > 0 }?.let { Fmt.usd(it) }) }
        if (profile.holding.isEmpty()) item { Text("Nothing Sniff has seen.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate) }
        items(profile.holding, key = { "h" + it.mint }) { p -> PositionLine(p) { openMint(p.mint) } }
        item { SectionTitle("Recent trades") }
        if (profile.trades.isEmpty()) item { Text("None seen yet.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate) }
        items(profile.trades, key = { "t" + it.sig + it.mint + it.time }) { t -> TradeLine(t) { openMint(t.mint) } }
        item {
            Text((if (Gecko.viaCoinGecko) "Profit on hot tokens and all-time totals from CoinGecko; recent trades are the ones Sniff saw live." else "Found by Sniff from live trades on the tokens it watched, so it's not this wallet's full history.") + " Copying a wallet is your call: some \"smart\" wallets buy early, then sell into the people copying them. ${Gecko.credit}.",
                Modifier.padding(horizontal = 20.dp, vertical = 16.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
        }
    }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier.card(12.dp).padding(horizontal = 10.dp, vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Sniff.Slate, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = TNUM), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Follow, and (with the bot) copy. Kept to two controls (NJ: no names or tags). */
@Composable
private fun FollowCard(wallet: String, f: Followed?, defaultName: String?) {
    val rules = Bot.rules()
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) {
        if (f == null) {
            val full = Follow.list().size >= MAX_FOLLOW
            PrimaryButton(if (full) "Following $MAX_FOLLOW already" else "Follow", { Follow.save(newFollow(wallet, defaultName)) }, Modifier.fillMaxWidth(),
                enabled = !full, icon = Icons.Rounded.NotificationsNone)
            Text("Get a ping the moment it buys or sells.", Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = Sniff.Slate, textAlign = TextAlign.Center)
            return@Column
        }
        OutlinedButton({ Follow.remove(wallet) }, Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(24.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Sniff.Orange)) {
            Icon(Icons.Rounded.Notifications, null, Modifier.size(18.dp), tint = Sniff.Orange)
            Text("  Following", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge)
        }
        if (wallet in Follow.busy()) {
            Text("Paused: this wallet trades non-stop, so it's a bot. No pings or copies from it.", Modifier.fillMaxWidth().padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = Sniff.Careful, textAlign = TextAlign.Center)
            return@Column
        }
        if (Bot.enabled) Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().card().clickable(role = Role.Switch) { Follow.save(f.copy(copy = !f.copy)) }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Copy buys", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                Text("Bot buys ${Fmt.usd(rules.bagUsd)} when they do", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }
            Switch(f.copy, null, Modifier.padding(start = 12.dp), colors = SwitchDefaults.colors(checkedTrackColor = Sniff.Orange, checkedThumbColor = Sniff.OnOrange,
                uncheckedTrackColor = Sniff.S3, uncheckedThumbColor = Sniff.Slate, uncheckedBorderColor = Sniff.Edge))
        }
    }
}

@Composable
private fun PositionLine(p: TraderBook.Position, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onTap).padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TokenAvatar(Cache.tokens[p.mint] ?: Token(p.mint, p.symbol, p.symbol, null, 6, null, null, null, null, null, null, true, null, null, null, false, null, null), 36.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(p.symbol, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("last trade ${Fmt.age(p.lastTrade)} ago", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.usd(p.value), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Cream)
            p.pnl?.let { Text(it.signedUsd(), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = if (it >= 0) Sniff.Up else Sniff.Down) }
        }
    }
}

@Composable
private fun TradeLine(t: TraderBook.Trade, onTap: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onTap).padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(if (t.buy) Sniff.OrangeTint else Sniff.Cream.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
            Icon(if (t.buy) Icons.Rounded.Add else Icons.Rounded.Remove, null, Modifier.size(16.dp), tint = if (t.buy) Sniff.Orange else Sniff.Cream)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("${if (t.buy) "Bought" else "Sold"} ${t.symbol}", style = MaterialTheme.typography.bodyMedium, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Fmt.age(t.time)} ago", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
        }
        Text(Fmt.usd(t.usd), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (t.buy) Sniff.Text else Sniff.Up)
    }
}
