package app.sniff

import app.sniff.data.Network
import app.sniff.data.WalletRules
import org.junit.Assert.*
import org.junit.Test

/** Which wallet method we use and which account we sign with. A wrong answer here could move the wrong money. */
class WalletRulesTest {
    private val sign = listOf("solana:signTransactions")

    @Test fun mainnetLetsTheWalletSend() = assertTrue(WalletRules.walletSends(Network.MAINNET, true, sign))
    @Test fun unknownWalletUsesTheMethodEveryWalletMustHave() = assertTrue(WalletRules.walletSends(Network.MAINNET, null, emptyList()))
    @Test fun signOnlyWalletsStillWork() = assertFalse(WalletRules.walletSends(Network.MAINNET, false, sign))
    @Test fun forkIsNeverSentByTheWallet() = assertFalse(WalletRules.walletSends(Network.FORK, true, emptyList()))

    @Test fun keepsTheChosenAccount() = assertEquals("B", WalletRules.pickAccount("B", listOf("A", "B")))
    @Test fun missingAccountFallsBackToFirst() = assertEquals("A", WalletRules.pickAccount("Z", listOf("A", "B")))
    @Test fun noAccounts() = assertNull(WalletRules.pickAccount("A", emptyList()))

    @Test fun neverSignsWithAnotherAccount() {
        assertFalse(WalletRules.canSign("B", listOf("A")))
        assertTrue(WalletRules.canSign("B", listOf("A", "B")))
        assertTrue(WalletRules.canSign(null, listOf("A")))
    }

    @Test fun respectsTheWalletsLimit() {
        assertEquals(listOf(listOf(1), listOf(2), listOf(3)), WalletRules.batches(listOf(1, 2, 3), 1))
        assertEquals(listOf(listOf(1, 2, 3)), WalletRules.batches(listOf(1, 2, 3), 0))
    }

    @Test fun noFeeUntilTheFeeAccountIsSeenOnChain() {
        // S26: the account is set, but a trade only pays into it once FeeCheck has seen it exist.
        assertTrue(app.sniff.trade.configuredFeeAccount(Network.FORK) != null)
        assertEquals(0, app.sniff.trade.feeBps(Network.FORK))
        assertEquals(null, app.sniff.trade.feeAccountFor(Network.FORK))
    }

    // Sign in on connect: proves the wallet, costs nothing.
    private val secret = ByteArray(32) { (it * 7 + 1).toByte() }
    private val addr = app.sniff.bot.Keys.address(secret)
    private val msg = WalletRules.signInMessage("sniff.app", addr, "abc123", "2026-12-07T00:00:00Z")

    @Test fun signInMessageNamesTheWalletAndSaysItIsFree() {
        assertTrue(msg.contains(addr)); assertTrue(msg.contains("Nonce: abc123")); assertTrue(msg.contains("costs nothing"))
    }
    @Test fun goodSignInIsAccepted() =
        assertTrue(WalletRules.verifySignIn(addr, msg.toByteArray(), app.sniff.bot.Keys.sign(secret, msg.toByteArray())))
    @Test fun signInFromAnotherWalletIsRefused() {
        val other = ByteArray(32) { 9 }
        assertFalse(WalletRules.verifySignIn(addr, msg.toByteArray(), app.sniff.bot.Keys.sign(other, msg.toByteArray())))
    }
    @Test fun changedMessageIsRefused() {
        val sig = app.sniff.bot.Keys.sign(secret, msg.toByteArray())
        assertFalse(WalletRules.verifySignIn(addr, (msg + "x").toByteArray(), sig))
    }
    @Test fun junkSignatureIsRefused() = assertFalse(WalletRules.verifySignIn(addr, msg.toByteArray(), ByteArray(10)))
}
