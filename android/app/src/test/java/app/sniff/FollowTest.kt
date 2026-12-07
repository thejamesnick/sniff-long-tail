package app.sniff

import app.sniff.bot.Follow
import app.sniff.data.SOL_MINT
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading a followed wallet's trades out of a transaction (S28). Made-up addresses. */
class FollowTest {
    private val w = "Whale111111111111111111111111111111111111111"
    private val pool = "Pool1111111111111111111111111111111111111111"
    private val meme = "Meme1111111111111111111111111111111111111111"
    private val usdc = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

    private fun bal(owner: String, mint: String, ui: Double) = JSONObject().put("owner", owner).put("mint", mint)
        .put("uiTokenAmount", JSONObject().put("uiAmountString", ui.toString()).put("uiAmount", ui))

    private fun tx(preSol: Long, postSol: Long, pre: List<JSONObject>, post: List<JSONObject>, err: Any? = null, fee: Long = 5_000) = JSONObject()
        .put("transaction", JSONObject().put("message", JSONObject().put("accountKeys", JSONArray()
            .put(JSONObject().put("pubkey", w).put("signer", true)).put(JSONObject().put("pubkey", pool)))))
        .put("meta", JSONObject().put("err", err ?: JSONObject.NULL).put("fee", fee)
            .put("preBalances", JSONArray().put(preSol).put(0)).put("postBalances", JSONArray().put(postSol).put(0))
            .put("preTokenBalances", JSONArray(pre)).put("postTokenBalances", JSONArray(post)))

    @Test fun solBuyIsABuy() {
        // Paid 1 SOL (+ fee) for 1,000,000 MEME.
        val m = Follow.parse(tx(10_000_000_000, 8_999_995_000, emptyList(), listOf(bal(w, meme, 1_000_000.0))), w, "sig", 150.0)!!
        assertTrue(m.buy); assertEquals(meme, m.mint); assertEquals(150.0, m.quoteUsd, 0.01); assertEquals(1_000_000.0, m.tokenDelta, 0.0)
    }

    @Test fun sellForWrappedSolIsASell() {
        val m = Follow.parse(tx(5_000_000_000, 4_999_995_000,
            listOf(bal(w, meme, 500.0), bal(w, SOL_MINT, 0.0)), listOf(bal(w, meme, 0.0), bal(w, SOL_MINT, 2.0))), w, "sig", 150.0)!!
        assertFalse(m.buy); assertEquals(300.0, m.quoteUsd, 0.01)
    }

    @Test fun usdcBuyCounts() {
        val m = Follow.parse(tx(1_000_000_000, 999_995_000, listOf(bal(w, usdc, 100.0)), listOf(bal(w, usdc, 40.0), bal(w, meme, 7.0))), w, "s", 150.0)!!
        assertTrue(m.buy); assertEquals(60.0, m.quoteUsd, 0.01)
    }

    @Test fun otherPeoplesBalancesAreIgnored() {
        val m = Follow.parse(tx(10_000_000_000, 9_000_000_000 - 5_000, listOf(bal(pool, meme, 9e9)), listOf(bal(pool, meme, 8e9), bal(w, meme, 1e9))), w, "s", 150.0)!!
        assertEquals(1e9, m.tokenDelta, 0.0)
    }

    @Test fun airdropOrTransferIsNotATrade() {
        assertNull(Follow.parse(tx(10_000_000_000, 9_999_995_000, emptyList(), listOf(bal(w, meme, 1_000.0))), w, "s", 150.0))
    }

    @Test fun signingSomeoneElsesSwapIsARelay() {
        // Like a live one: the wallet pays the fee, a user's USDC turns into MEME, the wallet keeps a tiny cut.
        val other = "User1111111111111111111111111111111111111111"
        val t = tx(1_000_000_000, 999_960_000,
            listOf(bal(other, usdc, 8.38), bal(pool, meme, 500.0), bal(w, usdc, 0.0)),
            listOf(bal(other, usdc, 0.0), bal(other, meme, 119.5), bal(pool, meme, 380.5), bal(pool, usdc, 8.34), bal(w, usdc, 0.04)))
        assertNull(Follow.parse(t, w, "s", 150.0))
        assertTrue(Follow.isRelay(t, w))
    }

    @Test fun ownTradeIsNotARelay() {
        val t = tx(10_000_000_000, 8_999_995_000, listOf(bal(pool, meme, 9e9)), listOf(bal(pool, meme, 8e9), bal(w, meme, 1e9)))
        assertFalse(Follow.isRelay(t, w))
    }

    @Test fun failedOrDustIsSkipped() {
        assertNull(Follow.parse(tx(10_000_000_000, 8_999_995_000, emptyList(), listOf(bal(w, meme, 1.0)), err = JSONObject().put("x", 1)), w, "s", 150.0))
        assertNull(Follow.parse(tx(10_000_000_000, 9_999_000_000, emptyList(), listOf(bal(w, meme, 1.0)), fee = 0), w, "s", 150.0))
    }
}
