# Changelog

What changed in each Sniff build, newest first. Version numbers match `versionName` / `versionCode` in
`android/app/build.gradle.kts`. Bump both for every build that goes on a phone, or the phone won't update.

## 1.4.1 (versionCode 6) · 2026-12-14

- The Bot is now in every build, the store build too: Bot tab, its own wallet, copy buys, "Bot +$1" and the background service.
- "Delete Sniff's data" says the Bot and its wallet are kept, and no longer stops a running Bot's backup check.
- Welcome and buy/sell text now say that only the optional Bot trades by itself, from its own wallet.

## 1.4.0 (versionCode 5) · 2026-12-07 · Long Tail hackathon

- Connecting a wallet now asks it to sign a free "Sign in to Sniff" message (no transaction, no SOL), so you see signing work right away. Declining it leaves Sniff disconnected.
- Live data now comes through Sniff's own CoinGecko proxy (key stays on the server, never in the app).
- Safety card adds CoinGecko facts: honeypot, creator's share, holder count, mint/freeze when Jupiter doesn't know.
- Top traders ranks wallets by CoinGecko's real profit, shows all-time results, and spots more bots.
- CoinGecko credit with their logo: on the launch screen and wherever their data shows (tap to visit).
- A "Buy" button on follow pings and Watch alerts, at your own default amount: one tap opens the Buy sheet ready to swipe.

## 1.3.0 (versionCode 4) · 2026-12-06

**New: Top traders and Follow**
- Top traders (Watch tab): Sniff finds the wallets making the most on meme coins itself, from live trades on the hottest tokens (free, no paid data). 1D / 7D, profit, win rate, tokens, average hold; tap one for what it holds and its latest trades.
- Follow a wallet: a ping (notification, and a Sniff Bot chat message with Buy buttons) the moment it buys or sells. Live while Sniff is open or the bot runs.
- Wallets that trade non-stop or only sign swaps for other people are paused as bots and kept off Top traders.
- Copy buys (bot builds): the bot buys your amount when a followed wallet buys, if it passes the safety checks, and sells when they sell.
- Pings name brand-new tokens (from Helius) instead of showing a short address.

## 1.2.0 (versionCode 3) · 2026-12-05

**New: the bot trades real money (personal and dev builds only)**
- Faster bot: when it finds several tokens at once it buys them all together instead of one after another, and it looks for new tokens every 30 s (was 60 s).
- Small buys stay cheap: the priority fee is capped at 2% of a buy (3% of a sell, never under ~$0.003), so a $0.50 buy pays about 1 cent in priority fee instead of up to ~14 cents.
- Portfolio shows a "Bot wallet" section with the tokens the bot holds (value and profit/loss), and Activity lists the bot's buys and sells next to yours.
- The bot gets its own wallet, like a Telegram trading bot. Make a new one (save 12 words) or import one you already have (12/24 words or a private key). Locked on the phone; showing the
  words again asks for your phone's lock.
- Add money from your connected wallet (one approval) or send SOL to the bot's address from anywhere.
- The bot buys and sells by itself with no pop-ups: auto-buys, chat Buy buttons, "Bot +$1", targets, stops,
  "Sell all". No spending cap; it keeps 0.01 SOL for fees. Same 0.8% Sniff fee as trades by hand.
- Closes token accounts after a full sell, so the rent comes back.
- Withdraw: send to your connected wallet in one tap or paste any Solana address, type an amount or tap Max.
  Your fingerprint or phone lock confirms it (no pop-up). Keeps 0.01 SOL while bags are open.
- Clean step-by-step setup: Meet Sniff Bot, save your words, add money, set your rules. Saving the words is one
  screen: tap to reveal, "Copy all 12 words" (marked private, wiped from the clipboard after 1 minute), tick
  "I saved them". No word quiz. Import is short: paste words or a private key.
- Bot tab header with three icons: chat, wallet, settings. The wallet opens as a pop-up (balance, address,
  Add / Withdraw); Add money and Withdraw open inside it with a ← back.
- Add money shows a QR code and the address to copy, plus "From my connected wallet" (amount, then approve).
- Big amount input, Phantom-style: large centred number, shrinks when long, keyboard ready.
- The recovery phrase lives only in Bot settings and asks for your fingerprint or phone lock first.
- "More settings" opens as a pop-up.
- Paper money is gone from setup (a paper run already going keeps working until you start over).

**Fixes**
- Balances right after a trade are read at "confirmed", so the numbers are never a step behind.

## 1.1.0 (versionCode 2) · 2026-12-05

**New: the Bot (free, personal and dev builds only, not in the store app)**
- Bag Bot in paper mode: give it a budget (say $20) and an amount per token (say $1). It buys new tokens
  that pass your checks and sells them in steps (for example 50% at 2x, 25% at 10x, 25% at 50x).
- Cuts losers: stop-loss, trailing stop, "give up after" hours, and an instant sell on a rug alarm.
- Degen mode for fast movers, and the option to buy on the pump.fun launch curve.
- Keeps running in the background (foreground service, restarts after a reboot, 15-minute backup check).
- **Sniff Bot chat**, like a Telegram bot: paste a token address or link to get a card with Buy buttons.
  Type "/" to see the commands (/positions, /pnl, /rules, /pause, /resume, /help).
- Bags & history pop-up (Open, Closed, History) so the Bot tab stays clean.
- "How the bot works" guide: 5 steps plus what the words mean (MC, 2x, stop-loss, moonbag…).
- Simpler rules page: the basics up top, the rest under "More settings". Sell plans: Lottery tickets,
  Quick flips, 6x and 10x, Moon or bust, or Custom.
- "Bot +$1" button on token pages.

**Fee**
- The 0.8% Sniff fee is now on in every mainnet build (store, personal, phone test), like production.
  No mainnet build can be made without Sniff's fee account. The Bot itself costs nothing.
- Fee wallet `6dfV…dQ7` is wired in. The app checks that its SOL fee account exists on chain before charging
  (Jupiter can't pay into a missing account). Until then trades run with no fee and the screens say so;
  once it exists the fee turns on by itself, no new build needed.

**Fixes and polish**
- Prices with lots of zeros show properly ($0.0₄482 instead of a wrong $0.0482).
- Market caps no longer lose zeros ($300K was showing as $3K).
- Pop-up titles are centered everywhere: Activity, Settings, Get your SOL back, Share your P&L,
  Bags & history, Bot rules.

## 1.0.0 (versionCode 1) · 2026-12-01 to 2026-12-02

- Trending: Rising fast, Passed the sniff test, ranked list, hide Danger tokens, search or paste an address.
- Token page: touch chart, stats, Sniff Facts (safety checks).
- Buy and sell through Jupiter, signed in your own wallet (Seed Vault, Phantom, Solflare). Buy in dollars
  ($1 $2 $5 $10) or SOL, honest breakdown, auto slippage with safety floors, a dry run before the wallet.
- Portfolio: live values, P&L, Activity, small balances, Get your SOL back (close empty token accounts).
- Watch: sell reminders and alerts, on the phone.
- "Since you sniffed": how a token moved since you first looked at it.
- P&L share card (meme-tier design) with Save.
- One-screen welcome, result screens, account switching, Terms and Privacy in the app.
- Launch prep for the Solana dApp Store (store build, signing key, listing drafts).
