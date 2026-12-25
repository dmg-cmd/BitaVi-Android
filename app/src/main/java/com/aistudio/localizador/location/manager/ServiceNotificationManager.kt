package com.aistudio.localizador.location.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.aistudio.localizador.MainActivity
import com.aistudio.localizador.R
import com.aistudio.localizador.location.LocationService

class ServiceNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "location_tracking_channel_v2"
        private const val LEGACY_CHANNEL_ID = "location_tracking_channel"
        const val NOTIFICATION_ID = 1205
        private const val COLOR_TRACKING_GREEN = 0xFF22C55E.toInt()
        private const val COLOR_PAUSED_AMBER = 0xFFEAB308.toInt()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = context.getString(R.string.notification_service_title)
            val descriptionText = context.getString(R.string.notification_service_description)
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            // Eliminar el canal anterior para que el cambio a IMPORTANCE_DEFAULT silencioso aplique al actualizar
            notificationManager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            val channel = NotificationChannel(CHANNEL_ID, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = descriptionText
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun buildNotification(
        title: String,
        content: String,
        isTracking: Boolean = false,
        startTimeMillis: Long = 0L
    ): Notification {
        createNotificationChannel()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context, 0, openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val promotedExtras = Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
            if (!isTracking || startTimeMillis <= 0L) {
                putString("android.shortCriticalText", if (isTracking) "Ruta" else "BitaVi")
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(if (isTracking) R.drawable.ic_status_play else R.drawable.ic_status_paused)
            .setColor(if (isTracking) COLOR_TRACKING_GREEN else COLOR_PAUSED_AMBER)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(if (isTracking) NotificationCompat.CATEGORY_NAVIGATION else NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addExtras(promotedExtras)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            builder.setSilent(true)
        }

        if (isTracking) {
            val stopIntent = Intent(context, LocationService::class.java).apply {
                action = LocationService.ACTION_STOP
            }
            val stopPendingIntent = PendingIntent.getService(
                context, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Detener y Guardar",
                stopPendingIntent
            )
            if (startTimeMillis > 0L) {
                builder.setWhen(startTimeMillis)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
            }
        } else {
            builder.setShowWhen(false)
                .setUsesChronometer(false)
        }

        return builder.build()
    }
}
