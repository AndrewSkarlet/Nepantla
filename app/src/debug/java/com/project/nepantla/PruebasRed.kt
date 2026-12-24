package com.project.nepantla

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

// ---------- Nepantla Red por adb (solo depuración) ----------
//
//   adb shell am broadcast -n com.project.nepantla/.PruebasRed --es hacer <orden> --es titulo "…"
//   adb logcat -s NepantlaPrueba
//
// enviar, guardar: la canción con ese título; con «--ez album true», su álbum. cancelar: lo que esté pasando. estado: todo
class PruebasRed : BroadcastReceiver() {
    override fun onReceive(context: Context, i: Intent) {
        fun decir(t: String) { Log.i("NepantlaPrueba", t) }
        val red = Telefonos.conexion
        val e = red.estado.value
        val datos = BibliotecaCompartida.de(context).estado.value.datos
        val titulo = i.getStringExtra("titulo")
        val album = i.getBooleanExtra("album", false)
        fun elegidas(remotas: Boolean): List<Cancion> {
            val c = datos.unicas.firstOrNull { it.titulo == titulo && (it.id in datos.remotas) == remotas } ?: return emptyList<Cancion>().also { decir("No está «$titulo»") }
            return if (album) datos.unicas.filter { it.identidadAlbum == c.identidadAlbum } else listOf(c)
        }
        when (i.getStringExtra("hacer")) {
            "enviar" -> elegidas(remotas = false).takeIf { it.isNotEmpty() }?.let { l ->
                val t = e.emparejados.firstOrNull { it.id in e.conectados } ?: return decir("No hay nadie conectado")
                decir("Enviando ${l.size} a ${t.nombre}"); red.enviar(t, l, album)
            }
            "guardar" -> elegidas(remotas = true).takeIf { it.isNotEmpty() }?.let { decir("Guardando ${it.size}"); red.guardarAqui(it, album) }
            "cancelar" -> e.envios.filterNot { it.estado.terminado }.forEach(red::cancelarEnvio)
            else -> {
                decir("conectados ${e.conectados.size} · biblioteca ${e.biblioteca?.nombre} · controlando ${e.controlando?.nombre} · propias ${datos.unicas.size - datos.remotas.size} · del otro ${datos.remotas.size}")
                e.envios.take(8).forEach { decir("${if (it.recibo) "recibo" else "envío"} «${it.titulo}» ${it.estado} ${it.hechos}/${it.total} ${(it.avance * 100).toInt()} % ${it.motivo.orEmpty()}") }
            }
        }
    }
}
