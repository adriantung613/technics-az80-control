package com.az80control.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.AttributionSource
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.util.Log
import com.az80control.bluetooth.Az80Protocol.CodecPriority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

enum class AudioCodec(val codecType: Int, val label: String) {
    SBC(0, "SBC"),
    AAC(1, "AAC"),
    LDAC(4, "LDAC")
}

/**
 * Queries and switches Android's A2DP Bluetooth codec (SBC / AAC / LDAC) using Shizuku
 * to invoke privileged BluetoothA2dp APIs without root.
 */
class ShizukuCodecController(private val context: Context) {
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter
    private val companionDeviceManager =
        context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager

    private val _companionAssociated = MutableStateFlow(false)
    val companionAssociated: StateFlow<Boolean> = _companionAssociated.asStateFlow()

    private val _directAccessBlocked = MutableStateFlow(false)
    val directAccessBlocked: StateFlow<Boolean> = _directAccessBlocked.asStateFlow()

    private val _shizukuAvailable = MutableStateFlow(false)
    val shizukuAvailable: StateFlow<Boolean> = _shizukuAvailable.asStateFlow()

    private val _shizukuGranted = MutableStateFlow(false)
    val shizukuGranted: StateFlow<Boolean> = _shizukuGranted.asStateFlow()

    private val _activeCodec = MutableStateFlow<AudioCodec?>(null)
    val activeCodec: StateFlow<AudioCodec?> = _activeCodec.asStateFlow()

    private val _selectableCodecs = MutableStateFlow<Set<AudioCodec>>(emptySet())
    val selectableCodecs: StateFlow<Set<AudioCodec>> = _selectableCodecs.asStateFlow()

    fun refreshShizukuState() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        _shizukuAvailable.value = alive
        _shizukuGranted.value = alive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission(requestCode: Int = 9001) {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            Shizuku.requestPermission(requestCode)
        }
    }

    @SuppressLint("MissingPermission")
    fun isDeviceAssociated(device: BluetoothDevice?): Boolean {
        val cdm = companionDeviceManager ?: return false
        if (device == null) return false
        val associated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(device.address, ignoreCase = true) }
        } else {
            @Suppress("DEPRECATION")
            cdm.associations.any { it.equals(device.address, ignoreCase = true) }
        }
        _companionAssociated.value = associated
        return associated
    }

    @SuppressLint("MissingPermission")
    fun requestCompanionAssociation(
        device: BluetoothDevice,
        onIntentSender: (IntentSender) -> Unit,
        onFailure: (String) -> Unit = {}
    ) {
        val cdm = companionDeviceManager ?: run {
            onFailure("CompanionDeviceManager unavailable")
            return
        }
        val filter = BluetoothDeviceFilter.Builder()
            .setAddress(device.address)
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(
                request,
                context.mainExecutor,
                object : CompanionDeviceManager.Callback() {
                    override fun onAssociationPending(intentSender: IntentSender) {
                        onIntentSender(intentSender)
                    }

                    override fun onAssociationCreated(associationInfo: AssociationInfo) {
                        _companionAssociated.value = true
                        refreshCodecStatus(device)
                    }

                    override fun onFailure(error: CharSequence?) {
                        onFailure(error?.toString() ?: "Association failed")
                    }
                }
            )
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(
                request,
                object : CompanionDeviceManager.Callback() {
                    @Deprecated("Deprecated in Java")
                    override fun onDeviceFound(chooserLauncher: IntentSender) {
                        onIntentSender(chooserLauncher)
                    }

                    override fun onFailure(error: CharSequence?) {
                        onFailure(error?.toString() ?: "Association failed")
                    }
                },
                null
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshCodecStatus(device: BluetoothDevice?) {
        refreshShizukuState()
        isDeviceAssociated(device)
        if (device == null) {
            _activeCodec.value = null
            _selectableCodecs.value = emptySet()
            return
        }
        withPrivilegedA2dp { a2dp ->
            val status = invokeGetCodecStatus(a2dp, device)
            if (status == null) {
                Log.w(TAG, "getCodecStatus returned null")
                return@withPrivilegedA2dp
            }
            _directAccessBlocked.value = false
            val activeType = getCodecTypeSafe(status.codecConfig)
            _activeCodec.value = AudioCodec.entries.firstOrNull { it.codecType == activeType }
            val selectable = status.codecsSelectableCapabilities
                .mapNotNull { cfg ->
                    val t = getCodecTypeSafe(cfg)
                    AudioCodec.entries.firstOrNull { it.codecType == t }
                }
                .toSet()
            _selectableCodecs.value = selectable
            Log.d(TAG, "Codec status: active=${_activeCodec.value}, selectable=$selectable")
        }
    }

    @SuppressLint("MissingPermission")
    fun setCodec(device: BluetoothDevice?, targetCodec: AudioCodec, onDone: (Boolean) -> Unit = {}) {
        refreshShizukuState()
        if (device == null) {
            onDone(false)
            return
        }
        withPrivilegedA2dp { a2dp ->
            val status = invokeGetCodecStatus(a2dp, device)
            val matchingConfig = status?.codecsSelectableCapabilities?.firstOrNull {
                getCodecTypeSafe(it) == targetCodec.codecType
            } ?: buildFallbackCodecConfig(targetCodec)

            val ok = if (matchingConfig != null) {
                invokeSetCodecConfigPreference(a2dp, device, matchingConfig)
            } else {
                false
            }
            if (ok) {
                _activeCodec.value = targetCodec
                _directAccessBlocked.value = false
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                    { refreshCodecStatus(device) },
                    800L
                )
            }
            onDone(ok)
        }
    }

    private fun withPrivilegedA2dp(action: (Any) -> Unit) {
        val adapter = bluetoothAdapter ?: return
        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
                    runCatching {
                        val targetProxy = if (_shizukuGranted.value) {
                            wrapWithShizuku(proxy) ?: proxy
                        } else {
                            proxy
                        }
                        action(targetProxy)
                    }.onFailure {
                        Log.w(TAG, "A2DP codec operation failed: ${it.message}")
                    }
                    adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy)
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    private fun wrapWithShizuku(proxy: BluetoothA2dp): Any? {
        return runCatching {
            val serviceField = BluetoothA2dp::class.java.getDeclaredField("mService").apply {
                isAccessible = true
            }
            val iInterface = serviceField.get(proxy) as? IInterface ?: return null
            val binder: IBinder = iInterface.asBinder()
            val stubClass = Class.forName("android.bluetooth.IBluetoothA2dp\$Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            asInterface.invoke(null, ShizukuBinderWrapper(binder))
        }.onFailure { err ->
            val cause = err.cause ?: err
            if (cause is SecurityException) {
                _directAccessBlocked.value = true
            }
            Log.w(TAG, "getCodecStatus failed: ${cause.javaClass.simpleName}: ${cause.message}")
        }.getOrNull()
    }

    private fun invokeGetCodecStatus(target: Any, device: BluetoothDevice): BluetoothCodecStatus? {
        return runCatching {
            if (target is BluetoothA2dp) {
                val m = BluetoothA2dp::class.java.getMethod("getCodecStatus", BluetoothDevice::class.java)
                m.invoke(target, device) as? BluetoothCodecStatus
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val m = target.javaClass.methods.firstOrNull {
                    it.name == "getCodecStatus" && it.parameterTypes.size == 2
                }
                if (m != null) {
                    m.invoke(target, device, context.attributionSource) as? BluetoothCodecStatus
                } else {
                    target.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java)
                        .invoke(target, device) as? BluetoothCodecStatus
                }
            } else {
                target.javaClass.getMethod("getCodecStatus", BluetoothDevice::class.java)
                    .invoke(target, device) as? BluetoothCodecStatus
            }
        }.onFailure { err ->
            val cause = err.cause ?: err
            if (cause is SecurityException) {
                _directAccessBlocked.value = true
            }
            Log.w(TAG, "getCodecStatus failed: ${cause.javaClass.simpleName}: ${cause.message}")
        }.getOrNull()
    }

    private fun invokeSetCodecConfigPreference(
        target: Any,
        device: BluetoothDevice,
        config: BluetoothCodecConfig
    ): Boolean {
        return runCatching {
            if (target is BluetoothA2dp) {
                val m = BluetoothA2dp::class.java.getMethod(
                    "setCodecConfigPreference",
                    BluetoothDevice::class.java,
                    BluetoothCodecConfig::class.java
                )
                m.invoke(target, device, config)
                true
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val m = target.javaClass.methods.firstOrNull {
                    it.name == "setCodecConfigPreference" &&
                        it.parameterTypes.size == 3 &&
                        it.parameterTypes[2] == AttributionSource::class.java
                }
                if (m != null) {
                    m.invoke(target, device, config, context.attributionSource)
                } else {
                    target.javaClass.getMethod(
                        "setCodecConfigPreference",
                        BluetoothDevice::class.java,
                        BluetoothCodecConfig::class.java
                    ).invoke(target, device, config)
                }
                true
            } else {
                target.javaClass.getMethod(
                    "setCodecConfigPreference",
                    BluetoothDevice::class.java,
                    BluetoothCodecConfig::class.java
                ).invoke(target, device, config)
                true
            }
        }.onFailure { err ->
            val cause = err.cause ?: err
            if (cause is SecurityException) {
                _directAccessBlocked.value = true
            }
            Log.w(TAG, "setCodecConfigPreference failed: ${cause.javaClass.simpleName}: ${cause.message}")
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun getCodecTypeSafe(config: BluetoothCodecConfig?): Int? = config?.codecType

    private fun buildFallbackCodecConfig(codec: AudioCodec): BluetoothCodecConfig? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            BluetoothCodecConfig.Builder()
                .setCodecType(codec.codecType)
                .setCodecPriority(BluetoothCodecConfig.CODEC_PRIORITY_HIGHEST)
                .build()
        }.onFailure { err ->
            val cause = err.cause ?: err
            if (cause is SecurityException) {
                _directAccessBlocked.value = true
            }
            Log.w(TAG, "getCodecStatus failed: ${cause.javaClass.simpleName}: ${cause.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "ShizukuCodecCtrl"

        fun effectiveAvailableCodecs(
            selectableFromAndroid: Set<AudioCodec>,
            codecPriority: CodecPriority?
        ): Set<AudioCodec> {
            // Samsung narrows codecsSelectableCapabilities to the pinned codec after switching;
            // SBC and AAC remain valid fallback codecs on EAH-AZ80 in Sound Quality modes.
            val base = selectableFromAndroid + setOf(AudioCodec.SBC, AudioCodec.AAC)
            return when (codecPriority) {
                CodecPriority.CONNECTIVITY -> setOf(AudioCodec.SBC)
                CodecPriority.SOUND_QUALITY -> base - AudioCodec.LDAC
                CodecPriority.LDAC_PRIORITY -> base + AudioCodec.LDAC
                null -> base
            }
        }
    }
}
