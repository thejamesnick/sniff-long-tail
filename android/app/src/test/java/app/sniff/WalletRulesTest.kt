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
}
