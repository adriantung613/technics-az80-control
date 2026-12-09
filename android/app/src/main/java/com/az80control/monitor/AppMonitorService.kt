package com.az80control.monitor

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.az80control.Az80Application
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Lightweight AccessibilityService listening for foreground window changes.
 * Inspects active application windows, applies enter/exit delays, and enforces
 * the sliding-window rate limit (at most 2 switches per window).
 */
class AppMonitorService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val rateLimiter = SwitchRateLimiter(maxSwitches = 1)
    private var pendingSwitchJob: Job? = null
    private var lastForegroundPackage: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "AppMonitorService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val app = applicationContext as? Az80Application ?: return
        if (!app.bluetoothController.isEarbudsBluetoothConnected()) {
            pendingSwitchJob?.cancel()
            return
        }
        if (app.bluetoothController.isSwitchingMode()) return
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = resolveActiveAppPackage(event) ?: return
        if (ModeSwitchPolicy.isTransientPackage(pkg)) return
        if (pkg == lastForegroundPackage) return

        lastForegroundPackage = pkg
        scheduleModeEvaluation(pkg)
    }

    private fun resolveActiveAppPackage(event: AccessibilityEvent?): String? {
        val activeWindowPkg = currentApplicationWindowPackage()
        if (activeWindowPkg != null && !ModeSwitchPolicy.isTransientPackage(activeWindowPkg)) {
            return activeWindowPkg
        }
        val rootPkg = rootInActiveWindow?.packageName?.toString()
        if (rootPkg != null && !ModeSwitchPolicy.isTransientPackage(rootPkg)) {
            return rootPkg
        }
        if (event != null && event.isFullScreen) {
            return event.packageName?.toString()
        }
        return null
    }

    private fun currentApplicationWindowPackage(): String? {
        val appWindows = runCatching { windows }.getOrNull() ?: return null
        val focused = appWindows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && (it.isFocused || it.isActive) }
            .maxByOrNull { it.layer }
        return focused?.root?.packageName?.toString()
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
            var livePackage = resolveActiveAppPackage(null) ?: foregroundPackage
            lastForegroundPackage = livePackage
            var liveTarget = computeTargetFor(
                livePackage,
                settings.lowLatencyPackages,
                settings.stableAudioPackages,
                settings.automaticPackages,
                settings.autoSwitchEnabled,
                defaultMode
            )

            // If rate-limited (2 switches already occurred in the window), wait until window opens,
            // then re-check whether a switch is still needed at that exact moment.
            val waitMs = rateLimiter.computeWaitMs(
                nowMs = SystemClock.elapsedRealtime(),
                windowMs = settings.rateLimitWindowMs
            )
            if (waitMs > 0L) {
                Log.d(TAG, "Rate limit reached; deferring evaluation by ${waitMs}ms")
                delay(waitMs)

                val latestSettings = app.preferences.settings.first()
                if (!latestSettings.autoSwitchEnabled && !latestSettings.autoCodecEnabled) return@launch
                livePackage = resolveActiveAppPackage(null) ?: livePackage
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

    override fun onInterrupt() {
        pendingSwitchJob?.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        private const val TAG = "AppMonitorService"
    }
}
