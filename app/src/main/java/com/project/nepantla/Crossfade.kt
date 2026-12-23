package com.project.nepantla

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import org.json.JSONObject

// ---------- Crossfade (0.23.0) ----------
//
// El motor mezcla (motor/src/sesion/cruce.rs); aquí se decide entre qué canciones y cuánto. Lógica
// pura: la prueban las pruebas unitarias.

const val CROSSFADE_MAXIMO_S = 12

// Una canción dentro de su álbum. `pista`: como la numera MediaStore (disco · 1000 + pista; sin disco, solo la
// pista); 0 = sin número
data class LugarEnAlbum(val album: String?, val pista: Int)

fun lugarEnDisco(disco: Int, pista: Int): Int = if (pista > 0) disco.coerceAtLeast(0) * 1000 + pista else 0

// ¿`b` es la que va justo después de `a` en su álbum? Entre ellas no hay crossfade automático: en un
// disco en vivo o conceptual la música pasa de una a otra. También al pasar a la primera del disco siguiente
fun sonSeguidasDeAlbum(a: LugarEnAlbum?, b: LugarEnAlbum?): Boolean {
    if (a?.album == null || a.album != b?.album || a.pista <= 0 || b.pista <= 0) return false
    val (discoA, discoB) = a.pista / 1000 to b.pista / 1000
    val (pistaA, pistaB) = a.pista % 1000 to b.pista % 1000
    // Si a una le falta el disco, se toma por el mismo
    if (discoA == discoB || discoA == 0 || discoB == 0) return pistaB == pistaA + 1
    return discoB == discoA + 1 && pistaB == 1
}

// Los ms que rigen: con BitPerfect no hay crossfade (mezclar cambia las muestras), solo gapless
fun crossfadeVigenteMs(segundos: Int, bitPerfect: Boolean): Int =
    if (bitPerfect) 0 else segundos.coerceIn(0, CROSSFADE_MAXIMO_S) * 1000

// Paso automático de una canción a la siguiente: gapless al repetir la misma, si se respetan los álbumes
// entre sus pistas seguidas, y si la música se para al terminar esta (`terminaAqui`: con el temporizador en
// «Fin de la canción», la siguiente empezaba a entrar y se paraba con el final sin oír)
fun crossfadeAutomaticoMs(vigenteMs: Int, laMisma: Boolean, respetarAlbumes: Boolean, a: LugarEnAlbum?, b: LugarEnAlbum?, terminaAqui: Boolean = false): Int =
    if (laMisma || terminaAqui || respetarAlbumes && sonSeguidasDeAlbum(a, b)) 0 else vigenteMs

// ¿La orden es «siguiente» o «anterior» (la app, la notificación, los audífonos)? Elegir otra canción
// de la cola no lleva crossfade
fun esOrdenDeSalto(seekCommand: Int): Boolean = esOrdenAnterior(seekCommand) ||
    seekCommand == Player.COMMAND_SEEK_TO_NEXT || seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM

// La petición de la pista con su crossfade automático (campo `crossfade_ms` del motor)
fun peticionConCrossfade(peticion: String, ms: Int): String {
    if (ms <= 0) return peticion
    return (runCatching { JSONObject(peticion) }.getOrNull() ?: JSONObject()).put("crossfade_ms", ms).toString()
}

// Extra del MediaItem con el número de pista
const val EXTRA_PISTA = "nepantla.pista"

val MediaItem.lugarEnAlbum: LugarEnAlbum
    get() = LugarEnAlbum(mediaMetadata.extras?.getString(EXTRA_ALBUM), mediaMetadata.extras?.getInt(EXTRA_PISTA, 0) ?: 0)

// Lo que dice el motor mientras se espera a que empiece a oírse la pista a la que se saltó
enum class PasoSalto { ESPERAR, YA_SUENA, FALLO_LA_PISTA, ABRIR_DE_NUEVO }

fun pasoDelSalto(pedido: Long, oida: Long, estadoMotor: String?, conError: Boolean, desconectada: Boolean, esperandoMs: Long): PasoSalto = when {
    oida == pedido -> PasoSalto.YA_SUENA
    conError -> PasoSalto.FALLO_LA_PISTA
    // La sesión terminó o la salida murió antes de llegar, o tarda demasiado: como sin crossfade
    desconectada || estadoMotor in setOf("COMPLETADO", "ERROR_FATAL", "DETENIDO") || esperandoMs > ESPERA_SALTO_MS -> PasoSalto.ABRIR_DE_NUEVO
    else -> PasoSalto.ESPERAR
}

// El salto no llegó a sonar: la pista falló, o hay que abrirla como sin crossfade. El motor sigue con la
// anterior, así que primero se cierra esa sesión: abrir otra la detendría, pero si Android no da el archivo
// (y no queda otra) no se abre ninguna y seguía sonando
inline fun trasElSaltoFallido(paso: PasoSalto, cerrar: () -> Unit, decidirTrasFallar: () -> Boolean, abrir: () -> Unit) {
    cerrar()
    if (paso != PasoSalto.FALLO_LA_PISTA || !decidirTrasFallar()) abrir()
}

// ¿Cuenta para ESPERA_SALTO_MS el rato que lleva pedido el salto? En pausa no se oye nada, y mientras el
// motor abre la pista (un DSD o un APE puede pasar de 4 s) la anterior sigue sonando: no es que se haya
// atorado. Eso también tiene un límite
fun cuentaLaEsperaDelSalto(sonando: Boolean, preparando: Boolean, desdeElPedidoMs: Long): Boolean =
    sonando && (!preparando || desdeElPedidoMs > ESPERA_PREPARACION_MS)

// ¿El motor sigue preparando la pista `token`? (la foto ligera, objeto «siguiente»)
fun sigueEnPreparacion(foto: JSONObject, token: Long): Boolean =
    foto.optJSONObject("siguiente")?.let { it.optString("estado") == "PREPARANDO" && it.optLong("token") == token } == true

// Desde que la pista está lista hasta que se oye (el motor tarda décimas de segundo)
const val ESPERA_SALTO_MS = 4_000L
const val ESPERA_PREPARACION_MS = 30_000L
