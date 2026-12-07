// Local check of the Worker with Node (no key: answers from GeckoTerminal). Run: node test.mjs
import worker, { route, upstreamUrl, rpcAllowed, WS_METHODS } from "./src/worker.js";
const ok = (c, m) => { if (!c) { console.error("FAIL", m); process.exitCode = 1 } else console.log("ok  ", m) };
const SOL = "So11111111111111111111111111111111111111112";
ok(route("/onchain/networks/solana/trending_pools"), "trending allowed");
ok(route(`/onchain/networks/solana/tokens/${SOL}/pools`), "token pools allowed");
ok(!route("/onchain/networks/eth/trending_pools"), "other networks blocked");
ok(!route("/api/v3/coins/list"), "non-onchain blocked");
ok(!route(`/onchain/networks/solana/tokens/${SOL}/../../x`), "path tricks blocked");
ok(upstreamUrl("/trending_pools", "?page=2&x=<script>", true) === "https://pro-api.coingecko.com/api/v3/onchain/networks/solana/trending_pools?page=2", "pro url, bad params dropped");
ok(upstreamUrl("/trending_pools", "?page=2", false) === "https://api.geckoterminal.com/api/v2/networks/solana/trending_pools?page=2", "free fallback url");
// Optional: a real key in .dev.vars (git-ignored) tests the CoinGecko path too. The key is never printed.
import { existsSync, readFileSync } from "node:fs";
const KEY = existsSync(".dev.vars") ? (readFileSync(".dev.vars", "utf8").match(/^CG_API_KEY=(.+)$/m) || [])[1]?.trim() : undefined;
const RPC_URL = existsSync(".dev.vars") ? (readFileSync(".dev.vars", "utf8").match(/^RPC_URL=(.+)$/m) || [])[1]?.trim() : undefined;
const env = { ...(KEY ? { CG_API_KEY: KEY } : {}), ...(RPC_URL ? { RPC_URL } : {}) };
const get = p => worker.fetch(new Request("http://x" + p), env, null);
let r = await get("/health"); ok((await r.json()).source === (KEY ? "coingecko" : "geckoterminal"), `health says source (${KEY ? "coingecko, key found" : "geckoterminal, no key"})`);
r = await get(`/onchain/networks/solana/tokens/${SOL}/pools?page=1`);
const j = await r.json(); ok(r.status === 200 && j.data?.length > 0, `live token pools (${j.data?.length} pools)`);
r = await get("/onchain/networks/solana/trending_pools?page=1"); ok(r.status === 200, `live trending (via ${r.headers.get("x-sniff-source")})`);
if (KEY) {
  r = await get(`/onchain/networks/solana/tokens/${SOL}/info`); ok(r.status === 200, `CoinGecko token info (${r.status})`);
  r = await get(`/onchain/networks/solana/tokens/${SOL}/top_holders`); ok(r.status === 200, `CoinGecko top holders (${r.status})`);
}
r = await worker.fetch(new Request("http://x/health", { method: "POST" }), {}, null); ok(r.status === 405, "POST refused");

// RPC pass-through (the paid RPC URL stays a secret; only the app's methods get through).
const rpcCall = (method, params = []) => ({ jsonrpc: "2.0", id: 1, method, params });
ok(rpcAllowed(rpcCall("getBalance")), "rpc: getBalance allowed");
ok(!rpcAllowed(rpcCall("getProgramAccounts")), "rpc: heavy methods blocked");
ok(!rpcAllowed([rpcCall("getBalance"), rpcCall("requestAirdrop")]), "rpc: a bad call inside a batch blocks it");
ok(rpcAllowed(rpcCall("logsSubscribe"), WS_METHODS) && !rpcAllowed(rpcCall("logsSubscribe")), "rpc: subscribe only on the WebSocket");
const post = (b) => worker.fetch(new Request("http://x/rpc", { method: "POST", body: JSON.stringify(b) }), env, null);
r = await post(rpcCall("getProgramAccounts", [SOL])); ok(r.status === 403, "rpc: blocked method answers 403");
r = await post(rpcCall("getBalance", [SOL])); const b = await r.json();
ok(r.status === 200 && typeof b.result?.value === "number", `rpc: live getBalance (${RPC_URL ? "private RPC, URL never printed" : "public RPC"})`);
r = await worker.fetch(new Request("http://x/rpc"), env, null); ok(r.status === 405, "rpc: plain GET refused");
