# Walkthrough — Geocodificación Automática Exclusiva por Wi-Fi (v3.3.5-RC1)

**Fecha:** 2026-12-10 12:45  
**Versión desplegable:** `3.3.5` (`versionCode = 32`, `v3.3.5-RC1`)

---

## Resumen de Cambios

Se implementó la revisión automática de puntos guardados con dirección, ciudad o país desconocidos exclusivamente cuando el dispositivo se conecta a una red Wi-Fi, bloqueando el uso de datos móviles durante la geocodificación y permitiendo que el proceso se dispare en segundo plano con WorkManager incluso con la aplicación cerrada.

### 1. Bloqueo Estricto de Datos Móviles en Geocodificación
- **`app/src/main/java/com/aistudio/localizador/ui/GeocoderUseCase.kt`**:
  - Se agregó `isWifiConnected()`, que verifica `TRANSPORT_WIFI`, `!TRANSPORT_CELLULAR` y `NET_CAPABILITY_INTERNET`.
  - `fetchLocationDetails()` y `fetchAddress()` verifican `isWifiConnected()` antes de consultar tanto el `Geocoder` nativo del sistema como el servicio REST de Nominatim (`RetrofitClient.nominatimApi`), devolviendo el fallback offline (`GPS: lat, lon`, `"Desconocido"`, `"Desconocida"` o `null`) si no hay Wi-Fi exclusivo.

### 2. Revisión Integral de Todos los Puntos Desconocidos
- **`app/src/main/java/com/aistudio/localizador/domain/usecase/WifiGeocodeFavoritesUseCase.kt`**:
  - Se amplió el criterio de selección mediante `hasGenericName()`, `hasUnresolvedAddress()`, `hasUnresolvedCountry()`, `hasUnresolvedCity()` e `isPendingGeocode()` para incluir paradas automáticas, puntos rápidos en ruta (`Punto en Ruta...` / `Ubicacion en ruta...`), puntos manuales con coordenadas `GPS:` o sin dirección/ciudad/país, y puntos parcialmente resueltos.
  - Se protegió la ejecución concurrente con un `Mutex` (`executionMutex.tryLock()`).
  - Se conservan los nombres personalizados asignados por el usuario (solo se reemplaza el título cuando `hasGenericName(fav)` es verdadero).
  - Se reforzó `isWifiConnected()` y `registerWifiCallback()` para no operar bajo datos celulares y detener el lote inmediatamente si se pierde el Wi-Fi.

### 3. Sincronización en Segundo Plano con WorkManager (Solo Wi-Fi)
- **`gradle/libs.versions.toml` y `app/build.gradle.kts`**: Se incorporó `androidx.work:work-runtime-ktx:2.10.0`.
- **`app/src/main/java/com/aistudio/localizador/domain/worker/WifiGeocodeWorker.kt`**: `CoroutineWorker` con Hilt EntryPoint que valida Wi-Fi exclusivo antes y después del lote, ejecuta `WifiGeocodeFavoritesUseCase.execute()` y reprograma con `Result.retry()` si falta Wi-Fi o se interrumpe a mitad del lote.
- **`app/src/main/java/com/aistudio/localizador/domain/worker/WifiGeocodeScheduler.kt`**: Programa trabajo único (`bitavi_wifi_geocode_pending_points`, política `ExistingWorkPolicy.KEEP`) con restricción `NetworkType.UNMETERED` (y `NetworkRequest` con `TRANSPORT_WIFI` en Android 9+).
- **Puntos de programación automática**:
  - `LocalizadorApplication.kt` (`onCreate`)
  - `BootAutoTrackingReceiver.kt` (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`)
  - `ShortStopMarkManager.kt` + `LocationModule.kt` (al persistir paradas automáticas)
  - `RouteViewModel.kt` (`init`, `saveSpecificLocation` y `addQuickFavoriteFromTracking`)

### 4. Sincronización de Versión y Documentación
- `app/build.gradle.kts`: `versionCode = 32`, `versionName = "3.3.5"`
- `TopBarLocalizador.kt`: `"Infraestructura Suite — v3.3.5-RC1"`
- `BrandWatermark.kt`: `version: String = "v3.3.5-RC1"`
- `README.md`: título actualizado a `v3.3.5`
- `Documentacion/HISTORIAL_CAMBIOS.md`: entrada cronológica agregada
- Respaldos previos guardados en `RESPALDO_ANTERIOR/20261210_*`

---

## Verificación Ejecutada

1. **Pruebas unitarias específicas (`GeocoderUseCaseTest`, `WifiGeocodeFavoritesUseCaseTest`, `ShortStopMarkManagerTest`, `AddFavoriteFromTrackingUseCaseTest`)**: `BUILD SUCCESSFUL` (0 fallos).
2. **Suite completa (`.\gradlew.bat testDebugUnitTest assembleDebug`)**: `BUILD SUCCESSFUL in 2m 4s` (0 fallos, compilación APK debug exitosa sin advertencias en los archivos nuevos o modificados).
