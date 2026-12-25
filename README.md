# BitaVi — Bitácora Táctica de Rutas & IA (`v3.4.9`)

[![Compilar y Publicar APK (BitaVi)](https://github.com/dmg-cmd/BitaVi-Android/actions/workflows/build-apk.yml/badge.svg)](https://github.com/dmg-cmd/BitaVi-Android/actions/workflows/build-apk.yml)
[![Descargar último APK](https://img.shields.io/github/v/release/dmg-cmd/BitaVi-Android?include_prereleases&label=Descargar%20APK&color=2ea44f)](https://github.com/dmg-cmd/BitaVi-Android/releases/latest)
![Android SDK](https://img.shields.io/badge/Android-SDK%2024%E2%80%9335-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10%20%7C%20Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)

**BitaVi** es una aplicación Android de seguimiento geográfico, telemetría táctica en tiempo real, gestión multimedia de lugares favoritos y análisis inteligente de rutas mediante Inteligencia Artificial (**Groq / Llama 3.3**), construida con **Clean Architecture + MVVM**, **Jetpack Compose** y base de datos cifrada con **SQLCipher**.

---

## 📥 Descarga directa del APK

> **Instalación directa sin compilar:** GitHub Actions ejecuta las pruebas unitarias, compila el APK automáticamente y lo publica para su descarga.

- 🚀 **[Descargar el último APK desde GitHub Releases](https://github.com/dmg-cmd/BitaVi-Android/releases/latest)** *(recomendado: descarga el archivo `BitaVi-v*.apk` y verifica su huella con `SHA256SUMS.txt`)*
- 🛠️ **[Ver compilaciones automáticas y artefactos recientes](https://github.com/dmg-cmd/BitaVi-Android/actions/workflows/build-apk.yml)** *(si acabas de subir cambios sin crear un tag, entra a la última ejecución exitosa y descarga el artefacto `BitaVi-APK-v...`)*

### Pasos rápidos para instalar en tu teléfono Android
1. Descarga el archivo **`.apk`** desde **[Releases](https://github.com/dmg-cmd/BitaVi-Android/releases/latest)**.
2. Ábrelo desde la barra de notificaciones o tu gestor de archivos.
3. Si Android lo solicita, habilita **"Instalar apps desconocidas"** para tu navegador o gestor de archivos.
4. Confirma la instalación y concede los permisos de **Ubicación** (y **Cámara** / **Notificaciones** cuando la app los pida).

---

## 📖 Documentación

- 📘 **[Manual de Uso Completo (`Documentacion/GUIA_USUARIO.md`)](Documentacion/GUIA_USUARIO.md)** — Guía paso a paso de todas las pantallas, modos de rastreo, favoritos, IA y copias de seguridad.
- 🧾 **[Historial de Cambios (`Documentacion/HISTORIAL_CAMBIOS.md`)](Documentacion/HISTORIAL_CAMBIOS.md)** — Registro técnico cronológico de versiones y correcciones.

---

## 🚀 Características Principales

### 🛰️ Seguimiento GPS y Telemetría Táctica
- **Ventana Superior Táctica:** muestra en vivo modo de tráfico (*Detenido*, *Caminata*, *Bicicleta*, *Vehículo*, *Vuelo*), velocidad cinemática, altitud GPS en metros, distancia geodésica al primer punto, tiempo transcurrido y atenuador de transparencia configurable (`15%–85%`).
- **Posicionamiento Continuo Adaptativo (`v3.3.6`):** muestreo cada `2 s` con filtro cinemático, mediana adaptativa de precisión, anclaje estacionario por permanencia sostenida y corte automático de segmentos cuando existen saltos terrestres mayores a `500 m`.
- **Modo Automático y Paradas Fijas (`v3.4.2`):** inicia la grabación únicamente al confirmar desplazamiento real superior al margen de error GPS, descarta rutas fantasma si permaneciste dentro de un radio de `50 m` dejando solo un punto de parada (o conservando intacto el punto existente dentro de `60 m` sin duplicar ni modificar) y pausa automáticamente tras inactividad prolongada.
- **Escala Cromática Extendida de Velocidad (`v3.4.1`):** trazado por tramos en 7 colores vivos de alto contraste (`< 2`, `2–7`, `7–20`, `20–60`, `60–100`, `100–250` y `250+ km/h`) con cartel centrado *"Velocidad en Km/h"*, ayuda interactiva sobre el significado de cada color e indicador superior en vivo sincronizado.
- **Modo Vuelo Automático:** activación aeronáutica desde `250 km/h` (con soporte continuo hasta `1200 km/h`).
- **Resumen para Reloj:** notificaciones periódicas configurables (`1m`, `3m`, `5m`, `10m`, `15m`) y avisos de proximidad **"Cerca de mí"**.
- **Mapas Multifuente (`osmdroid`):** OpenStreetMap, fotografía satelital, mapa topográfico y modo **Mapas Offline**.

### ⭐ Favoritos, Fotos y Geocodificación Wi-Fi
- **Ordenación Configurable (`v3.3.7`):** vista predeterminada *Más recientes primero*, orden cronológico inverso o agrupación por **País y Ciudad** (*recientes* o *A–Z*), con botones de *Contraer/Expandir todo*.
- **Captura Multimedia con EXIF:** asocia fotografías desde cámara o galería extrayendo coordenadas GPS y fecha directamente de los metadatos EXIF.
- **Geocodificación Automática Exclusiva por Wi-Fi (`v3.3.5`):** resuelve direcciones, ciudades y países pendientes en segundo plano mediante `WorkManager` únicamente con red Wi-Fi activa, bloqueando el uso de datos móviles.

### 📜 Historial, Experiencia e IA
- **Historial Agrupado por Días:** selección múltiple para exportar o depurar rutas por lote, análisis de tramos y **Mapa de Experiencia** con perfil altimétrico/velocidad y visor fotográfico.
- **Exportación e Importación:** compatibilidad con **GPX**, **CSV** y paquetes completos **ZIP** de BitaVi.
- **Análisis Táctico con IA (Groq — Llama 3.3):** diagnóstico de velocidades, elevación y desempeño físico.

### 🛡️ Seguridad y Copias de Seguridad Limpias (`v3.3.8`)
- **Base de Datos Cifrada:** almacenamiento local en Room protegido con **SQLCipher** y claves en **Android Keystore**, más bloqueo opcional por **Protección Biométrica**.
- **Backups ZIP Depurados (`v3.3.8`):** al preparar o restaurar un respaldo, BitaVi purga automáticamente las fotos huérfanas y empaqueta **únicamente** las imágenes que siguen referenciadas en tus rutas o favoritos vigentes, evitando que reaparezcan fotos borradas en copias de días posteriores.

---

## 🛠️ Stack Tecnológico

| Componente | Tecnología |
| :--- | :--- |
| **Lenguaje y UI** | Kotlin `2.2.10`, Jetpack Compose (BOM `2026.06.00`), Material 3 |
| **Arquitectura** | Clean Architecture + MVVM, Coroutines & StateFlow, Hilt `2.59` |
| **Persistencia y Cifrado** | Room `2.7.0`, SQLCipher `4.16.0`, Security Crypto, Biometric |
| **Tareas en Segundo Plano** | WorkManager `2.10.0`, Foreground Service de ubicación |
| **Mapas y Gráficos** | `osmdroid` `6.1.20`, MPAndroidChart `v3.1.0`, Coil `2.7.0` |
| **Red e IA** | Retrofit `2.12.0`, Moshi `1.15.2`, API Groq (Llama 3.3), Nominatim |
| **Pruebas** | JUnit 4, MockK `1.13.8`, Robolectric `4.16.1`, Roborazzi `1.59.0` |

---

## ⚙️ Compilación y Publicación Automática (CI/CD)

### Compilación local
Requisitos: **JDK 17** y **Android SDK 35** (`minSdk = 24`, `targetSdk = 35`).

```bash
# Ejecutar todas las pruebas unitarias
./gradlew testDebugUnitTest

# Compilar el APK debug
./gradlew assembleDebug

# Instalar directamente en un dispositivo conectado por ADB
./gradlew installDebug
```

> **Nota sobre API Key:** configura tu clave de Groq desde el menú lateral dentro de la app (*Configuración de IA (Groq)*). Nunca subas archivos `.env`, `local.properties`, bases de datos locales ni archivos `.jks`/`.keystore` al repositorio.

### Flujo automático en GitHub Actions
El workflow [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) se encarga de:
1. Ejecutar `./gradlew testDebugUnitTest assembleDebug` en cada `push` a `main`, `master`, `backup/**` o cualquier tag `v*`.
2. Subir el APK como artefacto descargable (`BitaVi-APK-v<versión>`) junto con `SHA256SUMS.txt`.
3. Publicar automáticamente una **GitHub Release** con descarga directa del `.apk` al etiquetar una versión (`git tag -a vX.Y.Z-RC1 -m "..." && git push origin vX.Y.Z-RC1`).

---

## ☕ Apoya el proyecto

**BitaVi** es software libre y gratuito. Si la aplicación te resultó útil, puedes apoyar su desarrollo de forma voluntaria:

* 👉 **[Invítame un café en Ko-fi](https://ko-fi.com/dmg1552)**
