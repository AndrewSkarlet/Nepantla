package com.project.nepantla

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Lo escuchado de una canción en un periodo
data class Escucha(val veces: Int, val segundos: Long)

// ---------- Historial de escucha ----------
//
// Solo en el teléfono: las últimas canciones que sonaron y cuántas veces cada una.
// Lo anota el servicio (también con la app en segundo plano); Inicio lo lee.
object Historial {
    private const val PREFS = "nepantla_historial"
    private const val MAXIMO_RECIENTES = 60

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // El archivo ya está en memoria: lo demás de aquí ya no toca el disco
    var enMemoria by mutableStateOf(false)
        private set

    // La primera lectura espera al disco (crece con lo que escuchas): fuera del hilo principal
    suspend fun cargar(context: Context) {
        if (enMemoria) return
        withContext(Dispatchers.IO) { prefs(context.applicationContext).contains("recientes") }
        enMemoria = true
    }

    fun recientes(context: Context): List<Long> =
        prefs(context).getString("recientes", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    fun veces(context: Context): Map<Long, Int> =
        prefs(context).all.mapNotNull { (k, v) ->
            val id = k.removePrefix("veces_").toLongOrNull().takeIf { k.startsWith("veces_") } ?: return@mapNotNull null
            id to (v as? Int ?: 0)
        }.toMap()

    // La última primero, sin repetir
    fun conNueva(recientes: List<Long>, id: Long): List<Long> =
        (listOf(id) + recientes.filter { it != id }).take(MAXIMO_RECIENTES)

    private fun anotar(context: Context, id: Long) {
        val p = prefs(context)
        p.edit()
            .putString("recientes", conNueva(recientes(context), id).joinToString(","))
            .putInt("veces_$id", p.getInt("veces_$id", 0) + 1)
            .apply()
        sumarAlMes(context, id, veces = 1, segundos = 0)
    }

    // El archivo es el mismo y tiene otro id (viejo → nuevo). En el hilo principal, como lo que anota
    fun mudar(context: Context, ids: Map<Long, Long>) {
        val p = prefs(context)
        val e = p.edit()
        for ((clave, valor) in cambiosAlMudar(p.all, ids)) when (valor) {
            null -> e.remove(clave)
            is Int -> e.putInt(clave, valor)
            else -> e.putString(clave, valor as String)
        }
        e.commit()
    }

    // De lo guardado, lo que cambia (null = se quita). Si las dos ya tenían historial, se suma
    fun cambiosAlMudar(guardado: Map<String, *>, ids: Map<Long, Long>): Map<String, Any?> = buildMap {
        val veces = HashMap<Long, Int>()
        for ((clave, valor) in guardado) when {
            clave == "recientes" -> {
                val antes = (valor as? String).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
                if (antes.any { it in ids }) put(clave, antes.mudados(ids).distinct().joinToString(","))
            }
            clave.startsWith("veces_") -> clave.removePrefix("veces_").toLongOrNull()?.let { id ->
                val nuevo = ids[id] ?: id
                veces[nuevo] = (veces[nuevo] ?: 0) + (valor as? Int ?: 0)
                if (id in ids) put(clave, null)
            }
            clave.startsWith("mes_") -> {
                val antes = leerMes(valor as? String)
                if (antes.keys.any { it in ids }) put(clave, escribirMes(sumar(antes.map { (id, e) -> mapOf((ids[id] ?: id) to e) })))
            }
        }
        for (id in ids.values) veces[id]?.let { put("veces_$id", it) }
    }

    // ----- Resumen por meses -----

    fun mes(haceMeses: Int = 0): String {
        val c = java.util.Calendar.getInstance()
        c.add(java.util.Calendar.MONTH, -haceMeses)
        return String.format(java.util.Locale.US, "%04d-%02d", c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1)
    }

    private fun sumarAlMes(context: Context, id: Long, veces: Int, segundos: Long) {
        val clave = "mes_" + mes()
        val p = prefs(context)
        val datos = leerMes(p.getString(clave, null)).toMutableMap()
        val previo = datos[id] ?: Escucha(0, 0)
        datos[id] = Escucha(previo.veces + veces, previo.segundos + segundos)
        p.edit().putString(clave, escribirMes(datos)).apply()
    }

    // «2026-12» → lo escuchado ese mes
    fun porMeses(context: Context): Map<String, Map<Long, Escucha>> =
        prefs(context).all.filterKeys { it.startsWith("mes_") }.entries.associate { (k, v) -> k.removePrefix("mes_") to leerMes(v as? String) }

    fun delMes(context: Context, mes: String): Map<Long, Escucha> = leerMes(prefs(context).getString("mes_$mes", null))

    fun total(context: Context): Map<Long, Escucha> =
        sumar(prefs(context).all.filterKeys { it.startsWith("mes_") }.values.map { leerMes(it as? String) })

    fun sumar(meses: List<Map<Long, Escucha>>): Map<Long, Escucha> {
        val suma = HashMap<Long, Escucha>()
        meses.forEach { m ->
            m.forEach { (id, e) ->
                val previo = suma[id] ?: Escucha(0, 0)
                suma[id] = Escucha(previo.veces + e.veces, previo.segundos + e.segundos)
            }
        }
        return suma
    }

    fun leerMes(texto: String?): Map<Long, Escucha> = texto.orEmpty().split(';').mapNotNull {
        val partes = it.split(':')
        val id = partes.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        id to Escucha(partes.getOrNull(1)?.toIntOrNull() ?: 0, partes.getOrNull(2)?.toLongOrNull() ?: 0)
    }.toMap()

    fun escribirMes(datos: Map<Long, Escucha>): String =
        datos.entries.joinToString(";") { "${it.key}:${it.value.veces}:${it.value.segundos}" }

    // Anota qué suena y cuánto tiempo (pausar y seguir no cuenta otra reproducción)
    fun oyente(context: Context, player: Player): Player.Listener = object : Player.Listener {
        private val app = context.applicationContext
        private var anotada: Long? = null
        private var sonando: Long? = null
        private var desde = 0L

        override fun onEvents(p: Player, events: Player.Events) {
            val id = if (player.isPlaying) player.currentMediaItem?.mediaId?.toLongOrNull() else null
            val otraPista = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
            if (id == sonando && !otraPista) return
            val ahora = android.os.SystemClock.elapsedRealtime()
            sonando?.let { sumarAlMes(app, it, veces = 0, segundos = (ahora - desde) / 1000) }
            sonando = id
            desde = ahora
            if (id != null && (id != anotada || otraPista)) {
                anotada = id
                anotar(app, id)
            }
        }
    }
}
