package app.sniff

import app.sniff.bot.Keys
import app.sniff.data.Base58
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Bot wallet key math against published test vectors (all public test data, never a real wallet). */
class BotKeysTest {
    private val list = File("src/main/assets/bip39-english.txt").readLines().filter { it.isNotBlank() }
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hexOf(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private val abandon = List(11) { "abandon" } + "about"

    @Test fun wordlistIsTheStandardOne() {
        assertEquals(2048, list.size); assertEquals("abandon", list.first()); assertEquals("zoo", list.last())
    }

    @Test fun bip39Words() {
        assertEquals(abandon, Keys.words(ByteArray(16), list))
        // Trezor vector: 7f × 16 → "legal winner thank year wave sausage worth useful legal winner thank yellow"
        assertEquals("legal winner thank year wave sausage worth useful legal winner thank yellow",
            Keys.words(ByteArray(16) { 0x7f }, list).joinToString(" "))
        assertArrayEquals(ByteArray(16) { 0x7f }, Keys.entropy("legal winner thank year wave sausage worth useful legal winner thank yellow".split(" "), list))
    }

    @Test fun badChecksumOrWordIsRefused() {
        assertNull(Keys.entropy(List(12) { "abandon" }, list))
        assertNull(Keys.entropy(List(11) { "abandon" } + "sniffy", list))
        assertNull(Keys.entropy(List(11) { "abandon" }, list))
    }

    @Test fun pastedWordsAreCleaned() {
        assertEquals(abandon, Keys.normalise("1. Abandon 2. abandon, abandon abandon\nabandon abandon abandon abandon abandon abandon abandon about"))
    }

    @Test fun bip39Seed() {
        assertEquals("c55257c360c07c72029aebc1b53c05ed0362ada38ead3e3e9efa3708e53495531f09a6987599d18264c1e1c92f2cf141630c7a3c4ab7c81b2f001698e7463b04",
            hexOf(Keys.seed(abandon, "TREZOR")))
    }

    @Test fun slip10Ed25519() {
        val seed = hex("000102030405060708090a0b0c0d0e0f")
        assertEquals("2b4be7f19ee27bbf30c667b642d5f4aa69fd169872f8fc3059c08ebae2eb19e7", hexOf(Keys.derive(seed, intArrayOf())))
        assertEquals("68e0fe46dfb67e368c75379acec591dad19df3cde26e63b93a8e704f1dade7a3", hexOf(Keys.derive(seed, intArrayOf(0))))
    }

    @Test fun ed25519Rfc8032() {
        val sk = hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        assertEquals("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a", hexOf(Keys.publicKey(sk)))
        assertEquals("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b",
            hexOf(Keys.sign(sk, ByteArray(0))))
    }

    /** Same address Phantom / Solflare / solana-keygen give for these public test words. */
    @Test fun solanaAddressFromWords() {
        assertEquals("HAgk14JpMQLgt6rVgv7cBQFJWFto5Dqxi472uT3DKpqk", Keys.address(Keys.derive(Keys.seed(abandon))))
    }

    @Test fun pastedPrivateKey() {
        val sk = Keys.derive(Keys.seed(abandon))
        val full = sk + Keys.publicKey(sk)
        assertArrayEquals(sk, Keys.parseSecret(Base58.encode(full)))
        assertArrayEquals(sk, Keys.parseSecret(full.joinToString(",", "[", "]") { (it.toInt() and 0xff).toString() }))
        assertArrayEquals(sk, Keys.parseSecret(full.joinToString(",", "[", "]") { it.toString() }))
        assertNull(Keys.parseSecret(Base58.encode(sk + ByteArray(32))))
    }

    @Test fun signsTheFirstSlot() {
        val sk = Keys.derive(Keys.seed(abandon))
        val msg = byteArrayOf(1, 2, 3)
        val tx = byteArrayOf(1) + ByteArray(64) + msg
        val signed = Keys.signTx(sk, tx)
        assertArrayEquals(Keys.sign(sk, msg), signed.copyOfRange(1, 65))
        assertArrayEquals(msg, signed.copyOfRange(65, 68))
    }
}
