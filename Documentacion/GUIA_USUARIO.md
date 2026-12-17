# 📱 Manual de Uso — BitaVi (Bitácora Táctica de Rutas)

**Versión documentada:** `v3.4.2-RC1`

Bienvenido a **BitaVi**, tu bitácora táctica para grabar recorridos GPS, administrar puntos de interés con fotografías, consultar telemetría en tiempo real, analizar rutas con Inteligencia Artificial y respaldar toda tu información de forma segura.

---

## 📑 Índice

1. [Instalación y primeros pasos](#-1-instalación-y-primeros-pasos)
2. [Mapa principal y Ventana Superior Táctica](#-2-mapa-principal-y-ventana-superior-táctica)
3. [Grabación de rutas, marcadores y modos inteligentes](#-3-grabación-de-rutas-marcadores-y-modos-inteligentes)
4. [Favoritos y Puntos de Parada](#-4-favoritos-y-puntos-de-parada)
5. [Historial ("Mis Recorridos") y Mapa de Experiencia](#-5-historial-mis-recorridos-y-mapa-de-experiencia)
6. [Análisis con Inteligencia Artificial (Groq — Llama 3.3)](#-6-análisis-con-inteligencia-artificial-groq--llama-33)
7. [Copias de seguridad (Backup ZIP) y restauración](#-7-copias-de-seguridad-backup-zip-y-restauración)
8. [Seguridad, privacidad y menú lateral](#-8-seguridad-privacidad-y-menú-lateral)
9. [Atajos rápidos y solución de problemas](#-9-atajos-rápidos-y-solución-de-problemas)

---

## 📲 1. Instalación y primeros pasos

### Cómo descargar e instalar el APK desde GitHub
1. Ingresa a la página de **[Releases de BitaVi en GitHub](https://github.com/dmg-cmd/BitaVi-Android/releases/latest)**.
2. Descarga el archivo **`.apk`** correspondiente a la última versión publicada.
3. Pulsa sobre el archivo descargado para iniciar la instalación.
4. Si Android muestra el aviso de seguridad por origen externo, activa **"Permitir desde esta fuente"** (para tu navegador o gestor de archivos) y confirma **Instalar**.

### Permisos recomendados al abrir la app
- **Ubicación precisa (y "Permitir todo el tiempo" si usas Modo Automático):** necesaria para registrar recorridos en segundo plano con la pantalla apagada.
- **Notificaciones:** muestra la notificación persistente del servicio activo y los avisos de proximidad *"Cerca de mí"* o *Resumen para Reloj*.
- **Cámara y Acceso a Ubicación de Medios:** permite tomar fotos para tus marcadores/favoritos y leer coordenadas GPS + fecha desde los metadatos EXIF de imágenes existentes.
- **Contactos (opcional):** solo se solicita cuando decides importar un contacto a Favoritos.

---

## 🗺️ 2. Mapa principal y Ventana Superior Táctica

La pantalla de **Mapa** es el centro de control de BitaVi.

### Ventana Superior Táctica (Telemetría en vivo)
En la parte superior verás una tarjeta translúcida con tus métricas actuales:
- **Modo de Tráfico:** indicador dinámico (*Detenido*, *Caminata*, *Bicicleta*, *Vehículo* o *Vuelo*).
- **Velocidad:** velocidad cinemática actual en `km/h`.
- **Altura:** altitud GPS aproximada en metros (`m`).
- **Distancia al 1.º Punto:** distancia acumulada desde el inicio de la ruta activa.
- **Tiempo Activo:** duración de la sesión de grabación actual.
- **Controles rápidos superiores:**
  - **Atenuador de transparencia:** ajusta la opacidad de la tarjeta superior entre `15%` y `85%` (también configurable desde el menú lateral).
  - **Consultar ubicación actual:** geocodifica y muestra la dirección de tu posición vigente.

### Capas de mapa y controles flotantes
- Puedes alternar entre distintas capas cartográficas (**OpenStreetMap**, **Satélite**, **Topográfico**, etc.) según tu necesidad de campo.
- Si activas **Mapas Offline** en el menú lateral, BitaVi trabajará únicamente con la caché de teselas ya descargadas sin consumir datos.

---

## 🛰️ 3. Grabación de rutas, marcadores y modos inteligentes

### Grabación manual de una ruta
1. Pulsa el botón de iniciar grabación (`+` / **Grabar**) en el mapa.
2. Escribe un nombre para la ruta o conserva el nombre sugerido automáticamente con fecha y hora.
3. Confirma para comenzar. La traza se dibujará en tiempo real coloreada según tu velocidad por tramos en **7 rangos de color** (mostrados en el cartel **"Velocidad en Km/h"**; puedes tocar el cartel o abrir **Ayuda** para ver qué significa cada color):
   - **Rojo vivo (`< 2 km/h`):** Detenido / Paso muy lento.
   - **Verde esmeralda vivo (`2–7 km/h`):** Caminata.
   - **Azul brillante (`7–20 km/h`):** Bicicleta / Urbano lento.
   - **Violeta brillante (`20–60 km/h`):** Vehículo urbano.
   - **Naranja vivo (`60–100 km/h`):** Ruta / Carretera.
   - **Rosa fucsia vibrante (`100–250 km/h`):** Autopista rápida / Tren.
   - **Cian aeronáutico (`250+ km/h`):** ✈️ Vuelo.
4. Mientras grabas puedes añadir **Marcadores (Waypoints)** pulsando sobre el control correspondiente o haciendo una **pulsación prolongada en el mapa**, adjuntando título, descripción y foto.
5. Cuando termines, detén la grabación desde los controles de ruta para guardarla en tu historial.

### Modos inteligentes (menú lateral izquierdo)
- **⚡ Modo Automático:** detecta cuando te desplazas de forma sostenida (superando el margen de error GPS) para iniciar una ruta automáticamente. Si permaneciste detenido en un mismo lugar (sin salir de un radio de `50 m` ni añadir marcadores manuales), la ruta se descarta automáticamente para no ensuciar tu historial y queda únicamente el punto de parada; si ya había un punto guardado dentro de `60 m`, BitaVi lo deja intacto sin agregar otro encima.
- **✈️ Modo Vuelo Automático:** al alcanzar o superar `250 km/h` con ascenso sostenido, adapta el filtro cinemático para trazar vuelos comerciales de forma continua hasta `1200 km/h`.
- **📍 Avisos "Cerca de mí":** emite una alerta cuando te aproximas a uno de tus lugares guardados.
- **⌚ Resumen para Reloj:** envía resúmenes periódicos de telemetría (configurables cada `1m`, `3m`, `5m`, `10m` o `15m`) ideales para visualizar en tu smartwatch.

---

## ⭐ 4. Favoritos y Puntos de Parada

En la pestaña **Favoritos** se almacenan tanto los lugares que guardas manualmente como los **Puntos de Parada** detectados automáticamente (identificados con color naranja).

### Cómo agregar un favorito
- **Desde el Mapa o GPS actual:** guarda tu coordenada actual o toca prolongadamente un punto del mapa, añade nombre, comentario, color y foto.
- **Desde una fotografía de la galería:** al seleccionar una imagen con metadatos EXIF, BitaVi extrae automáticamente su latitud, longitud y fecha de captura para ubicar el lugar.
- **Desde tus Contactos:** importa nombre, teléfono, correo y dirección desde tu agenda.

### Organización, ordenación y visor fotográfico
- **Selector de ordenación (icono de flechas en la barra superior):**
  - *Más recientes primero* (opción predeterminada: muestra arriba el último favorito agregado).
  - *Más antiguos primero*.
  - *Agrupados por País y Ciudad (recientes o A–Z)*.
- **Contraer / Expandir todo:** en los modos agrupados, pliega o despliega todos los países y ciudades con un solo toque.
- **Visor en alta definición:** toca la miniatura de cualquier tarjeta para ampliar la fotografía a pantalla completa con zoom.
- **Geocodificación automática por Wi-Fi:** si guardaste un punto sin conexión y quedó con dirección, ciudad o país *Desconocido*, BitaVi lo resolverá automáticamente en segundo plano la próxima vez que te conectes a una red **Wi-Fi**, sin gastar datos móviles.

---

## 📜 5. Historial ("Mis Recorridos") y Mapa de Experiencia

En **Historial** encontrarás todas tus rutas agrupadas por fecha:

- **Contraer / Expandir fechas:** organiza rápidamente recorridos antiguos o recientes.
- **Selección múltiple:** mantén presionada una ruta para activar la selección por lotes y **eliminar** o **exportar** varias rutas a la vez.
- **Detalle de ruta y análisis de tramos:** al abrir una ruta puedes inspeccionar métricas totales, seleccionar tramos específicos para calcular estadísticas parciales, cambiar su color o renombrarla.
- **Mapa de Experiencia:** visualiza el trayecto completo junto con la galería geolocalizada de las fotografías tomadas en ese viaje.
- **Exportar e importar rutas:**
  - **GPX:** compatible con Google Earth, Strava y visores GPS estándar.
  - **CSV:** hoja de cálculo con marca de tiempo, coordenadas, altitud y velocidad punto a punto.
  - **ZIP de ruta:** paquete completo con trazado, marcadores, favoritos asociados y fotografías.

---

## 🤖 6. Análisis con Inteligencia Artificial (Groq — Llama 3.3)

BitaVi puede analizar tus recorridos utilizando la API de Groq (**Llama 3.3**):

1. Abre el menú lateral y entra en **Configuración de IA (Groq)**.
2. Pega tu API Key de Groq y guárdala (se almacena cifrada con Android Keystore).
3. Entra al detalle de cualquier ruta grabada y ejecuta el **Análisis IA** para obtener un informe detallado de velocidades, ritmo, desniveles y comportamiento del trayecto.

---

## 💾 7. Copias de seguridad (Backup ZIP) y restauración

Desde el menú lateral izquierdo dispones de tres herramientas de respaldo y limpieza:

### Crear una copia de seguridad (`Respaldo en Drive / Carpeta`)
1. Abre el menú lateral y pulsa **Respaldo en Drive / Carpeta**.
2. Elige la carpeta de tu teléfono o cuenta en la nube (por ejemplo, Google Drive) donde guardar el archivo `backup_AAAAMMDD_HHMM.zip`.
3. Antes de comprimir, BitaVi ejecuta una **purga automática de fotos huérfanas** y empaqueta **únicamente** las imágenes que siguen vinculadas a tus favoritos o marcadores actuales.
   - Si borraste lugares o fotos de días anteriores antes de respaldar, esas imágenes eliminadas **no volverán a aparecer** en el nuevo `.zip`.

### Restaurar una copia (`Restaurar Respaldo (ZIP)`)
1. Pulsa **Restaurar Respaldo (ZIP)** en el menú lateral y selecciona tu archivo `.zip` (o incluso un `.gpx`).
2. La aplicación extraerá las fotografías a su almacenamiento interno, restaurará favoritos, rutas, puntos y marcadores, reconstruirá los enlaces de imágenes y limpiará cualquier foto sobrante que no pertenezca a ningún registro.

### Limpiar todo el historial (`Limpiar Todo el Historial`)
- Elimina por completo todas las rutas, puntos, marcadores, favoritos y sus fotografías asociadas en almacenamiento interno (protegido por autenticación biométrica si está activa).

---

## 🛡️ 8. Seguridad, privacidad y menú lateral

- **Base de datos cifrada:** tus rutas, coordenadas y lugares se almacenan cifrados localmente mediante **SQLCipher**.
- **Protección Biométrica:** actívala desde el menú lateral para exigir huella digital o reconocimiento facial antes de abrir la aplicación o ejecutar acciones sensibles como *Limpiar Todo el Historial*.
- **Ubicación de Inicio:** define manualmente o toma tu coordenada GPS actual como punto de partida predeterminado del mapa al abrir sin señal.
- **Personalización visual:** regula en tiempo real el **Grosor del trazado** (`4 px` a `14 px`) y el **Atenuador de ventana superior** (`15%` a `85%`).

---

## ⚡ 9. Atajos rápidos y solución de problemas

### Atajos rápidos
- **1 toque en miniatura:** abre la foto a pantalla completa con zoom.
- **Pulsación larga en el mapa:** crea un marcador o favorito justo en esa coordenada.
- **Pulsación larga en una ruta del historial:** activa la selección múltiple.
- **Botón de Ayuda:** abre la referencia rápida integrada dentro de la aplicación.

### Preguntas frecuentes
- **¿Por qué algunas fotos no se actualizan en el mapa si borré una ruta?**  
  A partir de `v3.3.8-RC1`, al eliminar rutas, favoritos o duplicados se purgan automáticamente las imágenes internas que quedaron sin referencia. Si realizas un nuevo respaldo ZIP, solo incluirá las imágenes vigentes.
- **¿Por qué un lugar guardado dice "Desconocido" en país o ciudad?**  
  Cuando guardas un punto sin conexión Wi-Fi, BitaVi evita gastar datos móviles y pospone la búsqueda de dirección. Apenas te conectes a una red Wi-Fi, el trabajador en segundo plano completará automáticamente la dirección, ciudad y país.
- **La grabación se corta al apagar la pantalla:**  
  Verifica en los ajustes de Android que BitaVi tenga el permiso de ubicación en **"Permitir todo el tiempo"** y sin restricciones de ahorro de batería.

---
*BitaVi — Manual de Usuario oficial para `v3.4.2-RC1`*
