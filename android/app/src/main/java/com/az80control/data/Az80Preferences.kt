package com.az80control.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.az80control.bluetooth.AudioCodec
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "az80_settings")

data class Az80Settings(
    val deviceAddress: String? = null,
    val preferredDelayMode: LatencyMode? = null,
    val preferredCodec: AudioCodec? = null,
    val automaticPackages: Set<String> = emptySet(),
    val lowLatencyPackages: Set<String> = emptySet(),
    val stableAudioPackages: Set<String> = emptySet(),
    val sbcPackages: Set<String> = emptySet(),
    val aacPackages: Set<String> = emptySet(),
    val ldacPackages: Set<String> = emptySet(),
    val forceReapplyPackages: Set<String> = emptySet(),
    val autoSwitchEnabled: Boolean = false,
    val autoCodecEnabled: Boolean = false,
    val debounceMs: Long = 500L,
    val exitBufferMs: Long = 500L,
    val rateLimitWindowMs: Long = 15000L,
    val showNotification: Boolean = false,
    val autoRoleSwitch: Boolean = true
)

class Az80Preferences(private val context: Context) {
    private object Keys {
        val DEVICE_ADDRESS = stringPreferencesKey("device_address")
        val PREFERRED_DELAY_MODE = stringPreferencesKey("preferred_delay_mode")
        val PREFERRED_CODEC = stringPreferencesKey("preferred_codec")
        val AUTOMATIC_PACKAGES = stringSetPreferencesKey("automatic_packages")
        val LOW_LATENCY_PACKAGES = stringSetPreferencesKey("low_latency_packages")
        val STABLE_AUDIO_PACKAGES = stringSetPreferencesKey("stable_audio_packages")
        val SBC_PACKAGES = stringSetPreferencesKey("sbc_packages")
        val AAC_PACKAGES = stringSetPreferencesKey("aac_packages")
        val LDAC_PACKAGES = stringSetPreferencesKey("ldac_packages")
        val FORCE_REAPPLY_PACKAGES = stringSetPreferencesKey("force_reapply_packages")
        val AUTO_SWITCH_ENABLED = booleanPreferencesKey("auto_switch_enabled")
        val AUTO_CODEC_ENABLED = booleanPreferencesKey("auto_codec_enabled")
        val DEBOUNCE_MS = longPreferencesKey("debounce_ms")
        val EXIT_BUFFER_MS = longPreferencesKey("exit_buffer_ms")
        val RATE_LIMIT_WINDOW_MS = longPreferencesKey("rate_limit_window_ms")
        val SHOW_NOTIFICATION = booleanPreferencesKey("show_notification")
        val AUTO_ROLE_SWITCH = booleanPreferencesKey("auto_role_switch")
    }

    val settings: Flow<Az80Settings> = context.dataStore.data.map { prefs ->
        Az80Settings(
            deviceAddress = prefs[Keys.DEVICE_ADDRESS],
            preferredDelayMode = prefs[Keys.PREFERRED_DELAY_MODE]?.let { name ->
                LatencyMode.entries.firstOrNull { it.name == name }
            },
            preferredCodec = prefs[Keys.PREFERRED_CODEC]?.let { name ->
                AudioCodec.entries.firstOrNull { it.name == name }
            },
            automaticPackages = prefs[Keys.AUTOMATIC_PACKAGES] ?: emptySet(),
            lowLatencyPackages = prefs[Keys.LOW_LATENCY_PACKAGES] ?: emptySet(),
            stableAudioPackages = prefs[Keys.STABLE_AUDIO_PACKAGES] ?: emptySet(),
            sbcPackages = prefs[Keys.SBC_PACKAGES] ?: emptySet(),
            aacPackages = prefs[Keys.AAC_PACKAGES] ?: emptySet(),
            ldacPackages = prefs[Keys.LDAC_PACKAGES] ?: emptySet(),
            forceReapplyPackages = prefs[Keys.FORCE_REAPPLY_PACKAGES] ?: emptySet(),
            autoSwitchEnabled = prefs[Keys.AUTO_SWITCH_ENABLED] ?: false,
            autoCodecEnabled = prefs[Keys.AUTO_CODEC_ENABLED] ?: false,
            debounceMs = (prefs[Keys.DEBOUNCE_MS] ?: 500L).coerceIn(300L, 3000L),
            exitBufferMs = (prefs[Keys.EXIT_BUFFER_MS] ?: 500L).coerceIn(300L, 3000L),
            rateLimitWindowMs = (prefs[Keys.RATE_LIMIT_WINDOW_MS] ?: 15000L).coerceIn(1000L, 30000L),
            showNotification = prefs[Keys.SHOW_NOTIFICATION] ?: false,
            autoRoleSwitch = prefs[Keys.AUTO_ROLE_SWITCH] ?: true
        )
    }

    suspend fun setDeviceAddress(address: String?) {
        context.dataStore.edit { prefs ->
            if (address == null) prefs.remove(Keys.DEVICE_ADDRESS)
            else prefs[Keys.DEVICE_ADDRESS] = address
        }
    }

    suspend fun setPreferredDelayMode(mode: LatencyMode) {
        context.dataStore.edit { it[Keys.PREFERRED_DELAY_MODE] = mode.name }
    }

    suspend fun setPreferredCodec(codec: AudioCodec?) {
        context.dataStore.edit { prefs ->
            if (codec == null) prefs.remove(Keys.PREFERRED_CODEC)
            else prefs[Keys.PREFERRED_CODEC] = codec.name
        }
    }

    suspend fun setAppMode(packageName: String, mode: LatencyMode?) {
        context.dataStore.edit { prefs ->
            val auto = prefs[Keys.AUTOMATIC_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            val low = prefs[Keys.LOW_LATENCY_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            val stable = prefs[Keys.STABLE_AUDIO_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            auto.remove(packageName)
            low.remove(packageName)
            stable.remove(packageName)
            when (mode) {
                LatencyMode.NORMAL -> auto.add(packageName)
                LatencyMode.LOW_LATENCY -> low.add(packageName)
                LatencyMode.SUPPRESS_INTERRUPTIONS -> stable.add(packageName)
                null -> Unit
            }
            prefs[Keys.AUTOMATIC_PACKAGES] = auto
            prefs[Keys.LOW_LATENCY_PACKAGES] = low
            prefs[Keys.STABLE_AUDIO_PACKAGES] = stable
        }
    }

    suspend fun setAutoSwitchEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SWITCH_ENABLED] = enabled }
    }

    suspend fun setAutoCodecEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CODEC_ENABLED] = enabled }
    }

    suspend fun setAppCodec(packageName: String, codec: AudioCodec?) {
        context.dataStore.edit { prefs ->
            val sbc = prefs[Keys.SBC_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            val aac = prefs[Keys.AAC_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            val ldac = prefs[Keys.LDAC_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            sbc.remove(packageName)
            aac.remove(packageName)
            ldac.remove(packageName)
            when (codec) {
                AudioCodec.SBC -> sbc.add(packageName)
                AudioCodec.AAC -> aac.add(packageName)
                AudioCodec.LDAC -> ldac.add(packageName)
                null -> Unit
            }
            prefs[Keys.SBC_PACKAGES] = sbc
            prefs[Keys.AAC_PACKAGES] = aac
            prefs[Keys.LDAC_PACKAGES] = ldac
        }
    }

    suspend fun setDebounceMs(ms: Long) {
        context.dataStore.edit { it[Keys.DEBOUNCE_MS] = ms.coerceIn(300L, 3000L) }
    }

    suspend fun setExitBufferMs(ms: Long) {
        context.dataStore.edit { it[Keys.EXIT_BUFFER_MS] = ms.coerceIn(300L, 3000L) }
    }

    suspend fun setRateLimitWindowMs(ms: Long) {
        context.dataStore.edit { it[Keys.RATE_LIMIT_WINDOW_MS] = ms.coerceIn(1000L, 30000L) }
    }

    suspend fun setShowNotification(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_NOTIFICATION] = enabled }
    }

    suspend fun setAutoRoleSwitch(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_ROLE_SWITCH] = enabled }
    }

    suspend fun setAppForceReapply(packageName: String, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.FORCE_REAPPLY_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (enabled) current.add(packageName) else current.remove(packageName)
            prefs[Keys.FORCE_REAPPLY_PACKAGES] = current
        }
    }
}
