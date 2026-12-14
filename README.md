# Sniff

**Sniff out the rug from the gem.** A meme coin app for the Solana Seeker (and any Android phone) that checks every
token with CoinGecko data, pings you the second a top trader buys, and lets you act right from the notification,
signed in your own wallet.

Built for **Long Tail** (CoinGecko × Superteam), track: **Seeker Mobile Apps with Coingecko Data**.

| Splash | Safety check | Top traders |
|---|---|---|
| ![Splash](screenshots/1-splash.png) | ![Safety check](screenshots/2-safety-check.png) | ![Top traders](screenshots/3-top-traders.png) |

- **Download the APK:** [Sniff-1.4.1.apk](https://github.com/thejamesnick/sniff-long-tail/releases/download/v1.4.1/Sniff-1.4.1.apk) ([all releases](../../releases))
- **Demo video (3 min):** _link coming_

## Why I built it

I used to trade meme coins, and I was pretty good at it. Back then everything happened in Telegram: someone drops
a contract address, you copy it, paste it into a bot, and hope you're not too late. Later the tools got better and
you could watch what good traders were buying, but it still meant sitting on DexScreener all day, refreshing for
new launches and copying CAs between apps.

I built Sniff so I don't have to do that anymore. New tokens show up the moment they're minted, right on my phone,
wherever I am. Every token is checked before I buy, so I can sniff out the rug from the gem. And when a trader I
follow buys, my phone tells me and I can buy straight from the notification.

On a Seeker, you connect to Seed Vault and trade straight from your own wallet. On any other Android phone, you
connect whatever wallet app you already have.

## What it does

1. **Checked before you buy.** Every token page has a safety card in plain words (Looks OK / Careful / Danger):
   can you sell it, can the creator mint more, can anyone freeze it, is it a honeypot, how much the top 10 wallets
   and the creator hold, how many holders, liquidity and age. A Danger token asks you to confirm before you can buy.
2. **Top traders, ranked by real profit.** Sniff ranks the wallets making the most on today's hot meme tokens
   (CoinGecko top traders), shows each one's all-time Solana profit (CoinGecko wallet PnL), and drops bots.
3. **In your pocket.** Follow a trader and your phone buzzes the second they buy or sell. The notification has a
   Buy button at your own default amount: one tap opens the Buy sheet, ready to swipe.
4. **You stay in control.** Every trade you make is signed in your wallet through Mobile Wallet Adapter (Seed Vault on
   a Seeker). Sniff never holds that wallet's keys. The buy sheet shows exactly what you pay: amount, price impact, slippage,
   Sniff's fee, network fee, and the least you'll get.
5. **The Bot (optional).** A separate small wallet that can copy a followed trader's buys and sell on your rules. It
   signs its own trades, so its key is kept on your phone, encrypted with Android Keystore. Only fund it with what you
   can afford to lose.

## How CoinGecko API is used

All CoinGecko calls go through a small proxy we control ([`proxy/`](proxy/), a Cloudflare Worker), so **no API key
ships in the APK** and none is in this repo. The proxy only lets through the Solana onchain paths Sniff uses,
caches them briefly and rate-limits each caller.

| What you see | CoinGecko endpoint (Solana onchain) | Code |
|---|---|---|
| Price charts (15m to 7d) | `/onchain/networks/solana/pools/{pool}/ohlcv/{minute,hour,day}` | `data/Data.kt` |
| Finding a token's main pool for the chart | `/onchain/networks/solana/tokens/{mint}/pools` | `data/Data.kt` |
| Safety card: mint/freeze authority, honeypot, holders, top-10 share, creator's share | `/onchain/networks/solana/tokens/{mint}/info` | `data/Data.kt` (`Gecko.security`), `data/Safety.kt` |
| Hot tokens to rank traders on | `/onchain/networks/solana/trending_pools` | `data/Traders.kt` |
| Top traders' profit per token | `/onchain/networks/solana/tokens/{mint}/top_traders` | `data/Traders.kt` |
| A trader's all-time profit, bot detection | `/onchain/wallets/{wallet}/pnl?networks=solana` | `data/Traders.kt` |
| Live trades on hot pools | `/onchain/networks/solana/pools/{pool}/trades` | `data/Traders.kt` |

The Trending lists, token prices and swap quotes come from Jupiter; everything above comes from CoinGecko.

CoinGecko is credited wherever its data shows: the splash ("Data powered by CoinGecko"), under the chart, on Top
traders and on each trader's page, with their official logo linking to CoinGecko (`ui/DataCredit.kt`).

## How Solana Mobile is used

- **Sign in on connect.** Connecting asks the wallet to sign a free "Sign in to Sniff" message (Sign In With Solana
  style: domain, address, nonce, time). No transaction and no SOL, so anyone can try signing with an empty wallet.
  Sniff checks the Ed25519 signature against the address; declining leaves you disconnected. Code: `data/Wallet.kt`
  (`connect`, `signIn`), `data/WalletRules.kt`.
- **Mobile Wallet Adapter** for connect and sign. On a Seeker that's Seed Vault; on other phones, any MWA wallet
  (Phantom, Solflare, the Fake Wallet for testing). Code: `data/Wallet.kt`.
- **Swaps** through Jupiter, built into a v0 transaction in the app (program allow-list, compute limit, fee cap),
  simulated, then signed in the wallet and sent. Code: `trade/Swap.kt`, `trade/Trade.kt`.
- **Onchain reads** over Solana RPC: balances, token accounts, mint/freeze authority, and a WebSocket that hears a
  followed wallet's trade the moment it lands. RPC also goes through the proxy (`/rpc`), so a paid RPC key never
  ships in the APK either. Code: `data/Rpc.kt`, `bot/WalletWatch.kt`.
- **Phone-only:** push notifications with a Buy button, Android's splash screen, haptics, and the swipe to confirm.

## Built during Long Tail (from 1 Dec 2026)

All of Sniff was built from 1 Dec 2026. The CoinGecko work for this hackathon (7 Dec onwards):

- The CoinGecko proxy (`proxy/`): key kept server-side, allowlist, caching, rate limit.
- Charts and live data moved to the CoinGecko API.
- Safety card facts from CoinGecko token info: honeypot, creator's share, holder count, mint/freeze when other
  sources don't know.
- Top traders ranked by CoinGecko's real profit numbers, all-time wallet PnL, and bot detection from it.
- Buy button on follow and alert notifications, at your own default amount.
- CoinGecko branding: splash credit and logo credits.

The full list is in [CHANGELOG.md](CHANGELOG.md).

## Setup

You need Android Studio (or the Android SDK + JDK 21), Node 20+ for the proxy, and an Android 13+ phone or emulator
with an MWA wallet (the [Fake Wallet](https://docs.solanamobile.com) works for testing).

Every setting is listed in [`.env.example`](.env.example) (no real keys). The proxy's secrets go in
`proxy/.dev.vars`, the app's settings in `android/local.properties`; both are git-ignored.

**1. The proxy (holds your CoinGecko key):**

```bash
cd proxy
cp .dev.vars.example .dev.vars        # your CoinGecko key (and optional paid RPC URL) go in .dev.vars (git-ignored)
node test.mjs                          # checks every route
node dev.mjs                           # runs it locally on :8787
```

Deploy it to Cloudflare:

```bash
npx wrangler login
npx wrangler secret put CG_API_KEY     # paste your key when asked
npx wrangler secret put RPC_URL        # optional: your paid Solana RPC URL
npx wrangler deploy
```

**2. The app:**

```bash
cd android
cp local.properties.example local.properties    # set sniff.dataProxy to your Worker's address
./gradlew :app:assembleRelease -Psniff.lab=true
adb install -r app/build/outputs/apk/release/app-release.apk
```

To use a proxy running on your computer from the Android emulator, add `-Psniff.dataProxy=http://10.0.2.2:8787`.
Unit tests: `./gradlew :app:testDebugUnitTest`.

## Code map (`android/app/src/main/java/app/sniff`)

| Folder | What |
|---|---|
| `data/` | CoinGecko (via the proxy), Jupiter, RPC, wallet (MWA), safety rules, Top traders |
| `trade/` | Swaps, the trade engine, slippage, P&L |
| `watch/` | Alerts and notifications (with the Buy button) |
| `bot/` | Follow pings, the WebSocket wallet watcher, the optional Bot |
| `ui/` | Screens, sheets, theme, the CoinGecko credit |

## Honest notes

- Checks lower the risk; they can't remove it. Meme coins are risky and most go to zero.
- Copying a trader is your call: some "smart" wallets buy early and sell into the people copying them.
- Sniff charges a 0.8% fee on trades, shown on every buy and sell before you swipe.

Data by [CoinGecko](https://www.coingecko.com/en/api?utm_source=sniff&utm_medium=referral).
