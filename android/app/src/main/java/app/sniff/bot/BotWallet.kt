package app.sniff.bot

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The bot's own wallet (S27), like a Telegram trading bot's: Sniff makes it (or you import one), you save the
 * 12 words, fund it, and the bot signs its own trades with no pop-ups. Personal and dev builds only.
 *
 * Storage: the words (or the imported private key) are encrypted with an AES-GCM key that lives in the phone's
 * Android Keystore and can't be copied off it. The key needs no fingerprint, so the bot can trade with the
 * screen off; showing the words again asks for the phone's lock (see the UI). Kept in its own file, so
 * "start over" on the bot never deletes the wallet.
 */
object BotWallet {
    private const val ALIAS = "sniff_bot_wallet"
    private lateinit var prefs: SharedPreferences
    private var words: List<String>? = null
    var rev by mutableIntStateOf(0); private set

    @Volatile private var secret: ByteArray? = null

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("sniff_bot_wallet", Context.MODE_PRIVATE)
        if (words == null) words = context.applicationContext.assets.open("bip39-english.txt").bufferedReader().readLines().filter { it.isNotBlank() }
    }

    val exists get() = run { rev; ::prefs.isInitialized && prefs.contains("blob") }
    val address: String? get() = run { rev; if (::prefs.isInitialized) prefs.getString("address", null) else null }
    /** You've written the words down (or imported a wallet you already had). */
    val backedUp get() = run { rev; ::prefs.isInitialized && prefs.getBoolean("backedUp", false) }
    /** "words" or "key" (an imported private key has no words to show). */
    val kind get() = run { rev; if (::prefs.isInitialized) prefs.getString("kind", "words")!! else "words" }

    /** A brand-new wallet. Returns its 12 words to show once. */
    fun create(context: Context): List<String> {
        init(context)
        check(!exists) { "There's already a bot wallet" }
        val ent = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val w = Keys.words(ent, words!!)
        store("words", w.joinToString(" ").toByteArray(), Keys.derive(Keys.seed(w)), backedUp = false)
        return w
    }

    /** Import 12/24 words or a private key you already have. Returns an error to show, or null when done. */
    fun import(context: Context, text: String): String? {
        init(context)
        if (exists) return "There's already a bot wallet."
        val w = Keys.normalise(text)
        if (w.size in setOf(12, 15, 18, 21, 24)) {
            Keys.entropy(w, words!!) ?: return "Those words don't check out. Look for a typo."
            store("words", w.joinToString(" ").toByteArray(), Keys.derive(Keys.seed(w)), backedUp = true)
            return null
        }
        val sk = Keys.parseSecret(text) ?: return "Paste 12 or 24 words, or a private key."
        store("key", sk, sk, backedUp = true)
        return null
    }

    fun markBackedUp() { prefs.edit().putBoolean("backedUp", true).apply(); rev++ }

    /** The words, to show after the phone's lock check. Null for an imported private key. */
    fun revealWords(context: Context): List<String>? {
        init(context)
        if (kind != "words") return null
        return String(decrypt() ?: return null).split(" ")
    }

    /** Sign a transaction the bot built. */
    fun signTx(context: Context, tx: ByteArray): ByteArray = Keys.signTx(key(context), tx)

    private fun key(context: Context): ByteArray {
        secret?.let { return it }
        init(context)
        val raw = decrypt() ?: throw IllegalStateException("No bot wallet")
        val sk = if (kind == "words") Keys.derive(Keys.seed(String(raw).split(" "))) else raw
        secret = sk
        return sk
    }

    private fun store(kind: String, plain: ByteArray, sk: ByteArray, backedUp: Boolean) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
        val blob = c.iv + c.doFinal(plain)
        prefs.edit().putString("blob", android.util.Base64.encodeToString(blob, android.util.Base64.NO_WRAP))
            .putString("kind", kind).putString("address", Keys.address(sk)).putBoolean("backedUp", backedUp)
            .putLong("createdAt", System.currentTimeMillis()).commit()
        secret = sk
        rev++
    }

    private fun decrypt(): ByteArray? {
        val blob = prefs.getString("blob", null)?.let { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) } ?: return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, blob, 0, 12))
        return c.doFinal(blob, 12, blob.size - 12)
    }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }
}
