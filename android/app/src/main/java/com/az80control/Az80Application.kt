package com.az80control

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.core.content.ContextCompat
import com.az80control.bluetooth.Az80BluetoothController
import com.az80control.bluetooth.Az80BluetoothController.ConnectionState
import com.az80control.bluetooth.ShizukuCodecController
import com.az80control.data.Az80Preferences
import com.az80control.monitor.AppMonitorService
import com.az80control.ui.Az80NotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class Az80Application : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var preferences: Az80Preferences
        private set

    lateinit var bluetoothController: Az80BluetoothController
        private set

    lateinit var shizukuCodecController: ShizukuCodecController
        private set

    lateinit var notificationManager: Az80NotificationManager
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = Az80Preferences(this)
        bluetoothController = Az80BluetoothController(this, preferences)
        shizukuCodecController = ShizukuCodecController(this)
        notificationManager = Az80NotificationManager(this)

        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            val probeReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val raceIdHex = intent.getStringExtra("race_id") ?: return
                    val raceId = raceIdHex.removePrefix("0x").toIntOrNull(16) ?: return
                    val payloadHex = intent.getStringExtra("payload").orEmpty()
                        .replace(" ", "")
                    val payload = if (payloadHex.isEmpty()) {
                        byteArrayOf()
                    } else {
                        payloadHex.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
                    }
                    bluetoothController.sendRawRaceCommandAsync(raceId, payload)
                }
            }
            ContextCompat.registerReceiver(
                this,
                probeReceiver,
                IntentFilter("com.az80control.DEBUG_RACE_PROBE"),
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        appScope.launch {
            combine(
                preferences.settings,
                bluetoothController.connectionState,
                bluetoothController.currentMode,
                shizukuCodecController.activeCodec,
                bluetoothController.activeCodec
            ) { settings, connState, mode, shizukuCodec, fallbackCodec ->
                listOf(
                    settings.showNotification,
                    connState,
                    mode,
                    shizukuCodec?.label ?: fallbackCodec,
                    settings
                )
            }.collect { values ->
                val showNotification = values[0] as Boolean
                val connState = values[1] as com.az80control.bluetooth.Az80BluetoothController.ConnectionState
                val mode = values[2] as com.az80control.bluetooth.Az80Protocol.LatencyMode?
                val codec = values[3] as String?
                notificationManager.update(showNotification, connState, mode, codec)

                val currentSettings = values[4] as com.az80control.data.Az80Settings
                val wantsMonitor = currentSettings.autoSwitchEnabled || currentSettings.autoCodecEnabled
                if (connState is ConnectionState.Connected && wantsMonitor) {
                    AppMonitorService.startIfEligible(this@Az80Application)
                } else if (!bluetoothController.isSwitchingMode() &&
                    (!bluetoothController.isEarbudsBluetoothConnected() || !wantsMonitor)
                ) {
                    AppMonitorService.stop(this@Az80Application)
                }
            }
        }
    }
}
