package app.sniff.bot

import app.sniff.data.*
import app.sniff.ui.Fmt
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Telegram-bot style chat for the Bag Bot (NJ: "like a tg bot"). Paste a CA → token card with Buy buttons.
 * Commands: /positions /pnl /pause /resume /rules /help. The bot's own buys and sells post here too.
 * Buttons carry an action string: "buy:<mint>:<usd>", "sell:<bagId>:<pct>", "open:<mint>", "cmd:/x".
 */
data class ChatButton(val label: String, val action: String)
data class ChatMsg(val id: Long, val mine: Boolean, val title: String?, val text: String, val buttons: List<ChatButton> = emptyList())

object Chat {
    private const val MAX = 150
    private var seq = 0L

    fun messages(prefs: android.content.SharedPreferences): List<ChatMsg> {
        val a = runCatching { JSONArray(prefs.getString("chat", "[]")) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val b = o.optJSONArray("b") ?: JSONArray()
            ChatMsg(o.getLong("id"), o.optBoolean("mine"), o.optString("title").ifBlank { null }, o.optString("text"),
                (0 until b.length()).map { b.getJSONObject(it) }.map { ChatButton(it.getString("l"), it.getString("a")) })
        }
    }

    fun add(prefs: android.content.SharedPreferences, list: List<ChatMsg>) {
        if (list.isEmpty()) return
        val a = JSONArray()
        (messages(prefs) + list).takeLast(MAX).forEach { m ->
            val b = JSONArray(); m.buttons.forEach { b.put(JSONObject().put("l", it.label).put("a", it.action)) }
            a.put(JSONObject().put("id", m.id).put("mine", m.mine).put("title", m.title ?: "").put("text", m.text).put("b", b))
        }
        prefs.edit().putString("chat", a.toString()).apply()
    }

    fun msg(title: String?, text: String, buttons: List<ChatButton> = emptyList(), mine: Boolean = false) =
        ChatMsg(System.currentTimeMillis() * 1000 + (seq++ % 1000), mine, title, text, buttons)

    private val BASE58 = Regex("[1-9A-HJ-NP-Za-km-z]{32,44}")

    /** A token address in plain text or inside a link (pump.fun, dexscreener, jup.ag, birdeye...). */
    fun findMint(text: String): String? = BASE58.findAll(text).map { it.value }.lastOrNull()

    fun help(r: Rules, real: Boolean = false) = msg(
        if (real) "Hey, I'm Sniff Bot 👃 (real money)" else "Hey, I'm Sniff Bot 👃 (paper money)",
        "Paste a token address (CA) or a link and I'll show it with Buy buttons.\n\n" +
            "/positions  your open bags\n/pnl  how it's going\n/rules  what I buy and when I sell\n/pause  /resume\n\n" +
            "Auto-buy is ${if (r.autoBuy) "on" else "off"}: ${Fmt.usd(r.bagUsd)} per token" + if (r.degen) ", degen mode." else ".",
        listOf(ChatButton("Positions", "cmd:/positions"), ChatButton("P&L", "cmd:/pnl"), ChatButton("Rules", "cmd:/rules")),
    )

    /** The card for a token: market numbers, safety, buy buttons. */
    fun tokenCard(t: Token, r: Rules, held: Bag?): ChatMsg {
        val now = System.currentTimeMillis()
        val facts = Safety.facts(t, now)
        val level = Safety.badge(facts)
        val warn = facts.filter { it.level == Level.DANGER || it.level == Level.CAREFUL }.take(3).joinToString("\n") { "• " + it.title }
        val text = buildString {
            append("MC ${Fmt.compactUsd(t.mcap)} · Liq ${Fmt.compactUsd(t.liquidity)}")
            t.createdAt?.let { append(" · ${Fmt.age(it, now)} old") }
            if (t.onCurve) append(" · on curve")
            append("\nPrice ${Fmt.priceText(t.price)}")
            append("\n5m ${Fmt.pct(t.change5m)} · 1h ${Fmt.pct(t.change1h)} · 24h ${Fmt.pct(t.change24h)}")
            t.traders1h?.let { append(" · $it traders 1h") }
            append("\n\nSafety: ${level.label}")
            if (warn.isNotEmpty()) append("\n$warn")
            append("\n\n${t.mint}")
            if (held != null) append("\n\nThe bot holds this: ${Engine.fmtX(Math.round(held.multiple * 100) / 100.0)}, ${pnl(held.pnlUsd())}")
        }
        val amounts = listOf(r.bagUsd, 5.0, 10.0).distinct()
        val buttons = if (held != null) sellButtons(held) + ChatButton("Open", "open:${t.mint}")
        else amounts.map { ChatButton("Buy ${Fmt.usd(it).removeSuffix(".00")}", "buy:${t.mint}:$it") } + ChatButton("Open", "open:${t.mint}")
        return msg("${t.symbol} · ${t.name}", text, buttons)
    }

    fun sellButtons(b: Bag) = listOf(ChatButton("Sell 50%", "sell:${b.id}:50"), ChatButton("Sell all", "sell:${b.id}:100"))

    fun positions(bags: List<Bag>): ChatMsg {
        val open = bags.filter { it.open }.sortedByDescending { it.multiple }
        if (open.isEmpty()) return msg("Positions", "No open bags yet.")
        val text = open.joinToString("\n") { b ->
            "${b.symbol}  ${Engine.fmtX(Math.round(b.multiple * 100) / 100.0)}  ${pnl(b.pnlUsd())}  · MC ${Fmt.compactUsd(b.entryMc)} → ${Fmt.compactUsd(b.lastMc)}"
        }
        return msg("Positions (${open.size})", text, open.take(6).map { ChatButton(it.symbol, "open:${it.mint}") })
    }

    fun pnl(usd: Double) = (if (usd >= 0) "+" else "−") + Fmt.usd(kotlin.math.abs(usd))
}

/** What happens when you send a message or tap a button. Runs in Bot so it shares the lock and storage. */
suspend fun Bot.handle(context: Context, input: String, onOpen: (Token) -> Unit) {
    val text = input.trim()
    if (text.isEmpty()) return
    val r = rules()
    if (text.startsWith("open:")) {
        val mint = text.removePrefix("open:")
        (Cache.tokens[mint] ?: runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }.getOrNull())?.let(onOpen)
        return
    }
    if (text.startsWith("buy:")) {
        val (_, mint, usd) = text.split(":")
        val t = runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }.getOrNull()
        post(if (t == null) Chat.msg(null, "Couldn't get that token right now. Try again.")
        else addBag(context, t, usd.toDouble())?.let { Chat.msg(null, it) }
            ?: Chat.msg("Bought ${t.symbol}", "${Fmt.usd(bags().lastOrNull { it.mint == t.mint && it.open }?.costUsd?.takeIf { real } ?: usd.toDouble())} at MC ${Fmt.compactUsd(t.mcap)}, price ${Fmt.priceText(t.price)}.\nI'll sell it by your rules.",
                bags().lastOrNull { it.mint == t.mint && it.open }?.let { Chat.sellButtons(it) }.orEmpty()))
        return
    }
    if (text.startsWith("sell:")) {
        val parts = text.split(":")
        val pct = parts.last().toInt(); val id = parts.subList(1, parts.size - 1).joinToString(":")
        val before = bags().firstOrNull { it.id == id }
        if (before == null || !before.open) { post(Chat.msg(null, "That bag is already sold.")); return }
        sellPart(context, id, pct)
        return
    }
    post(Chat.msg(null, text, mine = true))
    when (text.lowercase().substringBefore(' ')) {
        "/help", "/start", "help" -> post(Chat.help(r, real))
        "/positions", "/bags", "/p" -> post(Chat.positions(bags()))
        "/pnl" -> {
            val all = bags(); val worth = worth(); val dep = deposited
            post(Chat.msg(if (real) "P&L" else "P&L (paper)", "Worth ${Fmt.usd(worth)} from ${Fmt.usd(dep)}: ${Chat.pnl(worth - dep)} (${Fmt.pct(if (dep > 0) (worth - dep) / dep * 100 else 0.0)})\n" +
                "Cash ${Fmt.usd(cash)} · ${all.count { it.open }} open · ${all.count { !it.open }} closed\n" +
                r.targets.joinToString(" · ") { t -> "hit ${Engine.fmtX(t.x)}: ${all.count { it.peak >= it.entryPrice * t.x }}" }))
        }
        "/pause" -> { pause(context); post(Chat.msg(null, "Paused. Nothing will buy or sell until you /resume.")) }
        "/resume" -> { resume(context); post(Chat.msg(null, "Running again.")) }
        "/rules" -> post(Chat.msg("Rules", rulesText(r), listOf(ChatButton("Edit rules", "cmd:edit"))))
        else -> {
            val mint = Chat.findMint(text)
            if (mint == null) { post(Chat.msg(null, "Paste a token address (CA) or a link, or try /help.")); return }
            val t = runCatching { Jupiter.search(mint).firstOrNull { it.mint == mint } }.getOrNull()
            if (t == null) { post(Chat.msg(null, "I couldn't find that token.")); return }
            Cache.remember(listOf(t))
            post(Chat.tokenCard(t, r, bags().firstOrNull { it.mint == mint && it.open }))
        }
    }
}

fun rulesText(r: Rules) = buildString {
    append("Budget ${Fmt.usd(r.budgetUsd)} · ${Fmt.usd(r.bagUsd)} per token · max ${r.maxBags} bags\n")
    append("Auto-buy ${if (r.autoBuy) "on" else "off"}: MC ${Fmt.compactUsd(r.minMc)}–${Fmt.compactUsd(r.maxMc)}, under ${r.maxAgeHours}h old")
    if (r.curve) append(", curve OK")
    if (r.degen) append(", degen mode")
    append("\nSell: " + r.targets.joinToString(", ") { "${it.sellPct}% at ${Engine.fmtX(it.x)}" })
    if (r.moonbagPct > 0) append(", keep ${r.moonbagPct}%")
    append("\nStop-loss ${if (r.stopLossPct > 0) "−${r.stopLossPct}%" else "off"} · trailing ${if (r.trailPct > 0) "−${r.trailPct}%" else "off"} · give up ${if (r.timeStopHours > 0) "${r.timeStopHours}h" else "off"}")
}
