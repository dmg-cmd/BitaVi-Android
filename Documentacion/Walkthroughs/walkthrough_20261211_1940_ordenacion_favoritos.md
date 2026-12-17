# Walkthrough: Selector Completo de Ordenación de Puntos Favoritos (`v3.3.7-RC1`)

**Fecha:** 2026-12-11  
**Versión:** `v3.3.7-RC1` (`versionCode = 34`, `versionName = "3.3.7"`)

---

## 1. Cambios Implementados

- **[GroupFavoritesByLocationUseCase.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/domain/usecase/GroupFavoritesByLocationUseCase.kt)**:
  - Añadido `enum class FavoriteSortOrder`: `DATE_DESC` (*Más recientes primero*, default), `DATE_ASC` (*Más antiguos primero*), `LOCATION_DATE_DESC` (*País y Ciudad (recientes)*) y `LOCATION_ALPHA` (*País y Ciudad (A–Z)*).
  - Actualizado `invoke(locations, sortOrder)` para soportar ordenación por fecha más reciente en países, ciudades y favoritos dentro de cada grupo, y añadido `sortFlat(locations, sortOrder)` para la lista cronológica directa.
- **[PreferencesManager.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/PreferencesManager.kt)** y **[RouteViewModel.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/RouteViewModel.kt)**:
  - Persistencia en SharedPreferences (`favorite_sort_order`, predeterminado `"DATE_DESC"`).
  - Flujos `favoriteSortOrder`, `groupedFavorites` y `sortedFlatFavorites` en `RouteViewModel` con `updateFavoriteSortOrder()`.
- **[SavedLocationsList.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/screens/saved/SavedLocationsList.kt)** y **[SavedLocationsScreen.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/screens/SavedLocationsScreen.kt)**:
  - Renderizado directo `flatLocations` en `SavedLocationsList` cuando el criterio activo no es agrupado.
  - Botón `SwapVert` con `DropdownMenu` en `TopAppBar`, indicador superior `"Orden: <criterio>"` clicable y ocultación automática de *Contraer/Expandir todo* en modos planos.
- **Respaldos y Sincronización de Versión (`v3.3.7-RC1`)**:
  - Respaldos en `RESPALDO_ANTERIOR/20261211_1940_*`.
  - Versión actualizada en [app/build.gradle.kts](file:///G:/Sandbox/BitaVi-Android/app/build.gradle.kts), [TopBarLocalizador.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/TopBarLocalizador.kt), [BrandWatermark.kt](file:///G:/Sandbox/BitaVi-Android/app/src/main/java/com/aistudio/localizador/ui/components/BrandWatermark.kt) y [README.md](file:///G:/Sandbox/BitaVi-Android/README.md).

---

## 2. Verificación Ejecutada

| Verificación | Comando | Resultado Observado |
|---|---|---|
| **Suite Unitaria Completa** | `.\gradlew.bat testDebugUnitTest assembleDebug` | `BUILD SUCCESSFUL` (`143` tests, `0` fallos, `0` omitidos) |
| **`GroupFavoritesByLocationUseCaseTest`** | Incluido en `testDebugUnitTest` | `5` tests pasados (`0` fallos) |
| **`SavedLocationsListTest`** | Incluido en `testDebugUnitTest` | `5` tests pasados (`0` fallos) |
| **Compilación APK Debug** | `.\gradlew.bat testDebugUnitTest assembleDebug` | `BUILD SUCCESSFUL` en `2m 17s` (`app/build/outputs/apk/debug/app-debug.apk`) |
