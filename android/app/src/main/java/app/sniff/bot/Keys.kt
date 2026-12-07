package app.sniff.bot

import app.sniff.data.Base58
import app.sniff.trade.decode
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer

/**
 * The bot wallet's key math (S27). Pure: no Android, no storage, so it's unit-tested against the published vectors.
 * 12 words (BIP39) → seed → Solana's path m/44'/501'/0'/0' (SLIP-0010, the same as Phantom, Solflare and
 * Seed Vault) → an Ed25519 key. Nothing here ever logs or prints a key.
 */
object Keys {
    /** Solana's standard account path, all hardened. */
    val SOLANA_PATH = intArrayOf(44, 501, 0, 0)

    // ------------------------------------------------------------------ BIP39 words

    /** [entropy] (16 bytes = 12 words, 32 bytes = 24) → words. */
    fun words(entropy: ByteArray, list: List<String>): List<String> {
        require(list.size == 2048 && entropy.size in setOf(16, 20, 24, 28, 32))
        val hash = sha256(entropy)
        val bits = entropy.size * 8 + entropy.size / 4
        fun bit(i: Int): Int {
            val src = if (i < entropy.size * 8) entropy[i / 8] else hash[(i - entropy.size * 8) / 8]
            return (src.toInt() shr (7 - i % 8)) and 1
        }
        return (0 until bits / 11).map { w -> list[(0 until 11).fold(0) { acc, j -> (acc shl 1) or bit(w * 11 + j) }] }
    }

    /** Words → entropy, or null if a word is unknown, the count is wrong, or the checksum doesn't match (a typo). */
    fun entropy(words: List<String>, list: List<String>): ByteArray? {
        if (words.size !in setOf(12, 15, 18, 21, 24)) return null
        val idx = words.map { list.indexOf(it).takeIf { i -> i >= 0 } ?: return null }
        val bits = idx.flatMap { i -> (10 downTo 0).map { (i shr it) and 1 } }
        val entBits = bits.size * 32 / 33
        val ent = ByteArray(entBits / 8) { b -> (0 until 8).fold(0) { acc, j -> (acc shl 1) or bits[b * 8 + j] }.toByte() }
        return if (words(ent, list) == words) ent else null
    }

    /** Clean up pasted words: lower case, single spaces, no numbering ("1. abandon 2. ..."). */
    fun normalise(text: String): List<String> =
        text.lowercase().split(Regex("[\\s,]+")).map { it.trim().trimEnd('.').filter { c -> c in 'a'..'z' } }.filter { it.isNotEmpty() }

    /** BIP39 seed: PBKDF2-HMAC-SHA512, 2048 rounds, salt "mnemonic" + passphrase. */
    fun seed(words: List<String>, passphrase: String = ""): ByteArray {
        val g = PKCS5S2ParametersGenerator(SHA512Digest())
        g.init(words.joinToString(" ").toByteArray(Charsets.UTF_8), ("mnemonic$passphrase").toByteArray(Charsets.UTF_8), 2048)
        return (g.generateDerivedParameters(512) as KeyParameter).key
    }

    // ------------------------------------------------------------------ SLIP-0010 (ed25519 only has hardened steps)

    fun derive(seed: ByteArray, path: IntArray = SOLANA_PATH): ByteArray {
        var i = hmac("ed25519 seed".toByteArray(), seed)
        for (index in path) {
            val k = i.copyOfRange(0, 32); val c = i.copyOfRange(32, 64)
            val n = index.toLong() or 0x80000000L
            val data = byteArrayOf(0) + k + byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
            i = hmac(c, data)
        }
        return i.copyOfRange(0, 32)
    }

    // ------------------------------------------------------------------ Ed25519

    fun publicKey(secret32: ByteArray): ByteArray = Ed25519PrivateKeyParameters(secret32, 0).generatePublicKey().encoded

    fun sign(secret32: ByteArray, message: ByteArray): ByteArray =
        Ed25519Signer().run { init(true, Ed25519PrivateKeyParameters(secret32, 0)); update(message, 0, message.size); generateSignature() }

    fun address(secret32: ByteArray): String = Base58.encode(publicKey(secret32))

    /**
     * A pasted private key: base58 of 64 bytes (Phantom / Solflare "export private key") or a JSON array of
     * 64 numbers (solana-keygen file). Returns the 32-byte secret, or null if it isn't one or doesn't match itself.
     */
    fun parseSecret(text: String): ByteArray? {
        val t = text.trim()
        val bytes = runCatching {
            if (t.startsWith("[")) t.removePrefix("[").removeSuffix("]").split(",").map { it.trim().toInt().toByte() }.toByteArray()
            else Base58.decode(t)
        }.getOrNull() ?: return null
        if (bytes.size != 64) return null
        val secret = bytes.copyOfRange(0, 32)
        return if (publicKey(secret).contentEquals(bytes.copyOfRange(32, 64))) secret else null
    }

    /**
     * Sign a transaction from [app.sniff.trade.Swap.compile] (one signer: the bot wallet). The wire format is
     * [count][64-byte signature slots][message]; the bot's slot is the first one.
     */
    fun signTx(secret32: ByteArray, tx: ByteArray): ByteArray {
        val n = tx[0].toInt()
        require(n in 1..8) { "Unexpected transaction" }
        val msg = tx.copyOfRange(1 + 64 * n, tx.size)
        return tx.copyOf().also { sign(secret32, msg).copyInto(it, 1) }
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA512").run { init(SecretKeySpec(key, "HmacSHA512")); doFinal(data) }
}
