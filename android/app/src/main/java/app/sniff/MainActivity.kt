package app.sniff

import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import android.content.Context
import android.content.Intent
import android.graphics.Color as AColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import app.sniff.bot.Bot
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/** App-wide helpers screens can reach without passing them down every level. */
class AppContext(val wallet: Wallet, val portfolio: PortfolioModel, val snackbar: SnackbarHostState) {
    /** Outlives screens: trades keep going (and get recorded) even if you close the sheet mid-way. */
    val bg = kotlinx.coroutines.MainScope()
    /** False shows the first-run intro (Settings → "Show the intro again" sets it back to false). */
    var welcomed by mutableStateOf(true)
    /** Which bottom tab is showing, and the stack of open token pages. Screens can jump (e.g. "View in portfolio"). */
    var tab by mutableIntStateOf(0)
    val pages = mutableStateListOf<Token>()
    fun goToPortfolio() { pages.clear(); tab = 1 }
    /** A notification asked to open a token (and maybe its Sell sheet). */
    var openRequest by mutableStateOf<Pair<String, String>?>(null)
    /** Token page opens its Sell sheet when this matches its mint. */
    var autoSellMint by mutableStateOf<String?>(null)
    /** Token page opens its Buy sheet filled in with this many dollars (a notification's Buy button). */
    var autoBuy by mutableStateOf<Pair<String, BuyPreset>?>(null)
}
val LocalApp = staticCompositionLocalOf<AppContext> { error("no app") }

class MainActivity : ComponentActivity() {
    private lateinit var appContext: AppContext

    private fun handle(intent: Intent?) {
        if (intent?.getStringExtra(app.sniff.bot.BotService.EXTRA_TAB) == "bot" && Bot.enabled) { appContext.pages.clear(); appContext.tab = 3 }
        // Demo/screenshot builds only: show a followed trader's buy ping on cue (the fork has no live trades).
        if (BuildConfig.SHOTS) intent?.getStringExtra("sniff.demoPing")?.let { mint ->
            intent.removeExtra("sniff.demoPing")
            val ctx = applicationContext
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { Bot.demoPing(ctx, mint) }
            return
        }
        val mint = intent?.getStringExtra(Watch.EXTRA_MINT) ?: return
        appContext.openRequest = mint to (intent.getStringExtra(Watch.EXTRA_ACTION) ?: "open")
        intent.removeExtra(Watch.EXTRA_MINT)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Watch.init(applicationContext)
        enableEdgeToEdge(SystemBarStyle.dark(AColor.TRANSPARENT), SystemBarStyle.dark(AColor.TRANSPARENT))
        Ledger.init(applicationContext)
        Slippage.init(applicationContext)
        Sniffed.init(applicationContext)
        Bot.init(applicationContext)
        app.sniff.bot.Follow.init(applicationContext)
        app.sniff.data.Traders.start(applicationContext)
        app.sniff.bot.WalletWatch.start(applicationContext)
        app.sniff.trade.FeeCheck.init(applicationContext)
        if (Bot.enabled && Bot.running) app.sniff.bot.BotService.start(applicationContext)
        val wallet = Wallet(this)
        val portfolio = PortfolioModel(wallet)
        val prefs = getSharedPreferences("sniff", Context.MODE_PRIVATE)
        appContext = AppContext(wallet, portfolio, SnackbarHostState()).apply { welcomed = prefs.getBoolean("welcomed", false) }
        handle(intent)
        Watch.schedule(applicationContext)
        holdSplash()
        setContent {
            SniffTheme {
                val snackbar = appContext.snackbar
                CompositionLocalProvider(LocalApp provides appContext) {
                    Box(Modifier.fillMaxSize().background(Sniff.Ink)) {
                        if (!appContext.welcomed) Welcome { prefs.edit().putBoolean("welcomed", true).apply(); appContext.welcomed = true }
                        else SniffApp()
                        SniffSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
                    }
                }
            }
        }
    }

    /** Keeps the system splash (with the CoinGecko credit) up for about a second, so it can be read. */
    private fun holdSplash() {
        val until = android.os.SystemClock.uptimeMillis() + 1_000
        val content = findViewById<android.view.View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (android.os.SystemClock.uptimeMillis() < until) { content.postInvalidateDelayed(50); return false }
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }
}

private data class Tab(val label: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("Trending", Icons.AutoMirrored.Rounded.TrendingUp),
    Tab("Portfolio", Icons.Rounded.PieChart),
    Tab("Watch", Icons.Rounded.NotificationsNone),   // sell reminders + token alerts (Sniff Watch v1)
) + if (Bot.enabled) listOf(Tab("Bot", Icons.Rounded.SmartToy)) else emptyList()   // Bag Bot: dev + personal builds only

@Composable
fun SniffApp() {
    val app = LocalApp.current
    var tab by app::tab
    val saveable = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val pages = app.pages
    val open: (Token) -> Unit = { pages.add(it) }
    BackHandler(enabled = pages.isNotEmpty()) { pages.removeAt(pages.lastIndex) }

    // Notification tapped: open that token (and its Sell sheet for sell reminders).
    LaunchedEffect(app.openRequest) {
        val (mint, action) = app.openRequest ?: return@LaunchedEffect
        // Cleared only at the end: clearing it first would restart (and cancel) this very effect.
        val t = Cache.tokens[mint] ?: runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }
            .onFailure { android.util.Log.w("Sniff", "open from alert: search failed", it) }.getOrNull()
        android.util.Log.i("Sniff", "open from alert: $mint ($action) -> ${t?.symbol}")
        if (t != null) {
            if (action == "sell") app.autoSellMint = mint
            if (action.startsWith("buy:")) BuyPreset.decode(action.removePrefix("buy:"))?.let { app.autoBuy = mint to it }
            pages.clear(); pages.add(t)
        }
        app.openRequest = null
    }
    // Balances load app-wide (not only on the Portfolio tab), so token pages, Buy and Sell know what you hold.
    LaunchedEffect(app.wallet.address, app.wallet.network) {
        app.portfolio.bind(app.wallet.address, app.wallet.network)
        if (app.wallet.address != null) { app.portfolio.loadBasics(); app.portfolio.refresh() }
    }
    // Live Watch checks while Sniff is open (the background worker covers the rest).
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) { kotlinx.coroutines.delay(45_000); runCatching { Watch.check(ctx) } }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Sniff.Ink,
            contentColor = Sniff.Text,
            bottomBar = {
                NavigationBar(containerColor = Sniff.S1, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Sniff.Orange, selectedTextColor = Sniff.Cream, indicatorColor = Sniff.OrangeTint,
                                unselectedIconColor = Sniff.Slate, unselectedTextColor = Sniff.Slate,
                            ),
                        )
                    }
                }
            },
        ) { pad ->
            // Each tab keeps its filter, search and scroll position while you're elsewhere.
            saveable.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> TrendingScreen(pad, open)
                    1 -> PortfolioScreen(pad, open)
                    2 -> WatchScreen(pad, open)
                    else -> BotScreen(pad, open)
                }
            }
        }
        pages.forEachIndexed { i, token ->
            androidx.compose.runtime.key(token.mint + i) {
                TokenScreen(token, onBack = { pages.removeAt(pages.lastIndex) })
            }
        }
    }
}
