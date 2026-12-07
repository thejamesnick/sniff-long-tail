package app.sniff.ui.screens

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.sheets.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The Hot tab's top: Rising fast, then "Passed the sniff test", then the full ranked list. Gives the feed a shape instead of an endless scroll. */

@Composable
fun SectionHeader(title: String, subtitle: String? = null) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = MaterialTheme.typography.titleMedium.fontSize * 1.15f), color = Sniff.Cream)
        if (subtitle != null) Text(subtitle, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
    }
}

/** A side-scrolling row of token cards. */
@Composable
fun Rail(tokens: List<Pair<Token, Level>>, now: Long, showAge: Boolean, onOpen: (Token) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(tokens, key = { it.first.mint }) { (t, level) ->
            Column(
                Modifier.width(150.dp).clip(RoundedCornerShape(20.dp)).background(Sniff.S1)
                    .border(1.dp, Sniff.Line, RoundedCornerShape(20.dp)).clickable { onOpen(t) }.padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    TokenAvatar(t, 40.dp)
                    Spacer(Modifier.weight(1f))
                    if (showAge) Text("${Fmt.age(t.createdAt, now)} old", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Orange)
                }
                Text(t.symbol, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.name, style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    FlashingPrice(t.price, MaterialTheme.typography.titleSmall)
                }
                ChangeText(t.change24h)
                Box(Modifier.padding(top = 10.dp)) { SafetyBadge(level) }
            }
        }
    }
}

@Composable
fun ListFooter(text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        NoseMark(22.dp, Sniff.Edge)
        Text(text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
    }
}

// ---------------------------------------------------------------- Rising fast: 4-across pages

/**
 * Young tokens whose market cap grew fastest for their age: market cap ÷ hours alive.
 * Only tokens 15 minutes to 3 days old (so it never repeats "Just launched"), at least $30K market cap, up over 24h.
 */
fun risingFast(pool: List<Token>, now: Long = System.currentTimeMillis()): List<Token> =
    pool.distinctBy { it.mint }.filter { t ->
        val age = t.createdAt?.let { now - it } ?: return@filter false
        age in (15 * 60_000L)..(3 * 86_400_000L) && (t.mcap ?: 0.0) >= 30_000 && (t.change24h ?: 0.0) > 0
    }.sortedByDescending { t -> (t.mcap ?: 0.0) / ((now - t.createdAt!!) / 3_600_000.0).coerceAtLeast(0.5) }.take(16)

@Composable
fun RisingGrid(tokens: List<Pair<Token, Level>>, now: Long, onOpen: (Token) -> Unit) {
    val pages = tokens.chunked(4)
    val pager = androidx.compose.foundation.pager.rememberPagerState { pages.size }
    Column {
        androidx.compose.foundation.pager.HorizontalPager(
            pager, contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 8.dp,
        ) { p ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pages[p].forEach { (t, level) -> MiniCard(t, level, now, Modifier.weight(1f)) { onOpen(t) } }
                repeat(4 - pages[p].size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) { i ->
                val on = i == pager.currentPage
                Box(Modifier.padding(horizontal = 3.dp).size(width = if (on) 16.dp else 6.dp, height = 6.dp).clip(RoundedCornerShape(3.dp))
                    .background(if (on) Sniff.Orange else Sniff.Edge))
            }
        }
    }
}

@Composable
private fun MiniCard(t: Token, level: Level, now: Long, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Sniff.S1).border(1.dp, Sniff.Line, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(vertical = 12.dp, horizontal = 6.dp)
            .androidSemantics("${t.name}, ${level.label}, market cap ${Fmt.compactUsd(t.mcap)}, ${Fmt.age(t.createdAt, now)} old"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            TokenAvatar(t, 40.dp)
            // Safety as a small icon on the avatar (the word is in the card's description and on the token page).
            Box(
                Modifier.align(Alignment.BottomEnd).size(18.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Sniff.S1).padding(2.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape).background(level.color().copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) { Icon(level.icon(), null, Modifier.size(11.dp), tint = level.color()) }
        }
        Text(t.symbol, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Fmt.compactUsd(t.mcap), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = TNUM), color = Sniff.Cream, maxLines = 1)
        Text("${Fmt.age(t.createdAt, now)} old", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Orange, maxLines = 1)
        ChangeText(t.change24h, MaterialTheme.typography.labelMedium)
    }
}

private fun Modifier.androidSemantics(desc: String) =
    this.then(androidx.compose.ui.Modifier.semantics(mergeDescendants = true) { contentDescription = desc })

@Composable
fun RisingPlaceholder() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) {
            Column(
                Modifier.weight(1f).height(132.dp).clip(RoundedCornerShape(16.dp)).background(Sniff.S1).border(1.dp, Sniff.Line, RoundedCornerShape(16.dp)),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(40.dp).shimmer(20.dp))
                Skeleton(44.dp, 10.dp, 5.dp, Modifier.padding(top = 10.dp))
                Skeleton(32.dp, 8.dp, 4.dp, Modifier.padding(top = 6.dp))
            }
        }
    }
}
