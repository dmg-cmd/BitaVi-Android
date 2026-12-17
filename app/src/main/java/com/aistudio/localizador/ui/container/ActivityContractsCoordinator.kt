package com.aistudio.localizador.ui.container

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceManager

/**
 * Coordinador de Contratos y Permisos de Actividad.
 * Encapsula el registro y la solicitud escalonada de permisos sensibles
 * (Ubicación precisa, segundo plano y reconocimiento de actividad física).
 */
class ActivityContractsCoordinator(
    private val activity: FragmentActivity
) {

    private val backgroundLocationLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                Toast.makeText(activity, "Rastreo persistente activado", Toast.LENGTH_SHORT).show()
            }
        }

    private val locationPermissionLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                checkAndRequestBackgroundLocation()
            }
        }

    private val activityRecognitionPermissionLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                Toast.makeText(activity, "Reconocimiento de actividad activado para auto-arranque", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(activity, "El auto-arranque no funcionará sin este permiso", Toast.LENGTH_LONG).show()
            }
        }

    /**
     * Solicita permisos de forma escalonada al iniciar la aplicación.
     */
    fun checkAndRequestInitialPermissions() {
        // 1. Ubicación precisa en primer plano
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            checkAndRequestBackgroundLocation()
        }

        // 2. Reconocimiento de actividad física para auto-arranque (Android Q+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(activity, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
                activityRecognitionPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
            }
        }

        // 3. Permiso opcional para el indicador superior en segundo plano (punto verde / tiempo)
        val overlayDialogShown = checkAndRequestTopStatusOverlayOnce()

        // 4. Exención de optimización de batería para evitar cortes de GPS en segundo plano
        if (!overlayDialogShown) {
            checkAndRequestBatteryExemptionOnce()
        }
    }

    private fun checkAndRequestTopStatusOverlayOnce(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(activity)) return false
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        if (prefs.getBoolean("overlay_permission_prompted", false)) return false

        prefs.edit { putBoolean("overlay_permission_prompted", true) }
        AlertDialog.Builder(activity)
            .setTitle("Indicador superior de actividad")
            .setMessage("Para ver un pequeño punto verde arriba cuando BitaVi está activo en segundo plano (y el tiempo del trayecto en curso), habilita 'Mostrar sobre otras aplicaciones'.")
            .setPositiveButton("Habilitar") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${activity.packageName}")
                )
                try {
                    activity.startActivity(intent)
                } catch (_: Exception) { }
            }
            .setNegativeButton("Ahora no", null)
            .show()
        return true
    }

    private fun checkAndRequestBatteryExemptionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val powerManager = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (powerManager.isIgnoringBatteryOptimizations(activity.packageName)) return

        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        if (prefs.getBoolean("battery_optimization_prompted", false)) return

        prefs.edit { putBoolean("battery_optimization_prompted", true) }
        AlertDialog.Builder(activity)
            .setTitle("Evitar cortes en segundo plano")
            .setMessage("Para que Android no detenga el registro GPS ni el modo automático durante tus recorridos, permite que BitaVi opere sin restricciones de batería.")
            .setPositiveButton("Permitir") { _, _ ->
                try {
                    val intent = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(intent)
                } catch (_: Exception) {
                    try {
                        activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) { }
                }
            }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    /**
     * Solicita permiso de ubicación en segundo plano mostrando el rationale
     * correspondiente para cumplir con las políticas de Google Play.
     */
    fun checkAndRequestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasBackground = ContextCompat.checkSelfPermission(
                activity, Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasBackground) {
                AlertDialog.Builder(activity)
                    .setTitle("Ubicación en segundo plano")
                    .setMessage("Para grabar tus rutas con la pantalla apagada, selecciona 'Permitir todo el tiempo' en la siguiente pantalla.")
                    .setPositiveButton("Configurar") { _, _ ->
                        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    .setNegativeButton("Ahora no", null)
                    .show()
            }
        }
    }
}
