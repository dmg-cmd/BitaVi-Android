# Informe de Verificación: Corrección de Backup e Imágenes Huérfanas (v3.3.8-RC1)

**Fecha:** 2026-12-17 18:15  
**Versión desplegada en código:** `v3.3.8-RC1` (`versionCode = 35`, `versionName = "3.3.8"`)

## 1. Problema Reportado
Al generar copias de seguridad (`.zip`), aparecían imágenes de días anteriores que ya habían sido borradas (por ejemplo, al dejar solo elementos del día 15 aparecían fotos de días previos, y en el respaldo del día 16 reaparecían fotos del día 15 junto con las del 16).

## 2. Causas Raíz Identificadas
1. **Empaquetado ciego en [`BackupUseCase.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/BackupUseCase.kt):** `prepareBackup()` recorría todo `context.filesDir/images` con `listFiles()`, incluyendo copias internas antiguas que ya no estaban en la base de datos.
2. **Purga huérfana desconectada:** [`PurgeOrphanPhotosUseCase.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/domain/usecase/PurgeOrphanPhotosUseCase.kt) estaba provisto en [`AppModule.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/di/AppModule.kt), pero nunca se invocaba al borrar rutas, favoritos, limpiar datos o preparar respaldos.
3. **Eliminaciones incompletas en Room:** [`RouteDao.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/data/db/RouteDao.kt) y [`RouteRepository.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/data/repository/RouteRepository.kt) dependían solo del `CASCADE` en algunas eliminaciones y no filtraban waypoints huérfanos en `getAllReferencedPhotoPaths()`.
4. **Orden de restauración y archivo temporal:** `restoreFromZip()` procesaba `favoritos.txt` antes de extraer `images/`, no reconstruía URIs para marcadores y no purgaba fotos huérfanas tras restaurar. Además, [`MainScaffoldContainer.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/container/MainScaffoldContainer.kt) no usaba `"wt"` al escribir al destino ni eliminaba el ZIP temporal en `cacheDir`.

## 3. Cambios Aplicados
- **Respaldos previos:** Guardados en `RESPALDO_ANTERIOR/20261217_1815_*`.
- **[`RouteDao.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/data/db/RouteDao.kt) y [`RouteRepository.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/data/repository/RouteRepository.kt):**
  - Borrado explícito de `waypoints`, `location_points` y relaciones huérfanas en `deleteRoute()`, `deleteRoutes()`, `deleteSavedLocation()` y `deleteAllData()`.
  - `getAllReferencedPhotoPaths()` ahora usa `INNER JOIN routes` para descartar waypoints de rutas ya eliminadas.
- **[`PurgeOrphanPhotosUseCase.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/domain/usecase/PurgeOrphanPhotosUseCase.kt):**
  - Extracción de nombres de archivo segura para JVM (`substringBefore('?')`, `substringBefore('#')`, separadores `/` y `\`) y soporte para `.webp`.
- **[`BackupUseCase.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/BackupUseCase.kt) y [`AppModule.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/di/AppModule.kt):**
  - `prepareBackup()` ejecuta `purgeOrphanPhotosUseCase.execute()` al inicio, usa marca temporal `yyyyMMdd_HHmmss` y empaqueta únicamente los archivos presentes en `referencedImageNames` (extraídos de los favoritos y marcadores exportados).
  - `restoreFromZip()` acumula `favoritos.txt` y los procesa después de extraer `images/`, reconstruye URIs `FileProvider` tanto en favoritos como en marcadores, valida nombres contra Zip Slip y ejecuta `purgeOrphanPhotosUseCase.execute()` al finalizar.
- **[`RouteViewModel.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/RouteViewModel.kt) y [`MainScaffoldContainer.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/container/MainScaffoldContainer.kt):**
  - Ejecución automática de `purgeOrphanPhotosUseCase.execute()` en `Dispatchers.IO` tras `deleteRoute`, `deleteRoutes`, `clearAllAppData`, `deleteSavedLocation` y `cleanDuplicateFavorites`.
  - Truncado explícito `"wt"` al escribir el ZIP en SAF (con fallback) y eliminación garantizada del ZIP temporal en `finally`.
- **Sincronización de versión:** Actualizada a `v3.3.8-RC1` (`versionCode = 35`, `versionName = "3.3.8"`) en [`build.gradle.kts`](file:///g:/Sandbox/BitaVi-Android/app/build.gradle.kts), [`TopBarLocalizador.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/TopBarLocalizador.kt), [`BrandWatermark.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/BrandWatermark.kt) y [`README.md`](file:///g:/Sandbox/BitaVi-Android/README.md).

## 4. Verificación Ejecutada
- **Pruebas unitarias añadidas:** [`BackupUseCaseTest.kt`](file:///g:/Sandbox/BitaVi-Android/app/src/test/java/com/aistudio/localizador/ui/BackupUseCaseTest.kt) (4 casos: filtrado estricto por día 15, exclusión de día 15 al dejar solo día 16, respaldo sin fotos y restauración con enlace de fotos + purga de huérfanas).
- **Resultado de `.\gradlew.bat testDebugUnitTest assembleDebug`:**
  - `BUILD SUCCESSFUL` en 1m 25s.
  - **147 pruebas ejecutadas** en 32 suites (**0 fallos, 0 errores, 0 omitidos**), incluyendo las 4 pruebas de `BackupUseCaseTest`.
