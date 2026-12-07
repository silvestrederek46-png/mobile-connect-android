package com.example.reto1prgmultimedia_dereksilvestre

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// El ViewModel actúa de intermediario entre los datos (SQLite/Red) y la pantalla (Compose)
class RepartoViewModel(context: Context) : ViewModel() {

    private val repository = RepartoRepository(context)
    private var tareaSincronizacion: Job? = null

    // --- ESTADOS OBSERVABLES POR LA INTERFAZ (Jetpack Compose) ---
    // Cuando cualquiera de estas variables cambia, la pantalla se repinta sola automáticamente
    var listaPaquetes by mutableStateOf<List<Paquete>>(emptyList())
        private set

    var destinatarioInput by mutableStateOf("")
    var telefonoInput by mutableStateOf("")
    var direccionInput by mutableStateOf("")

    var hayCobertura by mutableStateOf(true)
    var mensajeEstado by mutableStateOf("Sistema listo. Datos cargados desde SQLite local.")
        private set

    init {
        // Nada más abrir la app, cargamos lo que hubiera guardado en SQLite de sesiones anteriores
        cargarPaquetesDeBaseDeDatos()
    }

    fun cargarPaquetesDeBaseDeDatos() {
        viewModelScope.launch(Dispatchers.IO) {
            val guardados = repository.obtenerTodos()
            withContext(Dispatchers.Main) {
                listaPaquetes = guardados
            }
        }
    }

    // Guarda el formulario en SQLite en hilo secundario y actualiza la lista visual debajo
    fun registrarNuevoPaquete() {
        if (destinatarioInput.isBlank() || telefonoInput.isBlank() || direccionInput.isBlank()) {
            mensajeEstado = "Por favor, rellena Destinatario, Teléfono y Dirección antes de guardar."
            return
        }

        val dest = destinatarioInput
        val tel = telefonoInput
        val dir = direccionInput

        // Limpiamos los campos del formulario tras recoger los datos
        limpiarFormulario()

        viewModelScope.launch(Dispatchers.IO) {
            repository.insertarPaquete(dest, tel, dir)
            val actualizados = repository.obtenerTodos()

            withContext(Dispatchers.Main) {
                listaPaquetes = actualizados
                mensajeEstado = "Paquete para '$dest' guardado en SQLite local."
            }

            // Intentamos sincronizar con el servidor en segundo plano
            sincronizarPendientesConServidor()
        }
    }

    fun limpiarFormulario() {
        destinatarioInput = ""
        telefonoInput = ""
        direccionInput = ""
    }

    // =========================================================================================
    // 1. El botón de la tarjeta llama a esta función pasando el ID del paquete.
    // 2. En un hilo secundario (Dispatchers.IO) actualizamos SQLite poniendo entregado = 1.
    // 3. Recargamos la lista en 'listaPaquetes'. Al ser un 'mutableStateOf', Compose detecta
    //    el cambio y repinta la etiqueta de la tarjeta de NARANJA (Pendiente) a VERDE (Entregado).
    // =========================================================================================
    fun marcarPaqueteComoEntregado(paquete: Paquete) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.actualizarEstadoEntregado(paquete.id)
            val actualizados = repository.obtenerTodos()

            withContext(Dispatchers.Main) {
                listaPaquetes = actualizados
                mensajeEstado = "Paquete #${paquete.id} marcado como ENTREGADO en SQLite."
            }

            // Tras guardar en local (Offline-First), intentamos sincronizar con el servidor
            sincronizarPendientesConServidor()
        }
    }

    // Recorre en un hilo secundario los paquetes que aún no están sincronizados y los sube por HTTPS
    fun sincronizarPendientesConServidor() {
        if (tareaSincronizacion?.isActive == true) return

        tareaSincronizacion = viewModelScope.launch(Dispatchers.IO) {
            val pendientesSync = repository.obtenerTodos().filter { !it.sincronizado }
            if (pendientesSync.isEmpty()) {
                withContext(Dispatchers.Main) {
                    mensajeEstado = "Todo está sincronizado con el servidor central."
                }
                return@launch
            }

            var subidosConExito = 0
            for (paquete in pendientesSync) {
                val ok = repository.enviarPaqueteAlServidor(paquete)
                if (ok) {
                    repository.marcarComoSincronizado(paquete.id)
                    subidosConExito++
                }
            }

            val listaFinal = repository.obtenerTodos()
            withContext(Dispatchers.Main) {
                listaPaquetes = listaFinal
                mensajeEstado = if (subidosConExito == pendientesSync.size) {
                    "Sincronización HTTPS completada ($subidosConExito paquete/s subidos - HTTP 201)."
                } else {
                    "Sin cobertura: datos protegidos en SQLite local. Se subirán al recuperar red."
                }
            }
        }
    }

    fun actualizarEstadoRed(conectado: Boolean) {
        hayCobertura = conectado
        if (conectado) {
            sincronizarPendientesConServidor()
        } else {
            mensajeEstado = "Modo sin cobertura activo: trabajando 100% sobre SQLite local."
        }
    }

    // Libera hilos de red cuando la app pasa a segundo plano (Ahorro de batería)
    fun cancelarTareasEnSegundoPlano() {
        tareaSincronizacion?.cancel()
    }

    fun cerrarBaseDeDatos() {
        repository.close()
    }
}
