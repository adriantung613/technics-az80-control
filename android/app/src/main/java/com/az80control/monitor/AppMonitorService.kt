package com.az80control.monitor

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.az80control.Az80Application
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import com.az80control.ui.Az80NotificationManager
import com.az80control.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Lightweight foreground service active ONLY while the AZ80 earbuds are connected and
 * auto-switching is enabled. Polls [UsageStatsManager] instead of using AccessibilityService
 * so banking apps do not flag the app.
 */
class AppMonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val rateLimiter = SwitchRateLimiter(maxSwitches = 1)
    private var monitorJob: Job? = null
    private var pendingSwitchJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        startMonitoringLoop()
        return START_STICKY
    }

    private fun startAsForeground() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            SERVICE_CHANNEL_ID,
            "AZ80 Auto-Switch Monitor",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Active while Technics EAH-AZ80 is connected for app-based switching"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)

        val app = applicationContext as? Az80Application
        val connState = app?.bluetoothController?.connectionState?.value
        val currentMode = app?.bluetoothController?.currentMode?.value
        val activeCodec = app?.shizukuCodecController?.activeCodec?.value?.label
            ?: app?.bluetoothController?.activeCodec?.value
        val showModeNotification = kotlinx.coroutines.runBlocking {
            app?.preferences?.settings?.first()?.showNotification == true
        }

        val notification: Notification = if (showModeNotification && app != null && connState != null) {
            app.notificationManager.buildModeNotification(connState, currentMode, activeCodec)
        } else {
            val tapIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
                .setSmallIcon(Az80NotificationManager.createStatusIcon())
                .setContentTitle("Audio Control")
                .setContentText("Connected to Technics EAH-AZ80")
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
                .setContentIntent(tapIntent)
                .build()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                Az80NotificationManager.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(Az80NotificationManager.NOTIFICATION_ID, notification)
        }
    }

    private fun startMonitoringLoop() {
        if (monitorJob?.isActive == true) return
        Log.i(TAG, "UsageStats app monitor started")
        monitorJob = serviceScope.launch {
            var loggedFirstPoll = false
            while (isActive) {
                val app = applicationContext as? Az80Application ?: break
                val settings = app.preferences.settings.first()
                val isSwitching = app.bluetoothController.isSwitchingMode()
                if (!isSwitching &&
                    (!app.bluetoothController.isEarbudsBluetoothConnected() ||
                        (!settings.autoSwitchEnabled && !settings.autoCodecEnabled) ||
                        !hasUsageStatsPermission(this@AppMonitorService))
                ) {
                    Log.i(TAG, "Stopping AppMonitorService (disconnected or disabled)")
                    pendingSwitchJob?.cancel()
                    lastForegroundPackage = null
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }

                if (!isSwitching) {
                    val pkg = queryForegroundPackage()
                    if (!loggedFirstPoll) {
                        loggedFirstPoll = true
                        Log.d(TAG, "First poll pkg=$pkg")
                    }
                    if (pkg != null && !ModeSwitchPolicy.isTransientPackage(pkg) && pkg != lastForegroundPackage) {
                        Log.d(TAG, "Detected foreground app: $pkg (prev=$lastForegroundPackage)")
                        lastForegroundPackage = pkg
                        scheduleModeEvaluation(pkg)
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun queryForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val end = System.currentTimeMillis()
        val begin = end - 60_000L
        val events = usm.queryEvents(begin, end)
        var latestPkg: String? = null
        var latestTs = 0L
        if (events != null) {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isResumed = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    @Suppress("DEPRECATION")
                    (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                if (isResumed && event.timeStamp >= latestTs) {
                    val pkg = event.packageName
                    if (!pkg.isNullOrBlank() && !ModeSwitchPolicy.isTransientPackage(pkg)) {
                        latestPkg = pkg
                        latestTs = event.timeStamp
                    }
                }
            }
        }
        if (latestPkg != null) return latestPkg

        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 3_600_000L, end)
        return stats
            ?.filter { !it.packageName.isNullOrBlank() && !ModeSwitchPolicy.isTransientPackage(it.packageName) }
            ?.maxByOrNull { it.lastTimeUsed }
            ?.packageName
    }

    private fun computeTargetFor(
        pkg: String,
        lowLatencyPackages: Set<String>,
        stableAudioPackages: Set<String>,
        automaticPackages: Set<String>,
        autoSwitchEnabled: Boolean,
        defaultMode: LatencyMode
    ): LatencyMode = ModeSwitchPolicy.resolveTargetMode(
        foregroundPackage = pkg,
        lowLatencyPackages = lowLatencyPackages,
        stableAudioPackages = stableAudioPackages,
        automaticPackages = automaticPackages,
        autoSwitchEnabled = autoSwitchEnabled,
        defaultMode = defaultMode
    )

    private fun scheduleModeEvaluation(foregroundPackage: String) {
        val app = applicationContext as? Az80Application ?: return
        pendingSwitchJob?.cancel()
        pendingSwitchJob = serviceScope.launch {
            val settings = app.preferences.settings.first()
            if (!settings.autoSwitchEnabled && !settings.autoCodecEnabled) return@launch

            val defaultMode = settings.preferredDelayMode ?: LatencyMode.NORMAL
            val initialTarget = computeTargetFor(
                foregroundPackage,
                settings.lowLatencyPackages,
                settings.stableAudioPackages,
                settings.automaticPackages,
                settings.autoSwitchEnabled,
                defaultMode
            )
            val initialCodec = ModeSwitchPolicy.resolveTargetCodec(
                foregroundPackage = foregroundPackage,
                sbcPackages = settings.sbcPackages,
                aacPackages = settings.aacPackages,
                ldacPackages = settings.ldacPackages,
                autoCodecEnabled = settings.autoCodecEnabled,
                defaultCodec = settings.preferredCodec
            )
            val delayMs = ModeSwitchPolicy.resolveDelayMs(
                targetMode = initialTarget,
                enterDebounceMs = settings.debounceMs,
                exitBufferMs = settings.exitBufferMs,
                defaultMode = defaultMode,
                targetCodec = initialCodec,
                defaultCodec = settings.preferredCodec
            )
            delay(delayMs)

            // Re-verify live foreground app after enter/exit delay.
            var livePackage = queryForegroundPackage() ?: foregroundPackage
            lastForegroundPackage = livePackage
            var liveTarget = computeTargetFor(
                livePackage,
                settings.lowLatencyPackages,
                settings.stableAudioPackages,
                settings.automaticPackages,
                settings.autoSwitchEnabled,
                defaultMode
            )

            val waitMs = rateLimiter.computeWaitMs(
                nowMs = SystemClock.elapsedRealtime(),
                windowMs = settings.rateLimitWindowMs
            )
            if (waitMs > 0L) {
                Log.d(TAG, "Rate limit reached; deferring evaluation by ${waitMs}ms")
                delay(waitMs)

                val latestSettings = app.preferences.settings.first()
                if (!latestSettings.autoSwitchEnabled && !latestSettings.autoCodecEnabled) return@launch
                livePackage = queryForegroundPackage() ?: livePackage
                lastForegroundPackage = livePackage
                liveTarget = computeTargetFor(
                    livePackage,
                    latestSettings.lowLatencyPackages,
                    latestSettings.stableAudioPackages,
                    latestSettings.automaticPackages,
                    latestSettings.autoSwitchEnabled,
                    latestSettings.preferredDelayMode ?: LatencyMode.NORMAL
                )
            }

            val latest = app.preferences.settings.first()
            val forceReapply = livePackage in latest.forceReapplyPackages
            if (latest.autoSwitchEnabled && (forceReapply || app.bluetoothController.currentMode.value != liveTarget)) {
                Log.d(TAG, "Foreground=$livePackage -> switching to $liveTarget (force=$forceReapply)")
                val switched = app.bluetoothController.setModeSync(liveTarget, force = forceReapply)
                if (switched) {
                    rateLimiter.recordSwitch(
                        nowMs = SystemClock.elapsedRealtime(),
                        windowMs = latest.rateLimitWindowMs
                    )
                }
            } else {
                Log.d(TAG, "Keep delay mode as-is for $livePackage (autoSwitch=${latest.autoSwitchEnabled})")
            }

            if (latest.autoCodecEnabled) {
                val targetCodec = ModeSwitchPolicy.resolveTargetCodec(
                    foregroundPackage = livePackage,
                    sbcPackages = latest.sbcPackages,
                    aacPackages = latest.aacPackages,
                    ldacPackages = latest.ldacPackages,
                    autoCodecEnabled = true,
                    defaultCodec = latest.preferredCodec
                )
                if (targetCodec != null) {
                    val dev = app.bluetoothController.resolveTargetDevice(latest.deviceAddress)
                    app.shizukuCodecController.setCodec(dev, targetCodec)
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "AppMonitorService"
        private const val SERVICE_CHANNEL_ID = "az80_monitor_service"
        private const val POLL_INTERVAL_MS = 600L

        @Volatile
        private var lastForegroundPackage: String? = null

        fun hasUsageStatsPermission(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun startIfEligible(context: Context) {
            if (!hasUsageStatsPermission(context)) return
            val intent = Intent(context, AppMonitorService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AppMonitorService::class.java))
        }
    }
}
