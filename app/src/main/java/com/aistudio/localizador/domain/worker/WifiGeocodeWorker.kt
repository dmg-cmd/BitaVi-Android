package com.aistudio.localizador.domain.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aistudio.localizador.domain.usecase.WifiGeocodeFavoritesUseCase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Worker de segundo plano encargado de completar direcciones, ciudades y países
 * de los puntos guardados pendientes únicamente cuando hay conexión Wi-Fi exclusiva.
 */
class WifiGeocodeWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WifiGeocodeWorkerEntryPoint {
        fun wifiGeocodeFavoritesUseCase(): WifiGeocodeFavoritesUseCase
    }

    companion object {
        private const val TAG = "WifiGeocodeWorker"
    }

    override suspend fun doWork(): Result {
        return try {
            val entryPoint = EntryPointAccessors.fromApplication(
                applicationContext,
                WifiGeocodeWorkerEntryPoint::class.java
            )
            val useCase = entryPoint.wifiGeocodeFavoritesUseCase()

            if (!useCase.isWifiConnected()) {
                Log.d(TAG, "Sin Wi-Fi exclusivo disponible al iniciar el worker; reprogramando.")
                return Result.retry()
            }

            val updatedCount = useCase.execute()
            val hasPending = useCase.hasPendingLocations()

            if (!useCase.isWifiConnected() && hasPending) {
                Log.w(TAG, "Se perdió la conexión Wi-Fi durante el lote; reprogramando pendientes.")
                return Result.retry()
            }

            if (hasPending && updatedCount == 0 && runAttemptCount < 3) {
                Log.w(TAG, "Quedan elementos pendientes en geocode_queue tras el lote; reprogramando reintento.")
                return Result.retry()
            }

            Log.i(TAG, "Sincronización Wi-Fi en segundo plano finalizada: $updatedCount puntos actualizados.")
            Result.success()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Base de datos cifrada aún no inicializada; omitiendo ejecución en segundo plano: ${e.message}")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Error en WifiGeocodeWorker: ${e.message}", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
