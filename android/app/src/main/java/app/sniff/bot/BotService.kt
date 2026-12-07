package app.sniff.bot

import app.sniff.MainActivity
import app.sniff.R
import app.sniff.ui.Fmt
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the bot running on the phone, no server (docs/17-bag-bot.md, "Phone only"):
 * a foreground service with an always-on notification, a CPU wake lock while it runs,
 * restart after reboot, and a 15-minute backup check in case Android kills it anyway.
 */
class BotService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Bot.init(this)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sniff:bot").apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Bot.running) { stopSelf(); return START_NOT_STICKY }
        // "specialUse" exists from Android 14; on Android 13 a plain foreground service (lint: InlinedApi).
        if (android.os.Build.VERSION.SDK_INT >= 34) ServiceCompat.startForeground(this, NOTE_ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTE_ID, note())
        // Followed wallets: hear their trades live (S28). Ends with the service.
        Follow.init(this); app.sniff.data.Traders.start(this); WalletWatch.start(this)
        if (!looping) {
            looping = true
            scope.launch {
                while (isActive && Bot.running) {
                    wake?.acquire(10 * 60_000L)   // renewed every pass, so it can't leak if we die
                    runCatching { Bot.tick(this@BotService) }.onFailure { android.util.Log.w("SniffBot", "tick failed", it) }
                    runCatching { getSystemService(android.app.NotificationManager::class.java).notify(NOTE_ID, note()) }
                    delay(10_000)
                }
                looping = false
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel(); looping = false
        runCatching { if (wake?.isHeld == true) wake?.release() }
        super.onDestroy()
    }

    private fun note(): android.app.Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(EXTRA_TAB, "bot")
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val bags = Bot.bags().count { it.open }
        val worth = Bot.worth(); val pnl = worth - Bot.deposited
        return NotificationCompat.Builder(this, Bot.CHANNEL_RUN)
            .setSmallIcon(R.drawable.ic_nose).setColor(0xFFFF873C.toInt())
            .setContentTitle(if (Bot.real) "Sniff bot is running" else "Sniff bot is running (paper)")
            .setContentText("$bags bags · worth ${Fmt.usd(worth)} (${if (pnl >= 0) "+" else "−"}${Fmt.usd(kotlin.math.abs(pnl))})")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
    }

    companion object {
        private const val NOTE_ID = 7001
        const val EXTRA_TAB = "sniff.tab"
        @Volatile private var looping = false

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, BotService::class.java)) }
                .onFailure { android.util.Log.w("SniffBot", "can't start now", it) }
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("sniff_bot_watchdog", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BotWatchdog>(15, TimeUnit.MINUTES).build())
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BotService::class.java))
            WorkManager.getInstance(context).cancelUniqueWork("sniff_bot_watchdog")
        }

        /** Is Sniff allowed to run with the screen off (battery optimisation off)? */
        fun unrestricted(context: Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
}

/** Restarts the bot after the phone reboots or the app is updated. */
class BotBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Bot.init(context)
        if (Bot.running) BotService.start(context)
    }
}

/** Backup: every ~15 minutes, start the service again if Android killed it. Also runs one pass itself. */
class BotWatchdog(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Bot.init(applicationContext)
        if (Bot.running && System.currentTimeMillis() - Bot.lastTick > 60_000) {
            BotService.start(applicationContext)
            runCatching { Bot.tick(applicationContext) }
        }
        return Result.success()
    }
}
