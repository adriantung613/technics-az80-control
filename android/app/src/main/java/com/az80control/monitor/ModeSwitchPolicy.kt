package com.az80control.monitor

import com.az80control.bluetooth.AudioCodec
import com.az80control.bluetooth.Az80Protocol.LatencyMode

/**
 * Pure decision policy for resolving the target AZ80 latency mode from foreground app state
 * and enforcing the sliding-window switch rate limit.
 */
object ModeSwitchPolicy {
    private val TRANSIENT_SYSTEM_PACKAGES = setOf(
        "com.android.systemui",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.honeyboard",
        "com.touchtype.swiftkey",
        "com.samsung.android.game.gametools",
        "com.samsung.android.game.gos",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.gms"
    )

    fun isTransientPackage(packageName: String): Boolean =
        packageName in TRANSIENT_SYSTEM_PACKAGES

    /**
     * Uses [defaultMode] (the user's saved Connection Mode, defaulting to Automatic) unless
     * auto-switching is enabled and the current foreground app has a custom rule.
     */
    fun resolveTargetMode(
        foregroundPackage: String?,
        lowLatencyPackages: Set<String>,
        stableAudioPackages: Set<String> = emptySet(),
        automaticPackages: Set<String> = emptySet(),
        autoSwitchEnabled: Boolean,
        defaultMode: LatencyMode = LatencyMode.NORMAL
    ): LatencyMode {
        if (!autoSwitchEnabled) return defaultMode
        if (foregroundPackage != null) {
            if (foregroundPackage in lowLatencyPackages) return LatencyMode.LOW_LATENCY
            if (foregroundPackage in stableAudioPackages) return LatencyMode.SUPPRESS_INTERRUPTIONS
            if (foregroundPackage in automaticPackages) return LatencyMode.NORMAL
        }
        return defaultMode
    }

    fun resolveDelayMs(
        targetMode: LatencyMode,
        enterDebounceMs: Long,
        exitBufferMs: Long,
        defaultMode: LatencyMode = LatencyMode.NORMAL,
        targetCodec: AudioCodec? = null,
        defaultCodec: AudioCodec? = null
    ): Long {
        val enteringCustomMode = targetMode != defaultMode
        val enteringCustomCodec = targetCodec != null && targetCodec != defaultCodec
        return if (enteringCustomMode || enteringCustomCodec) enterDebounceMs else exitBufferMs
    }

    fun resolveTargetCodec(
        foregroundPackage: String?,
        sbcPackages: Set<String>,
        aacPackages: Set<String>,
        ldacPackages: Set<String>,
        autoCodecEnabled: Boolean,
        defaultCodec: AudioCodec? = null
    ): AudioCodec? {
        if (!autoCodecEnabled) return defaultCodec
        if (foregroundPackage == null) return defaultCodec
        return when (foregroundPackage) {
            in ldacPackages -> AudioCodec.LDAC
            in aacPackages -> AudioCodec.AAC
            in sbcPackages -> AudioCodec.SBC
            else -> defaultCodec
        }
    }
}

/**
 * Allows at most [maxSwitches] within any sliding [windowMs] period.
 * If the limit is reached, [computeWaitMs] returns how long to wait until the oldest
 * switch exits the window.
 */
class SwitchRateLimiter(private val maxSwitches: Int = 2) {
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun computeWaitMs(nowMs: Long, windowMs: Long): Long {
        prune(nowMs, windowMs)
        if (timestamps.size < maxSwitches) return 0L
        val oldest = timestamps.first()
        return ((oldest + windowMs) - nowMs).coerceAtLeast(0L)
    }

    @Synchronized
    fun recordSwitch(nowMs: Long, windowMs: Long) {
        prune(nowMs, windowMs)
        timestamps.addLast(nowMs)
        while (timestamps.size > maxSwitches) {
            timestamps.removeFirst()
        }
    }

    private fun prune(nowMs: Long, windowMs: Long) {
        val cutoff = nowMs - windowMs
        while (timestamps.isNotEmpty() && timestamps.first() <= cutoff) {
            timestamps.removeFirst()
        }
    }
}
