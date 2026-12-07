package app.sniff

import app.sniff.data.Level
import app.sniff.data.Safety
import app.sniff.data.TokenSecurity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CoinGecko token info → safety (Long Tail). Shapes copied from a live `/tokens/{mint}/info` answer. */
class TokenSecurityTest {
    private fun info(mint: String, freeze: String, honeypot: String, top10: String, count: Long, dev: String) = JSONObject("""
        {"data":{"id":"solana_X","type":"token","attributes":{
          "name":"Test","symbol":"TST","gt_score":59.42,
          "holders":{"count":$count,"distribution_percentage":{"top_10":"$top10","11_20":"9.7","rest":"38.1"}},
          "mint_authority":"$mint","freeze_authority":"$freeze","is_honeypot":"$honeypot",
          "developer_holding_percentage":"$dev"}}}
    """.trimIndent())

    @Test fun readsASafeToken() {
        val s = TokenSecurity.parse(info("no", "no", "no", "40.7966", 1_015_237, "0.0"))!!
        assertEquals(true, s.mintRevoked); assertEquals(true, s.freezeRevoked); assertEquals(false, s.honeypot)
        assertEquals(40.7966, s.top10Pct!!, 1e-6); assertEquals(1_015_237L, s.holders); assertEquals(0.0, s.creatorPct!!, 0.0)
        val facts = Safety.extra(s)
        assertTrue(facts.none { it.level == Level.DANGER })
        assertTrue(facts.any { it.title == "Not a honeypot" })
    }

    @Test fun honeypotAndBigCreatorShareAreDanger() {
        val s = TokenSecurity.parse(info("yes", "yes", "yes", "92", 40, "35.5"))!!
        assertEquals(false, s.mintRevoked); assertEquals(false, s.freezeRevoked)
        val facts = Safety.extra(s)
        assertTrue(facts.any { it.level == Level.DANGER && it.title.contains("honeypot") })
        assertTrue(facts.any { it.level == Level.DANGER && it.title == "Creator holds 36%" })
        assertTrue(facts.any { it.level == Level.CAREFUL && it.title == "Only 40 holders" })
    }

    @Test fun unknownStaysUnknown() {
        val s = TokenSecurity.parse(info("unknown", "", "unknown", "", 0, ""))!!
        assertNull(s.mintRevoked); assertNull(s.honeypot); assertNull(s.top10Pct); assertNull(s.creatorPct)
        assertFalse(Safety.extra(s).any { it.title.contains("honeypot") })
    }

    @Test fun badAnswerIsNull() {
        assertNull(TokenSecurity.parse(JSONObject("""{"errors":[{"status":"404"}]}""")))
    }
}
