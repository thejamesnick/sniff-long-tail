package app.sniff.ui.sheets

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import android.content.ContentValues
import android.content.Intent
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shareable P&L card (S18): the result picks a meme tier, which sets a big caption, the tier colour and a picture.
 * Pictures: drop `meme_<tier>.png` (e.g. `meme_rugged.png`) into res/drawable and it's used automatically;
 * until then the Sniff nose stands in (upside down for losses). No wallet address on the card; $ can be hidden.
 */
enum class MemeTier(val key: String, val color: Color, val titles: List<String>, val lines: List<String>) {
    RUGGED("rugged", Color(0xFFFF5A5F),
        listOf("RUGGED", "IT'S SO OVER", "DEV SOLD"),
        listOf("the nose was blocked", "bought the top, sold the floor, kept the lesson", "should've trusted the badge")),
    DOWN_BAD("down_bad", Color(0xFFFF7A6B),
        listOf("DOWN BAD", "NOT FINANCIAL ADVICE", "PAIN"),
        listOf("holding for the culture", "it's not a loss until I say so", "zoom out (please)")),
    SCRATCH("scratch", Color(0xFFFFB86B),
        listOf("PAPER CUT", "MINOR SETBACK", "STILL STANDING"),
        listOf("just a scratch", "tuition paid", "we go again")),
    EVEN("even", Color(0xFFF4E9D8),
        listOf("BREAK EVEN", "CAME BACK HOME", "ZERO SUM ZEN"),
        listOf("came for gains, left with vibes", "the fee was the real trade", "perfectly balanced")),
    UP("up", Color(0xFF7FD1AE),
        listOf("SNIFFED IT OUT", "GOOD NOSE", "WE'RE SO BACK"),
        listOf("smelled it before it cooked", "the nose knows", "early is a feeling")),
    MOON("moon", Color(0xFF2EE6B6),
        listOf("BIG SNIFF ENERGY", "SENT IT", "COOKED THEM"),
        listOf("multiplied, not memed", "the nose doesn't miss", "told my friends. they didn't listen")),
    LEGEND("legend", Color(0xFFFF873C),
        listOf("LEGENDARY SNIFF", "GENERATIONAL", "THE NOSE OF GOD"),
        listOf("this one goes in the museum", "retire? not yet", "screenshot taken, bloodline secured"));

    companion object {
        fun of(pct: Double) = when {
            pct <= -90 -> RUGGED
            pct <= -30 -> DOWN_BAD
            pct < -3 -> SCRATCH
            pct <= 5 -> EVEN
            pct < 100 -> UP
            pct < 900 -> MOON
            else -> LEGEND
        }
    }
}

/** What goes on the card. [sold] = closed trade; otherwise an open position at today's price. */
data class PnlShare(
    val token: Token, val pct: Double, val usd: Double, val sold: Boolean, val at: Long = System.currentTimeMillis(),
    /** Set for a token you sniffed but didn't buy (S23): the card says what you missed or dodged. */
    val seen: SeenVerdict? = null, val seenMcap: Double? = null, val nowMcap: Double? = null,
)

/** Colour, captions and picture key for a card. P&L cards use the meme tier; sniffed cards their verdict. */
data class CardLook(val key: String, val color: Color, val titles: List<String>, val lines: List<String>)

val MemeTier.look get() = CardLook(key, color, titles, lines)

fun seenLook(v: SeenVerdict): CardLook = when (v) {
    SeenVerdict.MISSED_MOON -> CardLook("missed_moon", Color(0xFFFF873C),
        listOf("MISSED THE MOON", "THE ONE THAT GOT AWAY", "NOT MY MOON"),
        listOf("saw it. sniffed it. skipped it.", "next time I ape", "my nose knew, my thumb didn't"))
    SeenVerdict.FADED -> CardLook("faded", Color(0xFFFFB86B),
        listOf("FADED", "WATCHED IT RUN", "SO CLOSE"),
        listOf("should've trusted the nose", "it left without me", "faded the bag, kept the lesson"))
    SeenVerdict.DODGED -> CardLook("dodged", Color(0xFF2EE6B6),
        listOf("DODGED A RUG", "THE NOSE KNEW", "CLEAN ESCAPE"),
        listOf("smelled it from a mile away", "skipped it, saved it", "not today, rug"))
    SeenVerdict.FLAT -> CardLook("flat", Color(0xFFF4E9D8),
        listOf("STILL SNIFFING", "ON WATCH", "NOTHING YET"),
        listOf("patience is a position", "the nose is waiting", "no move, no loss"))
}

fun verdictColor(v: SeenVerdict) = seenLook(v).color

fun lookFor(share: PnlShare): CardLook = share.seen?.let { seenLook(it) } ?: MemeTier.of(share.pct).look

/** A card for a token you sniffed but didn't buy. */
fun seenShare(token: Token, seen: Seen, pct: Double, v: SeenVerdict) =
    PnlShare(token, pct, 0.0, sold = false, seen = v, seenMcap = seen.mcap, nowMcap = token.mcap)

/** P&L for a finished sale, from the ledger record of that transaction. Null when Sniff doesn't know the cost. */
fun soldPnl(token: Token, d: TradeStage.Done, wallet: String?): PnlShare? {
    val realized = d.realizedUsd ?: return null
    val rec = Ledger.trades(d.network, wallet).firstOrNull { it.signature == d.signature } ?: return null
    val cost = (rec.usd ?: return null) - realized
    if (cost <= 0) return null
    return PnlShare(token, realized / cost * 100, realized, sold = true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PnlShareSheet(share: PnlShare, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val tier = lookFor(share)
    var pick by remember { mutableIntStateOf((share.at % 3).toInt()) }
    var showUsd by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    val layer = rememberGraphicsLayer()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    /** Renders the card exactly as previewed and writes a PNG to the app's cache. */
    suspend fun render(): File {
        val bmp = layer.toImageBitmap().asAndroidBitmap()
        return withContext(Dispatchers.IO) {
            File(ctx.cacheDir, "share").apply { mkdirs() }.resolve("sniff-pnl.png").also { f ->
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    ModalBottomSheet(onClose, sheetState = state, containerColor = Sniff.S1) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text(if (share.seen != null) "Share your sniff" else "Share your P&L", Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Box(
                Modifier.padding(top = 14.dp).fillMaxWidth()
                    .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) },
            ) { PnlCard(share, tier, pick % tier.titles.size, showUsd) }
            Row(Modifier.padding(top = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ pick++ }) {
                    Icon(Icons.Rounded.Casino, null, Modifier.size(18.dp), tint = Sniff.Orange)
                    Text("  New caption", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.weight(1f))
                Text(if (share.seen != null) "Show MC" else "Show $", style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
                Switch(showUsd, { showUsd = it }, Modifier.padding(start = 8.dp), colors = SwitchDefaults.colors(checkedTrackColor = Sniff.Orange,
                    checkedThumbColor = Sniff.OnOrange, uncheckedTrackColor = Sniff.S3, uncheckedThumbColor = Sniff.Slate, uncheckedBorderColor = Sniff.Edge))
            }
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    {
                        busy = true
                        scope.launch {
                            val ok = runCatching {
                                val f = render()
                                withContext(Dispatchers.IO) {
                                    val values = ContentValues().apply {
                                        put(MediaStore.Images.Media.DISPLAY_NAME, "sniff-pnl-${System.currentTimeMillis()}.png")
                                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Sniff")
                                    }
                                    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                                    ctx.contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                                }
                            }.isSuccess
                            busy = false
                            app.snackbar.showSnackbar(if (ok) "Saved to Pictures/Sniff" else "Couldn't save the picture")
                        }
                    },
                    Modifier.weight(1f).height(56.dp), enabled = !busy, shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(Sniff.S3, Sniff.Cream),
                ) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(20.dp))
                    Text("  Save", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp))
                }
                PrimaryButton(
                    if (busy) "Getting it ready…" else "Share", enabled = !busy, icon = Icons.Rounded.Share, modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching {
                                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".share", render())
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_TEXT, "${tier.titles[pick % tier.titles.size].lowercase().replaceFirstChar { it.uppercase() }} on \$${share.token.symbol}. Sniffed on Sniff")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "Share your P&L"))
                            }
                            busy = false
                        }
                    },
                )
            }
            Text("Your wallet address is never on the card.", Modifier.padding(top = 10.dp).fillMaxWidth(),
                style = MaterialTheme.typography.labelMedium, color = Sniff.Dim, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun PnlCard(share: PnlShare, tier: CardLook, pick: Int, showUsd: Boolean) {
    val ctx = LocalContext.current
    val meme = remember(tier) { ctx.resources.getIdentifier("meme_${tier.key}", "drawable", ctx.packageName).takeIf { it != 0 } }
    val up = if (share.seen != null) share.pct >= 0 else share.usd >= 0
    Box(
        Modifier.fillMaxWidth().aspectRatio(4f / 5f).clip(RoundedCornerShape(24.dp)).background(Sniff.Ink)
            .border(1.dp, tier.color.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
    ) {
        // Tier glow from the top right.
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(tier.color.copy(alpha = 0.28f), Color.Transparent),
            center = androidx.compose.ui.geometry.Offset(900f, 0f), radius = 1100f)))
        // The meme: its picture when there is one, otherwise a big tilted nose.
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 52.dp).size(150.dp), contentAlignment = Alignment.Center) {
            if (meme != null) Image(painterResource(meme), null, Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)), contentScale = ContentScale.Crop)
            else NoseMark(130.dp, tier.color.copy(alpha = 0.9f), Modifier.rotate(if (up) -14f else 166f))
        }
        Column(Modifier.fillMaxSize().padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NoseMark(20.dp)
                Text("Sniff", Modifier.padding(start = 6.dp), fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = Sniff.Cream)
                Spacer(Modifier.weight(1f))
                Text(SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(share.at)), style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
            }
            Row(Modifier.padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                TokenAvatar(share.token, 40.dp)
                Column(Modifier.padding(start = 10.dp)) {
                    Text(share.token.name, style = MaterialTheme.typography.titleMedium, color = Sniff.Cream, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("\$${share.token.symbol} · ${when { share.seen != null -> "Sniffed, didn't buy"; share.sold -> "Sold"; else -> "Holding" }}", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                }
            }
            Text(tier.titles[pick], Modifier.padding(top = 26.dp), fontFamily = Manrope, fontWeight = FontWeight.ExtraBold,
                fontSize = 30.sp, lineHeight = 32.sp, color = tier.color)
            Text(
                (if (share.pct >= 0) "+" else "−") + pctText(kotlin.math.abs(share.pct)),
                fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = 56.sp, lineHeight = 60.sp,
                color = Sniff.Cream, style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = TNUM),
            )
            if (showUsd && share.seen != null) Text(
                (share.seenMcap?.let { "MC ${Fmt.compactUsd(it)} → ${Fmt.compactUsd(share.nowMcap)}" } ?: "since I first sniffed it"),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TNUM), color = tier.color,
            )
            if (showUsd && share.seen == null) Text(
                (if (up) "+" else "−") + Fmt.usd(kotlin.math.abs(share.usd)) + if (up) " profit" else " loss",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TNUM), color = if (up) Sniff.Up else Sniff.Down,
            )
            Spacer(Modifier.weight(1f))
            Text("“${tier.lines[pick % tier.lines.size]}”", Modifier.padding(end = 150.dp), style = MaterialTheme.typography.bodyLarge, color = Sniff.Text)
            Text("Sniff out the gems. Skip the rugs.", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
        }
    }
}

private fun pctText(p: Double) = when {
    p >= 1000 -> "${"%,.0f".format(Locale.US, p)}%"
    p >= 100 -> "${"%.0f".format(Locale.US, p)}%"
    else -> "${"%.1f".format(Locale.US, p)}%"
}

/** Small share icon used next to P&L figures. */
@Composable
fun SharePnlButton(onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Share, "Share P&L", Modifier.size(18.dp), tint = Sniff.Orange)
    }
}
