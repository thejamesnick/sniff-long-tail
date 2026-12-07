# Working on Sniff (developer guide)

Sniff is a native Android app: **Kotlin + Jetpack Compose + Material 3**, no backend. It talks directly to
Jupiter (token data, quotes, swaps), a Solana RPC (Helius), GeckoTerminal (charts) and the user's wallet
through Mobile Wallet Adapter. Read [README.md](README.md) for the code map, and `../docs/` for the product
(start with `01-product.md`, `04-screens.md`, `decisions.md`).

## 1. Set up (once)
- Android Studio (or JDK 17 + Android SDK), with `sdk.dir` in `android/local.properties`.
- Test phone: the **virtual Seeker** emulator (`emulator-5554`, see the separate virtual-seeker repo) or any Android 13+ device with a Solana wallet (Phantom, Solflare, Seed Vault).
- Test money: a **mainnet fork** on your computer (Surfpool, port 18899). See [README.md](README.md) and run `../tools/fork-test/setup-fork.sh` after every fork restart.
- Secrets go in `android/local.properties` (git-ignored). The template lines are in that file:

| Key | What | Needed for |
|---|---|---|
| `sniff.rpcUrl` | Mainnet RPC URL (Helius) | mainnet builds |
| `sniff.feeAccount` | Sniff's wrapped-SOL fee account | signed store builds (enforced) |
| `sniff.website` | Public site; legal pages at `/privacy`, `/terms` | store builds |
| `store.file`, `store.password`, `key.alias`, `key.password` | dApp Store signing key (`../tools/release/make-keystore.sh`) | signed store builds |
| `jupiter.apiKey` | Leave empty: a key's rate limit is shared by every phone | later, behind a server |

## 2. Everyday commands (from `android/`)
```bash
./gradlew :app:testDebugUnitTest          # unit tests, ~10 s, no phone needed. Run before every commit.
./gradlew :app:assembleRelease            # dev build: test fork + mainnet switch hidden, debug-signed
adb install -r app/build/outputs/apk/release/app-release.apk
adb reverse tcp:18899 tcp:18899           # let the emulator reach the fork
./gradlew :app:assembleStore              # dApp Store build: mainnet only, signed with the store key
./gradlew :app:assembleRelease -Psniff.shots=true   # store screenshots (no network pill, mainnet slippage)
```
Use the **release** build on the emulator; the debug build is very slow there.

## 3. Build types
| Build | Network | Signing | Use |
|---|---|---|---|
| `release` | Test fork (`localhost:18899`), cleartext allowed | debug key | everyday testing |
| `store` | Mainnet only, no cleartext | store key (refuses without the fee account) | the dApp Store |

## 4. Rules (please keep them)
- **Never** put real money on the virtual Seeker's public test seed. Real-money tests only on a real phone with a fresh wallet and a few dollars.
- **Never** commit `local.properties`, keystores (`*.jks`), `tools/fork-test/tester.json`, `feeowner.json` or APKs (`.gitignore` covers them).
- Money logic lives in `trade/` and has tests. Change it → add or update a test in `app/src/test`.
- `Swap.kt` only allows known programs (Jupiter, System, Token, Token-2022, ATA, Compute Budget). Don't widen that list casually: it's what stops a bad route from draining a wallet.
- Every trade is simulated before the wallet opens; keep that order (route → simulate → sign → send → confirm).
- Plain, honest copy: say exactly what's spent ("Nothing was spent"), never call a slow trade "failed" (see `docs/decisions.md` S15).
- New decision? Add it to `docs/decisions.md`. Built something? Add a line to `docs/log.md`.
- Each package imports the others with wildcards (`import app.sniff.data.*` …); keep new files in the matching folder and package.

## 5. Releasing an update
1. Bump `versionCode` (must go up every release) and `versionName` in `app/build.gradle.kts`.
2. `./gradlew :app:testDebugUnitTest :app:assembleStore`, then `apksigner verify --print-certs app/build/outputs/apk/store/app-store.apk`.
3. Smoke-test the store APK on a real phone (connect, small buy, sell).
4. publish.solanamobile.com → the app → Releases → New version → upload → What's new → Submit (review ~3–4 business days).
Always sign with the **same** key. A lost key means the app can never be updated.
