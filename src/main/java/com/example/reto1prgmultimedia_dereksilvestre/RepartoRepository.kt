package com.example.reto1prgmultimedia_dereksilvestre

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.URL
import javax.net.ssl.HttpsURLConnection

// Estructura de datos de cada paquete
data class Paquete(
    val id: Int,
    val destinatario: String,
    val telefono: String,
    val direccion: String,
    val entregado: Boolean,
    val sincronizado: Boolean
)

class RepartoRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "mobile_connect_repartos.db", null, 1) {

    private val TAG = "MobileConnect_Data"

    override fun onCreate(db: SQLiteDatabase) {
        // Tabla SQLite local. Los booleanos se guardan como INTEGER (0 = false, 1 = true)
        db.execSQL(
            """
            CREATE TABLE paquetes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                destinatario TEXT NOT NULL,
                telefono TEXT NOT NULL,
                direccion TEXT NOT NULL,
                entregado INTEGER DEFAULT 0,
                sincronizado INTEGER DEFAULT 0
            )
            """.trimIndent()
        )

        // Insertamos un paquete de ejemplo inicial apuntando al emulador 5554
        val inicial = ContentValues().apply {
            put("destinatario", "Cliente Prueba (Emulador)")
            put("telefono", "5554")
            put("direccion", "Av. Principal 10, Piso 2")
            put("entregado", 0)
            put("sincronizado", 0)
        }
        db.insert("paquetes", null, inicial)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS paquetes")
        onCreate(db)
    }

    // --- OPERACIONES CRUD EN BASE DE DATOS LOCAL (SQLite) ---

    // Lee todos los paquetes guardados al arrancar la app o al actualizar un estado
    @Synchronized
    fun obtenerTodos(): List<Paquete> {
        val lista = mutableListOf<Paquete>()
        val cursor = readableDatabase.rawQuery("SELECT * FROM paquetes ORDER BY id DESC", null)

        cursor.use {
            while (it.moveToNext()) {
                lista.add(
                    Paquete(
                        id = it.getInt(it.getColumnIndexOrThrow("id")),
                        destinatario = it.getString(it.getColumnIndexOrThrow("destinatario")),
                        telefono = it.getString(it.getColumnIndexOrThrow("telefono")),
                        direccion = it.getString(it.getColumnIndexOrThrow("direccion")),
                        entregado = it.getInt(it.getColumnIndexOrThrow("entregado")) == 1,
                        sincronizado = it.getInt(it.getColumnIndexOrThrow("sincronizado")) == 1
                    )
                )
            }
        }
        return lista
    }

    // Guarda un paquete nuevo creado desde el formulario (nace como Pendiente: entregado = 0)
    @Synchronized
    fun insertarPaquete(destinatario: String, telefono: String, direccion: String) {
        val values = ContentValues().apply {
            put("destinatario", destinatario.trim())
            put("telefono", telefono.trim())
            put("direccion", direccion.trim())
            put("entregado", 0)
            put("sincronizado", 0)
        }
        writableDatabase.insert("paquetes", null, values)
    }

    // Cambia el estado en SQLite de Pendiente (0) a Entregado (1)
    @Synchronized
    fun actualizarEstadoEntregado(idPaquete: Int) {
        val values = ContentValues().apply {
            put("entregado", 1)
            put("sincronizado", 0) // Al cambiar su estado, requiere sincronizarse con la central
        }
        writableDatabase.update("paquetes", values, "id = ?", arrayOf(idPaquete.toString()))
    }

    // Marca que el servidor central ya recibió los datos de este paquete
    @Synchronized
    fun marcarComoSincronizado(idPaquete: Int) {
        val values = ContentValues().apply {
            put("sincronizado", 1)
        }
        writableDatabase.update("paquetes", values, "id = ?", arrayOf(idPaquete.toString()))
    }

    // --- SINCRONIZACIÓN HTTPS CON EL SERVIDOR (JSON POST) ---

    // Envía un paquete al servidor mediante POST con un objeto JSON (pares atributo-valor)
    fun enviarPaqueteAlServidor(paquete: Paquete): Boolean {
        var conexion: HttpsURLConnection? = null
        return try {
            val url = URL("https://jsonplaceholder.typicode.com/posts")
            conexion = (url.openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000 // Máximo 5 seg de espera si el repartidor tiene mala cobertura
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            // Construimos el archivo JSON de texto plano con los datos del reparto
            val jsonEnvio = JSONObject().apply {
                put("idPaquete", paquete.id)
                put("destinatario", paquete.destinatario)
                put("telefono", paquete.telefono)
                put("direccion", paquete.direccion)
                put("estado", if (paquete.entregado) "ENTREGADO" else "PENDIENTE")
            }.toString()

            OutputStreamWriter(conexion.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(jsonEnvio)
                writer.flush()
            }

            val codigoHttp = conexion.responseCode
            Log.d(TAG, "Paquete #${paquete.id} sincronizado -> Respuesta HTTP: $codigoHttp")
            codigoHttp in 200..299 // Devuelve true si el servidor respondió OK (200 o 201)

        } catch (e: Exception) {
            // Si no hay internet, capturamos el fallo sin romper la app. Queda a salvo en SQLite.
            Log.w(TAG, "Sin conexión para sincronizar paquete #${paquete.id}: ${e.message}")
            false
        } finally {
            conexion?.disconnect() // Liberamos el socket de red para no gastar batería
        }
    }
}