package app.sniff.ui.screens

import app.sniff.bot.Bot
import app.sniff.bot.BotService
import app.sniff.bot.BotWallet
import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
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

@Composable
internal fun SettingsSheet(onClose: () -> Unit) {
    val app = LocalApp.current
    val androidCtx = androidx.compose.ui.platform.LocalContext.current
    val wallet = app.wallet
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
        Text("Settings", Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (BuildConfig.SHOW_MAINNET && !BuildConfig.STORE) {
        Text("Network", Modifier.padding(top = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Sniff.Ink).padding(4.dp)) {
            Network.entries.forEach { n ->
                val on = wallet.network == n
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Sniff.S3 else Color.Transparent)
                        .clickable { wallet.selectNetwork(n) },
                    contentAlignment = Alignment.Center,
                ) { Text(n.label, style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Cream else Sniff.Slate) }
            }
        }
        Text(
            if (wallet.network == Network.FORK) "Real tokens and prices, fake SOL. Runs on your Mac (Surfpool on port 18899)."
            else "Real money. Don't use the virtual Seeker's test wallet here.",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
            color = if (wallet.network == Network.FORK) Sniff.Slate else Sniff.Careful,
        )
        } else if (!BuildConfig.STORE) {
            Text("Network", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
            Text("Test fork: real tokens and prices, fake SOL. Mainnet is off in test builds.", style = MaterialTheme.typography.bodyMedium, color = Sniff.Text)
        }
        Text("Wallet", Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        val addr = wallet.address
        if (addr == null) Text("Not connected", style = MaterialTheme.typography.bodyLarge, color = Sniff.Text)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CopyAddress(addr, style = MonoStyle.copy(fontSize = 14.sp), color = Sniff.Text) }
            TextButton({ wallet.disconnect(); onClose() }) { Text("Disconnect", color = Sniff.Danger) }
        }
        // Wallets that share several accounts: tap one to use it.
        if (addr != null && wallet.accounts.size > 1) wallet.accounts.forEach { (a, label) ->
            val on = a == addr
            Row(
                Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .border(1.dp, if (on) Sniff.Orange else Sniff.Edge, RoundedCornerShape(12.dp))
                    .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { wallet.chooseAccount(a) }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label ?: "Account", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Orange else Sniff.Text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Fmt.shortAddress(a), style = MonoStyle, color = Sniff.Slate)
            }
        }
        var switching by remember { mutableStateOf(false) }
        if (addr != null) TextButton({
            switching = true
            app.bg.launch {
                try { wallet.switchAccount() } catch (e: Exception) { app.snackbar.showSnackbar(e.message ?: "Couldn't switch") }
                switching = false
            }
        }, enabled = !switching) { Text(if (switching) "Opening wallets…" else "Use another wallet or account", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
        // Default amount the Buy sheet (and alert one-tap buys) start with.
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var defaultBuy by remember { mutableStateOf(BuyDefaults.usd(ctx)) }
        Text("Default buy amount", Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1.0, 2.0, 5.0, 10.0).forEach { a ->
                val on = a == defaultBuy
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) Sniff.OrangeTint else Color.Transparent)
                        .border(1.dp, if (on) Sniff.Orange else Sniff.Edge, RoundedCornerShape(12.dp))
                        .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { defaultBuy = a; BuyDefaults.setUsd(ctx, a); BuyDefaults.setInUsd(ctx, true) },
                    contentAlignment = Alignment.Center,
                ) { Text("$" + Fmt.plain(a), style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Orange else Sniff.Text) }
            }
        }
        Text("Paid in SOL at the live price. You can switch to typing SOL in the Buy sheet.", Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        // Slippage (S22): Auto by default.
        Text("Slippage", Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf<Int?>(null) + Slippage.CHOICES).forEach { b ->
                val on = Slippage.choice == b
                Box(
                    Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) Sniff.OrangeTint else Color.Transparent)
                        .border(1.dp, if (on) Sniff.Orange else Sniff.Edge, RoundedCornerShape(12.dp))
                        .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) { Slippage.set(b) },
                    contentAlignment = Alignment.Center,
                ) { Text(b?.let { Slippage.pct(it) } ?: "Auto", style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Orange else Sniff.Text) }
            }
        }
        Text(
            Slippage.choice.let { c ->
                when {
                    c == null -> "Sniff picks per token: Jupiter's live estimate for big tokens, at least 3% for smaller ones and 5% for tokens under a day old."
                    c < 300 -> "Low slippage: best price, but fast-moving tokens often fail. Nothing is spent when they do."
                    c >= 1_000 -> "High slippage: more trades go through, but you could get up to ${Slippage.pct(c)} less than quoted."
                    else -> "Trades stop if the price moves more than ${Slippage.pct(c)} before they land."
                }
            } + if (wallet.network == Network.FORK) " On the test fork, Sniff always uses at least 15%." else "",
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall,
            color = if ((Slippage.choice ?: 0) >= 1_000) Sniff.Careful else Sniff.Slate,
        )
        Text("Fees", Modifier.padding(top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Text(feeBps(wallet.network).let { if (it == 0) "No Sniff fee right now." else "Sniff charges ${it / 100.0}% per trade, shown before every buy and sell." }, style = MaterialTheme.typography.bodyMedium, color = Sniff.Text)
        TextButton({
            androidCtx.getSharedPreferences("sniff", android.content.Context.MODE_PRIVATE).edit().putBoolean("welcomed", false).apply()
            onClose(); app.welcomed = false
        }, Modifier.padding(top = 12.dp)) { Text("Show the intro again", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
        // Legal (dApp Store: in-app privacy policy + terms, and a way to delete your data).
        Text("Legal", Modifier.padding(top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Row {
            TextButton({ openUrl(androidCtx, BuildConfig.TERMS_URL) }) { Text("Terms of use", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
            TextButton({ openUrl(androidCtx, BuildConfig.PRIVACY_URL) }) { Text("Privacy policy", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
        }
        var confirmDelete by remember { mutableStateOf(false) }
        TextButton({ confirmDelete = true }) { Text("Delete Sniff's data on this phone", color = Sniff.Danger, style = MaterialTheme.typography.labelLarge) }
        if (confirmDelete) androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete Sniff's data?") },
            text = { Text("This removes your trade history, P/L, reminders, alerts and settings from this phone, and disconnects your wallet. Your tokens and SOL stay in your wallet. " +
                (if (BotWallet.exists) "The Bot, its rules and its wallet are kept, so you can't lose its money by accident. " else "") + "This can't be undone.") },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    deleteLocalData(androidCtx)
                    wallet.disconnect(); onClose(); app.welcomed = false
                }) { Text("Delete", color = Sniff.Danger) }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel", color = Sniff.Cream) } },
            containerColor = Sniff.S2, titleContentColor = Sniff.Cream, textContentColor = Sniff.Text,
        )
        Text("Meme tokens are very risky. Sniff shows information, not advice. · v${BuildConfig.VERSION_NAME}",
            Modifier.padding(top = 24.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
    }
}


object BuyDefaults {
    private fun p(ctx: android.content.Context) = ctx.getSharedPreferences("sniff", android.content.Context.MODE_PRIVATE)
    /** Default in SOL (used when you type in SOL). */
    fun get(ctx: android.content.Context) = p(ctx).getFloat("default_buy", 0.25f).toDouble()
    fun set(ctx: android.content.Context, v: Double) = p(ctx).edit().putFloat("default_buy", v.toFloat()).apply()
    /** Default in dollars (the normal way to type a buy). */
    fun usd(ctx: android.content.Context) = p(ctx).getFloat("default_buy_usd", 5f).toDouble()
    fun setUsd(ctx: android.content.Context, v: Double) = p(ctx).edit().putFloat("default_buy_usd", v.toFloat()).apply()
    fun inUsd(ctx: android.content.Context) = p(ctx).getBoolean("buy_in_usd", true)
    fun setInUsd(ctx: android.content.Context, v: Boolean) = p(ctx).edit().putBoolean("buy_in_usd", v).apply()
}


fun openUrl(ctx: android.content.Context, url: String) {
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Wipes what Sniff keeps on the phone, except the Bot and its wallet: deleting that key could lose real money. */
fun deleteLocalData(ctx: android.content.Context) {
    listOf("sniff", "sniff_ledger", "sniff_watch").forEach { ctx.getSharedPreferences(it, android.content.Context.MODE_PRIVATE).edit().clear().apply() }
    androidx.work.WorkManager.getInstance(ctx).cancelAllWork()
    // cancelAllWork also dropped the Bot's 15-minute backup check: put it back if the Bot is on.
    if (Bot.enabled && Bot.running) BotService.start(ctx)
    runCatching { java.io.File(ctx.cacheDir, "share").deleteRecursively() }
    ctx.getSharedPreferences("sniff_seen", android.content.Context.MODE_PRIVATE).edit().clear().apply()
    Ledger.bump(); Watch.bump(); Sniffed.bump()
}
