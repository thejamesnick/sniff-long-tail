import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Optional Jupiter API key in android/local.properties (jupiter.apiKey=...). Without one: 0.5 req/s.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.sniff"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.sniff"
        minSdk = 33
        targetSdk = 36
        versionCode = 5
        versionName = "1.4.0"
        // Mainnet switch: off in test builds (virtual Seeker = public test seed). Turn on for the real release.
        buildConfigField("boolean", "SHOW_MAINNET", "false")
        // Sniff's fee token accounts (wrapped SOL). Fork: a throwaway test owner (tools/fork-test/feeowner.json).
        // Mainnet: NJ creates the real fee wallet before launch; empty = no fee charged.
        buildConfigField("String", "FEE_ACCOUNT_FORK", "\"9QyS3KnmryuyzxETaSQGmZxBqnB1T1J3N29zQzc5rcBe\"")
        buildConfigField("String", "FEE_ACCOUNT_MAINNET", "\"${localProps.getProperty("sniff.feeAccount", "")}\"")
        buildConfigField("String", "JUPITER_API_KEY", "\"${localProps.getProperty("jupiter.apiKey", "")}\"")
        // Store build = mainnet only, no test fork, no cleartext HTTP. Dev builds keep the fork.
        buildConfigField("boolean", "STORE", "false")
        // Bag Bot (docs/17-bag-bot.md): dev builds and the owner's personal build only, never the store.
        buildConfigField("boolean", "BOT", "true")
        // Sniff's data proxy (proxy/): holds the CoinGecko key so it never ships in the app. Empty = GeckoTerminal direct.
        buildConfigField("String", "DATA_PROXY", "\"${(project.findProperty("sniff.dataProxy") as String?) ?: localProps.getProperty("sniff.dataProxy", "")}\"")
        // Splash credit: CoinGecko logo when the data proxy (paid CoinGecko API) is set, else GeckoTerminal (free API).
        val proxySet = ((project.findProperty("sniff.dataProxy") as String?) ?: localProps.getProperty("sniff.dataProxy", "")).isNotBlank()
        resValue("drawable", "splash_brand", if (proxySet) "@drawable/splash_brand_cg" else "@drawable/splash_brand_gt")
        // Mainnet RPC, in this order: -Psniff.rpcUrl / local.properties sniff.rpcUrl (a paid URL: it carries its key, so
        // only for builds that stay on your own phone) → the data proxy's /rpc (key stays on the server; judge and public
        // builds: pass -Psniff.rpcUrl= to skip the local one) → the public Solana RPC (rate-limited).
        val rpcUrl = ((project.findProperty("sniff.rpcUrl") as String?) ?: localProps.getProperty("sniff.rpcUrl", "")).trim()
        val dataProxy = ((project.findProperty("sniff.dataProxy") as String?) ?: localProps.getProperty("sniff.dataProxy", "")).trim().trimEnd('/')
        val rpcMainnet = rpcUrl.ifBlank { if (dataProxy.isNotBlank()) "$dataProxy/rpc" else "https://api.mainnet-beta.solana.com" }
        buildConfigField("String", "RPC_MAINNET", "\"$rpcMainnet\"")
        // Public site + legal pages (the dApp Store checks each one is a live HTTPS page).
        val site = localProps.getProperty("sniff.website", "https://sniff.app")
        buildConfigField("String", "WEBSITE", "\"$site\"")
        buildConfigField("String", "PRIVACY_URL", "\"${localProps.getProperty("sniff.privacyUrl", "$site/privacy")}\"")
        buildConfigField("String", "TERMS_URL", "\"${localProps.getProperty("sniff.termsUrl", "$site/terms")}\"")
        // Clean store screenshots: ./gradlew assembleRelease -Psniff.shots=true hides the network pill.
        buildConfigField("boolean", "SHOTS", "${project.findProperty("sniff.shots") == "true"}")
        manifestPlaceholders["cleartext"] = "true"
        manifestPlaceholders["appLabel"] = "Sniff"
        // Side-by-side dev copy for testing without touching the installed app's data: -Psniff.lab=true → "Sniff Lab".
        if (project.findProperty("sniff.lab") == "true") { applicationIdSuffix = ".lab"; manifestPlaceholders["appLabel"] = "Sniff Lab" }
    }

    // dApp Store release key (never the debug key). Create it with tools/release/make-keystore.sh,
    // then add store.file / store.password / key.alias / key.password to local.properties.
    signingConfigs {
        create("store") {
            localProps.getProperty("store.file")?.let { storeFile = file(it) }
            storePassword = localProps.getProperty("store.password")
            keyAlias = localProps.getProperty("key.alias")
            keyPassword = localProps.getProperty("key.password")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")   // dev builds only (virtual Seeker + test fork)
        }
        // The build that goes to the Solana dApp Store: ./gradlew :app:assembleStore
        create("store") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            buildConfigField("boolean", "STORE", "true")
            buildConfigField("boolean", "BOT", "false")
            buildConfigField("boolean", "SHOW_MAINNET", "true")
            buildConfigField("boolean", "SHOTS", "false")
            manifestPlaceholders["cleartext"] = "false"
            // Never signed without the fee account, whatever task is used to build it.
            signingConfig = if (localProps.getProperty("store.file") != null && !localProps.getProperty("sniff.feeAccount").isNullOrBlank()) signingConfigs.getByName("store") else null
        }
    }

    // A signed store build must charge the fee it shows: refuse to sign one without Sniff's mainnet fee account.
    // Mainnet test for your own phone: debug-signed, installs beside the real Sniff. Charges the fee like the store build (NJ, 2026-12-05). ./gradlew :app:assemblePhoneTest
    buildTypes.create("phoneTest") {
        initWith(buildTypes.getByName("store"))
        matchingFallbacks += "release"
        applicationIdSuffix = ".test"
        manifestPlaceholders["appLabel"] = "Sniff Test"
        signingConfig = signingConfigs.getByName("debug")
    }

    // The owner's own phone: the store build plus the Bot, real key. Charges the 0.8% fee like production
    // (NJ, 2026-12-05: "fee on all builds"; the Bot itself stays free). Not for the dApp Store. ./gradlew :app:assemblePersonal
    buildTypes.create("personal") {
        initWith(buildTypes.getByName("store"))
        matchingFallbacks += "release"
        buildConfigField("boolean", "BOT", "true")
        signingConfig = if (localProps.getProperty("store.file") != null) signingConfigs.getByName("store") else null
    }

    // Every mainnet build charges the fee, so none may be built without the fee account.
    val buildingMainnet = gradle.startParameter.taskNames.any { t -> listOf("Store", "Personal", "PhoneTest").any { t.contains(it) } }
    if (buildingMainnet && localProps.getProperty("sniff.feeAccount").isNullOrBlank()) {
        throw GradleException("local.properties: set sniff.feeAccount (Sniff's mainnet wrapped-SOL fee account) before building a mainnet build. Every build charges the fee.")
    }

    // Unit tests run on the computer (no phone): ./gradlew :app:testDebugUnitTest
    testOptions { unitTests.isReturnDefaultValues = true }

    buildFeatures {
        resValues = true
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    // Real org.json in JVM tests (Android's is an empty stub there).
    testImplementation("org.json:json:20240303")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Background checks for sell reminders and token alerts (Sniff Watch v1)
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Token images
    implementation("io.coil-kt.coil3:coil-compose:3.1.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.1.0")
    // Mobile Wallet Adapter (connect + sign through Seed Vault)
    implementation("com.solanamobile:mobile-wallet-adapter-clientlib:2.2.0")
    // Bot wallet (personal/dev builds): Ed25519 signing + PBKDF2 for the 12 words
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    // QR code for the bot wallet address (encode only, pure Java)
    implementation("com.google.zxing:core:3.5.3")
    // WebSocket to the RPC: hear the second a followed wallet trades (already in the app through Coil).
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
