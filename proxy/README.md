# Sniff data proxy

A tiny Cloudflare Worker between the Sniff app and CoinGecko's onchain API, so the API key never ships
inside the APK.

- Only the Solana onchain paths Sniff uses get through (allowlist in `src/worker.js`).
- Short caching per path (15 s trades … 10 min token info) and a per-caller rate limit.
- No key set → answers from GeckoTerminal's free API (same paths, same data), handy for local tests.
- Solana RPC at `/rpc` (POST JSON-RPC + WebSocket for live wallet pings): your paid RPC URL stays a secret
  (`RPC_URL`), and only the methods the app uses get through. No `RPC_URL` → the public Solana RPC.

## Run the checks

    node test.mjs

## Deploy

    npx wrangler login
    npx wrangler secret put CG_API_KEY     # paste the key when asked; it is stored by Cloudflare only
    npx wrangler secret put RPC_URL        # optional: your paid Solana RPC URL (Helius etc.)
    npx wrangler deploy

Then put the Worker's address in `android/local.properties` as `sniff.dataProxy=https://sniff-data.<you>.workers.dev`.
