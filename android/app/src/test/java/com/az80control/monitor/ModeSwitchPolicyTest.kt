package com.az80control.monitor

import com.az80control.bluetooth.AudioCodec
import com.az80control.bluetooth.Az80Protocol.CodecPriority
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import com.az80control.bluetooth.ShizukuCodecController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeSwitchPolicyTest {
    private val selected = setOf("com.game.rhythm", "com.video.player")
    private val stable = setOf("com.spotify.hifi")

    @Test
    fun defaultsToNormalForUnlistedOrBackgroundedApps() {
        assertEquals(
            LatencyMode.NORMAL,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.spotify.music",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                autoSwitchEnabled = true
            )
        )
    }

    @Test
    fun switchesToLowLatencyOrStableAudioWhenSelectedAppIsForeground() {
        assertEquals(
            LatencyMode.LOW_LATENCY,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.game.rhythm",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                autoSwitchEnabled = true
            )
        )
        assertEquals(
            LatencyMode.SUPPRESS_INTERRUPTIONS,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.spotify.hifi",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                autoSwitchEnabled = true
            )
        )
    }

    @Test
    fun transientSystemPackagesAreIgnored() {
        assertTrue(ModeSwitchPolicy.isTransientPackage("com.android.systemui"))
    }

    @Test
    fun exitDelayAppliesWhenRevertingToNormal() {
        assertEquals(
            500L,
            ModeSwitchPolicy.resolveDelayMs(LatencyMode.LOW_LATENCY, enterDebounceMs = 500L, exitBufferMs = 500L)
        )
        assertEquals(
            1200L,
            ModeSwitchPolicy.resolveDelayMs(LatencyMode.NORMAL, enterDebounceMs = 500L, exitBufferMs = 1200L)
        )
        assertEquals(
            500L,
            ModeSwitchPolicy.resolveDelayMs(
                targetMode = LatencyMode.NORMAL,
                enterDebounceMs = 500L,
                exitBufferMs = 1200L,
                defaultMode = LatencyMode.NORMAL,
                targetCodec = AudioCodec.LDAC,
                defaultCodec = AudioCodec.AAC
            )
        )
    }

    @Test
    fun rateLimiterAllowsAtMostOneSwitchPerWindow() {
        val limiter = SwitchRateLimiter(maxSwitches = 1)
        val windowMs = 5000L

        assertEquals(0L, limiter.computeWaitMs(nowMs = 1000L, windowMs = windowMs))
        limiter.recordSwitch(nowMs = 1000L, windowMs = windowMs)

        // Second switch at t=3000ms must wait until t=6000ms (1000ms + 5000ms).
        assertEquals(3000L, limiter.computeWaitMs(nowMs = 3000L, windowMs = windowMs))
        assertEquals(0L, limiter.computeWaitMs(nowMs = 6000L, windowMs = windowMs))
    }

    @Test
    fun connectivityPriorityDisablesLdacAndAacCodecs() {
        val all = setOf(AudioCodec.SBC, AudioCodec.AAC, AudioCodec.LDAC)
        assertEquals(
            setOf(AudioCodec.SBC),
            ShizukuCodecController.effectiveAvailableCodecs(all, CodecPriority.CONNECTIVITY)
        )
        assertEquals(
            setOf(AudioCodec.SBC, AudioCodec.AAC),
            ShizukuCodecController.effectiveAvailableCodecs(all, CodecPriority.SOUND_QUALITY)
        )
        assertEquals(
            all,
            ShizukuCodecController.effectiveAvailableCodecs(setOf(AudioCodec.LDAC), CodecPriority.LDAC_PRIORITY)
        )
    }

    @Test
    fun savedDefaultModeIsUsedWhenAutoSwitchOffOrUnlistedApp() {
        assertEquals(
            LatencyMode.SUPPRESS_INTERRUPTIONS,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.spotify.music",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                autoSwitchEnabled = false,
                defaultMode = LatencyMode.SUPPRESS_INTERRUPTIONS
            )
        )
        assertEquals(
            LatencyMode.LOW_LATENCY,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.unlisted.app",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                automaticPackages = setOf("com.explicit.auto"),
                autoSwitchEnabled = true,
                defaultMode = LatencyMode.LOW_LATENCY
            )
        )
        assertEquals(
            LatencyMode.NORMAL,
            ModeSwitchPolicy.resolveTargetMode(
                foregroundPackage = "com.explicit.auto",
                lowLatencyPackages = selected,
                stableAudioPackages = stable,
                automaticPackages = setOf("com.explicit.auto"),
                autoSwitchEnabled = true,
                defaultMode = LatencyMode.LOW_LATENCY
            )
        )
    }
}
