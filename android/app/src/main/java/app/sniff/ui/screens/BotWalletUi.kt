package app.sniff.ui.screens

import app.sniff.AppContext
import app.sniff.bot.*
import app.sniff.data.*
import app.sniff.ui.*
import android.app.Activity
import android.app.KeyguardManager
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import app.sniff.data.Base58
import app.sniff.trade.decode
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.launch

/*
 * Bot wallet screens (S27): pick paper or real money, make or import the bot wallet, save the 12 words,
 * add money (from your connected wallet or by sending to its address), withdraw, show the words again.
 */

/**
 * The Bot tab's header on every setup screen, same as the dashboard's ("Bot" on the left, NJ: "there need to
 * be a header"). [step] 1–3 shows the progress bars on the right (0 = none); [onBack] adds a back arrow.
 */
@Composable
internal fun StepTop(step: Int, onBack: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(60.dp).padding(start = if (onBack != null) 4.dp else 20.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Sniff.Cream) }
        Text("Bot", style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
        Spacer(Modifier.weight(1f))
        if (step > 0) Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$step of 3", Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
            (1..3).forEach { i ->
                Box(Modifier.size(width = 18.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= step) Sniff.Orange else Sniff.S3))
            }
        }
    }
}

@Composable
private fun Feature(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Sniff.S2), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = Sniff.Orange)
        }
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
    }
}

/** First screen of the Bot tab: what it is, then make or bring the bot wallet. */
@Composable
internal fun BotIntro(onCreate: () -> Unit, onImport: () -> Unit) {
    val I = androidx.compose.material.icons.Icons.Rounded
    Column(Modifier.fillMaxSize()) {
    StepTop(0)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(24.dp))
        Box(Modifier.size(104.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
            Icon(androidx.compose.ui.res.painterResource(app.sniff.R.drawable.ic_nose), null, Modifier.size(52.dp), tint = Sniff.Orange)
        }
        Text("Meet Sniff Bot", Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = Sniff.Cream, textAlign = TextAlign.Center)
        Text("It buys new tokens and sells them by your rules, day and night. No pop-ups, no staring at charts.",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge, color = Sniff.Text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Feature(I.Bolt, "Trades by itself", "Finds fresh launches and sells the winners in steps.")
        Feature(I.Lock, "Its own wallet", "Made and locked on this phone. Your main wallet stays separate.")
        Feature(I.Shield, "Checks every token", "Skips tokens that can be rugged straight away.")
        Spacer(Modifier.weight(1f).heightIn(min = 32.dp))
        PrimaryButton("Create a bot wallet", onCreate, Modifier.fillMaxWidth())
        TextButton(onImport, Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp)) { Text("I already have a wallet", style = MaterialTheme.typography.labelLarge, color = Sniff.Cream) }
        Text("Only use money you're OK losing. Meme tokens can go to zero.", Modifier.padding(top = 4.dp, bottom = 20.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
    }
    }
}

/** Screenshots and the recent-apps preview are blocked while the words are on screen. */
@Composable
private fun NoScreenshots() {
    val act = androidx.activity.compose.LocalActivity.current
    DisposableEffect(Unit) {
        act?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { act?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
private fun WordGrid(words: List<String>, hidden: Boolean = false, onReveal: () -> Unit = {}) {
    val half = (words.size + 1) / 2
    Box(Modifier.fillMaxWidth().card(), contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().then(if (hidden) Modifier.blur(18.dp) else Modifier).padding(12.dp)) {
            listOf(words.take(half), words.drop(half)).forEachIndexed { col, list ->
                Column(Modifier.weight(1f)) {
                    list.forEachIndexed { i, w ->
                        Row(Modifier.padding(4.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Sniff.S3).padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("${col * half + i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate)
                            Text(if (hidden) "•••••" else w, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = Sniff.Cream)
                        }
                    }
                }
            }
        }
        if (hidden) Column(Modifier.matchParentSize().clickable(role = Role.Button, onClick = onReveal), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(androidx.compose.material.icons.Icons.Rounded.Visibility, null, Modifier.size(28.dp), tint = Sniff.Cream)
            Text("Tap to reveal", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text("Make sure no one is looking", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
    }
}

@Composable
private fun Warning(text: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Sniff.Careful.copy(alpha = 0.10f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(androidx.compose.material.icons.Icons.Rounded.WarningAmber, null, Modifier.size(20.dp), tint = Sniff.Careful)
        Text(text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Text)
    }
}

/**
 * Step 1: the 12 words, hidden until you tap (screenshots blocked). Copy or write them down, tick "I saved them",
 * go. No word quiz (NJ: Telegram bots don't make you; keep it stress-free).
 */
@Composable
internal fun BackupFlow(words: List<String>, onDone: () -> Unit) {
    NoScreenshots()
    var revealed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        StepTop(1)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text("Save your recovery phrase", Modifier.fillMaxWidth().padding(top = 8.dp),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = Sniff.Cream, textAlign = TextAlign.Center)
            Text("These 12 words are the only way back into the bot wallet. Keep them somewhere safe.",
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Text, textAlign = TextAlign.Center)
            WordGrid(words, hidden = !revealed) { unlock(ctx) { revealed = true } }
            if (revealed) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
                TextButton({
                    copySecret(ctx, words.joinToString(" "))
                    copied = true
                    // Wipe it after a minute so it doesn't sit in the clipboard.
                    scope.launch { delay(60_000); clearClipboard(ctx); copied = false }
                }) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), tint = Sniff.Orange)
                    Text(if (copied) "  Copied · clears in 1 minute" else "  Copy all 12 words", color = Sniff.Orange)
                }
            }
            Spacer(Modifier.height(12.dp))
            Warning("Never share them. Anyone with these words can take the money. Sniff will never ask for them.")
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = revealed, role = Role.Checkbox) { saved = !saved }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(saved, { saved = it }, enabled = revealed, colors = CheckboxDefaults.colors(checkedColor = Sniff.Orange, checkmarkColor = Sniff.OnOrange, uncheckedColor = Sniff.Edge))
                Text("I saved my recovery phrase", style = MaterialTheme.typography.bodyMedium, color = if (revealed) Sniff.Cream else Sniff.Slate)
            }
            PrimaryButton("Continue", { BotWallet.markBackedUp(); onDone() }, Modifier.padding(top = 4.dp).fillMaxWidth(), enabled = saved)
        }
    }
}

/**
 * Fingerprint / face, or the phone's PIN, pattern or password, before the words show (NJ). Android's own
 * prompt. A phone with no lock set skips it (there's nothing to ask for).
 */
internal fun unlock(ctx: android.content.Context, title: String = "Show recovery phrase",
    subtitle: String = "Anyone who sees the words can take the money", onOk: () -> Unit) {
    val km = ctx.getSystemService(KeyguardManager::class.java)
    if (!km.isDeviceSecure) { onOk(); return }
    val prompt = android.hardware.biometrics.BiometricPrompt.Builder(ctx)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
            android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        .build()
    prompt.authenticate(android.os.CancellationSignal(), ctx.mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { onOk() }
    })
}

/** Copy words/keys marked as sensitive, so Android doesn't show them in the clipboard preview. */
internal fun copySecret(ctx: android.content.Context, text: String) {
    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
    val clip = android.content.ClipData.newPlainText("Sniff bot wallet", text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    cm.setPrimaryClip(clip)
}

internal fun clearClipboard(ctx: android.content.Context) {
    runCatching { ctx.getSystemService(android.content.ClipboardManager::class.java).clearPrimaryClip() }
}

/** Step 2: put money in. From your connected wallet (one approval) or send SOL to the bot's address. */
@Composable
internal fun FundStep(app: AppContext, net: Network, onContinue: () -> Unit) {
    val addr = BotWallet.address ?: return
    var bump by remember { mutableIntStateOf(0) }
    val bal = rememberBotBalance(net, bump)
    var adding by remember { mutableStateOf(false) }
    val I = androidx.compose.material.icons.Icons.Rounded
    Column(Modifier.fillMaxSize()) {
        StepTop(2)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Add money", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = Sniff.Cream)
            Text("Put in what the bot can trade with. Start small: you can add more any time.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Text, textAlign = TextAlign.Center)
            Text("${sol(bal ?: 0.0)} SOL", Modifier.padding(top = 28.dp),
                style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"), color = if (bal == null) Sniff.Slate else Sniff.Cream)
            Text(if (net == Network.FORK) "in the bot wallet · test fork" else "in the bot wallet", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            Spacer(Modifier.height(28.dp))
            Row(Modifier.fillMaxWidth().card().clickable(role = Role.Button) { adding = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
                    Icon(I.AccountBalanceWallet, null, Modifier.size(22.dp), tint = Sniff.Orange)
                }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text("From my wallet", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                    Text("Approve once in Seed Vault, Phantom or Solflare.", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                }
                Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Slate)
            }
            Column(Modifier.padding(top = 10.dp).fillMaxWidth().card().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Sniff.S3), contentAlignment = Alignment.Center) {
                        Icon(I.SouthWest, null, Modifier.size(22.dp), tint = Sniff.Cream)
                    }
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text("Send to this address", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                        Text("From an exchange or any wallet. SOL on Solana only.", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
                    }
                }
                AddressBox(addr, Modifier.padding(top = 12.dp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            PrimaryButton("Continue", onContinue, Modifier.fillMaxWidth(), enabled = (bal ?: 0.0) > 0.0)
            TextButton(onContinue, Modifier.fillMaxWidth().height(44.dp)) { Text("Skip for now", color = Sniff.Slate) }
        }
    }
    if (adding) AddMoneySheet(app, net, addr, onClose = { adding = false; bump++ })
}

/** Paste 12/24 words or a private key you already have. Kept short (NJ: "a lot of things there"). */
@Composable
internal fun ImportFlow(onCancel: () -> Unit, onDone: () -> Unit) {
    NoScreenshots()
    val ctx = LocalContext.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        StepTop(1, onBack = onCancel)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text("Import a wallet", Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = Sniff.Cream, textAlign = TextAlign.Center)
            Text("Paste its 12 or 24 words, or its private key.", Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp),
                style = MaterialTheme.typography.bodyMedium, color = Sniff.Text, textAlign = TextAlign.Center)
            OutlinedTextField(text, { text = it; error = null }, Modifier.fillMaxWidth().heightIn(min = 140.dp),
                placeholder = { Text("Words or private key", color = Sniff.Slate) }, shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sniff.Orange, unfocusedBorderColor = Sniff.Line, cursorColor = Sniff.Orange,
                    focusedTextColor = Sniff.Cream, unfocusedTextColor = Sniff.Text))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(error ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = Sniff.Danger)
                TextButton({ clip.getText()?.text?.let { text = it; error = null } }) { Text("Paste", color = Sniff.Orange) }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text("Best to use a wallet just for the bot: it trades with everything in it.", Modifier.fillMaxWidth().padding(bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
            PrimaryButton("Import", { error = BotWallet.import(ctx, text); if (error == null) { text = ""; onDone() } },
                Modifier.fillMaxWidth(), enabled = text.isNotBlank())
        }
    }
}

/** Live SOL balance of the bot wallet (re-read every 8 s while on screen, and when [bump] changes). */
@Composable
internal fun rememberBotBalance(net: Network, bump: Int = 0): Double? {
    val addr = BotWallet.address
    var bal by remember(addr, net) { mutableStateOf<Double?>(null) }
    LaunchedEffect(addr, net, bump) {
        while (addr != null) { runCatching { Rpc(net).solBalance(addr) }.getOrNull()?.let { bal = it }; delay(8_000) }
    }
    return bal
}

internal fun sol(v: Double) = String.format(java.util.Locale.US, if (v >= 1) "%.3f" else "%.4f", v).trimEnd('0').trimEnd('.')

/**
 * The bot wallet: balance, address, Add money, Withdraw, Show words. [openBags] decides how much Withdraw sends
 * (it keeps a little so the bot can still sell them).
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun BotWalletSheet(app: AppContext, net: Network, openBags: Int, started: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var bump by remember { mutableIntStateOf(0) }
    val bal = rememberBotBalance(net, bump)
    val addr = BotWallet.address ?: return
    var page by remember { mutableStateOf("wallet") }
    val solUsd = Bot.solUsd
    // Opens from the wallet icon on the Bot tab (NJ). Phantom-style: balance in the middle, address chip, round actions.
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
    // Add money opens inside the same pop-up, with ← back to the wallet (NJ).
    if (page == "add") {
        androidx.activity.compose.BackHandler { page = "wallet" }
        ReceiveContent(addr, net, onBack = { page = "wallet" }, onFromWallet = { page = "fromWallet" })
    } else if (page == "fromWallet") {
        androidx.activity.compose.BackHandler { page = "add" }
        FromWalletContent(app, net, addr, onBack = { page = "add" }, onDone = { page = "wallet"; bump++ })
    } else if (page == "withdraw") {
        androidx.activity.compose.BackHandler { page = "wallet" }
        WithdrawContent(app, net, bal ?: 0.0, openBags, started, onBack = { page = "wallet" }, onDone = { page = "wallet"; bump++ })
    } else Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bot wallet", style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
            if (net == Network.FORK) Text("TEST FORK", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(Sniff.Careful.copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = Sniff.Careful)
        }
        Text("${sol(bal ?: 0.0)} SOL", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = if (bal == null) Sniff.Slate else Sniff.Cream)
        Text("≈ ${Fmt.usd((bal ?: 0.0) * solUsd)}", style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate)
        Box(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(20.dp)).background(Sniff.S3)) { CopyAddress(addr, color = Sniff.Text) }
        Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Action(Icons.Rounded.Add, "Add", primary = true) { page = "add" }
            Action(Icons.Rounded.ArrowUpward, "Withdraw", enabled = (bal ?: 0.0) > 0.0001) { page = "withdraw" }
        }
    }
    }
}

/** "Recovery phrase" in Bot settings (NJ: words only there). Asks for the phone's lock first. */
@Composable
internal fun RecoveryPhraseRow() {
    if (BotWallet.kind != "words") return
    val ctx = LocalContext.current
    var words by remember { mutableStateOf<List<String>?>(null) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
        unlock(ctx) { words = BotWallet.revealWords(ctx) }
    }.padding(horizontal = 4.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Key, null, Modifier.size(22.dp), tint = Sniff.Text)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text("Recovery phrase", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text("Show the bot wallet's 12 words", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
        }
        Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Slate)
    }
    words?.let { w ->
        @OptIn(ExperimentalMaterial3Api::class)
        ModalBottomSheet({ words = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
            dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
            NoScreenshots()
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
                Text("Your 12 words", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, color = Sniff.Cream, textAlign = TextAlign.Center)
                Text("Never share them. Anyone with them can take the money.", Modifier.fillMaxWidth().padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Careful, textAlign = TextAlign.Center)
                WordGrid(w)
                val sheetScope = rememberCoroutineScope()
                var copiedHere by remember { mutableStateOf(false) }
                TextButton({
                    copySecret(ctx, w.joinToString(" ")); copiedHere = true
                    sheetScope.launch { delay(60_000); clearClipboard(ctx) }
                }, Modifier.align(Alignment.CenterHorizontally)) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp), tint = Sniff.Orange)
                    Text(if (copiedHere) "  Copied · clears in 1 minute" else "  Copy all 12 words", color = Sniff.Orange)
                }
                PrimaryButton("Done", { words = null }, Modifier.padding(vertical = 16.dp).fillMaxWidth())
            }
        }
    }
}

/** "From my wallet" on its own (the Fund step already shows the address). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddMoneySheet(app: AppContext, net: Network, botAddr: String, onClose: () -> Unit) {
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Sniff.Ink,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Sniff.Edge)) }) {
        FromWalletContent(app, net, botAddr, onBack = null, onDone = onClose)
    }
}

/** Title in the middle, ← on the left when there's somewhere to go back to. */
@Composable
private fun PageHeader(title: String, onBack: (() -> Unit)?, backLabel: String = "Back") {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        if (onBack != null) IconButton(onBack, Modifier.align(Alignment.CenterStart)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, backLabel, tint = Sniff.Cream)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = Sniff.Cream, textAlign = TextAlign.Center)
    }
}

/**
 * Add money, page 1 (NJ): just the QR and the address to copy, like Phantom's Receive. Under it, one button for
 * "From my connected wallet", which opens page 2 (amount + confirm).
 */
@Composable
private fun ReceiveContent(botAddr: String, net: Network, onBack: () -> Unit, onFromWallet: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PageHeader("Add money", onBack, "Back to the wallet")
        QrCode(botAddr, Modifier.padding(top = 12.dp), side = 232.dp)
        Text("Your bot wallet · SOL on Solana" + if (net == Network.FORK) " · test fork" else "", Modifier.padding(top = 14.dp),
            style = MaterialTheme.typography.labelLarge, color = Sniff.Slate)
        Text(botAddr, Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp), style = MonoStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize),
            color = Sniff.Cream, textAlign = TextAlign.Center)
        Box(Modifier.padding(top = 10.dp).clip(RoundedCornerShape(20.dp)).background(Sniff.S3)) {
            CopyAddress(botAddr, label = "Copy address", style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
        }
        Text("Send from an exchange or any wallet. The bot sees it within a minute.", Modifier.padding(top = 14.dp, start = 8.dp, end = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
        Row(Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.S2).border(1.dp, Sniff.Line, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onFromWallet).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.AccountBalanceWallet, null, Modifier.size(20.dp), tint = Sniff.Orange)
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("From my connected wallet", style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
                Text("Pick an amount, approve once", style = MaterialTheme.typography.bodySmall, color = Sniff.Slate)
            }
            Text("›", style = MaterialTheme.typography.headlineSmall, color = Sniff.Slate)
        }
    }
}

/** Add money, page 2: amount, then your wallet asks you to approve. */
@Composable
private fun FromWalletContent(app: AppContext, net: Network, botAddr: String, onBack: (() -> Unit)?, onDone: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var stepText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val v = amount.toDoubleOrNull()
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        PageHeader("From your wallet", if (busy) null else onBack, "Back to Add money")
        AmountField(amount, { amount = it; error = null }, Modifier.padding(top = 12.dp), autoFocus = true)
        Text(if (v != null && v > 0) "≈ ${Fmt.usd(v * Bot.solUsd)}" else "How much should the bot get?",
            Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate, textAlign = TextAlign.Center)
        error?.let { Text(it, Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Danger, textAlign = TextAlign.Center) }
        PrimaryButton(if (busy) stepText else if (v != null && v > 0) "Add ${sol(v)} SOL" else "Enter an amount", {
            busy = true; error = null; stepText = "Opening your wallet…"
            app.bg.launch {
                error = fundFromWallet(app, net, botAddr, v ?: 0.0) { stepText = it }
                if (error != null) { busy = false; return@launch }
                // Stay in the loading state until it's in, then close at once (NJ). The message shows after.
                onDone()
                app.snackbar.showSnackbar("Added ${sol(v ?: 0.0)} SOL to the bot wallet.")
            }
        }, Modifier.padding(top = 16.dp).fillMaxWidth(), enabled = v != null && v > 0, loading = busy)
        Text(if (busy) "Keep Sniff open. This takes a few seconds." else "Your wallet asks you to approve it.", Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
    }
}

/** One SOL transfer from the connected wallet to the bot wallet. Returns an error to show, or null. */
private suspend fun fundFromWallet(app: AppContext, net: Network, to: String, amountSol: Double, step: (String) -> Unit = {}): String? {
    val w = app.wallet
    if (w.network != net) return "Your wallet is on ${w.network.label}, the bot on ${net.label}. Switch in Settings first."
    return try {
        step("Opening your wallet…")
        val from = w.address ?: w.connect()
        if (from == to) return "That's the bot wallet itself."
        step("Checking your balance…")
        if (w.solBalance(from) < amountSol + 0.001) return "Your wallet doesn't have ${sol(amountSol)} SOL (plus a tiny network fee)."
        val tx = Live.transferTx(from, to, Math.round(amountSol * 1e9), w.latestBlockhash())
        step("Approve in your wallet…")
        val ok = w.approve(from, listOf(tx)).firstOrNull() ?: return "Your wallet didn't send it."
        step("Sending…")
        val sig = ok.signature ?: w.send(ok.signed ?: return "Your wallet didn't sign it.")
        step("Confirming on Solana…")
        when (val err = w.awaitConfirmed(sig, 60_000)) {
            null -> null
            "not confirmed in time" -> "The network is slow. Check the bot wallet's balance in a minute before trying again."
            else -> "The transfer failed. Nothing was sent."
        }
    } catch (e: Wallet.WalletException) {
        if (e.declined) "You cancelled in your wallet." else e.message ?: "Wallet error"
    } catch (e: ApiException) {
        if (e.message == "Test fork isn't running") "The test fork isn't running." else "Couldn't reach the network."
    }
}

/** A round action button with its label underneath (Add / Withdraw / Words). */
@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.width(84.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (primary) Sniff.Orange else Sniff.S3), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = when { !enabled -> Sniff.Edge; primary -> Sniff.OnOrange; else -> Sniff.Cream })
        }
        Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = if (enabled) Sniff.Text else Sniff.Slate)
    }
}

/** The full address, wrapped so nothing is cut off, with a Copy button. */
@Composable
private fun AddressBox(addr: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Sniff.S3).padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 4.dp)) {
        QrCode(addr, Modifier.align(Alignment.CenterHorizontally).padding(end = 8.dp, bottom = 12.dp))
        Text(addr, style = MonoStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize), color = Sniff.Cream)
        Box(Modifier.align(Alignment.End)) { CopyAddress(addr, label = "Copy address", style = MaterialTheme.typography.labelLarge, color = Sniff.Orange) }
    }
}

/** The address as a QR, so a phone or exchange app can scan it to send SOL (NJ). Plain address: every wallet reads it. */
@Composable
private fun QrCode(text: String, modifier: Modifier = Modifier, side: androidx.compose.ui.unit.Dp = 184.dp) {
    val m = remember(text) {
        com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
    }
    Box(modifier.size(side).clip(RoundedCornerShape(16.dp)).background(androidx.compose.ui.graphics.Color.White).padding(14.dp)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val cell = size.width / m.width
            for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y))
                drawRect(androidx.compose.ui.graphics.Color(0xFF14110F), androidx.compose.ui.geometry.Offset(x * cell, y * cell),
                    androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/** A big amount you type, Phantom-style: large centred number that shrinks when long, SOL under it, orange edge while typing. */
@Composable
private fun AmountField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, autoFocus: Boolean = false) {
    val focus = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val req = remember { androidx.compose.ui.focus.FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { delay(250); runCatching { req.requestFocus() } }
    val focused by focus.collectIsFocusedAsState()
    val fs = when { value.length <= 6 -> 44.sp; value.length <= 8 -> 36.sp; else -> 30.sp }
    val big = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", textAlign = TextAlign.Center, fontSize = fs, lineHeight = fs * 1.15f)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Sniff.S2)
        .border(1.5.dp, if (focused) Sniff.Orange else Sniff.Line, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.text.BasicTextField(value, { s ->
            val t = s.replace(",", ".")
            if (t.length <= 11 && t.count { it == '.' } <= 1 && t.all { it.isDigit() || it == '.' }) onChange(t)
        }, Modifier.fillMaxWidth().focusRequester(req), singleLine = true, interactionSource = focus,
            textStyle = big.copy(color = Sniff.Cream), cursorBrush = androidx.compose.ui.graphics.SolidColor(Sniff.Orange),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            decorationBox = { inner -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { if (value.isEmpty()) Text("0", Modifier.fillMaxWidth(), style = big, color = Sniff.Slate); inner() } })
        Text("SOL", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = Sniff.Slate)
    }
}

/**
 * Withdraw as a page in the wallet pop-up (NJ: not stuck to the connected wallet). Send to your wallet in one tap
 * or paste any Solana address, pick an amount or Max. Your fingerprint or phone lock is the "yes" (NJ: no pop-up).
 */
@Composable
private fun WithdrawContent(app: AppContext, net: Network, bal: Double, openBags: Int, started: Boolean, onBack: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val keep = openBags > 0
    val most = (bal - 0.000005 - if (keep) Live.RESERVE_SOL else 0.0).coerceAtLeast(0.0)
    var to by remember { mutableStateOf(app.wallet.address ?: "") }
    var amount by remember { mutableStateOf("") }
    var max by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val v = if (max) most else amount.toDoubleOrNull()
    val toOk = to.length in 32..44 && runCatching { Base58.decode(to).size == 32 }.getOrDefault(false)
    val mine = app.wallet.address
    Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        PageHeader("Withdraw", if (busy) null else onBack, "Back to the wallet")

        Text("To", Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sniff.S2)
            .border(1.dp, if (to.isNotEmpty() && !toOk) Sniff.Danger else Sniff.Line, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.text.BasicTextField(to, { to = it.trim(); error = null }, Modifier.weight(1f).padding(vertical = 12.dp), singleLine = true,
                textStyle = MonoStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize, color = Sniff.Cream),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Sniff.Orange),
                decorationBox = { inner -> Box { if (to.isEmpty()) Text("Solana address", style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate); inner() } })
            if (to.isEmpty()) TextButton({ clip.getText()?.text?.trim()?.let { to = it; error = null } }) { Text("Paste", color = Sniff.Orange) }
            else IconButton({ to = "" }) { Icon(Icons.Rounded.Close, "Clear", Modifier.size(20.dp), tint = Sniff.Slate) }
        }
        if (to.isNotEmpty() && !toOk) Text("That isn't a Solana address.", Modifier.padding(start = 4.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Danger)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val on = mine != null && to == mine
            Text(if (mine != null) "My wallet · ${Fmt.shortAddress(mine)}" else "Use my wallet",
                Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Sniff.OrangeTint else Sniff.S2)
                    .border(1.dp, if (on) Sniff.Orange else Sniff.Line, RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button) {
                        if (mine != null) { to = mine; error = null }
                        else app.bg.launch { runCatching { app.wallet.connect() }.getOrNull()?.let { to = it; error = null } }
                    }.padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = if (on) Sniff.Cream else Sniff.Text)
        }

        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Amount", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Sniff.Cream)
            Text("Max", Modifier.clip(RoundedCornerShape(12.dp)).background(if (max) Sniff.OrangeTint else Sniff.S3)
                .border(1.dp, if (max) Sniff.Orange else Sniff.S3, RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                max = true; amount = sol(most); error = null
            }.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = Sniff.Orange)
        }
        AmountField(amount, { amount = it; max = false; error = null })
        Text((if (v != null && v > 0) "≈ ${Fmt.usd(v * Bot.solUsd)} · " else "") + "${sol(most)} SOL available",
            Modifier.fillMaxWidth().padding(top = 8.dp), style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = Sniff.Slate, textAlign = TextAlign.Center)
        if (keep) Text("Keeps ${sol(Live.RESERVE_SOL)} SOL so the bot can sell its $openBags open bag${if (openBags == 1) "" else "s"}.",
            Modifier.fillMaxWidth().padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
        val over = v != null && v > most + 1e-9
        if (over) Text("That's more than you can send.", Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Danger, textAlign = TextAlign.Center)
        error?.let { Text(it, Modifier.fillMaxWidth().padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = Sniff.Danger, textAlign = TextAlign.Center) }
        if (toOk && to != mine) Text("Check the address: a transfer can't be undone.", Modifier.fillMaxWidth().padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Careful, textAlign = TextAlign.Center)
        val ok = toOk && v != null && v > 0 && !over
        PrimaryButton(if (busy) "Sending ${sol(v ?: 0.0)} SOL…" else if (v != null && v > 0) "Send ${sol(v)} SOL" else "Enter an amount", {
            unlock(ctx, "Send ${sol(v ?: 0.0)} SOL", "To ${Fmt.shortAddress(to)}. A transfer can't be undone.") {
                busy = true; error = null
                app.bg.launch {
                    try {
                        val sent = Live.withdraw(ctx, net, to, keepReserve = keep, amountSol = if (max && !keep) null else v)
                        if (started) Bot.afterWithdraw(sent)
                        onDone()
                        app.snackbar.showSnackbar("Sent ${sol(sent)} SOL.")
                    } catch (e: Live.Fail) { error = e.message ?: "Withdraw failed."; busy = false }
                }
            }
        }, Modifier.padding(top = 16.dp).fillMaxWidth(), enabled = ok, loading = busy)
        if (busy) Text("Keep Sniff open. This takes a few seconds.", Modifier.fillMaxWidth().padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = Sniff.Slate, textAlign = TextAlign.Center)
    }
}
