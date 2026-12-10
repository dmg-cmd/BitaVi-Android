package com.aistudio.localizador.location.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import com.aistudio.localizador.domain.worker.WifiGeocodeScheduler
import com.aistudio.localizador.location.LocationService

/**
 * Receptor de arranque del sistema y actualización de paquete.
 * Reactiva el servicio en modo pasivo si el Modo Automático estaba habilitado,
 * evitando que el monitoreo quede apagado tras un reinicio del dispositivo.
 */
class BootAutoTrackingReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootAutoTracking"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        runCatching { WifiGeocodeScheduler(context.applicationContext).scheduleOnWifi() }

        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val isAutoMode = prefs.getBoolean("auto_mode", false)
        if (!isAutoMode) return

        Log.i(TAG, "Evento $action recibido con auto_mode activo. Reactivando LocationService en modo pasivo.")
        val serviceIntent = Intent(context, LocationService::class.java).apply {
            this.action = LocationService.ACTION_START_PASSIVE
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo reactivar LocationService en $action: ${e.message}")
        }
    }
}
