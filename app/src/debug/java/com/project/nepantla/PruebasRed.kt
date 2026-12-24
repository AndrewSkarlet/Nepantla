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
// tocar: la canción con ese título, aquí o en el que se controla. pausar. conservar: las temporales de la fila
// mejor, compartir, controlable, controlar: con «--ez si true» o false
class PruebasRed : BroadcastReceiver() {
    override fun onReceive(context: Context, i: Intent) {
        fun decir(t: String) { Log.i("NepantlaPrueba", t) }
        val red = Telefonos.conexion
        val e = red.estado.value
        val datos = BibliotecaCompartida.de(context).estado.value.datos
        val titulo = i.getStringExtra("titulo")
        val si = i.getBooleanExtra("si", false)
        fun reproductor(): androidx.media3.common.Player? = ReproductorEnUso.remoto as? androidx.media3.common.Player ?: ReproductorNepantla.activo?.get()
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
            "tocar" -> datos.unicas.firstOrNull { it.titulo == titulo && (it.id in datos.remotas) == i.getBooleanExtra("remota", false) }?.let { c ->
                val p = reproductor() ?: return decir("No hay reproductor")
                p.setMediaItems(listOf(mediaItemDe(c))); p.prepare(); p.play()
                decir("Tocar ${c.id}")
            } ?: decir("No está «$titulo»")
            "pausar" -> reproductor()?.pause()
            "conservar" -> (e.temporales + e.prestadas).mapNotNull { datos.porId[it] }.let { decir("Conservar ${it.size}"); red.conservar(it) }
            "mejor" -> red.fijarPreferirMejor(si)
            "compartir" -> red.compartir(si)
            "controlable" -> red.permitirControl(si)
            "controlar" -> if (!si) red.dejarDeControlar() else e.emparejados.firstOrNull { it.id in e.conectados }?.let(red::volverAControlar) ?: decir("No hay nadie conectado")
            "cancelar" -> e.envios.filterNot { it.estado.terminado }.forEach(red::cancelarEnvio)
            else -> {
                decir("conectados ${e.conectados.size} · biblioteca ${e.biblioteca?.nombre} · controlando ${e.controlando?.nombre} · propias ${datos.unicas.size - datos.remotas.size} · del otro ${datos.remotas.size}")
                decir("mejores allá ${e.disponibles.size} · preferir mejor ${e.preferirMejor} · temporales ${e.temporales.size} · prestadas ${e.prestadas.size}")
                e.disponibles.entries.take(3).forEach { (id, d) -> decir("«${datos.porId[id]?.titulo}» ${textoDisponible(d)} en ${d.telefono}") }
                reproductor()?.let { p ->
                    val usada = ReproductorNepantla.activo?.get()?.uriQueSuena
                    decir("suena «${p.mediaMetadata.title}» ${p.currentPosition / 1000} s de ${p.duration / 1000}, estado ${p.playbackState}, fila ${p.mediaItemCount}, sonando ${p.isPlaying}, de ${if (com.project.nepantla.red.esUriRemota(usada)) "la red" else "aquí"}")
                }
                e.envios.take(8).forEach { decir("${if (it.recibo) "recibo" else "envío"} «${it.titulo}» ${it.estado} ${it.hechos}/${it.total} ${(it.avance * 100).toInt()} % ${it.motivo.orEmpty()}") }
            }
        }
    }
}
