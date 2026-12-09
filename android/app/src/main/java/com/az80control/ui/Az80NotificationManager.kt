package com.az80control.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import com.az80control.bluetooth.Az80BluetoothController.ConnectionState
import com.az80control.bluetooth.Az80Protocol.LatencyMode

class Az80NotificationManager(private val context: Context) {
    private val manager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AZ80 Mode Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shows the current Technics EAH-AZ80 latency mode"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildModeNotification(
        connectionState: ConnectionState,
        currentMode: LatencyMode?,
        activeCodec: String? = null
    ): Notification {
        val modeLabel = currentMode?.label ?: "Unknown"
        val statusText = when (connectionState) {
            is ConnectionState.Connected -> "Connected to ${connectionState.deviceName}"
            is ConnectionState.Connecting -> "Connecting to AZ80..."
            is ConnectionState.Disconnected -> "AZ80 Disconnected"
            is ConnectionState.Error -> connectionState.message
        }

        val tapIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val codecText = activeCodec ?: "--"
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(createStatusIcon())
            .setContentTitle("$modeLabel  •  $codecText")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(tapIntent)
            .build()
    }

    fun update(
        enabled: Boolean,
        connectionState: ConnectionState,
        currentMode: LatencyMode?,
        activeCodec: String? = null
    ) {
        if (!enabled || !hasNotificationPermission() || connectionState !is ConnectionState.Connected) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            return
        }

        manager.notify(
            NOTIFICATION_ID,
            buildModeNotification(connectionState, currentMode, activeCodec)
        )
    }

    companion object {
        private const val CHANNEL_ID = "az80_mode_status"
        const val NOTIFICATION_ID = 8080

        fun createStatusIcon(): IconCompat =
            IconCompat.createWithBitmap(renderHeadphoneStatusIcon())

        /**
         * Renders a crisp monochrome headphone icon for the Android status bar small icon.
         */
        private fun renderHeadphoneStatusIcon(): Bitmap {
            val size = 64
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 6f
                strokeCap = Paint.Cap.ROUND
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }

            // Headband arc
            val arcRect = RectF(12f, 10f, 52f, 50f)
            canvas.drawArc(arcRect, 180f, 180f, false, strokePaint)

            // Left & right ear cups
            canvas.drawRoundRect(RectF(8f, 30f, 20f, 52f), 5f, 5f, fillPaint)
            canvas.drawRoundRect(RectF(44f, 30f, 56f, 52f), 5f, 5f, fillPaint)
            return bitmap
        }
    }
}
