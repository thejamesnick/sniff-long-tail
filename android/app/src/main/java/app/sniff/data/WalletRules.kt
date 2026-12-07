package app.sniff.data

import app.sniff.trade.decode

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

    /**
     * The "Sign in to Sniff" message signed when a wallet connects (Sign In With Solana style). It proves the user
     * owns the wallet. It is plain text, not a transaction: nothing is sent and nothing costs SOL.
     */
    fun signInMessage(domain: String, address: String, nonce: String, issuedAt: String): String =
        "$domain wants you to sign in with your Solana account:\n$address\n\n" +
            "Sign in to Sniff. This only proves you own this wallet. It is not a transaction and costs nothing.\n\n" +
            "Nonce: $nonce\nIssued At: $issuedAt"

    /** True when [signature] is [address]'s Ed25519 signature of [message]. */
    fun verifySignIn(address: String, message: ByteArray, signature: ByteArray): Boolean = runCatching {
        val key = Base58.decode(address)
        if (key.size != 32 || signature.size != 64) return false
        org.bouncycastle.crypto.signers.Ed25519Signer().run {
            init(false, org.bouncycastle.crypto.params.Ed25519PublicKeyParameters(key, 0))
            update(message, 0, message.size)
            verifySignature(signature)
        }
    }.getOrDefault(false)
}
