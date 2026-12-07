package app.sniff.ui

import app.sniff.*
import app.sniff.data.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10

/** Number formatting rules from docs/04-screens.md: tabular digits, tiny prices with subscript zeros. */
object Fmt {
    private const val MINUS = "−"

    /**
     * The same price as plain text, for notifications and chat (no styling there): the zero count becomes
     * subscript digits, "$0.0₄482". `price(x).text` dropped the styling and read as $0.0482, 10,000x too high.
     */
    fun priceText(usd: Double?): String {
        val a = price(usd)
        val small = a.spanStyles.firstOrNull() ?: return a.text
        val sub = a.text.substring(small.start, small.end).map { "₀₁₂₃₄₅₆₇₈₉"[it - '0'] }.joinToString("")
        return a.text.substring(0, small.start) + sub + a.text.substring(small.end)
    }

    /** $0.0₄482 for tiny prices (4 zeros after "0.0" shrink into a subscript), normal otherwise. */
    fun price(usd: Double?): AnnotatedString = buildAnnotatedString {
        if (usd == null || usd.isNaN()) { append("—"); return@buildAnnotatedString }
        append("$")
        when {
            usd >= 1000 -> append(String.format(Locale.US, "%,.0f", usd))
            usd >= 1 -> append(String.format(Locale.US, "%,.2f", usd))
            usd >= 0.001 -> append(String.format(Locale.US, "%.4f", usd).trimEnd('0').ifEmpty { "0" })
            usd <= 0 -> append("0")
            else -> {
                val zeros = -floor(log10(usd)).toInt() - 1          // 0.0000482 → 4
                val digits = String.format(Locale.US, "%.0f", usd * Math.pow(10.0, (zeros + 3).toDouble()))
                    .take(3).trimEnd('0').ifEmpty { "0" }
                append("0.0")
                withStyle(SpanStyle(baselineShift = BaselineShift(-0.22f), fontSize = 0.68.em)) { append(zeros.toString()) }
                append(digits)
            }
        }
    }

    fun usd(v: Double?): String = when {
        v == null -> "—"
        abs(v) >= 1 -> "$" + String.format(Locale.US, "%,.2f", v)
        else -> "$" + String.format(Locale.US, "%.2f", v)
    }

    /** $4.8M, $912K, $5.8K */
    fun compactUsd(v: Double?): String = if (v == null) "—" else "$" + compact(v)

    /** 2.08M, 310K, 41.2K, 950 */
    fun compact(v: Double): String {
        val a = abs(v)
        fun f(x: Double, s: String): String {
            val p = if (x >= 100) "%.0f" else if (x >= 10) "%.1f" else "%.2f"
            val t = String.format(Locale.US, p, x)
            // Only trim decimals: "300" must stay "300" (it used to become "3", so $300K showed as $3K).
            return (if ('.' in t) t.trimEnd('0').trimEnd('.') else t) + s
        }
        return when {
            a >= 1e12 -> f(v / 1e12, "T")
            a >= 1e9 -> f(v / 1e9, "B")
            a >= 1e6 -> f(v / 1e6, "M")
            a >= 1e3 -> f(v / 1e3, "K")
            a >= 1 -> String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
            a == 0.0 -> "0"
            else -> String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
        }
    }

    /** +38.6%, −6.2%, +1,240% */
    fun pct(v: Double?): String {
        if (v == null || v.isNaN()) return "—"
        val a = abs(v)
        if (a < 0.05) return "0.0%"
        val sign = if (v >= 0) "+" else MINUS
        val body = if (a >= 100) String.format(Locale.US, "%,.0f", a) else String.format(Locale.US, "%.1f", a)
        return "$sign$body%"
    }

    /** Plain number for amounts people type: 5 → "5", 2.5 → "2.5", 1.25 → "1.25". */
    fun plain(v: Double): String = String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    fun sol(v: Double): String = when {
        v >= 100 -> String.format(Locale.US, "%,.1f", v)
        v >= 0.01 -> String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
        v == 0.0 -> "0"
        else -> String.format(Locale.US, "%.6f", v).trimEnd('0').trimEnd('.')
    }

    /** 42s · 18m · 6h · 3d · 2mo */
    fun age(createdAtMs: Long?, now: Long = System.currentTimeMillis()): String {
        if (createdAtMs == null) return "—"
        val s = ((now - createdAtMs) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "${s}s"
            s < 3600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3600}h"
            s < 60L * 86_400 -> "${s / 86_400}d"
            else -> "${s / (30L * 86_400)}mo"
        }
    }

    fun shortAddress(a: String): String = if (a.length <= 10) a else a.take(4) + "…" + a.takeLast(4)
}
