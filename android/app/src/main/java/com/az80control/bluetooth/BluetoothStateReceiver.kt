package com.az80control.bluetooth

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.az80control.Az80Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Connects or disconnects the AZ80 RFCOMM control channel when the earbuds connect/disconnect.
 */
class BluetoothStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? Az80Application ?: return
        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val controller = app.bluetoothController
        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val savedAddr = app.preferences.settings.first().deviceAddress
                val target = controller.resolveTargetDevice(savedAddr) ?: return@launch
                if (device == null || !device.address.equals(target.address, ignoreCase = true)) {
                    return@launch
                }

                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> controller.connectAsync()
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> controller.disconnectAsync()
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(
                            BluetoothProfile.EXTRA_STATE,
                            BluetoothProfile.STATE_DISCONNECTED
                        )
                        if (state == BluetoothProfile.STATE_CONNECTED) {
                            controller.onA2dpReconnected()
                            app.shizukuCodecController.refreshCodecStatus(target)
                        } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                            controller.disconnectAsync()
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
