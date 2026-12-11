# Walkthrough: Optimización de Posicionamiento Continuo GPS y Prevención de Líneas Rectas (`v3.3.6-RC1`)

**Fecha:** 2026-12-11  
**Versión desplegable:** `v3.3.6-RC1` (`versionCode = 33`, `versionName = "3.3.6"`)  
**Origen técnico:** Diagnóstico comparativo mediante REA sobre Geo Tracker (`v5.7.2`) vs. el pipeline de ubicación de BitaVi.

---

## 1. Causas Raíz Resueltas

1. **Brecha entre odómetro (`<= 50 m`) y persistencia en Room (`<= 20 m`) en `LocationService.kt`**: en zonas urbanas o con el teléfono en el bolsillo (`21–49 m`), BitaVi sumaba distancia sin guardar puntos intermedios y unía los extremos distantes con una línea recta larga.
2. **Anclaje estacionario instantáneo en `StationaryAnchorManager.kt`**: `processStationaryState()` congelaba la coordenada con 1 sola lectura de `speed < 0.25f` m/s sin esperar permanencia temporal y sin liberarse por desplazamiento acumulado cuando `speed == 0f`.
3. **Muestreo restrictivo y bloqueos sin retorno**: solicitud al SO en `5 s / 2 m` (`RouteViewModel.kt`) y falta de recuperación temporal tras rechazos por salto en `CinematicFilterManager.kt`.
4. **Rectas sobre huecos reales en `RouteSegmenter.kt`**: unión automática de pares consecutivos distantes incluso tras pérdida prolongada de señal.

---

## 2. Cambios Implementados (Allowlist Estricta)

- **[AppConstants.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/util/AppConstants.kt)**: nuevas constantes de muestreo (`2000L` ms, `0f` m), ventana de mediana móvil (`60_000L` ms, `600` muestras, multiplicador `2.5`, piso `20.0 m`), persistencia mínima (`5.0f` m o latido cada `60_000L` ms), escape cinemático (`30_000L` ms), retardo y liberación de anclaje (`15_000L` ms / `15.0 m`), umbral de parada forzada (`50f` m) y corte de segmentos (`500.0 m`).
- **[CinematicFilterManager.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/manager/CinematicFilterManager.kt)**: agregada válvula de escape de `30 s` ante rechazos terrestres sostenidos con lectura coherente y función `isAccuracyPlausible()` basada en mediana móvil (`max(mediana * 2.5, 20.0)` acotado a `50 m` terrestre / `80 m` vuelo).
- **[StationaryAnchorManager.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/manager/StationaryAnchorManager.kt)** y **[GpsFilterPipeline.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/manager/GpsFilterPipeline.kt)**: anclaje solo tras `>= 15 s` estacionarios dentro de `15 m`, liberación automática por desplazamiento `>= 15 m` aunque `speed == 0f`, paso explícito de `timestamp` y subida del umbral de parada forzada a `50f` m.
- **[GpsLifecycleDelegate.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/delegate/GpsLifecycleDelegate.kt)**, **[RouteViewModel.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/RouteViewModel.kt)** y **[LocationService.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/LocationService.kt)**: solicitud por defecto en `2 s / 0 m` (`minUpdateIntervalMillis >= 1000L`), eliminación de la copia mutada de `location`, unificación de Capa A y Capa B mediante `isAccuracyPlausible()`, y guardado por desplazamiento `>= 5 m` o latido cada `60 s`.
- **[RouteSegmenter.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/RouteSegmenter.kt)**: omisión del segmento puente en `toGradientRouteSegments()` si `distanceMeters > 500 m` y velocidad promedio terrestre (`< 41.67 m/s`).
- **Respaldos preventivos**: generados con prefijo `20261211_1830_` en `RESPALDO_ANTERIOR/` para los 11 archivos fuente modificados.
- **Sincronización de versión (`v3.3.6-RC1`)**: actualizada en [app/build.gradle.kts](file:///G:/Sandbox/BitaVi-Android/app/build.gradle.kts), [TopBarLocalizador.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/TopBarLocalizador.kt), [BrandWatermark.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/BrandWatermark.kt) y [README.md](file:///G:/Sandbox/BitaVi-Android/README.md).

---

## 3. Verificación Real Ejecutada

| Verificación | Comando | Resultado Observado |
|---|---|---|
| **Suite Unitaria Completa** | `.\gradlew.bat testDebugUnitTest assembleDebug` | `BUILD SUCCESSFUL` (`140` tests, `0` fallos, `0` omitidos) |
| **`CinematicFilterManagerTest`** | Incluido en `testDebugUnitTest` | `12` tests pasados (`0` fallos) |
| **`GpsFilterPipelineTest`** | Incluido en `testDebugUnitTest` | `6` tests pasados (`0` fallos) |
| **`StationaryAnchorManagerTest`** | Incluido en `testDebugUnitTest` | `5` tests pasados (`0` fallos) |
| **`RouteSegmenterTest`** | Incluido en `testDebugUnitTest` | `3` tests pasados (`0` fallos) |
| **Compilación APK Debug** | `.\gradlew.bat testDebugUnitTest assembleDebug` | `BUILD SUCCESSFUL` en `2m 2s` (`app/build/outputs/apk/debug/app-debug.apk` generado) |
