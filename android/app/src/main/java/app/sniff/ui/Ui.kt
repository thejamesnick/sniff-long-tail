package app.sniff.ui

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dangerous
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.SubcomposeAsyncImage
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

fun Level.color(): Color = when (this) {
    Level.OK -> Sniff.Ok
    Level.CAREFUL -> Sniff.Careful
    Level.DANGER -> Sniff.Danger
    Level.UNKNOWN -> Sniff.Unknown
}

fun Level.icon(): ImageVector = when (this) {
    Level.OK -> Icons.Rounded.Check
    Level.CAREFUL -> Icons.Rounded.WarningAmber
    Level.DANGER -> Icons.Rounded.Dangerous
    Level.UNKNOWN -> Icons.AutoMirrored.Rounded.HelpOutline
}

/** Safety badge: always icon + word + colour, never colour alone. */
@Composable
fun SafetyBadge(level: Level?, large: Boolean = false) {
    val c = level?.color() ?: Sniff.Unknown
    Row(
        Modifier
            .height(if (large) 30.dp else 22.dp)
            .clip(RoundedCornerShape(50))
            .background(c.copy(alpha = 0.14f))
            .padding(start = if (large) 9.dp else 6.dp, end = if (large) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (level == null) {
            CircularProgressIndicator(Modifier.size(if (large) 13.dp else 11.dp), color = c, strokeWidth = 1.6.dp)
        } else {
            Icon(level.icon(), null, Modifier.size(if (large) 16.dp else 14.dp), tint = c)
        }
        Text(
            level?.label ?: "Checking",
            color = c,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = if (large) 13.5.sp else 11.5.sp),
            maxLines = 1,
        )
    }
}

private val avatarColors = listOf(
    Color(0xFFFFC98F) to Color(0xFFFF873C), Color(0xFFD7F7B0) to Color(0xFF7BCB5C),
    Color(0xFFFFD6E8) to Color(0xFFE86AA6), Color(0xFFC8F0FF) to Color(0xFF5AA9FF),
    Color(0xFFFFF2B8) to Color(0xFFF2C84B), Color(0xFFE3D7FF) to Color(0xFF9479F0),
)

/** Token image, or its initials on a colour picked from the mint while it loads / if it has none. */
@Composable
fun TokenAvatar(token: Token, size: Dp = 44.dp) {
    val (a, b) = avatarColors[(token.mint.hashCode() and 0x7fffffff) % avatarColors.size]
    val fallback = @Composable {
        Box(
            Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(a, b))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                token.symbol.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "?" },
                color = Sniff.Ink, fontFamily = Manrope, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.34f).sp,
            )
        }
    }
    if (token.icon == null) fallback() else SubcomposeAsyncImage(
        model = token.icon, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape).background(Sniff.S2),
        loading = { fallback() }, error = { fallback() },
    )
}

@Composable
fun NoseMark(size: Dp, tint: Color = Sniff.Orange, modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_nose), null, modifier.size(size), tint = tint)
}

@Composable
fun ChangeText(pct: Double?, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelSmall) {
    Text(
        Fmt.pct(pct), style = style.copy(fontFeatureSettings = TNUM),
        color = when { pct == null -> Sniff.Slate; pct >= 0 -> Sniff.Up; else -> Sniff.Down },
        maxLines = 1,
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, loading: Boolean = false) {
    // While [loading] it stays orange with a spinner (not greyed out), so it's clear something is happening.
    Button(
        { if (!loading) onClick() }, modifier.height(56.dp), enabled = enabled || loading, shape = RoundedCornerShape(28.dp),
        colors = ButtonDefaults.buttonColors(Sniff.Orange, Sniff.OnOrange, Color(0xFF1A222B), Color(0xFF56606B)),
    ) {
        if (loading) { CircularProgressIndicator(Modifier.size(20.dp), color = Sniff.OnOrange, strokeWidth = 2.5.dp); Box(Modifier.size(12.dp)) }
        else if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Box(Modifier.size(10.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp))
    }
}

fun Modifier.card(radius: Dp = 16.dp) = this
    .clip(RoundedCornerShape(radius))
    .background(Sniff.S1)
    .border(1.dp, Sniff.Line, RoundedCornerShape(radius))

/**
 * Swipe to confirm (docs/11-ui-research.md): a stray tap can't spend money. TalkBack users get a normal
 * click action with the same label.
 */
@Composable
fun SwipeToConfirm(label: String, color: Color, onColor: Color, enabled: Boolean, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val offset = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val track = if (enabled) color else Color(0xFF2A333D)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(60.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(if (enabled) color.copy(alpha = 0.12f) else Color(0xFF141B22))
            .border(1.5.dp, if (enabled) color.copy(alpha = 0.45f) else Color(0xFF222C37), RoundedCornerShape(30.dp))
            .semantics {
                role = Role.Button
                contentDescription = label
                if (enabled) onClick(label) { onConfirm(); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val max = with(LocalDensity.current) { (maxWidth - 58.dp).toPx() }
        if (enabled) Box(
            Modifier.matchParentSize().drawBehind {
                drawRoundRect(color.copy(alpha = 0.22f), size = androidx.compose.ui.geometry.Size(offset.value + 58.dp.toPx(), size.height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            },
        )
        Text(
            label, Modifier.fillMaxWidth().padding(start = 40.dp), color = if (enabled) color else Color(0xFF56606B),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .padding(5.dp)
                .size(48.dp)
                .clip(CircleShape)
                .background(track)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            scope.launch {
                                if (offset.value > max * 0.88f) {
                                    offset.animateTo(max)
                                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                    onConfirm()
                                }
                                armed = false
                                offset.animateTo(0f, spring(dampingRatio = 0.8f))
                            }
                        },
                        onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    ) { change, drag ->
                        change.consume()
                        scope.launch {
                            offset.snapTo((offset.value + drag).coerceIn(0f, max))
                            val past = offset.value > max * 0.88f
                            if (past != armed) { armed = past; if (past) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = if (enabled) onColor else Color(0xFF56606B))
        }
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).clip(CircleShape).background(Sniff.OrangeTint), contentAlignment = Alignment.Center) {
            NoseMark(44.dp)
        }
        Text(title, Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineSmall, color = Sniff.Cream,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = Sniff.Slate,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 24.dp)) { action() }
    }
}

/** Price that briefly tints up/down when it changes, like a live ticker. */
@Composable
fun FlashingPrice(price: Double?, style: androidx.compose.ui.text.TextStyle, base: Color = Sniff.Text) {
    var last by remember { mutableStateOf(price) }
    val tint = remember { androidx.compose.animation.Animatable(base) }
    LaunchedEffect(price) {
        val prev = last
        last = price
        if (prev != null && price != null && prev != price) {
            tint.snapTo(if (price > prev) Sniff.Up else Sniff.Down)
            tint.animateTo(base, androidx.compose.animation.core.tween(1_100))
        }
    }
    Text(Fmt.price(price), style = style.copy(fontFeatureSettings = TNUM), color = tint.value, maxLines = 1)
}

/** Snackbars in the brand: raised charcoal, cream text, orange action. */
@Composable
fun SniffSnackbarHost(state: androidx.compose.material3.SnackbarHostState, modifier: Modifier = Modifier) {
    androidx.compose.material3.SnackbarHost(state, modifier) { data ->
        androidx.compose.material3.Snackbar(
            data, Modifier.padding(horizontal = 16.dp), shape = RoundedCornerShape(16.dp),
            containerColor = Sniff.S3, contentColor = Sniff.Cream, actionColor = Sniff.Orange,
        )
    }
}

/**
 * Copy an address: the copy icon turns into an orange check and the text says "Copied" for a moment.
 * Haptic tick, and TalkBack hears "Copied".
 */
@Composable
fun CopyAddress(value: String, label: String = Fmt.shortAddress(value), style: androidx.compose.ui.text.TextStyle = MonoStyle, color: Color = Sniff.Slate) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1_600); copied = false } }
    val tint by androidx.compose.animation.animateColorAsState(if (copied) Sniff.Orange else color, label = "copy")
    Row(
        Modifier.clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = "Copy") {
                clip.setText(androidx.compose.ui.text.AnnotatedString(value))
                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                copied = true
            }
            .semantics { contentDescription = if (copied) "Copied" else "Copy address $label" }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.animation.AnimatedContent(copied, label = "copyText") { c ->
            Text(if (c) "Copied" else label, style = style, color = tint, maxLines = 1)
        }
        androidx.compose.animation.Crossfade(copied, label = "copyIcon") { c ->
            Icon(
                if (c) Icons.Rounded.Check else androidx.compose.material.icons.Icons.Rounded.ContentCopy, null,
                Modifier.padding(start = 6.dp).size(16.dp), tint = if (c) Sniff.Orange else color,
            )
        }
    }
}

/** Loading placeholder with a soft moving sheen (instead of blank space or "…"). */
fun Modifier.shimmer(radius: Dp = 8.dp): Modifier = composed {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(
        -1f, 2f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1_300, easing = androidx.compose.animation.core.LinearEasing)),
        label = "x",
    )
    this.clip(RoundedCornerShape(radius)).drawBehind {
        drawRect(Sniff.S2)
        val w = size.width
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, Sniff.S3.copy(alpha = 0.9f), Color.Transparent),
                start = androidx.compose.ui.geometry.Offset(w * x - w * 0.5f, 0f),
                end = androidx.compose.ui.geometry.Offset(w * x + w * 0.5f, size.height),
            ),
        )
    }
}

@Composable
fun Skeleton(width: Dp, height: Dp, radius: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(width, height).shimmer(radius))
}

/** A token-row-shaped placeholder. */
@Composable
fun SkeletonTokenRow() {
    Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).shimmer(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Skeleton(120.dp, 12.dp)
            Skeleton(80.dp, 10.dp)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Skeleton(64.dp, 12.dp)
            Skeleton(40.dp, 10.dp)
        }
    }
}
