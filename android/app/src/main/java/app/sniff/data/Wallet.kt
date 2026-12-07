package app.sniff.data

import app.sniff.*
import app.sniff.trade.*
import app.sniff.watch.*
import app.sniff.ui.*
import app.sniff.ui.screens.*
import app.sniff.ui.sheets.*
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.solana.mobilewalletadapter.clientlib.protocol.JsonRpc20Client
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationIntentCreator
import com.solana.mobilewalletadapter.clientlib.scenario.LocalAssociationScenario
import com.solana.mobilewalletadapter.clientlib.scenario.Scenario
import com.solana.mobilewalletadapter.common.ProtocolContract
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Where balances are read and (later) trades are sent. The test fork is a local copy of mainnet
 * (Surfpool on the Mac, reached at localhost:18899 via `adb reverse`): real tokens, fake SOL.
 * Dev builds default to the fork: the virtual Seeker's wallet uses a public test seed.
 */
enum class Network(val label: String, val chain: String, val rpcUrl: String) {
    FORK("Test fork", "solana:localnet", "http://localhost:18899"),
    MAINNET("Mainnet", "solana:mainnet", BuildConfig.RPC_MAINNET),
}

data class Holding(val mint: String, val amount: Double)

/** Mobile Wallet Adapter (Seed Vault Wallet on a Seeker) + a tiny RPC reader. */
class Wallet(private val activity: Activity) {
    private val prefs = activity.getSharedPreferences("sniff", Context.MODE_PRIVATE)
    private val identityUri: Uri = Uri.parse(BuildConfig.WEBSITE)   // shown by the wallet when Sniff connects

    // Test builds stay on the fork: the virtual Seeker's wallet uses a public test seed.
    var network by mutableStateOf(if (BuildConfig.STORE) Network.MAINNET else if (!BuildConfig.SHOW_MAINNET) Network.FORK else Network.entries.getOrElse(prefs.getInt("network", 0)) { Network.FORK })
        private set
    var address by mutableStateOf(prefs.getString("address_${network.name}", null))
        private set
    private var authToken: String? = prefs.getString("auth_${network.name}", null)

    fun selectNetwork(n: Network) {
        network = n
        prefs.edit().putInt("network", n.ordinal).apply()
        address = prefs.getString("address_${n.name}", null)
        authToken = prefs.getString("auth_${n.name}", null)
        accounts = loadAccounts(n)
    }

    /** [unsure] = the wallet was sending when it failed, so the transaction may or may not be on its way. */
    class WalletException(message: String, val unsure: Boolean = false, val declined: Boolean = false) : Exception(message)

    /** Accounts the wallet offered when it last connected: address to label. Most wallets offer only one. */
    var accounts by mutableStateOf(loadAccounts(network))
        private set

    private fun loadAccounts(n: Network): List<Pair<String, String?>> = runCatching {
        val a = JSONArray(prefs.getString("accounts_${n.name}", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { it.getString("a") to it.optString("l").ifBlank { null } }
    }.getOrDefault(emptyList())

    /** Use another account the wallet already offered. */
    fun chooseAccount(addr: String) {
        if (accounts.none { it.first == addr }) return
        address = addr
        prefs.edit().putString("address_${network.name}", addr).apply()
    }

    /**
     * Opens a wallet session, authorizes (reusing our token), runs [block] with the client.
     * [owner] = the account a transaction was built for: if the wallet no longer offers it, nothing is signed.
     * [fresh] = forget the saved login and let the user pick a wallet and account again.
     */
    private suspend fun <T> session(
        owner: String? = null, fresh: Boolean = false, block: (com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient) -> T,
    ): T = withContext(Dispatchers.IO) {
        val n = network
        val scenario = LocalAssociationScenario(Scenario.DEFAULT_CLIENT_TIMEOUT_MS)
        val intent = LocalAssociationIntentCreator.createAssociationIntent(null, scenario.port, scenario.session)
        withContext(Dispatchers.Main) {
            try {
                // Switching: always show the list of wallets, even if one was set as "Always".
                activity.startActivity(if (fresh) android.content.Intent.createChooser(intent, "Choose a wallet") else intent)
            } catch (e: ActivityNotFoundException) {
                scenario.close(); throw WalletException("No Solana wallet installed")
            }
        }
        try {
            val client = scenario.start().get(30, TimeUnit.SECONDS)
            fun login(token: String?) = client.authorize(identityUri, Uri.parse("favicon.ico"), "Sniff", n.chain, token, null, null, null).get()
            val saved = if (fresh) null else authToken
            val auth = try {
                try { login(saved) } catch (e: ExecutionException) {
                    // An expired login is refused with the same code as a "no", so ask once more without it.
                    if (saved == null || e.cause !is JsonRpc20Client.JsonRpc20RemoteException) throw e
                    login(null)
                }
            } catch (e: ExecutionException) {
                val c = e.cause
                if (c is JsonRpc20Client.JsonRpc20RemoteException && c.code == ProtocolContract.ERROR_AUTHORIZATION_FAILED)
                    throw WalletException("The wallet said no", declined = true)
                throw WalletException(c?.message ?: "Wallet error")
            }
            val offered = auth.accounts?.map { Base58.encode(it.publicKey) to it.accountLabel }?.takeIf { it.isNotEmpty() }
                ?: listOf(Base58.encode(auth.publicKey) to auth.accountLabel)
            val addrs = offered.map { it.first }
            if (!WalletRules.canSign(owner, addrs)) throw WalletException("Your wallet is on a different account. Switch accounts in Settings, then try again")
            val addr = owner ?: WalletRules.pickAccount(if (fresh) null else address, addrs) ?: throw WalletException("No account")
            val json = JSONArray().apply { offered.forEach { (a, l) -> put(JSONObject().put("a", a).put("l", l ?: "")) } }
            prefs.edit().putString("address_${n.name}", addr).putString("auth_${n.name}", auth.authToken).putString("accounts_${n.name}", json.toString()).apply()
            withContext(Dispatchers.Main) { authToken = auth.authToken; accounts = offered; address = addr }
            try { block(client) } catch (e: ExecutionException) { throw explain(e, sending = false) }
        } catch (e: java.util.concurrent.TimeoutException) {
            throw WalletException("The wallet didn't answer")
        } finally {
            runCatching { scenario.close().get(3, TimeUnit.SECONDS) }
        }
    }

    private fun explain(e: ExecutionException, sending: Boolean): WalletException {
        val c = e.cause
        val code = (c as? JsonRpc20Client.JsonRpc20RemoteException)?.code
        return when {
            code == ProtocolContract.ERROR_NOT_SIGNED || code == ProtocolContract.ERROR_AUTHORIZATION_FAILED -> WalletException("You declined in your wallet", declined = true)
            code == ProtocolContract.ERROR_INVALID_PAYLOADS -> WalletException("Your wallet rejected this transaction")
            else -> WalletException(c?.message ?: "Wallet error", unsure = sending)
        }
    }

    /**
     * Connect = authorize, then sign a free "Sign in to Sniff" message (no transaction, no SOL) so the user, and a
     * judge with an empty wallet, sees signing work straight away. Declining the sign-in leaves Sniff disconnected.
     */
    suspend fun connect(): String {
        val wasConnected = address != null
        try {
            session { client -> signIn(client) }
        } catch (e: Exception) {
            // No sign-in, no connection: a refused or failed sign-in never leaves a wallet half-connected.
            if (!wasConnected) withContext(Dispatchers.Main) { disconnect() }
            throw if (e is WalletException && e.declined) WalletException("Sign in was declined, so Sniff isn't connected", declined = true) else e
        }
        return address ?: throw WalletException("No account")
    }

    /** The signed sign-in, checked against the address. A wallet without message signing is let through. */
    private fun signIn(client: com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient) {
        val addr = address ?: throw WalletException("No account")
        val nonce = Base58.encode(ByteArray(12).also { java.security.SecureRandom().nextBytes(it) })
        val msg = WalletRules.signInMessage(identityUri.host ?: "sniff", addr, nonce, java.time.Instant.now().toString()).toByteArray()
        val signed = try {
            client.signMessagesDetached(arrayOf(msg), arrayOf(Base58.decode(addr))).get()
        } catch (e: ExecutionException) {
            if ((e.cause as? JsonRpc20Client.JsonRpc20RemoteException)?.code == WalletRules.METHOD_NOT_FOUND) return
            throw e
        }
        val sig = signed.messages.firstOrNull()?.signatures?.firstOrNull()
        if (sig == null || !WalletRules.verifySignIn(addr, msg, sig)) throw WalletException("The wallet's sign-in didn't check out")
        prefs.edit().putLong("signedIn_${network.name}", System.currentTimeMillis()).apply()
    }

    /** Pick another wallet or account. If the user backs out, the current one stays connected. */
    suspend fun switchAccount() { session(fresh = true) { } }

    /** [signed] = the wallet only signed, Sniff must send it. [signature] = the wallet sent it. Both null = not sent. */
    class Approved(val signed: ByteArray?, val signature: String?)

    /**
     * Asks the wallet to approve transactions built for [owner]. On mainnet the wallet signs and sends; wallets
     * without that (and the test fork) only sign. We switch method only when the wallet says it doesn't have it,
     * so a transaction is never sent twice.
     */
    suspend fun approve(owner: String, txs: List<ByteArray>): List<Approved> {
        val n = network
        return session(owner) { client ->
            val caps = runCatching { client.capabilities.get(10, TimeUnit.SECONDS) }.getOrNull()
            var send = WalletRules.walletSends(n, caps?.supportsSignAndSendTransactions, caps?.supportedOptionalFeatures?.toList().orEmpty())
            val out = mutableListOf<Approved>()
            for (batch in WalletRules.batches(txs, caps?.maxTransactionsPerSigningRequest ?: 0)) {
                fun go() {
                    if (!send) out += client.signTransactions(batch.toTypedArray()).get().signedPayloads.map { Approved(it, null) }
                    else {
                        val sigs: List<ByteArray?> = try {
                            client.signAndSendTransactions(batch.toTypedArray(), null).get().signatures.toList()
                        } catch (e: ExecutionException) {
                            // Some were signed but the wallet couldn't confirm sending: keep their signatures and check the chain.
                            (e.cause as? com.solana.mobilewalletadapter.clientlib.protocol.MobileWalletAdapterClient.NotSubmittedException)?.signatures?.toList() ?: throw e
                        }
                        out += sigs.map { Approved(null, it?.let(Base58::encode)) }
                    }
                }
                try { go() } catch (e: ExecutionException) {
                    val missing = (e.cause as? JsonRpc20Client.JsonRpc20RemoteException)?.code == WalletRules.METHOD_NOT_FOUND
                    if (missing && n != Network.FORK) {
                        send = !send
                        try { go() } catch (e2: ExecutionException) { if (out.isEmpty()) throw explain(e2, send) else break }
                    } else if (out.isEmpty()) throw explain(e, send) else break
                }
            }
            out
        }
    }

    fun disconnect() {
        prefs.edit().remove("address_${network.name}").remove("auth_${network.name}").remove("accounts_${network.name}").apply()
        address = null; authToken = null; accounts = emptyList()
    }

    // ------------------------------------------------------------------ reading balances (see [Rpc])

    private val rpc get() = Rpc(network)
    suspend fun latestBlockhash(): ByteArray = rpc.latestBlockhash()
    /** Send a signed transaction (preflight on, so obvious failures come back right away). Returns the signature. */
    suspend fun send(tx: ByteArray): String = rpc.send(tx)
    /** Simulates an unsigned transaction. Returns (error or null, compute units used). */
    suspend fun simulate(tx: ByteArray): Pair<String?, Long?> = rpc.simulate(tx)
    /** Waits for "confirmed". Returns null when it landed, or the on-chain error text. */
    suspend fun awaitConfirmed(sig: String, timeoutMs: Long = 40_000): String? = rpc.awaitConfirmed(sig, timeoutMs)
    suspend fun tokenBalanceRaw(owner: String, mint: String): BigInteger = rpc.tokenBalanceRaw(owner, mint)
    suspend fun tokenBalance(owner: String, mint: String): Double = rpc.tokenBalance(owner, mint)
    suspend fun solBalance(addr: String): Double = rpc.solBalance(addr)
    suspend fun tokenAccounts(addr: String): List<TokenAccount> = rpc.tokenAccounts(addr)

    suspend fun holdings(addr: String): List<Holding> = holdingsOf(tokenAccounts(addr))
}

const val TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
const val TOKEN_2022_PROGRAM = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

/** One token account. [locked] = frozen, wrapped SOL, or holding Token-2022 fees: Sniff won't try to close it. */
data class TokenAccount(
    val address: String, val mint: String, val program: String,
    val amountRaw: BigInteger, val amount: Double, val lamports: Long, val locked: Boolean,
)

fun holdingsOf(accounts: List<TokenAccount>): List<Holding> =
    accounts.filter { it.amount > 0 }.groupBy { it.mint }.map { (m, l) -> Holding(m, l.sumOf { it.amount }) }

object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val zeros = input.takeWhile { it == 0.toByte() }.size
        var n = BigInteger(1, input)
        val sb = StringBuilder()
        val base = BigInteger.valueOf(58)
        while (n > BigInteger.ZERO) { val (q, r) = n.divideAndRemainder(base); sb.append(ALPHABET[r.toInt()]); n = q }
        repeat(zeros) { sb.append('1') }
        return sb.reverse().toString()
    }
}
