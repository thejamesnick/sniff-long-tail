package app.sniff.watch

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Sniff Watch v1 (docs/16-smart-sniper.md), on the phone only, no backend yet:
 *  - Sell reminders: "ping me when it's 2x / −30% from my buy". Tokens never leave the wallet.
 *  - Token alerts: "Safe launches" and "Fast movers" rules over new and organic tokens.
 * Checks run live while Sniff is open and about every 15 minutes in the background (Android's minimum).
 * Alerts never trade by themselves: they open Sniff on the right sheet and the user swipes.
 */
data class Reminder(
    val id: String, val mint: String, val symbol: String, val name: String, val icon: String?,
    val label: String, val basePrice: Double, val target: Double, val above: Boolean,
    val fromBuy: Boolean, val created: Long, val firedAt: Long?,
)

enum class Rule(val title: String, val short: String, val blurb: String) {
    SAFE_LAUNCHES("Safe launches", "New tokens that pass the safety checks",
        "Under 30 min old, $30K+ market cap, creator can't mint or freeze, top 10 hold 30% or less."),
    FAST_MOVERS("Fast movers", "Young tokens up big today",
        "Under 3 days old, $100K+ market cap, up 300%+ today, no Danger flags."),
}

data class Match(val rule: Rule, val mint: String, val symbol: String, val name: String, val time: Long)

/** Presets for sell reminders: label, multiple of the base price. */
val REMINDER_PRESETS = listOf("2x" to 2.0, "5x" to 5.0, "−30%" to 0.7, "−50%" to 0.5)

object Watch {
    private lateinit var prefs: SharedPreferences
    var rev by mutableIntStateOf(0); private set
    private const val CHANNEL = "sniff_alerts"
    private const val WORK = "sniff_watch"

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("sniff_watch", Context.MODE_PRIVATE)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Sell reminders and token alerts"
        })
    }

    // ------------------------------------------------------------------ storage

    fun reminders(): List<Reminder> {
        rev
        val a = runCatching { JSONArray(prefs.getString("reminders", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Reminder(
                it.getString("id"), it.getString("mint"), it.optString("symbol"), it.optString("name"), it.optString("icon").ifBlank { null },
                it.getString("label"), it.getDouble("base"), it.getDouble("target"), it.getBoolean("above"), it.optBoolean("fromBuy"),
                it.getLong("created"), if (it.has("fired")) it.getLong("fired") else null,
            )
        }
    }

    private fun saveReminders(list: List<Reminder>) {
        val a = JSONArray()
        list.forEach { r ->
            a.put(JSONObject().put("id", r.id).put("mint", r.mint).put("symbol", r.symbol).put("name", r.name).put("icon", r.icon ?: "")
                .put("label", r.label).put("base", r.basePrice).put("target", r.target).put("above", r.above).put("fromBuy", r.fromBuy)
                .put("created", r.created).apply { r.firedAt?.let { put("fired", it) } })
        }
        prefs.edit().putString("reminders", a.toString()).apply()
        rev++
    }

    fun reminderFor(mint: String, label: String) = reminders().firstOrNull { it.mint == mint && it.label == label && it.firedAt == null }

    /** Toggle a preset reminder for a token. Base = your average buy price when Sniff knows it, else today's price. */
    fun toggle(context: Context, token: Token, label: String, multiple: Double, avgBuy: Double?) {
        val existing = reminderFor(token.mint, label)
        if (existing != null) { saveReminders(reminders().filter { it.id != existing.id }); return }
        val base = avgBuy ?: token.price ?: return
        saveReminders(reminders() + Reminder(
            "${token.mint}:$label:${System.currentTimeMillis()}", token.mint, token.symbol, token.name, token.icon,
            label, base, base * multiple, multiple > 1, avgBuy != null, System.currentTimeMillis(), null,
        ))
        schedule(context)
    }

    fun bump() { rev++ }

    fun remove(id: String) = saveReminders(reminders().filter { it.id != id })

    fun ruleOn(r: Rule): Boolean { rev; return prefs.getBoolean("rule_${r.name}", false) }
    fun setRule(context: Context, r: Rule, on: Boolean) { prefs.edit().putBoolean("rule_${r.name}", on).apply(); rev++; if (on) schedule(context) }

    fun matches(): List<Match> {
        rev
        val a = runCatching { JSONArray(prefs.getString("matches", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Match(Rule.valueOf(it.getString("rule")), it.getString("mint"), it.optString("symbol"), it.optString("name"), it.getLong("time")) }
    }

    private fun addMatches(new: List<Match>) {
        if (new.isEmpty()) return
        val all = (new + matches()).distinctBy { it.rule to it.mint }.take(40)
        val a = JSONArray(); all.forEach { m -> a.put(JSONObject().put("rule", m.rule.name).put("mint", m.mint).put("symbol", m.symbol).put("name", m.name).put("time", m.time)) }
        prefs.edit().putString("matches", a.toString()).apply(); rev++
    }

    /** Tokens you swiped away from "Found for you". They stay counted as seen, so they never ping again. */
    fun hidden(): Set<String> { rev; return prefs.getStringSet("hidden", emptySet()).orEmpty() }
    fun hide(mint: String) { prefs.edit().putStringSet("hidden", hidden() + mint).apply(); rev++ }

    private fun active() = reminders().any { it.firedAt == null } || Rule.entries.any { ruleOn(it) }

    /** Background checks about every 15 minutes while anything is being watched. */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (active()) wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WatchWorker>(15, TimeUnit.MINUTES).build())
        else wm.cancelUniqueWork(WORK)
    }

    // ------------------------------------------------------------------ checks

    /** One pass: reminders against live prices, then the token rules. Safe to call often (it's rate-limited by Net). */
    suspend fun check(context: Context) {
        if (!::prefs.isInitialized) init(context)
        val open = reminders().filter { it.firedAt == null }
        if (open.isNotEmpty()) {
            val prices = runCatching { Jupiter.prices(open.map { it.mint }) }.getOrDefault(emptyMap())
            val now = System.currentTimeMillis()
            val fired = open.filter { r -> prices[r.mint]?.let { if (r.above) it >= r.target else it <= r.target } == true }
            if (fired.isNotEmpty()) {
                saveReminders(reminders().map { r -> if (fired.any { it.id == r.id }) r.copy(firedAt = now) else r })
                fired.forEach { r ->
                    val p = prices[r.mint]
                    notify(context, r.id.hashCode(), "${r.name} hit ${r.label}" + if (r.fromBuy) " from your buy" else "",
                        "Now ${Fmt.priceText(p)} (target ${Fmt.priceText(r.target)}). Tap to sell.", r.mint, "sell")
                }
            }
        }
        val rules = Rule.entries.filter { ruleOn(it) }
        if (rules.isEmpty()) return
        val pool = buildList {
            if (Rule.SAFE_LAUNCHES in rules) addAll(runCatching { Jupiter.feed(Feed.NEW) }.getOrDefault(emptyList()))
            addAll(runCatching { Jupiter.organic() }.getOrDefault(emptyList()))
        }.distinctBy { it.mint }
        Cache.remember(pool)
        val seen = matches().map { it.rule to it.mint }.toSet()
        // Copycats reuse a trending name: one ping per name.
        val seenNames = matches().map { it.name.lowercase().filter { c -> c.isLetterOrDigit() } }.toMutableSet()
        val hourAgo = System.currentTimeMillis() - 3_600_000
        val now = System.currentTimeMillis()
        val found = rules.flatMap { rule ->
            val recent = matches().count { it.rule == rule && it.time > hourAgo }
            pool.filter { matchesRule(rule, it, now) && (rule to it.mint) !in seen && seenNames.add(it.name.lowercase().filter { c -> c.isLetterOrDigit() }) }
                .take((6 - recent).coerceAtLeast(0))
                .map { Match(rule, it.mint, it.symbol, it.name, now) }
        }
        addMatches(found)
        found.forEach { m ->
            val t = pool.first { it.mint == m.mint }
            notify(context, (m.rule.name + m.mint).hashCode(), "${m.rule.title}: ${t.name} (${t.symbol})",
                "MC ${Fmt.compactUsd(t.mcap)} · ${Fmt.age(t.createdAt)} old · ${Fmt.pct(t.change24h)} today. Tap to check it.", t.mint, "open")
        }
    }

    fun matchesRule(rule: Rule, t: Token, now: Long): Boolean {
        val age = t.createdAt?.let { now - it } ?: return false
        val facts = Safety.facts(t, now)
        return when (rule) {
            Rule.SAFE_LAUNCHES -> age <= 30 * 60_000 && (t.mcap ?: 0.0) >= 30_000 && t.mintDisabled == true && t.freezeDisabled == true &&
                (t.topHoldersPct ?: 100.0) <= 30 && !t.token2022
            Rule.FAST_MOVERS -> age <= 3 * 86_400_000L && (t.mcap ?: 0.0) >= 100_000 && (t.change24h ?: 0.0) >= 300 && facts.none { it.level == Level.DANGER }
        }
    }

    private fun notify(context: Context, id: Int, title: String, body: String, mint: String, action: String) {
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_MINT, mint); putExtra(EXTRA_ACTION, action)
        }
        val pi = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_nose).setColor(0xFFFF873C.toInt())
            .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
            .let { if (action == "open") addBuyButtons(it, context, id, mint) else it }.build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    /** Amounts on a notification's Buy buttons (Android shows at most three). */
    /**
     * Adds a "Buy $5" button using YOUR default buy amount (Settings, the same one the Buy sheet starts at; dollars or
     * SOL, whichever you buy in). A tap opens Sniff on the token with the Buy sheet filled in; you can still change the
     * amount, then slide and approve in your wallet (Sniff never buys from a notification by itself).
     */
    fun addBuyButtons(b: NotificationCompat.Builder, context: Context, id: Int, mint: String): NotificationCompat.Builder {
        val preset = BuyPreset.fromDefaults(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_MINT, mint); putExtra(EXTRA_ACTION, "buy:" + preset.encode())
        }
        val pi = PendingIntent.getActivity(context, id * 31 + 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return b.addAction(0, "Buy " + preset.label(), pi)
    }

    const val EXTRA_MINT = "sniff.mint"
    const val EXTRA_ACTION = "sniff.action"
}

/** An amount to start the Buy sheet at, from a notification's Buy button. Sent as "usd:5.0" or "sol:0.25". */
data class BuyPreset(val inUsd: Boolean, val amount: Double) {
    fun encode() = (if (inUsd) "usd:" else "sol:") + amount
    fun label() = if (inUsd) Fmt.usd(amount).removeSuffix(".00") else Fmt.sol(amount) + " SOL"

    companion object {
        fun fromDefaults(ctx: Context) =
            if (BuyDefaults.inUsd(ctx)) BuyPreset(true, BuyDefaults.usd(ctx)) else BuyPreset(false, BuyDefaults.get(ctx))

        fun decode(s: String): BuyPreset? {
            val unit = s.substringBefore(':', "")
            val amount = s.substringAfter(':').toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() } ?: return null
            return when (unit) { "usd" -> BuyPreset(true, amount); "sol" -> BuyPreset(false, amount); else -> null }
        }
    }
}
