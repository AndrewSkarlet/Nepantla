package com.project.nepantla

import android.app.Activity
import android.app.RecoverableSecurityException
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

// Devuelve una función para eliminar canciones del teléfono. Nunca borra sin
// confirmación: en Android 11+ aparece el aviso del sistema ("¿Permitir que
// Nepantla elimine…?"); en versiones anteriores, un aviso propio.
@Composable
fun rememberEliminador(onListo: () -> Unit = {}): (List<Cancion>) -> Unit {
    val context = LocalContext.current
    val onListoActual by rememberUpdatedState(onListo)
    var pendientes by remember { mutableStateOf<List<Cancion>?>(null) }

    fun terminado(cuantas: Int) {
        EstadoUI.versionBiblioteca++
        onListoActual()
        Toast.makeText(
            context,
            if (cuantas == 1) "Se eliminó 1 pista" else "Se eliminaron $cuantas pistas",
            Toast.LENGTH_SHORT
        ).show()
    }

    // Guardadas: Android puede volver a crear la pantalla con su aviso encima (si la cerró por memoria, por ejemplo), y la respuesta llega a la nueva
    var cuantasPedidas by rememberSaveable { mutableStateOf(0) }
    // Android 10: las que faltan, desde la que pidió permiso. Solo sus ids: una lista larga de canciones no cabe en lo que Android guarda
    var faltan by rememberSaveable { mutableStateOf(longArrayOf()) }
    // La que ya tiene permiso. Si con él tampoco se deja borrar, no se vuelve a preguntar por ella sin fin
    var permitida by rememberSaveable { mutableStateOf<Long?>(null) }
    var seguir by remember { mutableStateOf(false) }
    val lanzador = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        when {
            // En Android 10 el aviso solo da el permiso: el archivo sigue ahí hasta que se borra otra vez
            r.resultCode == Activity.RESULT_OK && faltan.isNotEmpty() -> seguir = true
            r.resultCode == Activity.RESULT_OK -> terminado(cuantasPedidas)
            // Dijo que no a una, con otras ya borradas
            else -> { (cuantasPedidas - faltan.size).takeIf { faltan.isNotEmpty() && it > 0 }?.let(::terminado); faltan = longArrayOf() }
        }
    }

    fun borrar(ids: LongArray) {
        faltan = ids
        try {
            while (faltan.isNotEmpty()) {
                context.contentResolver.delete(UrisCanciones.de(faltan.first()), null, null)
                faltan = faltan.copyOfRange(1, faltan.size)
            }
            terminado(cuantasPedidas)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException && faltan.first() != permitida) {
                permitida = faltan.first()
                lanzador.launch(IntentSenderRequest.Builder(e.userAction.actionIntent.intentSender).build())
            } else {
                // Las de antes sí se borraron: la biblioteca tiene que enterarse
                val borradas = cuantasPedidas - faltan.size
                faltan = longArrayOf()
                if (borradas > 0) terminado(borradas)
                Toast.makeText(context, if (borradas > 0) "Las demás no se pudieron eliminar" else "No se pudieron eliminar los archivos", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(seguir) { if (seguir) { seguir = false; borrar(faltan) } }

    // Android 10 o menos: confirmación propia antes de borrar
    pendientes?.let { lista ->
        DialogoPregunta(
            if (lista.size == 1) "¿Eliminar 1 pista?" else "¿Eliminar ${lista.size} pistas?",
            "Los archivos se borrarán del teléfono. Esto no se puede deshacer.",
            "Eliminar", "Cancelar", peligro = true, onRechazar = { pendientes = null }
        ) {
            pendientes = null
            cuantasPedidas = lista.size
            permitida = null
            borrar(LongArray(lista.size) { lista[it].id })
        }
    }

    return { pedidas ->
        // Las de otro teléfono se borran allá: el panel ya no lo ofrece, salvo que vayan mezcladas con las de aquí
        val deAqui = pedidas.filterNot { com.project.nepantla.red.esUriRemota(it.uri) }
        if (deAqui.size < pedidas.size) Toast.makeText(context, "Las canciones de otro teléfono no se borran desde aquí", Toast.LENGTH_LONG).show()
        // Una pista de un disco en un solo archivo no se puede borrar sola, y borrar el archivo se llevaría las demás
        val todas = deAqui.filter { it.tramo == null }
        if (todas.size < deAqui.size) {
            Toast.makeText(context, "Esa música es parte de un disco guardado en un solo archivo: no se borra por pistas", Toast.LENGTH_LONG).show()
        }
        // Las de carpetas elegidas (fuera de MediaStore) se leen con permiso de solo lectura
        val canciones = todas.filterNot { UrisCanciones.esPropia(it.id) }
        if (canciones.size < todas.size) {
            Toast.makeText(context, "Los archivos de las carpetas elegidas (APE, WavPack, DSD…) no se borran desde Nepantla", Toast.LENGTH_LONG).show()
        }
        if (canciones.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val pedido = MediaStore.createDeleteRequest(context.contentResolver, canciones.map { it.uri })
                    cuantasPedidas = canciones.size
                    faltan = longArrayOf()
                    lanzador.launch(IntentSenderRequest.Builder(pedido.intentSender).build())
                } catch (e: Exception) {
                    Toast.makeText(context, "No se pudieron eliminar los archivos", Toast.LENGTH_SHORT).show()
                }
            } else {
                pendientes = canciones
            }
        }
    }
}
