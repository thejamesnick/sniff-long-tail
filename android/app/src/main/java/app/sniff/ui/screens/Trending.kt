package app.sniff.ui.screens

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.sheets.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REFRESH_MS = 15_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrendingScreen(pad: PaddingValues, onOpen: (Token) -> Unit) {
    var feed by rememberSaveable { mutableStateOf(Feed.HOT) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Token>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var skipDanger by rememberSaveable { mutableStateOf(false) }
    val organic = Cache.organic?.value.orEmpty()
    val organicAt = Cache.organic?.at ?: 0L
    val updatedAt = Cache.feeds[feed]?.at ?: 0L
    val scope = rememberCoroutineScope()
    val app = LocalApp.current
    var openRow by remember { mutableStateOf<String?>(null) }   // only one row open at a time
    var buyFor by remember { mutableStateOf<Token?>(null) }
    var sellFor by remember { mutableStateOf<Token?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    // One scroll position per filter, kept while you visit other screens.
    val listStates = Feed.entries.associateWith { rememberLazyListState() }
    val searchState = rememberLazyListState()
    val listState = if (results != null) searchState else listStates.getValue(feed)
    val pullState = rememberPullToRefreshState()

    suspend fun load(f: Feed) {
        try {
            Jupiter.feed(f).let { Cache.feeds[f] = Cache.Entry(it); Cache.remember(it) }; error = null
            // "Rising fast" pool: refreshed once a minute to stay inside Jupiter's rate limit.
            if (f == Feed.HOT && Cache.organic?.fresh(60_000) != true) {
                runCatching { Jupiter.organic() }.getOrNull()?.let { Cache.organic = Cache.Entry(it); Cache.remember(it) }
            }
        } catch (e: ApiException) {
            error = if (e.message == "No connection") "Can't load tokens. Check your connection." else "Can't load tokens right now."
        }
    }

    // Auto-refresh while this screen is on top.
    // Auto-refresh while this screen is on top. Cached lists show instantly; we only fetch once they're old.
    LaunchedEffect(feed) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val age = System.currentTimeMillis() - (Cache.feeds[feed]?.at ?: 0L)
                if (age < REFRESH_MS) delay(REFRESH_MS - age)
                load(feed)
            }
        }
    }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = null; return@LaunchedEffect }
        delay(450)
        searching = true
        results = try { Jupiter.search(q).also { Cache.remember(it) } } catch (e: ApiException) { emptyList() }
        searching = false
    }
    // Scrolling the list puts the keyboard away.
    LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) { focus.clearFocus(); openRow = null } }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(1_000); value = System.currentTimeMillis() } }

    val all = results ?: Cache.feeds[feed]?.value
    val rows = remember(all, skipDanger) {
        all?.map { it to Safety.badge(Safety.facts(it)) }?.filter { !skipDanger || it.second != Level.DANGER }
    }
    val hidden = (all?.size ?: 0) - (rows?.size ?: 0)
    // Rising fast: ranked once per data refresh (not every clock tick), so cards don't shuffle while you look.
    val rising = remember(organic, rows, skipDanger) {
        val t = System.currentTimeMillis()
        risingFast(organic + rows.orEmpty().map { it.first }, t)
            .map { it to (Safety.known[it.mint] ?: Safety.badge(Safety.facts(it, t))) }
            .filter { !skipDanger || it.second != Level.DANGER }
    }
    val scrolled by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 } }

    Column(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding())) {
        // Pinned header: title, search, filters. Stays put while the list scrolls under it.
        Column(Modifier.fillMaxWidth().background(Sniff.Ink).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                NoseMark(28.dp)
                Text("Trending", Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleLarge, color = Sniff.Cream)
                ShieldToggle(skipDanger) {
                    haptic.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                    skipDanger = it
                    scope.launch { app.snackbar.currentSnackbarData?.dismiss(); app.snackbar.showSnackbar(if (it) "Hiding Danger tokens" else "Showing all tokens") }
                }
            }
            SearchField(query, { query = it }, onSearch = { focus.clearFocus() })
            if (results == null) {
                // Four filters share the full width evenly.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Feed.entries.forEach { f ->
                        FilterChip(f.label, f == feed, modifier = Modifier.weight(1f)) {
                            if (f != feed) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); feed = f
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(if (error == null && results == null) Sniff.Orange else Sniff.Slate))
                Text(
                    when {
                        results != null -> if (searching) "Searching…" else "${rows?.size ?: 0} results"
                        updatedAt == 0L -> "Loading…"
                        else -> (if (feed == Feed.NEW) "Newest launches" else "Live") + " · updated ${Fmt.age(updatedAt, now)} ago" +
                            (if (hidden > 0) " · $hidden Danger hidden" else "")
                    },
                    Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = TNUM), color = Sniff.Dim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (results == null) Text(if (feed == Feed.NEW) "Age" else "24h", style = MaterialTheme.typography.labelMedium, color = Sniff.Dim)
            }
            HorizontalDivider(color = if (scrolled) Sniff.Line else Color.Transparent)
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(feed); refreshing = false } },
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState, isRefreshing = refreshing, modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = Sniff.S2, color = Sniff.Orange,
                )
            },
        ) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                error?.takeIf { rows.isNullOrEmpty() }?.let { msg ->
                    item {
                        EmptyState("Can't load tokens", msg) {
                            TextButton({ scope.launch { load(feed) } }) { Text("Retry", color = Sniff.Orange, style = MaterialTheme.typography.labelLarge) }
                        }
                    }
                }
                if (rows != null && rows.isEmpty() && !searching) {
                    item {
                        EmptyState("Nothing matches", when {
                            results != null -> "Try a name, ticker or a full token address."
                            hidden > 0 -> "Everything here is flagged Danger. Tap the shield to show them."
                            else -> "Try another filter."
                        })
                    }
                }
                if (rows == null && error == null) items(9) { SkeletonTokenRow() }
                val home = feed == Feed.HOT && results == null && !rows.isNullOrEmpty()
                if (home) {
                    val list = rows!!
                                        // Slot is reserved from the start (placeholders) so it never pops in above the #1 card.
                    if (rising.size >= 4 || organicAt == 0L) item(key = "rising") {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
                            Text("Rising fast", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.copy(fontFamily = Manrope, fontWeight = FontWeight.ExtraBold), color = Sniff.Cream)
                            Text("15m–3d old · climbing", style = MaterialTheme.typography.labelMedium, color = Sniff.Slate)
                        }
                        if (rising.size >= 4) RisingGrid(rising, now, onOpen) else RisingPlaceholder()
                        Spacer(Modifier.height(10.dp))
                    }
                    val passed = list.filter { (t, l) -> (Safety.known[t.mint] ?: l) == Level.OK }.sortedByDescending { it.first.change24h ?: 0.0 }.take(10)
                    if (passed.size >= 2) item(key = "passed") {
                        SectionHeader("Passed the sniff test", "Every check looks OK. Still a meme coin: only risk what you can lose.")
                        Rail(passed, now, showAge = false, onOpen)
                    }
                    item(key = "allhdr") { SectionHeader("All trending", "Ranked by trading in the last hour") }
                }
                rows?.let { list ->
                    itemsIndexed(list, key = { _, it -> it.first.mint }) { i, (t, level) ->
                        val held = app.portfolio.held(t.mint) != null
                        SwipeActions(
                            open = openRow == t.mint, onOpenChange = { openRow = if (it) t.mint else null },
                            actions = listOf(SwipeAction("Buy", Sniff.Orange, Sniff.OnOrange) { openRow = null; buyFor = t }) +
                                (if (held) listOf(SwipeAction("Sell", Sniff.Cream, Sniff.Ink) { openRow = null; sellFor = t }) else emptyList()),
                            modifier = Modifier.animateItem(),
                        ) {
                            TokenRow(
                                t, Safety.known[t.mint] ?: level, now, showAge = feed == Feed.NEW && results == null,
                                rank = if (results == null && feed != Feed.NEW) i + 1 else null,
                            ) { if (openRow != null) openRow = null else onOpen(t) }
                        }
                        HorizontalDivider(Modifier.padding(start = if (results == null && feed != Feed.NEW) 100.dp else 76.dp), color = Sniff.Divider)
                    }
                    if (list.isNotEmpty()) item(key = "end") {
                        ListFooter(if (results != null) "End of results" else "That's the top ${list.size}. Pull down to refresh.")
                    }
                }
            }
        }
    }
    sellFor?.let { t -> SellSheet(Cache.tokens[t.mint] ?: t, onClose = { sellFor = null }) }
    buyFor?.let { t -> QuickBuySheet(t, onClose = { buyFor = null }) }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onSearch: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(52.dp)
            .clip(RoundedCornerShape(26.dp)).background(Sniff.S2).padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, Modifier.size(20.dp), tint = Sniff.Slate)
        Box(Modifier.weight(1f).padding(start = 12.dp)) {
            if (value.isEmpty()) Text("Search or paste token address", style = MaterialTheme.typography.bodyLarge, color = Sniff.Slate, maxLines = 1)
            BasicTextField(
                value, onChange, singleLine = true, cursorBrush = SolidColor(Sniff.Orange),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Sniff.Text), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Rounded.Close, "Clear search", tint = Sniff.Slate) }
    }
}

@Composable
fun FilterChip(label: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(40.dp).clip(RoundedCornerShape(12.dp))
            .then(if (selected) Modifier.background(Sniff.Cream) else Modifier.border(1.dp, Sniff.Edge, RoundedCornerShape(12.dp)))
            .clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 6.dp).size(16.dp), tint = if (selected) Sniff.Ink else Sniff.Ok)
        // Shrinks to fit at large system text sizes instead of cutting the word off.
        androidx.compose.foundation.text.BasicText(
            label, maxLines = 1,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium, color = if (selected) Sniff.Ink else Sniff.Text),
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = MaterialTheme.typography.labelLarge.fontSize),
        )
    }
}

@Composable
fun TokenRow(t: Token, level: Level, now: Long, showAge: Boolean = false, rank: Int? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(start = if (rank != null) 12.dp else 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rank != null) Text(
            rank.toString(), Modifier.width(24.dp), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TNUM),
            color = if (rank <= 3) Sniff.Orange else Sniff.Dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (rank != null) Spacer(Modifier.width(8.dp))
        TokenAvatar(t)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(t.name, style = MaterialTheme.typography.titleSmall, color = Sniff.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                // The text gives way first; the safety badge is never cut.
                Text(
                    "MC ${Fmt.compactUsd(t.mcap)} · ${Fmt.age(t.createdAt, now)}${if (showAge) " old" else ""}",
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM), color = if (showAge) Sniff.Text else Sniff.Slate,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.padding(start = 8.dp)) { SafetyBadge(level) }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            FlashingPrice(t.price, MaterialTheme.typography.titleSmall)
            ChangeText(t.change24h, MaterialTheme.typography.labelSmall.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize))
        }
    }
}

@Composable
private fun SkeletonRow() {
    Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(Sniff.S2))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(120.dp, 12.dp).clip(RoundedCornerShape(6.dp)).background(Sniff.S2))
            Box(Modifier.size(170.dp, 10.dp).clip(RoundedCornerShape(5.dp)).background(Sniff.S1))
        }
        Box(Modifier.size(64.dp, 12.dp).clip(RoundedCornerShape(6.dp)).background(Sniff.S2))
    }
}

/** Shield in the top bar: on = every token Sniff flags Danger is hidden. Something Pump.fun's list can't do. */
@Composable
private fun ShieldToggle(on: Boolean, onChange: (Boolean) -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = "Hide Danger tokens" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (on) Sniff.Ok.copy(alpha = 0.16f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (on) Icons.Rounded.GppGood else Icons.Outlined.Shield, null, Modifier.size(24.dp), tint = if (on) Sniff.Ok else Sniff.Text)
        }
    }
}

data class SwipeAction(val label: String, val color: Color, val onColor: Color, val onClick: () -> Unit)

/** Swipe a row left to reveal quick actions (Buy, and Sell if you hold it). Tap or swipe back to close. */
@Composable
fun SwipeActions(open: Boolean, onOpenChange: (Boolean) -> Unit, actions: List<SwipeAction>, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val actionW = 88.dp
    val reveal = with(density) { (actionW * actions.size).toPx() }
    val offset = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(open) { offset.animateTo(if (open) -reveal else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 500f)) }
    Box(modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
            actions.forEach { a ->
                Box(
                    Modifier.width(actionW).fillMaxHeight().background(a.color).clickable(role = Role.Button, onClick = a.onClick),
                    contentAlignment = Alignment.Center,
                ) { Text(a.label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = a.onColor) }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .offset { androidx.compose.ui.unit.IntOffset(offset.value.toInt(), 0) }
                .background(Sniff.Ink)
                .semantics {
                    customActions = actions.map { a -> androidx.compose.ui.semantics.CustomAccessibilityAction(a.label) { a.onClick(); true } }
                }
                .pointerInput(actions.size) {
                    var armed = false
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val opening = offset.value < -reveal / 2
                            scope.launch { offset.animateTo(if (opening) -reveal else 0f) }
                            onOpenChange(opening); armed = false
                        },
                        onDragCancel = { scope.launch { offset.animateTo(if (open) -reveal else 0f) } },
                    ) { change, drag ->
                        change.consume()
                        scope.launch {
                            offset.snapTo((offset.value + drag).coerceIn(-reveal * 1.15f, 0f))
                            val past = offset.value < -reveal / 2
                            if (past != armed) { armed = past; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
                        }
                    }
                },
        ) { content() }
    }
}
