# Informe de Verificación: Rutas en Reposo y Punto Existente Intacto (v3.4.2-RC1)

**Fecha:** 2026-12-17 20:30  
**Versión desplegada:** `v3.4.2-RC1` (`versionCode = 39`, `versionName = "3.4.2"`)

## 1. Problema Resuelto
Cuando el usuario permanecía detenido en un lugar con deriva GPS o transiciones de actividad, el sistema podía iniciar o conservar una ruta en reposo y sobrescribir el comentario/marca de tiempo de un punto guardado cercano.

## 2. Cambios Aplicados
- **Respaldos previos:** `RESPALDO_ANTERIOR/20261217_2030_*`.
- **[`AppConstants.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/util/AppConstants.kt):** `STATIONARY_ROUTE_MAX_RADIUS_METERS = 50.0`, `STOP_FAVORITE_DEDUP_RADIUS_METERS = 60.0` y `AUTO_START_ACCURACY_MULTIPLIER = 1.5`.
- **[`RouteRepository.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/data/repository/RouteRepository.kt):**
  - `stopActiveRoute()` detecta rutas sin waypoints con radio máximo `< 50 m` o distancia `< 25 m`, registra el punto de parada si no existe ninguno cercano, purga por completo la ruta estacionaria y retorna `false`.
  - `recordOrAccumulateStopFavorite()` comprueba favoritos en un radio de `60 m` mediante `haversineMeters()` puro y, si ya existe uno, lo devuelve sin insertar ni modificar nada.
- **[`AutoTrackingManager.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/manager/AutoTrackingManager.kt), [`LocationPersistenceDelegate.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/delegate/LocationPersistenceDelegate.kt) y [`LocationService.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/location/LocationService.kt):**
  - Validación de desplazamiento superior a `max(25 m, accuracy * 1.5)`.
  - `handleAutoStartFromTransition()` delega a `startPassiveTracking()` para validar desplazamiento real antes de crear ruta.
  - `rotateDailyRoute()` evita abrir nuevas rutas cuando el usuario está detenido, y las notificaciones al reloj solo se envían si `stopActiveRoute()` guardó una ruta real (`true`).
- **Sincronización de versión y guías:** [`build.gradle.kts`](file:///g:/Sandbox/BitaVi-Android/app/build.gradle.kts), [`TopBarLocalizador.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/TopBarLocalizador.kt), [`BrandWatermark.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/BrandWatermark.kt), [`README.md`](file:///g:/Sandbox/BitaVi-Android/README.md) y [`GUIA_USUARIO.md`](file:///g:/Sandbox/BitaVi-Android/Documentacion/GUIA_USUARIO.md).

## 3. Verificación
- **Pruebas añadidas:** [`RouteRepositoryStopLogicTest.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/test/java/com/aistudio/localizador/data/repository/RouteRepositoryStopLogicTest.kt) (5 casos) y ampliación de [`AutoTrackingManagerTest.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/test/java/com/aistudio/localizador/location/manager/AutoTrackingManagerTest.kt) (+1 caso).
- `.\gradlew.bat testDebugUnitTest assembleDebug`: `BUILD SUCCESSFUL` en 2m 44s (**157 pruebas ejecutadas** en 33 suites, **0 fallos, 0 errores, 0 omitidos**).
