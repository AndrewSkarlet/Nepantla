package com.project.nepantla.sonda.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.project.nepantla.sonda.acceso.Acceso
import com.project.nepantla.sonda.acceso.EstadoRoot
import com.project.nepantla.sonda.acceso.EstadoShizuku
import com.project.nepantla.sonda.acceso.NivelAcceso

/** Nivel de acceso disponible y botones para pedir Shizuku o root. */
@Composable
fun TarjetaAcceso() {
    @Suppress("UNUSED_VARIABLE") val c = Acceso.cambios // redibuja cuando cambia el acceso
    val contexto = LocalContext.current
    val nivel = Acceso.nivel
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nivel de acceso: ${nivel.numero} · ${nivel.nombre}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                when (nivel) {
                    NivelAcceso.SIN_PERMISOS -> "APIs públicas y archivos legibles. Sin dumpsys: no se ve el hilo real de cada stream."
                    NivelAcceso.SHIZUKU -> "Shizuku (shell): además captura dumpsys y el hilo real de cada stream."
                    NivelAcceso.ROOT -> "Root: además captura dumpsys y el hilo real de cada stream."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            val shizuku = runCatching { Acceso.shizuku.estado }.getOrDefault(EstadoShizuku.NO_INSTALADO)
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Shizuku: ${shizuku.texto}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (shizuku in listOf(EstadoShizuku.SIN_PERMISO, EstadoShizuku.DENEGADO, EstadoShizuku.ERROR)) {
                    OutlinedButton(onClick = { Acceso.pedirShizuku() }) { Text("Pedir Shizuku") }
                }
            }
            val root = Acceso.root.estado
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Root: ${root.texto}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (root == EstadoRoot.PRESENTE || root == EstadoRoot.DENEGADO) {
                    OutlinedButton(onClick = { Acceso.pedirRoot(contexto) }) { Text("Pedir root") }
                }
            }
        }
    }
}
