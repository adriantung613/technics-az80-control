package com.az80control.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.az80control.bluetooth.Az80Protocol.CodecPriority
import com.az80control.bluetooth.Az80Protocol.LatencyMode
import com.az80control.data.Az80Preferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class Az80BluetoothController(
    private val context: Context,
    private val preferences: Az80Preferences
) {
    sealed class ConnectionState {
        data object Disconnected : ConnectionState()
        data object Connecting : ConnectionState()
        data class Connected(val deviceName: String, val address: String) : ConnectionState()
        data class Error(val message: String) : ConnectionState()
    }

    data class BatteryInfo(
        val left: Int? = null,
        val case: Int? = null,
        val right: Int? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ioMutex = Mutex()

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter
    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _currentMode = MutableStateFlow<LatencyMode?>(null)
    val currentMode: StateFlow<LatencyMode?> = _currentMode.asStateFlow()

    private val _currentCodecPriority = MutableStateFlow<CodecPriority?>(null)
    val currentCodecPriority: StateFlow<CodecPriority?> = _currentCodecPriority.asStateFlow()

    private val _gameModeEnabled = MutableStateFlow<Boolean?>(null)
    val gameModeEnabled: StateFlow<Boolean?> = _gameModeEnabled.asStateFlow()

    private val _batteryInfo = MutableStateFlow(BatteryInfo())
    val batteryInfo: StateFlow<BatteryInfo> = _batteryInfo.asStateFlow()

    private val _agentIsRight = MutableStateFlow<Boolean?>(null)
    val agentIsRight: StateFlow<Boolean?> = _agentIsRight.asStateFlow()

    private val _activeCodec = MutableStateFlow<String?>(null)
    val activeCodec: StateFlow<String?> = _activeCodec.asStateFlow()

    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private var lastRequestedMode: LatencyMode? = null
    private var lastRequestedCodecPriority: CodecPriority? = null
    private var lastRequestedGameMode: Boolean? = null
    @Volatile
    private var agentBattery: Int? = null
    @Volatile
    private var partnerBattery: Int? = null
    @Volatile
    private var lastRoleSwitchAtMs: Long = 0L
    private var partnerBatteryRetryJob: Job? = null
    @Volatile
    private var pendingModeQuery: CompletableDeferred<LatencyMode?>? = null
    private var switchTimeoutJob: Job? = null
    private var mutePollJob: Job? = null
    @Volatile
    private var switchWindowActive: Boolean = false
    @Volatile
    private var speakerMutedByUs: Boolean = false
    private var activeFocusRequest: AudioFocusRequest? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val hadA2dp = removedDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            if (!hadA2dp) return
            if (switchWindowActive) {
                muteSpeakerOnly()
                scope.launch {
                    delay(80L)
                    if (switchWindowActive) muteSpeakerOnly()
                }
            } else {
                if (speakerMutedByUs) {
                    unmuteSpeakerOnly()
                }
                if (!isA2dpOutputActive()) {
                    disconnectAsync()
                }
            }
        }

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val hasA2dp = addedDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            if (hasA2dp && switchWindowActive) {
                finishSwitchWindow(unmuteIfSpeakerActive = false)
            }
        }
    }

    init {
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
    }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        if (!hasConnectPermission()) return emptyList()
        return bluetoothAdapter?.bondedDevices?.toList().orEmpty()
    }

    @SuppressLint("MissingPermission")
    fun resolveTargetDevice(savedAddress: String?): BluetoothDevice? {
        val bonded = getPairedDevices()
        if (savedAddress != null) {
            bonded.firstOrNull { it.address.equals(savedAddress, ignoreCase = true) }?.let {
                return it
            }
        }
        return bonded.firstOrNull { (it.name ?: "").contains("AZ80", ignoreCase = true) }
    }

    fun connectAsync() {
        scope.launch {
            ioMutex.withLock {
                ensureConnectedLocked()
            }
        }
    }

    fun disconnectAsync() {
        scope.launch {
            ioMutex.withLock {
                closeSocketLocked()
                _connectionState.value = ConnectionState.Disconnected
                clearTelemetryLocked()
            }
        }
    }

    fun setModeAsync(mode: LatencyMode, force: Boolean = false) {
        scope.launch {
            setModeSync(mode, force)
        }
    }

    /**
     * Switches the AZ80 latency mode if needed. Returns true only when a mode-change command
     * was actually transmitted to the earbuds.
     */
    suspend fun setModeSync(mode: LatencyMode, force: Boolean = false): Boolean =
        ioMutex.withLock {
            if (!ensureConnectedLocked()) return@withLock false

            if (!force) {
                val knownMode = _currentMode.value ?: queryModeLocked()
                if (knownMode == mode) {
                    Log.d(TAG, "Confirmed AZ80 is already in $mode; skipping switch")
                    return@withLock false
                }
            }

            try {
                beginSwitchAudioGuard()
                lastRequestedMode = mode
                val cmd = Az80Protocol.buildSetModeCommand(mode)
                outputStream?.write(cmd)
                outputStream?.flush()
                _currentMode.value = mode
                Log.i(TAG, "Sent mode command: $mode (${cmd.joinToString(" ") { "%02X".format(it) }})")
                true
            } catch (e: IOException) {
                finishSwitchAudioGuard()
                Log.w(TAG, "Write failed, closing socket: ${e.message}")
                closeSocketLocked()
                _connectionState.value = ConnectionState.Error("Write failed: ${e.message}")
                false
            }
        }

    fun onA2dpReconnected() {
        finishSwitchWindow(unmuteIfSpeakerActive = false)
        connectAsync()
    }

    fun isEarbudsBluetoothConnected(): Boolean =
        _connectionState.value is ConnectionState.Connected || isA2dpOutputActive()

    fun isSwitchingMode(): Boolean = switchWindowActive

    private fun isA2dpOutputActive(): Boolean =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

    private fun beginSwitchAudioGuard() {
        switchTimeoutJob?.cancel()
        mutePollJob?.cancel()
        switchWindowActive = true
        if (activeFocusRequest == null) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .build()
            activeFocusRequest = req
            audioManager.requestAudioFocus(req)
        }
        if (!isA2dpOutputActive()) {
            muteSpeakerOnly()
        } else {
            mutePollJob = scope.launch {
                repeat(120) {
                    delay(50L)
                    if (!switchWindowActive) return@launch
                    if (!isA2dpOutputActive()) {
                        muteSpeakerOnly()
                        return@launch
                    }
                }
            }
        }
        switchTimeoutJob = scope.launch {
            delay(30_000L)
            finishSwitchWindow(unmuteIfSpeakerActive = !isA2dpOutputActive())
        }
    }

    private fun finishSwitchAudioGuard() {
        finishSwitchWindow(unmuteIfSpeakerActive = !isA2dpOutputActive())
    }

    private fun finishSwitchWindow(unmuteIfSpeakerActive: Boolean) {
        switchTimeoutJob?.cancel()
        switchTimeoutJob = null
        mutePollJob?.cancel()
        mutePollJob = null
        switchWindowActive = false
        if (unmuteIfSpeakerActive && speakerMutedByUs) {
            unmuteSpeakerOnly()
        }
        activeFocusRequest?.let { req ->
            activeFocusRequest = null
            audioManager.abandonAudioFocusRequest(req)
        }
    }

    private fun muteSpeakerOnly() {
        if (!isA2dpOutputActive() && !audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            speakerMutedByUs = true
            Log.d(TAG, "Muted phone speaker during AZ80 mode switch")
        }
    }

    private fun unmuteSpeakerOnly() {
        if (!isA2dpOutputActive() && speakerMutedByUs) {
            speakerMutedByUs = false
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            Log.d(TAG, "Unmuted phone speaker after AZ80 mode switch")
        }
    }

    private suspend fun queryModeLocked(): LatencyMode? {
        val deferred = CompletableDeferred<LatencyMode?>()
        pendingModeQuery = deferred
        return try {
            outputStream?.write(Az80Protocol.buildGetModeCommand())
            outputStream?.flush()
            withTimeoutOrNull(1500L) { deferred.await() }
        } catch (e: IOException) {
            Log.w(TAG, "Mode query failed: ${e.message}")
            null
        } finally {
            if (pendingModeQuery === deferred) {
                pendingModeQuery = null
            }
        }
    }

    fun setCodecPriorityAsync(priority: CodecPriority) {
        scope.launch {
            ioMutex.withLock {
                if (!ensureConnectedLocked()) return@withLock
                if (_currentCodecPriority.value == priority) return@withLock
                try {
                    beginSwitchAudioGuard()
                    lastRequestedCodecPriority = priority
                    val cmd = Az80Protocol.buildSetCodecPriorityCommand(priority)
                    outputStream?.write(cmd)
                    outputStream?.flush()
                    _currentCodecPriority.value = priority
                    Log.i(TAG, "Sent codec priority: $priority")
                } catch (e: IOException) {
                    finishSwitchAudioGuard()
                    Log.w(TAG, "Codec priority write failed: ${e.message}")
                    closeSocketLocked()
                    _connectionState.value = ConnectionState.Error("Write failed: ${e.message}")
                }
            }
        }
    }

    fun sendRawRaceCommandAsync(raceId: Int, payload: ByteArray = byteArrayOf()) {
        scope.launch {
            ioMutex.withLock {
                if (!ensureConnectedLocked()) {
                    Log.w(PROBE_TAG, "Cannot send 0x%04X: not connected".format(raceId))
                    return@withLock
                }
                try {
                    val cmd = Az80Protocol.buildRacePacket(raceId, payload)
                    outputStream?.write(cmd)
                    outputStream?.flush()
                    Log.i(PROBE_TAG, "TX RACE (0x%04X): ${cmd.joinToString(" ") { "%02X".format(it) }}".format(raceId))
                } catch (e: IOException) {
                    Log.w(PROBE_TAG, "Raw write failed: ${e.message}")
                    closeSocketLocked()
                    _connectionState.value = ConnectionState.Error("Write failed: ${e.message}")
                }
            }
        }
    }

    fun setGameModeAsync(enabled: Boolean) {
        scope.launch {
            ioMutex.withLock {
                if (!ensureConnectedLocked()) return@withLock
                try {
                    lastRequestedGameMode = enabled
                    val cmd = Az80Protocol.buildSetGameModeCommand(enabled)
                    outputStream?.write(cmd)
                    outputStream?.flush()
                    _gameModeEnabled.value = enabled
                    Log.i(TAG, "Sent True Game Mode=$enabled (${cmd.joinToString(" ") { "%02X".format(it) }})")
                } catch (e: IOException) {
                    Log.w(TAG, "Game Mode write failed: ${e.message}")
                    closeSocketLocked()
                    _connectionState.value = ConnectionState.Error("Write failed: ${e.message}")
                }
            }
        }
    }

    fun refreshModeAsync() {
        scope.launch {
            ioMutex.withLock {
                if (!ensureConnectedLocked()) return@withLock
                try {
                    outputStream?.write(Az80Protocol.buildGetModeCommand())
                    outputStream?.flush()
                } catch (e: IOException) {
                    Log.w(TAG, "Query failed: ${e.message}")
                    closeSocketLocked()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun ensureConnectedLocked(): Boolean {
        if (socket?.isConnected == true) return true
        if (!hasConnectPermission()) {
            _connectionState.value = ConnectionState.Error("Missing Bluetooth permission")
            return false
        }
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = ConnectionState.Error("Bluetooth is off")
            return false
        }

        val savedAddress = preferences.settings.first().deviceAddress
        val device = resolveTargetDevice(savedAddress)
        if (device == null) {
            _connectionState.value = ConnectionState.Error("Technics EAH-AZ80 not paired")
            return false
        }

        _connectionState.value = ConnectionState.Connecting
        closeSocketLocked()

        val newSocket = try {
            device.createInsecureRfcommSocketToServiceRecord(Az80Protocol.SPP_UUID).apply { connect() }
        } catch (primaryErr: IOException) {
            Log.w(TAG, "Insecure RFCOMM connect failed (${primaryErr.message}), trying secure")
            try {
                device.createRfcommSocketToServiceRecord(Az80Protocol.SPP_UUID).apply {
                    connect()
                }
            } catch (fallbackErr: IOException) {
                Log.w(TAG, "RFCOMM connect failed: ${fallbackErr.message}")
                clearTelemetryLocked()
                _connectionState.value = ConnectionState.Error(
                    "Connect failed (close Technics app if open): ${fallbackErr.message}"
                )
                return false
            }
        }

        socket = newSocket
        inputStream = newSocket.inputStream
        outputStream = newSocket.outputStream
        val name = device.name ?: "Technics EAH-AZ80"
        _connectionState.value = ConnectionState.Connected(name, device.address)

        startReaderLoop(newSocket)
        runCatching {
            outputStream?.write(Az80Protocol.buildGetModeCommand())
            outputStream?.write(Az80Protocol.buildGetCodecPriorityCommand())
            outputStream?.write(Az80Protocol.buildGetGameModeCommand())
            outputStream?.write(Az80Protocol.buildCheckAgentChannelCommand())
            outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = true))
            outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = false))
            outputStream?.write(Az80Protocol.buildGetCradleBatteryCommand())
            outputStream?.flush()
        }
        refreshCodecAndMetadata(device)
        return true
    }

    fun refreshTelemetryAsync() {
        scope.launch {
            val savedAddress = preferences.settings.first().deviceAddress
            resolveTargetDevice(savedAddress)?.let { refreshCodecAndMetadata(it) }
            ioMutex.withLock {
                if (socket?.isConnected == true) {
                    runCatching {
                        outputStream?.write(Az80Protocol.buildGetModeCommand())
                        outputStream?.write(Az80Protocol.buildGetCodecPriorityCommand())
                        outputStream?.write(Az80Protocol.buildCheckAgentChannelCommand())
                        outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = true))
                        outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = false))
                        outputStream?.write(Az80Protocol.buildGetCradleBatteryCommand())
                        outputStream?.flush()
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshCodecAndMetadata(device: BluetoothDevice) {
        if (!hasConnectPermission()) return
        // Read Fast Pair untethered battery metadata if available on Android 10+.
        runCatching {
            val getMeta = BluetoothDevice::class.java.getMethod("getMetadata", Int::class.javaPrimitiveType)
            val left = (getMeta.invoke(device, 10) as? ByteArray)?.decodeToString()?.toIntOrNull()
            val right = (getMeta.invoke(device, 11) as? ByteArray)?.decodeToString()?.toIntOrNull()
            val case = (getMeta.invoke(device, 12) as? ByteArray)?.decodeToString()?.toIntOrNull()
            if (left != null || right != null || case != null) {
                _batteryInfo.value = BatteryInfo(
                    left = left ?: _batteryInfo.value.left,
                    case = case ?: _batteryInfo.value.case,
                    right = right ?: _batteryInfo.value.right
                )
            }
        }

        // Query active A2DP codec (SBC / AAC / LDAC / aptX).
        bluetoothAdapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
                    runCatching {
                        val method = BluetoothA2dp::class.java.getMethod(
                            "getCodecStatus",
                            BluetoothDevice::class.java
                        )
                        val status = method.invoke(proxy, device)
                        val codecConfig = status?.javaClass?.getMethod("getCodecConfig")
                            ?.invoke(status) as? BluetoothCodecConfig
                        _activeCodec.value = when (codecConfig?.codecType) {
                            BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC -> "SBC"
                            BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC -> "AAC"
                            BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX -> "aptX"
                            BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD -> "aptX HD"
                            BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC -> "LDAC"
                            else -> null
                        }
                    }
                    bluetoothAdapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy)
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, BluetoothProfile.A2DP)
    }

    private fun startReaderLoop(activeSocket: BluetoothSocket) {
        scope.launch {
            val buf = ByteArray(512)
            var pending = byteArrayOf()
            try {
                val stream = activeSocket.inputStream
                while (activeSocket.isConnected) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    pending += buf.copyOf(read)
                    val (packets, remainder) = Az80Protocol.extractRacePackets(pending)
                    pending = remainder
                    for (packet in packets) {
                        handleIncomingPacket(packet)
                    }
                }
            } catch (e: IOException) {
                Log.d(TAG, "RFCOMM reader ended: ${e.message}")
            } finally {
                ioMutex.withLock {
                    if (socket === activeSocket) {
                        closeSocketLocked()
                        _connectionState.value = ConnectionState.Disconnected
                        clearTelemetryLocked()
                    }
                }
            }
        }
    }

    private fun handleIncomingPacket(packet: ByteArray) {
        val hex = packet.joinToString(" ") { "%02X".format(it) }
        Log.d(TAG, "RX RACE: $hex")
        Log.i(PROBE_TAG, "RX RACE: $hex")
        Az80Protocol.parseGetModeResponse(packet)?.let { mode ->
            _currentMode.value = mode
            pendingModeQuery?.complete(mode)
            Log.d(TAG, "AZ80 reported mode: $mode")
            scope.launch {
                val prefs = preferences.settings.first()
                val saved = prefs.preferredDelayMode
                if (saved != null && !prefs.autoSwitchEnabled && saved != mode) {
                    setModeSync(saved)
                }
            }
        }
        Az80Protocol.parseSetModeAck(packet)?.let { ok ->
            if (ok) {
                lastRequestedMode?.let { _currentMode.value = it }
                Log.d(TAG, "AZ80 acked mode change")
            } else {
                Log.w(TAG, "AZ80 rejected mode change")
            }
        }
        Az80Protocol.parseGetCodecPriorityResponse(packet)?.let { priority ->
            _currentCodecPriority.value = priority
            Log.d(TAG, "AZ80 reported codec priority: $priority")
        }
        Az80Protocol.parseSetCodecPriorityAck(packet)?.let { ok ->
            if (ok) {
                lastRequestedCodecPriority?.let { _currentCodecPriority.value = it }
            }
        }
        Az80Protocol.parseGetGameModeResponse(packet)?.let { enabled ->
            _gameModeEnabled.value = enabled
            Log.d(TAG, "AZ80 reported True Game Mode=$enabled")
        }
        Az80Protocol.parseSetGameModeAck(packet)?.let { ok ->
            if (ok) {
                lastRequestedGameMode?.let { _gameModeEnabled.value = it }
                Log.d(TAG, "AZ80 acked True Game Mode change")
            } else {
                Log.w(TAG, "AZ80 rejected True Game Mode change")
            }
        }
        Az80Protocol.parseCheckAgentChannelResponse(packet)?.let { rightIsAgent ->
            _agentIsRight.value = rightIsAgent
            updateMappedBatteryInfo()
            Log.d(TAG, "AZ80 agentIsRight=$rightIsAgent")
        }
        Az80Protocol.parseRoleSwitchIndication(packet)?.let { ok ->
            Log.i(TAG, "AZ80 role switch indication ok=$ok")
            if (ok) {
                scope.launch {
                    delay(300L)
                    refreshBatteryAndChannelAsync()
                }
            }
        }
        Az80Protocol.parseTwsBatteryIndication(packet)?.let { (isAgent, level) ->
            if (!isAgent && level == 0) {
                partnerBattery = null
                updateMappedBatteryInfo()
                Log.d(TAG, "Partner battery reported 0% (still syncing?), scheduling retry")
                schedulePartnerBatteryRetry()
            } else {
                if (isAgent) {
                    agentBattery = level
                } else {
                    partnerBatteryRetryJob?.cancel()
                    partnerBatteryRetryJob = null
                    partnerBattery = level
                }
                updateMappedBatteryInfo()
                Log.d(TAG, "AZ80 battery agent=$isAgent level=$level (agentIsRight=${_agentIsRight.value})")
                maybeAutoRoleSwitch()
            }
        }
        Az80Protocol.parseTwsBatteryErrorSide(packet)?.let { isAgent ->
            if (!isAgent) {
                partnerBattery = null
                updateMappedBatteryInfo()
                Log.d(TAG, "Partner battery unavailable (non-zero status), cleared")
            }
        }
        Az80Protocol.parseCradleBatteryResponse(packet)?.let { level ->
            _batteryInfo.value = _batteryInfo.value.copy(case = level)
            Log.d(TAG, "AZ80 cradle battery level=$level")
        }
        if (Az80Protocol.isCradleBatteryErrorResponse(packet)) {
            _batteryInfo.value = _batteryInfo.value.copy(case = null)
        }
    }

    fun refreshBatteryAndChannelAsync() {
        scope.launch {
            ioMutex.withLock {
                if (!ensureConnectedLocked()) return@withLock
                runCatching {
                    outputStream?.write(Az80Protocol.buildCheckAgentChannelCommand())
                    outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = true))
                    outputStream?.write(Az80Protocol.buildGetBatteryCommand(agent = false))
                    outputStream?.write(Az80Protocol.buildGetCradleBatteryCommand())
                    outputStream?.flush()
                }
            }
        }
    }

    private fun updateMappedBatteryInfo() {
        val rightIsAgent = _agentIsRight.value ?: run {
            _batteryInfo.value = _batteryInfo.value.copy(left = null, right = null)
            return
        }
        val agent = agentBattery
        val partner = partnerBattery
        val left = if (rightIsAgent) partner else agent
        val right = if (rightIsAgent) agent else partner
        _batteryInfo.value = _batteryInfo.value.copy(
            left = left,
            right = right
        )
    }

    private fun schedulePartnerBatteryRetry() {
        if (partnerBatteryRetryJob?.isActive == true) return
        partnerBatteryRetryJob = scope.launch {
            repeat(4) {
                delay(2000L)
                if (partnerBattery != null || _connectionState.value !is ConnectionState.Connected) {
                    return@launch
                }
                refreshBatteryAndChannelAsync()
            }
        }
    }

    private fun maybeAutoRoleSwitch() {
        val agent = agentBattery ?: return
        val partner = partnerBattery ?: return
        if (agent <= 0 || partner <= 0 || partner - agent <= 10) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRoleSwitchAtMs < 30_000L) return
        scope.launch {
            val enabled = preferences.settings.first().autoRoleSwitch
            if (!enabled) return@launch
            ioMutex.withLock {
                if (!ensureConnectedLocked()) return@withLock
                val curAgent = agentBattery ?: return@withLock
                val curPartner = partnerBattery ?: return@withLock
                val curNow = android.os.SystemClock.elapsedRealtime()
                if (curAgent <= 0 || curPartner <= 0 || curPartner - curAgent <= 10 || curNow - lastRoleSwitchAtMs < 30_000L) return@withLock
                try {
                    lastRoleSwitchAtMs = curNow
                    val cmd = Az80Protocol.buildRoleSwitchCommand()
                    outputStream?.write(cmd)
                    outputStream?.flush()
                    Log.i(TAG, "Auto role switch triggered (agent=$curAgent%, partner=$curPartner%)")
                } catch (e: IOException) {
                    Log.w(TAG, "Auto role switch write failed: ${e.message}")
                }
            }
        }
    }

    private fun clearTelemetryLocked() {
        partnerBatteryRetryJob?.cancel()
        partnerBatteryRetryJob = null
        agentBattery = null
        partnerBattery = null
        _batteryInfo.value = BatteryInfo()
        _agentIsRight.value = null
        _activeCodec.value = null
        _currentCodecPriority.value = null
        _gameModeEnabled.value = null
        if (!switchWindowActive) {
            _currentMode.value = null
        }
    }

    private fun closeSocketLocked() {
        runCatching { inputStream?.close() }
        runCatching { outputStream?.close() }
        runCatching { socket?.close() }
        inputStream = null
        outputStream = null
        socket = null
    }

    companion object {
        private const val TAG = "Az80BtController"
        private const val PROBE_TAG = "Az80Probe"
    }
}
