package app.sniff.ui.screens

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.sheets.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * First run (docs/04-screens.md §1): one screen. The pitch, then the three things a scared-but-curious
 * trader needs to trust Sniff: every token is checked (and what the badges mean), you approve every trade,
 * Sniff pings you when to sell. Connecting is never forced ("Look around first"). Notifications are asked
 * for later, the first time you set a sell reminder, when it's obvious why.
 */
@Composable
fun Welcome(onDone: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    NosePattern()
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 12.dp)) {
        // Scrolls only if it must (big text sizes); on a Seeker it fits.
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Spacer(Modifier.height(24.dp))
            NoseMark(64.dp)
            Text(
                buildAnnotatedString {
                    append("Sniff out the gems.\n")
                    withStyle(SpanStyle(color = Sniff.Orange)) { append("Skip the rugs.") }
                },
                Modifier.padding(top = 24.dp), style = MaterialTheme.typography.displaySmall, color = Sniff.Cream,
            )
            Text(
                "Buy and sell Solana meme tokens from your phone.",
                Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge, color = Sniff.Slate,
            )
            Spacer(Modifier.height(24.dp))
            Point(Icons.Rounded.Shield, "Checked before you buy", "Every token gets a badge, so you know the risk first.") {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SafetyBadge(Level.OK); SafetyBadge(Level.CAREFUL); SafetyBadge(Level.DANGER)
                }
            }
            Point(Icons.Rounded.Lock, "You approve your trades", "Swipe, then approve in your wallet (Seed Vault, Phantom, Solflare…). Its keys never leave it. Only the optional Bot trades by itself, from its own separate wallet.")
            Point(Icons.Rounded.NotificationsActive, "Pings when it's time to sell", "Set 2x or −30% on anything you hold. Only the Bot sells by itself, if you turn it on.")
            Spacer(Modifier.height(16.dp))
        }
        PrimaryButton(
            if (busy) "Opening your wallet…" else "Connect wallet",
            onClick = {
                busy = true
                scope.launch {
                    try { app.wallet.connect(); onDone() } catch (e: Exception) {
                        app.snackbar.showSnackbar(e.message ?: "Couldn't connect")
                    } finally { busy = false }
                }
            },
            modifier = Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.Rounded.AccountBalanceWallet,
        )
        TextButton(onDone, Modifier.fillMaxWidth().height(52.dp)) {
            Text("Look around first", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
        }
        Text(
            "Meme tokens are very risky. Checks lower the risk, they can't remove it. Sniff shows information, not advice. " +
                "By continuing you agree to the Terms of use and Privacy policy (in Settings).",
            Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Dim,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Point(icon: ImageVector, title: String, body: String, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Sniff.S2), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = Sniff.Orange)
        }
        Column(Modifier.padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text(body, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
            extra?.invoke()
        }
    }
}

/** The faint tiled noseprint at the base of the welcome (design/screens pattern: orange, rotated −12°, every 96 dp). */
@Composable
private fun NosePattern() {
    val nose = androidx.compose.ui.res.painterResource(R.drawable.ic_nose)
    // Only at the base: fades in from the middle down, so the headline and points sit on clean ink.
    val fade = androidx.compose.ui.graphics.Brush.verticalGradient(
        0f to androidx.compose.ui.graphics.Color.Transparent,
        0.5f to androidx.compose.ui.graphics.Color.Transparent,
        1f to androidx.compose.ui.graphics.Color.Black,
    )
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent { drawContent(); drawRect(fade, blendMode = androidx.compose.ui.graphics.BlendMode.DstIn) },
    ) {
        val step = 96.dp.toPx(); val mark = 14.dp.toPx()
        val tint = androidx.compose.ui.graphics.ColorFilter.tint(Sniff.Orange.copy(alpha = 0.07f))
        rotate(-12f) {
            var y = -size.height * 0.3f
            while (y < size.height * 1.3f) {
                var x = -size.width * 0.3f
                while (x < size.width * 1.3f) {
                    translate(x + 20.dp.toPx(), y + 20.dp.toPx()) {
                        with(nose) { draw(androidx.compose.ui.geometry.Size(mark * 3.4f, mark * 3.4f), colorFilter = tint) }
                    }
                    x += step
                }
                y += step
            }
        }
    }
}
