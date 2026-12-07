package com.example.reto1prgmultimedia_dereksilvestre


import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class MainActivity : ComponentActivity() {

    private val TAG = "MobileConnect_Lifecycle"
    private val ACTION_SMS_ENVIADO = "com.example.mobileconnect.SMS_ENVIADO"

    private lateinit var viewModel: RepartoViewModel
    private lateinit var connectivityManager: ConnectivityManager

    private var paqueteEsperandoPermisoSms: Paquete? = null
    private var monitorRedActivo = false
    private var receptorSmsActivo = false

    // Monitor que detecta en vivo si el repartidor entra o sale de una zona sin cobertura
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            runOnUiThread { viewModel.actualizarEstadoRed(true) }
        }

        override fun onLost(network: Network) {
            runOnUiThread { viewModel.actualizarEstadoRed(false) }
        }
    }

    // Receptor que confirma si la antena móvil consiguió enviar el SMS o dio error
    private val smsResultadoReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val cliente = intent?.getStringExtra("CLIENTE") ?: "cliente"
            val aviso = when (resultCode) {
                Activity.RESULT_OK -> "SMS entregado a la red móvil para $cliente"
                SmsManager.RESULT_ERROR_NO_SERVICE -> "Fallo SMS: Sin cobertura de telefonía"
                SmsManager.RESULT_ERROR_RADIO_OFF -> "Fallo SMS: Modo avión activado"
                else -> "Petición de SMS procesada (Código $resultCode)"
            }
            Log.d("MobileConnect_SMS", "Resultado antena -> $aviso (resultCode=$resultCode)")
            Toast.makeText(this@MainActivity, aviso, Toast.LENGTH_SHORT).show()
        }
    }

    // Diálogo oficial de Android para solicitar permiso de SMS en tiempo de ejecución
    private val lanzadorPermisoSms = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { concedido ->
        val paquete = paqueteEsperandoPermisoSms
        if (concedido && paquete != null) {
            dispararEnvioSms(paquete)
        } else {
            Toast.makeText(
                this,
                "Permiso denegado: no se puede enviar el SMS de confirmación.",
                Toast.LENGTH_LONG
            ).show()
        }
        paqueteEsperandoPermisoSms = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate: Inicializando ViewModel y pantalla principal")

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        // Inicializamos el ViewModel con ViewModelProvider para que sobreviva a giros de pantalla
        viewModel = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return RepartoViewModel(applicationContext) as T
                }
            }
        )[RepartoViewModel::class.java]

        setContent {
            MaterialTheme {
                PantallaGestionRepartos(
                    viewModel = viewModel,
                    onEnviarSmsClick = { paquete -> comprobarPermisoYEnviarSms(paquete) }
                )
            }
        }
    }

    // --- CICLO DE VIDA PARA AHORRO DE BATERÍA Y MEMORIA  ---

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onStart() {
        super.onStart()
        Log.d(TAG, "onStart: App visible. Activando sensores de red y receptor SMS.")

        // Comprobamos el estado real de la red al abrir la app (por si ya arranca en Modo Avión)
        val redActiva = connectivityManager.activeNetwork
        val capacidades = connectivityManager.getNetworkCapabilities(redActiva)
        val tieneInternet = capacidades?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        viewModel.actualizarEstadoRed(tieneInternet)

        // 1. Registramos el monitor sobre la red predeterminada (evita falsos cortes al cambiar entre 3G y Wi-Fi)
        if (!monitorRedActivo) {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            monitorRedActivo = true
        }
        // 2. Registramos el BroadcastReceiver del SMS
        if (!receptorSmsActivo) {
            val filter = IntentFilter(ACTION_SMS_ENVIADO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(smsResultadoReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(smsResultadoReceiver, filter)
            }
            receptorSmsActivo = true
        }
    }

    override fun onStop() {
        super.onStop()
        // Justificación RA 1: Al minimizar la app, liberamos el monitor de red, el receptor de SMS
        // y las corrutinas activas para no gastar batería ni memoria RAM en segundo plano.
        Log.d(TAG, "onStop: App en segundo plano. Liberando recursos y oyentes para ahorrar batería.")

        if (monitorRedActivo) {
            connectivityManager.unregisterNetworkCallback(networkCallback)
            monitorRedActivo = false
        }
        if (receptorSmsActivo) {
            unregisterReceiver(smsResultadoReceiver)
            receptorSmsActivo = false
        }
        viewModel.cancelarTareasEnSegundoPlano()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            Log.d(TAG, "onDestroy: Cierre definitivo. Cerrando conexión con SQLite.")
            viewModel.cerrarBaseDeDatos()
        }
    }

    // --- GESTIÓN DE PERMISOS Y ENVÍO DE SMS  ---

    private fun comprobarPermisoYEnviarSms(paquete: Paquete) {
        val permisoOk = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED

        Log.d("MobileConnect_SMS", "Clic en Enviar SMS -> Paquete #${paquete.id} | Tel: ${paquete.telefono} | Permiso concedido: $permisoOk")

        if (permisoOk) {
            dispararEnvioSms(paquete)
        } else {
            paqueteEsperandoPermisoSms = paquete
            lanzadorPermisoSms.launch(Manifest.permission.SEND_SMS)
        }
    }

    private fun dispararEnvioSms(paquete: Paquete) {
        try {
            val smsManager = getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            val mensaje = "MobileConnect: Hola ${paquete.destinatario}, confirmamos que tu paquete en ${paquete.direccion} ha sido entregado."

            val intentConfirmacion = Intent(ACTION_SMS_ENVIADO).apply {
                setPackage(packageName)
                putExtra("CLIENTE", paquete.destinatario)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                paquete.id,
                intentConfirmacion,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val partes = smsManager.divideMessage(mensaje)
            val intentsEnvio = ArrayList<PendingIntent>().apply {
                repeat(partes.size) { add(pendingIntent) }
            }

            Log.d("MobileConnect_SMS", "Lanzando sendMultipartTextMessage (${partes.size} parte/s) al ${paquete.telefono}")
            smsManager.sendMultipartTextMessage(paquete.telefono, null, partes, intentsEnvio, null)
            Toast.makeText(this, "Enviando SMS al ${paquete.telefono}...", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            Log.e("MobileConnect_SMS", "Excepción al enviar SMS", e)
            Toast.makeText(this, "Error al enviar SMS: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }
}

// =========================================================================================
// CAPA DE VISTA (Jetpack Compose) - Diseño adaptado al uso del repartidor en ruta
// =========================================================================================

@Composable
fun PantallaGestionRepartos(
    viewModel: RepartoViewModel,
    onEnviarSmsClick: (Paquete) -> Unit
) {
    val paquetes = viewModel.listaPaquetes
    val totalEntregados = paquetes.count { it.entregado }
    val totalPendientes = paquetes.size - totalEntregados

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF0F4F8))
            .padding(16.dp)
    ) {
        // 1. CABECERA Y ESTADO DE COBERTURA
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Mobile Connect",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )
                Text(
                    text = "Total: ${paquetes.size} | Pendientes: $totalPendientes | Entregados: $totalEntregados",
                    fontSize = 12.sp,
                    color = Color(0xFF475569)
                )
            }

            Surface(
                color = if (viewModel.hayCobertura) Color(0xFF0D9488) else Color(0xFFDC2626),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (viewModel.hayCobertura) "ONLINE" else "SIN COBERTURA",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 2. FORMULARIO PARA REGISTRAR NUEVAS ENTREGAS EN SQLITE
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "Registrar nuevo reparto",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = Color(0xFF1E293B)
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = viewModel.destinatarioInput,
                        onValueChange = { viewModel.destinatarioInput = it },
                        label = { Text("Destinatario", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = viewModel.telefonoInput,
                        onValueChange = { viewModel.telefonoInput = it },
                        label = { Text("Teléfono (ej. 5554)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                OutlinedTextField(
                    value = viewModel.direccionInput,
                    onValueChange = { viewModel.direccionInput = it },
                    label = { Text("Dirección de entrega", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.registrarNuevoPaquete() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F766E)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Guardar en SQLite", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { viewModel.limpiarFormulario() }) {
                        Text("Limpiar")
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3. BARRA DE ESTADO Y BOTÓN DE SINCRONIZACIÓN HTTPS
        Surface(
            color = Color(0xFF1E293B),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = viewModel.mensajeEstado,
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = { viewModel.sincronizarPendientesConServidor() }) {
                    Text("Sync HTTPS", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 4. LISTADO DE ENTREGAS GUARDADAS EN SQLITE
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(paquetes, key = { it.id }) { paquete ->
                TarjetaPaquete(
                    paquete = paquete,
                    onMarcarEntregado = { viewModel.marcarPaqueteComoEntregado(paquete) },
                    onEnviarSms = { onEnviarSmsClick(paquete) }
                )
            }
        }
    }
}

@Composable
fun TarjetaPaquete(
    paquete: Paquete,
    onMarcarEntregado: () -> Unit,
    onEnviarSms: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "#${paquete.id} - ${paquete.destinatario}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Color(0xFF0F172A)
                )

                // =========================================================================
                // ETIQUETA VISUAL DE ESTADO (Lo que Rodrigo pidió localizar en el código):
                // Lee 'paquete.entregado' del ViewModel. Si es false pinta NARANJA ("PENDIENTE"),
                // y en cuanto pulsas el botón inferior cambia a true y se pinta VERDE ("ENTREGADO").
                // =========================================================================
                Surface(
                    color = if (paquete.entregado) Color(0xFFDCFCE7) else Color(0xFFFEF3C7),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = if (paquete.entregado) "ENTREGADO" else "PENDIENTE",
                        color = if (paquete.entregado) Color(0xFF15803D) else Color(0xFFB45309),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(text = "Dirección: ${paquete.direccion}", fontSize = 13.sp, color = Color(0xFF334155))
            Text(
                text = "Tel: ${paquete.telefono} • Servidor: ${if (paquete.sincronizado) "Sincronizado" else "Guardado en local"}",
                fontSize = 12.sp,
                color = Color(0xFF64748B)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Dos botones adaptados al repartidor: 1º Marcar entrega, 2º Enviar SMS
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // BOTÓN 1: Dispara 'onMarcarEntregado', que avisa al ViewModel para actualizar SQLite
                Button(
                    onClick = onMarcarEntregado,
                    enabled = !paquete.entregado,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF16A34A),
                        disabledContainerColor = Color(0xFFE2E8F0)
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (paquete.entregado) "Completado" else "Confirmar Entrega",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // BOTÓN 2: Envía el SMS de confirmación (se habilita una vez entregado el paquete)
                OutlinedButton(
                    onClick = onEnviarSms,
                    enabled = paquete.entregado,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = "Enviar SMS", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}