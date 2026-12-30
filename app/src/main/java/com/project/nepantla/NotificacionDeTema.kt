package com.project.nepantla

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand

// ---------- La notificación, según el tema ----------
//
// Desde Android 13 la dibuja el sistema: la app solo dice qué botones quiere (hasta cinco, contando reproducir) y qué portada lleva. Ni la
// letra, ni los colores, ni la forma se pueden cambiar desde aquí. El título y el artista tampoco se tocan: son los mismos que se mandan
// por Bluetooth, y uno falso saldría en el auto. Qué botones, en AcomodoTema.kt (lugaresDeAviso).

private const val COMANDO = "nepantla.aviso."

internal val COMANDOS_DE_AVISO: List<SessionCommand> =
    listOf(BotonDeAviso.FAVORITA, BotonDeAviso.ALEATORIO, BotonDeAviso.REPETIR, BotonDeAviso.CERRAR).map { SessionCommand(COMANDO + it.clave, Bundle.EMPTY) }

internal fun botonDeComando(c: SessionCommand): BotonDeAviso? = BotonDeAviso.entries.firstOrNull { c.customAction == COMANDO + it.clave }

// Vacía: los de siempre. `deOtro`: se controla otro teléfono, y sus canciones no están en las favoritas de este
@OptIn(UnstableApi::class)
internal fun botonesDeAviso(tema: TemaPropio?, p: Player, favoritas: Set<Long>, deOtro: Boolean): List<CommandButton> {
    val l = lugaresDeAviso(tema?.notificacion?.botones)
    fun boton(b: BotonDeAviso, lugar: Int): CommandButton? {
        val (icono, dibujo, nombre) = when (b) {
            BotonDeAviso.FAVORITA -> {
                val id = p.currentMediaItem?.mediaId?.toLongOrNull()
                if (deOtro || id == null) return null
                if (id in favoritas) Triple(CommandButton.ICON_HEART_FILLED, R.drawable.ic_favorite, "Quitar de favoritas")
                else Triple(CommandButton.ICON_HEART_UNFILLED, R.drawable.ic_favorite_border, "Agregar a favoritas")
            }
            BotonDeAviso.ALEATORIO ->
                if (p.shuffleModeEnabled) Triple(CommandButton.ICON_SHUFFLE_ON, R.drawable.ic_shuffle, "Quitar aleatorio")
                else Triple(CommandButton.ICON_SHUFFLE_OFF, R.drawable.ic_shuffle, "Aleatorio")
            BotonDeAviso.REPETIR -> modoDeRepeticion(p).let { m ->
                Triple(
                    when (m.media3) { Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE; Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL; else -> CommandButton.ICON_REPEAT_OFF },
                    m.icono, "Repetición: ${m.titulo}"
                )
            }
            BotonDeAviso.CERRAR -> Triple(CommandButton.ICON_STOP, R.drawable.ic_close, "Cerrar")
            // Los pone el sistema
            BotonDeAviso.ANTERIOR, BotonDeAviso.REPRODUCIR, BotonDeAviso.SIGUIENTE -> return null
        }
        return CommandButton.Builder(icono).setCustomIconResId(dibujo).setDisplayName(nombre)
            .setSessionCommand(SessionCommand(COMANDO + b.clave, Bundle.EMPTY)).setSlots(lugar).build()
    }
    return listOfNotNull(l.antes?.let { boton(it, CommandButton.SLOT_BACK) }, l.despues?.let { boton(it, CommandButton.SLOT_FORWARD) }) +
        l.otros.mapNotNull { boton(it, CommandButton.SLOT_OVERFLOW) }
}

// Seis modos; Media3 solo conoce tres
private fun modoDeRepeticion(p: Player): ModoRepeticion = (p as? ReproductorConFila)?.modo ?: ModoRepeticion.deMedia3(p.repeatMode, ModoRepeticion.HASTA_EL_FINAL)

internal fun hacerDesdeAviso(b: BotonDeAviso, p: Player, colecciones: Colecciones, deOtro: Boolean) {
    when (b) {
        BotonDeAviso.FAVORITA -> if (!deOtro) p.currentMediaItem?.mediaId?.toLongOrNull()?.let { colecciones.alternarFavorito(it) }
        BotonDeAviso.ALEATORIO -> p.shuffleModeEnabled = !p.shuffleModeEnabled
        BotonDeAviso.REPETIR -> (p as? ReproductorConFila)?.fijarModo(modoDeRepeticion(p).siguiente())
        // Lo mismo que quitar el mini reproductor
        BotonDeAviso.CERRAR -> { p.stop(); p.clearMediaItems() }
        BotonDeAviso.ANTERIOR, BotonDeAviso.REPRODUCIR, BotonDeAviso.SIGUIENTE -> Unit
    }
}

// La portada con un velo del acento del tema. En una copia: la original es la que enseña la app. Sin acento propio, tal cual
internal fun conTinteDeTema(b: Bitmap, tema: TemaPropio?): Bitmap {
    val cuanto = tema?.notificacion?.tinte?.takeIf { it > 0 } ?: return b
    val acento = tema.paleta(true).acento ?: tema.paleta(false).acento ?: return b
    return runCatching {
        // Una de la memoria gráfica no se puede pintar en un lienzo normal, y copy la baja
        val copia = b.copy(Bitmap.Config.ARGB_8888, true) ?: return b
        Canvas(copia).drawColor(Color.argb(cuanto * 255 / 100, Color.red(acento), Color.green(acento), Color.blue(acento)))
        copia
    }.getOrDefault(b)
}
