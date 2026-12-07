package app.sniff.ui

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import java.math.BigInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun TradeProgress(st: TradeStage.Busy, color: androidx.compose.ui.graphics.Color = Sniff.Orange) {
    val labels = listOf("Route", "Approve", "Send", "Confirm")
    Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = color, strokeWidth = 2.dp)
            Text(st.text, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { i, l ->
                val done = i + 1 < st.step; val now = i + 1 == st.step
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (done || now) color.copy(alpha = if (now) 0.6f else 1f) else Sniff.Edge))
                    Text(l, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium, color = if (done || now) Sniff.Cream else Sniff.Slate)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- result screens

/** Big round badge at the top of every result: the Sniff nose, coloured by how it ended (green, red, grey, orange). */
@Composable
fun ResultBadge(color: androidx.compose.ui.graphics.Color, spinning: Boolean = false) {
    Box(
        Modifier.padding(top = 8.dp).size(96.dp).clip(androidx.compose.foundation.shape.CircleShape).background(color.copy(alpha = 0.14f))
            .ringBorder(color),
        contentAlignment = Alignment.Center,
    ) {
        // Still confirming: the ring spins around the nose.
        if (spinning) androidx.compose.material3.CircularProgressIndicator(Modifier.size(96.dp), color = color, strokeWidth = 2.dp)
        NoseMark(48.dp, color)
    }
}

private fun Modifier.ringBorder(c: androidx.compose.ui.graphics.Color) =
    this.border(2.dp, c.copy(alpha = 0.5f), androidx.compose.foundation.shape.CircleShape)

/** Everything that isn't a success: cancelled (grey), failed (red), couldn't start (red), still confirming (orange). */
@Composable
fun TradeFailedView(side: Side, f: TradeStage.Failed, network: Network, onRetry: () -> Unit, onClose: () -> Unit,
                    onRetryMore: (() -> Unit)? = null, moreLabel: String? = null) {
    val verb = if (side == Side.BUY) "Buy" else "Sell"
    val (color, title) = when (f.outcome) {
        Outcome.CANCELLED -> Sniff.Unknown to "$verb cancelled"
        Outcome.FAILED -> Sniff.Danger to "$verb didn't go through"
        Outcome.ERROR -> if (f.unsure) Sniff.Orange to "Check your wallet" else Sniff.Danger to "Couldn't start the ${verb.lowercase()}"
        Outcome.PENDING -> Sniff.Orange to "Still confirming…"
    }
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ResultBadge(color, spinning = f.outcome == Outcome.PENDING)
        Text(title, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineMedium, color = Sniff.Cream)
        Text(f.message, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, color = Sniff.Slate,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Column(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.Ink).padding(horizontal = 14.dp, vertical = 4.dp)) {
            Line("Spent", when {
                f.outcome == Outcome.PENDING || f.unsure -> "Not known yet"
                f.feeSpent -> "Network fee only (~0.00001 SOL)"
                else -> "Nothing"
            }, last = f.signature == null, color = if (f.outcome == Outcome.PENDING) Sniff.Orange else if (!f.feeSpent) Sniff.Text else null)
            f.signature?.let { sig ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (network == Network.FORK) "Transaction · test fork" else "Transaction", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate)
                    CopyAddress(sig, color = Sniff.Text)
                }
            }
        }
        if (f.priceMoved && onRetryMore != null) {
            PrimaryButton("Try again with ${moreLabel ?: "more"} slippage", onRetryMore, Modifier.padding(top = 20.dp).fillMaxWidth())
            Text("You might get a little less, but it's more likely to go through.", Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            androidx.compose.material3.TextButton(onRetry, Modifier.fillMaxWidth().height(48.dp)) {
                Text("Try again, same slippage", style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
            }
        } else if (f.outcome != Outcome.PENDING && !f.unsure) {
            PrimaryButton(if (f.outcome == Outcome.CANCELLED) "Back to $verb" else "Try again at the latest price", onRetry, Modifier.padding(top = 20.dp).fillMaxWidth())
        }
        androidx.compose.material3.TextButton(onClose, Modifier.fillMaxWidth().height(48.dp)) {
            Text(if (f.outcome == Outcome.PENDING) "Close, keep checking" else "Close", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
        }
    }
}
