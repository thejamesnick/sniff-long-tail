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

@Composable
private fun ActivityRow(t: TradeRecord, onOpen: (Token) -> Unit) {
    val tok = Cache.tokens[t.mint]
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = tok != null) { tok?.let(onOpen) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val buy = t.side == Side.BUY
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (buy) Sniff.OrangeTint else Sniff.Cream.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
            Icon(if (buy) Icons.Rounded.Add else Icons.Rounded.Remove, null, Modifier.size(18.dp), tint = if (buy) Sniff.Orange else Sniff.Cream)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("${if (buy) "Bought" else "Sold"} ${Fmt.compact(t.tokenAmount)} ${t.symbol}", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TNUM),
                color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Fmt.age(t.time)} ago", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
        }
        Text((if (buy) "−" else "+") + Fmt.sol(t.sol) + " SOL", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM),
            color = if (buy) Sniff.Text else Sniff.Up)
    }
}


/** A bot trade from its log (the bot's own wallet). */
@Composable
private fun BotLogRow(l: BotLog, onOpen: (Token) -> Unit) {
    val tok = Cache.tokens[l.mint]
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(enabled = tok != null) { tok?.let(onOpen) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (l.buy) Sniff.OrangeTint else Sniff.Cream.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
            Icon(if (l.buy) Icons.Rounded.Add else Icons.Rounded.Remove, null, Modifier.size(18.dp), tint = if (l.buy) Sniff.Orange else Sniff.Cream)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Bot ${if (l.buy) "bought" else "sold"} ${l.symbol}", style = MaterialTheme.typography.bodyMedium, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Fmt.age(l.time)} ago · ${l.text}", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        l.usd?.let { Text((if (l.buy) "−" else "+") + Fmt.usd(it), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = if (l.buy) Sniff.Text else Sniff.Up) }
    }
}

/** Every trade made in Sniff (kept on this phone), in its own sheet so Portfolio stays about what you hold. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivitySheet(onOpen: (Token) -> Unit, onClose: () -> Unit) {
    val wallet = LocalApp.current.wallet
    val trades = Ledger.trades(wallet.network, wallet.address)
    // The bot's real buys and sells (its own wallet), mixed in by time.
    val botLog = if (Bot.enabled && Bot.real) Bot.log() else emptyList()
    val rows: List<Any> = (trades.map { it.time to it } + botLog.map { it.time to it }).sortedByDescending { it.first }.map { it.second }
    ModalBottomSheet(onClose, containerColor = Sniff.S1) {
        Text("Activity", Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (rows.isEmpty()) EmptyState("No trades yet", "Your buys and sells in Sniff show up here.")
        else LazyColumn(Modifier.padding(bottom = 16.dp)) {
            items(rows, key = { r -> if (r is TradeRecord) "a" + r.signature else "b" + (r as BotLog).let { "${it.time}${it.mint}${it.text.hashCode()}" } }) { r ->
                if (r is TradeRecord) ActivityRow(r, onOpen) else BotLogRow(r as BotLog, onOpen)
            }
        }
    }
}
