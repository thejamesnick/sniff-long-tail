package app.sniff

import app.sniff.data.TraderBook
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sniff's own top-traders book (S28): profit, win rate, bot filter, GeckoTerminal trades. Made-up wallets. */
class TraderBookTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    @Test fun profitCountsSoldAndHeld() {
        val b = TraderBook()
        b.price("A", "AAA", 3.0); b.price("B", "BBB", 0.5)
        // A: bought 100 for $100, sold 50 for $150 (+$100), 50 left worth $150 (+$100) → +$200.
        b.add("w", "A", true, 100.0, 100.0, now - 50 * min, "1"); b.add("w", "A", false, 150.0, 50.0, now - 40 * min, "2")
        // B: bought 100 for $100, now worth $50 → −$50.
        b.add("w", "B", true, 100.0, 100.0, now - 30 * min, "3")
        val t = b.rank(86_400_000L, now).single()
        assertEquals(150.0, t.pnl, 1e-6); assertEquals(50.0, t.winRate!!, 1e-6); assertEquals(2, t.tokens)
    }

    @Test fun needsTwoTokensAndRealMoney() {
        val b = TraderBook(); b.price("A", "A", 2.0); b.price("B", "B", 2.0)
        b.add("one", "A", true, 100.0, 100.0, now - min, "1")
        b.add("dust", "A", true, 10.0, 10.0, now - min, "2"); b.add("dust", "B", true, 10.0, 10.0, now - min, "3")
        assertTrue(b.rank(86_400_000L, now).isEmpty())
    }

    @Test fun botsAreLeftOut() {
        val b = TraderBook(); b.price("A", "A", 2.0); b.price("B", "B", 2.0)
        // 60 trades in 10 minutes.
        repeat(60) { i -> b.add("bot", if (i % 2 == 0) "A" else "B", true, 50.0, 50.0, now - 10 * min + i * 10_000L, "b$i") }
        assertTrue(b.isBot(b.wallets["bot"]!!))
        assertTrue(b.rank(86_400_000L, now).isEmpty())
    }

    @Test fun windowDropsOldTokens() {
        val b = TraderBook(); b.price("A", "A", 2.0); b.price("B", "B", 2.0)
        b.add("w", "A", true, 100.0, 100.0, now - 3 * 86_400_000L, "1"); b.add("w", "B", true, 100.0, 100.0, now - min, "2")
        assertTrue(b.rank(86_400_000L, now).isEmpty())
        assertEquals(1, b.rank(7 * 86_400_000L, now).size)
    }

    @Test fun readsGeckoTradesOnce() {
        val b = TraderBook()
        fun trade(kind: String, tx: String, at: String) = JSONObject().put("attributes", JSONObject()
            .put("kind", kind).put("tx_hash", tx).put("tx_from_address", "w").put("block_timestamp", at).put("is_anomalous", false)
            .put("from_token_address", if (kind == "buy") "SOL" else "MEME").put("to_token_address", if (kind == "buy") "MEME" else "SOL")
            .put("from_token_amount", if (kind == "buy") "1" else "400").put("to_token_amount", if (kind == "buy") "1000" else "2")
            .put("volume_in_usd", if (kind == "buy") "150" else "300").put("price_to_in_usd", "0.15").put("price_from_in_usd", "0.75"))
        val reply = JSONObject().put("data", JSONArray().put(trade("sell", "t2", "2026-12-06T01:10:00Z")).put(trade("buy", "t1", "2026-12-06T01:00:00Z")))
        b.addGecko(reply, "pool", "MEME", "MEME"); b.addGecko(reply, "pool", "MEME", "MEME")
        val w = b.wallets["w"]!!; val p = w.pos["MEME"]!!
        assertEquals(2, w.trades); assertEquals(1000.0, p.buyTok, 0.0); assertEquals(400.0, p.sellTok, 0.0)
    }

    @Test fun savesAndLoads() {
        val b = TraderBook(); b.price("A", "AAA", 3.0)
        b.add("w", "A", true, 100.0, 100.0, now, "1")
        val c = TraderBook(); c.load(JSONObject(b.save().toString()))
        assertEquals(100.0, c.wallets["w"]!!.pos["A"]!!.buyUsd, 0.0); assertEquals("AAA", c.tokens["A"]!!.symbol)
    }

    @Test fun noBuySeenMeansUnknownProfit() {
        assertNull(TraderBook.Pos(sellUsd = 50.0, sellTok = 10.0).pnl(1.0))
    }

    // ------------------------------------------------------------------ CoinGecko data (Long Tail)

    private fun cgTraders(vararg rows: String) = JSONObject("""{"data":{"attributes":{"traders":[${rows.joinToString(",")}]}}}""")
    private fun row(addr: String, realized: Double, unreal: Double?, buyUsd: Double, buys: Int = 2, sells: Int = 3, bal: Double = 0.0) =
        """{"address":"$addr","realized_pnl_usd":"$realized","unrealized_pnl_usd":${unreal?.let { "\"$it\"" } ?: "null"},
            "total_buy_usd":"$buyUsd","total_sell_usd":"0","total_buy_count":$buys,"total_sell_count":$sells,"token_balance":"$bal"}"""

    private val pro = "Pro1111111111111111111111111111111111111111"

    @Test fun coinGeckoProfitIsUsed() {
        val b = TraderBook(); val now = 1_000_000_000L
        b.addCgTraders(cgTraders(row(pro, 500.0, 100.0, 200.0)), "MintA", "AAA", now)
        b.addCgTraders(cgTraders(row(pro, 300.0, null, 100.0)), "MintB", "BBB", now)
        val t = b.rank(86_400_000L, now).single()
        assertEquals(pro, t.wallet); assertEquals(900.0, t.pnl, 0.01); assertEquals(2, t.tokens); assertEquals(10, t.trades)
    }

    @Test fun coinGeckoBeatsOurSample() {
        val b = TraderBook(); val now = 1_000_000_000L
        // Our sample only saw a small buy and guessed a loss; CoinGecko knows the real profit.
        b.price("MintA", "AAA", 0.5); b.add(pro, "MintA", buy = true, usd = 100.0, tok = 100.0, time = now, sig = "s")
        b.addCgTraders(cgTraders(row(pro, 400.0, 0.0, 100.0)), "MintA", "AAA", now)
        b.addCgTraders(cgTraders(row(pro, 50.0, 0.0, 60.0)), "MintB", "BBB", now)
        assertEquals(450.0, b.rank(86_400_000L, now).single().pnl, 0.01)
    }

    @Test fun thousandsOfTokensIsABot() {
        val b = TraderBook(); val now = 1_000_000_000L
        b.addCgTraders(cgTraders(row(pro, 500.0, 0.0, 200.0)), "MintA", "AAA", now)
        b.addCgTraders(cgTraders(row(pro, 300.0, 0.0, 100.0)), "MintB", "BBB", now)
        b.addWalletPnl(JSONObject("""{"data":{"attributes":{"total_realized_pnl_usd":"66553306.1","total_unrealized_pnl_usd":"-32907664.6","total_tokens":1105785}}}"""), pro, now)
        assertTrue(b.rank(86_400_000L, now).isEmpty())
    }

    @Test fun hundredsOfTradesOnOneTokenIsABot() {
        val b = TraderBook(); val now = 1_000_000_000L
        b.addCgTraders(cgTraders(row(pro, 500.0, 0.0, 200.0, buys = 120, sells = 90)), "MintA", "AAA", now)
        b.addCgTraders(cgTraders(row(pro, 300.0, 0.0, 100.0)), "MintB", "BBB", now)
        assertTrue(b.rank(86_400_000L, now).isEmpty())
    }

    @Test fun coinGeckoDataSavesAndShowsOnProfile() {
        val b = TraderBook(); val now = 1_000_000_000L
        b.price("MintA", "AAA", 2.0)
        b.addCgTraders(cgTraders(row(pro, 500.0, 10.0, 200.0, bal = 50.0)), "MintA", "AAA", now)
        b.addCgTraders(cgTraders(row(pro, 300.0, 0.0, 100.0)), "MintB", "BBB", now)
        b.addWalletPnl(JSONObject("""{"data":{"attributes":{"total_realized_pnl_usd":"1234.5","total_unrealized_pnl_usd":"-34.5","total_tokens":42}}}"""), pro, now)
        val c = TraderBook().apply { load(JSONObject(b.save().toString())) }
        val p = c.profile(pro)
        assertEquals(810.0, p.trader!!.pnl, 0.01)
        assertEquals(42, p.allTime!!.tokens); assertEquals(1234.5, p.allTime!!.realized, 0.01)
        val held = p.holding.single(); assertEquals("MintA", held.mint); assertEquals(100.0, held.value!!, 0.01)
    }
}
