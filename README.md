# Mobile Connect – App Android de Gestión de Repartos

Aplicación móvil nativa para Android desarrollada en **Kotlin** y **Jetpack Compose** como proyecto del módulo de Programación Multimedia y Dispositivos Móviles (2.º DAM). Simula la herramienta de trabajo de un repartidor con enfoque **Offline-First**, permitiendo registrar y confirmar entregas incluso sin conexión a Internet.

## Funcionalidades principales
- **Persistencia local (Offline-First):** Guarda todas las entregas primero en una base de datos local **SQLite** (`mobile_connect_repartos.db`), manteniendo los datos tras cerrar la app o activar el Modo Avión.
- **Interfaz reactiva y contadores en vivo:** Formulario de registro de repartos, contadores dinámicos (*Total*, *Pendientes*, *Entregados*) y tarjetas con diferenciación visual de estado (`PENDIENTE` → `ENTREGADO`).
- **Sincronización en segundo plano:** Envío de datos en formato JSON mediante peticiones `HTTPS POST` (`HttpsURLConnection`) ejecutadas en hilos secundarios (`Dispatchers.IO`) con Kotlin Coroutines para evitar bloqueos en la interfaz.
- **Gestión del ciclo de vida y ahorro de batería:** Monitorización de conectividad con `ConnectivityManager` registrada en `onStart()` y liberada en `onStop()`, junto con cierre seguro de SQLite en `onDestroy()`.
- **Confirmación por SMS:** Envío nativo de mensajes de texto mediante `SmsManager`, gestionando el permiso `SEND_SMS` en tiempo de ejecución y verificando el resultado con `BroadcastReceiver`.

## Arquitectura y estructura
El proyecto sigue el patrón **MVVM** para separar la interfaz de la lógica y los datos:
- `MainActivity.kt`: Interfaz en Jetpack Compose, gestión del ciclo de vida y permisos/envío de SMS.
- `RepartoViewModel.kt`: Estado reactivo de la pantalla y coordinación de corrutinas.
- `RepartoRepository.kt`: Operaciones CRUD en SQLite (`SQLiteOpenHelper`) y sincronización HTTPS.

## Tecnologías utilizadas
- Kotlin & Jetpack Compose
- Android Studio (verificado en emulador Android 15 / API 35)
- SQLite nativo
- Kotlin Coroutines (`Dispatchers.IO` / `Dispatchers.Main`)

## Cómo ejecutar el proyecto
1. Clona este repositorio y ábrelo en **Android Studio**.
2. Espera a que Gradle sincronice las dependencias.
3. Ejecuta la aplicación en un emulador Android (recomendado API 34 o 35) o dispositivo físico.
4. Acepta el permiso de envío de SMS cuando la app lo solicite al confirmar una entrega.

---
*Desarrollado por Derek Silvestre – Estudiante de 2.º DAM.*
