package app.sniff.data

/** Small wallet decisions kept free of Android, so they can be unit-tested (WalletRulesTest). */
object WalletRules {
    const val METHOD_NOT_FOUND = -32601
    private const val FEATURE_SIGN = "solana:signTransactions"

    /**
     * True = the wallet signs AND sends (every MWA 2.0 wallet must support it).
     * The test fork always signs only: a wallet can't reach the fork on the developer's computer.
     */
    fun walletSends(n: Network, supportsSend: Boolean?, features: List<String>): Boolean = when {
        n == Network.FORK -> false
        supportsSend == false && FEATURE_SIGN in features -> false
        else -> true
    }

    /** Keep the account the user picked while the wallet still offers it; otherwise its first one. */
    fun pickAccount(chosen: String?, offered: List<String>): String? = chosen?.takeIf { it in offered } ?: offered.firstOrNull()

    /** A transaction built for [owner] may only be signed when the wallet still offers that account. */
    fun canSign(owner: String?, offered: List<String>) = owner == null || owner in offered

    /** Split work to respect the wallet's limit (0 or less = no limit). */
    fun <T> batches(items: List<T>, limit: Int): List<List<T>> = if (limit <= 0) listOf(items) else items.chunked(limit)
}
