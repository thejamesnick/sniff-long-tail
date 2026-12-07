package app.sniff.ui.sheets

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.math.BigInteger
import kotlinx.coroutines.launch

private sealed interface CleanStage {
    data object Idle : CleanStage
    data class Busy(val text: String) : CleanStage
    data class Done(val sol: Double, val count: Int, val failed: Int) : CleanStage
    data class Failed(val message: String, val cancelled: Boolean) : CleanStage
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupSheet(junk: List<Cleanup.Junk>, onClose: () -> Unit) {
    val app = LocalApp.current
    var stage by remember { mutableStateOf<CleanStage>(CleanStage.Idle) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { stage !is CleanStage.Busy })
    // Ticked by default: the first batch Sniff can do in one go. Untick anything you want to keep.
    var picked by remember { mutableStateOf(junk.take(Cleanup.max()).map { it.account.address }.toSet()) }
    val chosen = junk.filter { it.account.address in picked }
    val solBack = chosen.sumOf { it.account.lamports } / 1e9
    val burns = chosen.count { !it.empty }
    val solPrice = app.portfolio.solPrice

    ModalBottomSheet({ if (stage !is CleanStage.Busy) onClose() }, sheetState = state, containerColor = Sniff.S1) {
        when (val s = stage) {
            is CleanStage.Done -> {
                ResultView(Sniff.Ok, "Got ${Fmt.sol(s.sol)} SOL back",
                    "Closed ${s.count} token account${if (s.count == 1) "" else "s"}." +
                        if (s.failed > 0) " ${s.failed} couldn't be closed this time." else "", onClose)
                return@ModalBottomSheet
            }
            is CleanStage.Failed -> {
                ResultView(if (s.cancelled) Sniff.Unknown else Sniff.Danger, if (s.cancelled) "Clean up cancelled" else "Clean up didn't go through",
                    s.message, onClose)
                return@ModalBottomSheet
            }
            else -> {}
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text("Get your SOL back", Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(
                "Every token you've held keeps about 0.002 SOL locked in its own account. These are empty or worth under $1. " +
                    "Closing them sends that SOL back to you. Sniff takes no fee for this.",
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate,
            )
            Column(Modifier.padding(top = 14.dp).clip(RoundedCornerShape(16.dp)).background(Sniff.Ink)) {
                junk.forEach { j ->
                    val on = j.account.address in picked
                    val full = !on && picked.size >= Cleanup.max()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .clickable(enabled = stage == CleanStage.Idle && !full) { picked = if (on) picked - j.account.address else picked + j.account.address }
                            .padding(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, null, enabled = !full, colors = CheckboxDefaults.colors(Sniff.Orange, Sniff.Edge, Sniff.OnOrange))
                        TokenAvatar(j.token, 32.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(j.token.name, style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (j.empty) "Empty" else "Burns ${Fmt.compact(j.account.amount)} ${j.token.symbol} · " +
                                    (j.valueUsd?.let { Fmt.usd(it) } ?: "no price"),
                                style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text("+${Fmt.sol(j.account.lamports / 1e9)} SOL", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM), color = Sniff.Up)
                    }
                }
            }
            if (junk.size > Cleanup.max()) Text(
                "Up to ${Cleanup.max()} at a time. Run it again for the rest.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Dim,
            )
            Column(Modifier.padding(top = 14.dp)) {
                Line("You get back", "${Fmt.sol(solBack)} SOL" + (solPrice?.let { " ≈ ${Fmt.usd(solBack * it)}" } ?: ""), strong = true)
                Line("Network fee", "~${Fmt.sol(0.000005 * ((chosen.size + 7) / 8).coerceAtLeast(1))} SOL", last = true)
            }
            if (burns > 0) Text(
                "Tokens left in the ticked accounts are burned for good. Untick anything you might still want.",
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful,
            )
            val busy = stage as? CleanStage.Busy
            if (busy != null) Text(busy.text, Modifier.fillMaxWidth().padding(top = 18.dp), style = MaterialTheme.typography.labelLarge,
                color = Sniff.Orange, textAlign = TextAlign.Center)
            else SwipeToConfirm(
                "Swipe to clean up ${chosen.size}", Sniff.Orange, Sniff.OnOrange, enabled = chosen.isNotEmpty(),
                onConfirm = {
                    app.bg.launch { stage = clean(app, chosen) { stage = it } }
                },
                modifier = Modifier.padding(top = 18.dp),
            )
        }
    }
}

private suspend fun clean(app: AppContext, chosen: List<Cleanup.Junk>, onStage: (CleanStage) -> Unit): CleanStage {
    val w = app.wallet
    val owner = w.address ?: return CleanStage.Failed("Connect your wallet first.", false)
    return try {
        onStage(CleanStage.Busy("Approve in your wallet…"))
        val batches = chosen.chunked(8)
        val txs = Cleanup.transactions(owner, chosen, w.latestBlockhash())
        val approved = w.approve(owner, txs)
        onStage(CleanStage.Busy("Closing accounts…"))
        var sol = 0.0; var closed = 0; var failed = 0; var lastErr: String? = null
        var unsure = false
        approved.forEachIndexed { i, a ->
            val err = try { (a.signature ?: a.signed?.let { w.send(it) })?.let { w.awaitConfirmed(it) } ?: if (a.signature == null && a.signed == null) "not sent" else null }
                catch (e: ApiException) { e.message ?: "error" }
            if (err == "not confirmed in time" || err == "not sent") unsure = true
            if (err == null) { closed += batches[i].size; sol += batches[i].sumOf { it.account.lamports } / 1e9 }
            else { failed += batches[i].size; lastErr = err }
        }
        failed += batches.drop(approved.size).sumOf { it.size }
        app.bg.launch { app.portfolio.refresh() }
        if (closed == 0) CleanStage.Failed(
            if (lastErr?.contains("isn't running") == true) "The test fork isn't running. Nothing changed."
            else if (unsure) "It isn't confirmed yet. Check your wallet's activity before trying again."
            else "Nothing was closed and nothing was spent. Some tokens can't be burned; untick them and try again.", false)
        else CleanStage.Done(sol, closed, failed)
    } catch (e: Wallet.WalletException) {
        CleanStage.Failed(if (e.declined) "Nothing changed." else if (e.unsure) "It may have been sent. Check your wallet's activity before trying again."
            else e.message ?: "Wallet error", e.declined)
    } catch (e: ApiException) {
        CleanStage.Failed(if (e.message?.contains("isn't running") == true) "The test fork isn't running. Nothing changed." else "${e.message}. Nothing changed.", false)
    }
}

@Composable
private fun ResultView(color: androidx.compose.ui.graphics.Color, title: String, body: String, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(0.dp)) {
        ResultBadge(color)
        Text(title, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream, textAlign = TextAlign.Center)
        Text(body, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate, textAlign = TextAlign.Center)
        TextButton(onClose, Modifier.padding(top = 16.dp).fillMaxWidth().heightIn(min = 52.dp)) {
            Text("Close", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream)
        }
    }
}
