/**
 * Sniff data proxy (Cloudflare Worker).
 *
 * The app never holds the CoinGecko key: it calls this Worker, which adds the key (a Worker secret) and
 * forwards to CoinGecko's onchain API. Only the paths Sniff uses get through, answers are cached for a
 * short while, and each caller is rate-limited.
 *
 * Without a key set (local testing), it answers from GeckoTerminal's free API instead, which serves the
 * same data on the same paths (GeckoTerminal is CoinGecko's own DEX data).
 *
 * It also passes Solana RPC through at /rpc (POST JSON-RPC, and a WebSocket for live wallet pings), so the paid
 * RPC URL (which carries its own key) stays a Worker secret (RPC_URL) instead of sitting in the APK.
 * Only the methods Sniff uses get through. No RPC_URL set → the public Solana RPC.
 */

const PRO_HOST = "https://pro-api.coingecko.com/api/v3";
const FREE = "https://api.geckoterminal.com/api/v2";

const ADDR = "[1-9A-HJ-NP-Za-km-z]{32,44}";

/** Allowed paths (after the network prefix) and how long to cache each, in seconds. */
const ROUTES = [
  [new RegExp(`^/trending_pools$`), 60],
  [new RegExp(`^/new_pools$`), 60],
  [new RegExp(`^/pools/${ADDR}$`), 30],
  [new RegExp(`^/pools/${ADDR}/trades$`), 15],
  [new RegExp(`^/pools/${ADDR}/ohlcv/(minute|hour|day)$`), 30],
  [new RegExp(`^/tokens/${ADDR}$`), 30],
  [new RegExp(`^/tokens/${ADDR}/pools$`), 120],
  [new RegExp(`^/tokens/${ADDR}/info$`), 600],
  [new RegExp(`^/tokens/${ADDR}/top_holders$`), 120],
  [new RegExp(`^/tokens/${ADDR}/top_traders$`), 120],
  [new RegExp(`^/tokens/multi/${ADDR}(,${ADDR}){0,29}$`), 30],
];

const NET = "/onchain/networks/solana";
const LIMIT_PER_MIN = 90;
const hits = new Map(); // ip -> [windowStart, count]; per Worker instance, best effort

/** Wallet paths that sit outside the network prefix (Analyst plan): a wallet's profit and loss. */
const WALLET = new RegExp(`^/onchain/wallets/${ADDR}/pnl$`);

export function route(pathname) {
  if (WALLET.test(pathname)) return { rest: pathname, ttl: 120, full: true };
  if (!pathname.startsWith(NET + "/")) return null;
  const rest = pathname.slice(NET.length);
  for (const [re, ttl] of ROUTES) if (re.test(rest)) return { rest, ttl };
  return null;
}

export function upstreamUrl(rest, search, hasKey, full = false) {
  // Only plain query params get through (letters, digits, _ , . -).
  const q = new URLSearchParams();
  for (const [k, v] of new URLSearchParams(search)) {
    if (/^[a-z_]{1,40}$/.test(k) && /^[\w,.\-]{0,200}$/.test(v)) q.set(k, v);
  }
  const qs = q.toString() ? `?${q}` : "";
  if (full) return hasKey ? `${PRO_HOST}${rest}${qs}` : null; // no free fallback for wallet data
  return hasKey ? `${PRO_HOST}${NET}${rest}${qs}` : `${FREE}/networks/solana${rest}${qs}`;
}

function limited(ip, now) {
  const h = hits.get(ip);
  if (!h || now - h[0] > 60_000) { hits.set(ip, [now, 1]); return false; }
  h[1]++;
  if (hits.size > 5000) hits.clear();
  return h[1] > LIMIT_PER_MIN;
}

function json(status, body, extra = {}) {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", ...extra } });
}

/** JSON-RPC methods the app sends (data/Rpc.kt, data/Data.kt, trade/*). Anything else is refused. */
export const RPC_METHODS = new Set([
  "getAccountInfo", "getAsset", "getBalance", "getLatestBlockhash", "getSignatureStatuses",
  "getTokenAccountsByOwner", "getTransaction", "sendTransaction", "simulateTransaction",
]);
/** WebSocket methods (bot/WalletWatch.kt: hear a followed wallet trade). */
export const WS_METHODS = new Set(["logsSubscribe", "logsUnsubscribe"]);
const PUBLIC_RPC = "https://api.mainnet-beta.solana.com";
const RPC_LIMIT_PER_MIN = 300;   // confirming a trade polls a few times a second
const rpcHits = new Map();

/** True when every call in a JSON-RPC body (one call or a batch of up to 10) uses an allowed method. */
export function rpcAllowed(body, methods = RPC_METHODS) {
  const calls = Array.isArray(body) ? body : [body];
  return calls.length > 0 && calls.length <= 10 &&
    calls.every((c) => c && typeof c === "object" && c.jsonrpc === "2.0" && methods.has(c.method));
}

async function rpcPost(request, env, ip) {
  if (limitedRpc(ip, Date.now())) return json(429, { error: "slow down" }, { "retry-after": "10" });
  const text = await request.text();
  if (text.length > 64_000) return json(413, { error: "too big" });
  let body;
  try { body = JSON.parse(text); } catch { return json(400, { error: "bad json" }); }
  if (!rpcAllowed(body)) return json(403, { error: "method not allowed" });
  try {
    const up = await fetch(env.RPC_URL || PUBLIC_RPC, { method: "POST", headers: { "content-type": "application/json" }, body: text });
    return new Response(await up.text(), { status: up.status, headers: { "content-type": "application/json", "cache-control": "no-store" } });
  } catch {
    return json(502, { error: "rpc unreachable" });
  }
}

/** Relays the app's WebSocket to the RPC's, letting only subscribe/unsubscribe messages out. */
async function rpcSocket(env) {
  const up = await fetch(env.RPC_URL || PUBLIC_RPC, { headers: { upgrade: "websocket" } });
  const upstream = up.webSocket;
  if (!upstream) return json(502, { error: "rpc websocket refused" });
  const [client, server] = Object.values(new WebSocketPair());
  upstream.accept();
  server.accept();
  server.addEventListener("message", (e) => {
    let m;
    try { m = JSON.parse(e.data); } catch { return; }
    if (rpcAllowed(m, WS_METHODS)) upstream.send(e.data);
    else server.send(JSON.stringify({ jsonrpc: "2.0", id: m?.id ?? null, error: { code: -32601, message: "method not allowed" } }));
  });
  upstream.addEventListener("message", (e) => server.send(e.data));
  const closeBoth = () => { try { server.close(); } catch {} try { upstream.close(); } catch {} };
  server.addEventListener("close", closeBoth);
  upstream.addEventListener("close", closeBoth);
  server.addEventListener("error", closeBoth);
  upstream.addEventListener("error", closeBoth);
  return new Response(null, { status: 101, webSocket: client });
}

function limitedRpc(ip, now) {
  const h = rpcHits.get(ip);
  if (!h || now - h[0] > 60_000) { rpcHits.set(ip, [now, 1]); return false; }
  h[1]++;
  if (rpcHits.size > 5000) rpcHits.clear();
  return h[1] > RPC_LIMIT_PER_MIN;
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    if (url.pathname === "/rpc") {
      if (request.headers.get("upgrade")?.toLowerCase() === "websocket") return rpcSocket(env);
      if (request.method === "POST") return rpcPost(request, env, request.headers.get("cf-connecting-ip") || "local");
      return json(405, { error: "POST or WebSocket only" });
    }
    if (request.method !== "GET") return json(405, { error: "GET only" });
    if (url.pathname === "/" || url.pathname === "/health") return json(200, { ok: true, source: env.CG_API_KEY ? "coingecko" : "geckoterminal" });

    const r = route(url.pathname);
    if (!r) return json(404, { error: "not allowed" });

    const ip = request.headers.get("cf-connecting-ip") || "local";
    if (limited(ip, Date.now())) return json(429, { error: "slow down" }, { "retry-after": "20" });

    const hasKey = Boolean(env.CG_API_KEY);
    const target = upstreamUrl(r.rest, url.search, hasKey, r.full);
    if (!target) return json(503, { error: "needs the CoinGecko key" });
    const cache = typeof caches !== "undefined" ? caches.default : null;
    const cacheKey = new Request(target);
    if (cache) {
      const hit = await cache.match(cacheKey);
      if (hit) return hit;
    }

    const headers = { accept: "application/json" };
    if (hasKey) headers["x-cg-pro-api-key"] = env.CG_API_KEY;
    let up;
    try {
      up = await fetch(target, { headers });
    } catch {
      return json(502, { error: "upstream unreachable" });
    }
    const body = await up.text();
    const res = new Response(body, {
      status: up.status,
      headers: {
        "content-type": "application/json",
        "cache-control": up.ok ? `public, max-age=${r.ttl}` : "no-store",
        "x-sniff-source": hasKey ? "coingecko" : "geckoterminal",
      },
    });
    if (cache && up.ok) ctx?.waitUntil?.(cache.put(cacheKey, res.clone()));
    return res;
  },
};
