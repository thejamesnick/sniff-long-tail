package app.sniff.bot

import android.content.Context
import app.sniff.BuildConfig
import app.sniff.data.Network
import app.sniff.data.Rpc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Hears followed wallets trade (S28). One WebSocket to the mainnet RPC, a `logsSubscribe` per wallet: the node
 * pings us with the signature about a second after it lands, we read the transaction ([Follow.parse]) and hand
 * the move to [Bot.onMove]. Always mainnet (that's where the wallets trade), even when the bot itself trades
 * on the test fork. Reconnects by itself; restarts when the follow list changes. Lives as long as the app's
 * process: while Sniff is open, and in the background while the bot's service keeps the process going.
 */
object WalletWatch {
    private val client by lazy { OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }
    private var job: Job? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile var connected = false; private set

    private fun wsUrl(): String? = BuildConfig.RPC_MAINNET.takeIf { it.startsWith("http") }?.replaceFirst("http", "ws")

    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** Start once per process (safe to call again). Idles while nothing is followed. */
    fun start(context: Context) {
        val context = context.applicationContext
        if (job?.isActive == true) return
        job = scope.launch {
            var backoff = 2_000L
            while (isActive) {
                val wallets = Follow.list().map { it.wallet }.filter { it !in Follow.busy() }
                val url = wsUrl()
                if (wallets.isEmpty() || url == null) { delay(5_000); continue }
                val rev = Follow.rev
                val sigs = Channel<Pair<String, String>>(Channel.UNLIMITED)   // (wallet, signature)
                val closed = Channel<Unit>(1)
                val reqWallet = HashMap<Int, String>(); val subWallet = HashMap<Long, String>()
                val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        connected = true; backoff = 2_000L
                        // Logs never include the RPC address (it carries the key).
                        android.util.Log.i("SniffWatch", "open, watching ${wallets.size}")
                        wallets.forEachIndexed { i, w ->
                            reqWallet[i + 1] = w
                            webSocket.send(JSONObject().put("jsonrpc", "2.0").put("id", i + 1).put("method", "logsSubscribe")
                                .put("params", JSONArray().put(JSONObject().put("mentions", JSONArray().put(w))).put(JSONObject().put("commitment", "confirmed"))).toString())
                        }
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
                        if (o.has("id") && o.has("result")) { reqWallet[o.optInt("id")]?.let { subWallet[o.optLong("result")] = it; android.util.Log.i("SniffWatch", "subscribed ${it.take(4)}") }; return }
                        if (o.has("error")) { android.util.Log.w("SniffWatch", "rpc said: ${o.optJSONObject("error")?.optString("message")}"); return }
                        if (o.optString("method") != "logsNotification") return
                        val p = o.optJSONObject("params") ?: return
                        val w = subWallet[p.optLong("subscription")] ?: return
                        val v = p.optJSONObject("result")?.optJSONObject("value") ?: return
                        if (!v.isNull("err")) return
                        if (tooBusy(w)) return
                        sigs.trySend(w to v.optString("signature"))
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { connected = false; closed.trySend(Unit) }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        connected = false; android.util.Log.w("SniffWatch", "socket failed: ${t.javaClass.simpleName}"); closed.trySend(Unit)
                    }
                })
                socket = ws
                // Read until the socket drops or the follow list changes.
                val reader = launch {
                    for ((w, sig) in sigs) launch { handle(context, w, sig) }
                }
                while (isActive && closed.tryReceive().isFailure && Follow.rev == rev) delay(1_000)
                reader.cancel(); ws.cancel(); connected = false
                if (Follow.rev != rev) { backoff = 2_000L; continue }
                delay(backoff); backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    fun stop() { job?.cancel(); job = null; socket?.cancel(); connected = false }

    private val seen = LinkedHashSet<String>()
    /** At most 2 transaction reads at once, so a busy minute can't flood the RPC. */
    private val gate = kotlinx.coroutines.sync.Semaphore(2)
    private val recent = HashMap<String, ArrayDeque<Long>>()

    /**
     * A person doesn't trade 12+ times a minute. A wallet that does is a bot: pause it (no alerts, no copies),
     * keep it off Top traders, and drop its subscription.
     */
    private fun tooBusy(w: String): Boolean = synchronized(recent) {
        val now = System.currentTimeMillis()
        val q = recent.getOrPut(w) { ArrayDeque() }
        q.addLast(now); while (q.isNotEmpty() && now - q.first() > 60_000) q.removeFirst()
        if (q.size <= 12) return false
        android.util.Log.i("SniffWatch", "pausing ${w.take(4)}: trades non-stop")
        recent.remove(w); Follow.markBusy(w); app.sniff.data.Traders.markBot(w)
        true
    }

    private val relays = HashMap<String, Int>()

    /** 4 relays in a row: it signs swaps for other people (a service or bot). Pause it, keep it off Top traders. */
    private fun relayed(w: String, relay: Boolean) = synchronized(relays) {
        if (!relay) { relays.remove(w); return@synchronized }
        val n = (relays[w] ?: 0) + 1; relays[w] = n
        if (n >= 4) {
            android.util.Log.i("SniffWatch", "pausing ${w.take(4)}: trades for other people")
            relays.remove(w); Follow.markBusy(w); app.sniff.data.Traders.markBot(w)
        }
    }

    private suspend fun handle(context: Context, wallet: String, sig: String) {
        synchronized(seen) { if (!seen.add(sig)) return; if (seen.size > 500) seen.remove(seen.first()) }
        if (wallet in Follow.busy()) return
        val rpc = Rpc(Network.MAINNET)
        // The notification can beat the node's own index by a moment: try a few times.
        var tx: JSONObject? = null
        gate.withPermit {
            for (i in 0 until 4) {
                var busy = false
                tx = runCatching { rpc.transaction(sig) }.onFailure {
                    busy = it.message?.contains("429") == true
                    if (!busy) android.util.Log.w("SniffWatch", "getTransaction: ${it.message?.take(400)}")
                }.getOrNull()
                if (tx != null) break
                delay(if (busy) 2_000L else 700L * (i + 1))
            }
        }
        if (tx == null) { android.util.Log.w("SniffWatch", "couldn't read tx ${sig.take(6)}"); return }
        val move = Follow.parse(tx!!, wallet, sig, Bot.solPrice())
        relayed(wallet, move == null && Follow.isRelay(tx!!, wallet))
        if (move == null) { android.util.Log.i("SniffWatch", "not a trade ${sig.take(6)}"); return }
        android.util.Log.i("SniffWatch", (if (move.buy) "buy " else "sell ") + move.mint.take(4) + " usd " + Math.round(move.quoteUsd))
        runCatching { Bot.onMove(context, move) }.onFailure { android.util.Log.w("SniffWatch", "move failed", it) }
    }
}
