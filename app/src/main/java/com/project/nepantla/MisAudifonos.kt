package com.project.nepantla

import com.project.nepantla.busqueda.Normalizacion

// ---------- «Mis audífonos»: los ajustes de AutoEq por modelo (app 0.23.0) ----------
//
// Lee assets/audifonos.txt, que arma tools/audifonos/generar.py (ahí está el formato). Lógica pura; la hoja está en HojasEcualizador.kt.

const val ARCHIVO_AUDIFONOS = "audifonos.txt"

// Quién midió, con qué equipo si se sabe, y qué clase de audífono
data class FuenteAudifonos(val quien: String, val donde: String) {
    val texto: String get() {
        val clase = CLASES.entries.firstOrNull { donde.endsWith(it.key) } ?: return "Medido por $quien ($donde)"
        val equipo = donde.removeSuffix(clase.key).trim()
        return "${clase.value} · medido por $quien" + if (equipo.isEmpty()) "" else " con $equipo"
    }

    private companion object { val CLASES = mapOf("over-ear" to "Diadema", "in-ear" to "Intrauditivos", "earbud" to "De botón") }
}

class MedicionAudifonos(val fuente: FuenteAudifonos, private val preampDecimas: Int, private val filtros: String) {
    // `recortado`: pedía más ganancia de la que admite el ecualizador (243 de 8850) y se quedó en el tope
    class Ajuste(val perfil: PerfilEq, val recortado: Boolean)

    fun ajuste(): Ajuste {
        var recortado = false
        val bandas = filtros.split(';').map { f ->
            val (hz, ganancia, q) = f.trimStart('L', 'H').split(' ').map { it.toInt() }
            val tipo = when (f[0]) { 'L' -> TipoFiltroEq.SHELF_BAJO; 'H' -> TipoFiltroEq.SHELF_ALTO; else -> TipoFiltroEq.PICO }
            val db = ganancia / 10.0
            val dentro = db.coerceIn(-GANANCIA_PARAMETRICO_MAX_DB, GANANCIA_PARAMETRICO_MAX_DB)
            if (dentro != db) recortado = true
            BandaEq(tipo, hz.toDouble(), q / 100.0, null, dentro)
        }
        return Ajuste(PerfilEq(modo = ModoEq.PARAMETRICO, preampAutomatico = false, preampDb = preampDecimas / 10.0, bandas = bandas), recortado)
    }
}

// `mediciones`: la primera es la que recomienda AutoEq
class ModeloAudifonos(val nombre: String, val mediciones: List<MedicionAudifonos>) {
    internal val normalizado = Normalizacion.normalizar(nombre)
    // «WH-1000XM4» también se encuentra con «wh1000xm4» y con «wh 1000 xm4»
    internal val pegado = normalizado.replace(" ", "")
}

class CatalogoAudifonos(val modelos: List<ModeloAudifonos>) {
    // Todas las palabras tienen que estar, en cualquier orden. Primero los que empiezan como se escribió
    fun buscar(texto: String): List<ModeloAudifonos> {
        val n = Normalizacion.normalizar(texto)
        val palabras = Normalizacion.palabras(n)
        if (palabras.isEmpty()) return emptyList()
        val junto = n.replace(" ", "")
        return modelos.filter { m -> palabras.all { it in m.pegado } }
            .sortedBy { m -> if (m.pegado == junto) 0 else if (m.pegado.startsWith(junto)) 1 else if (junto in m.pegado) 2 else 3 }
    }

    companion object {
        // Una línea que no se entiende se salta: lo demás de la lista sirve
        fun leer(lineas: Sequence<String>): CatalogoAudifonos {
            val fuentes = ArrayList<FuenteAudifonos>()
            val modelos = ArrayList<ModeloAudifonos>()
            var nombre: String? = null
            var mediciones = ArrayList<MedicionAudifonos>()
            fun cerrar() {
                nombre?.let { if (mediciones.isNotEmpty()) modelos += ModeloAudifonos(it, mediciones) }
                nombre = null
                mediciones = ArrayList()
            }
            lineas.drop(1).forEach { l ->
                when {
                    l.isEmpty() -> {}
                    l[0] == '=' -> fuentes += FuenteAudifonos(l.substring(1).substringBefore('\t'), l.substringAfter('\t', ""))
                    l[0] == '\t' -> {
                        val p = l.split('\t')
                        val fuente = p.getOrNull(1)?.toIntOrNull()?.let(fuentes::getOrNull)
                        val preamp = p.getOrNull(2)?.toIntOrNull()
                        val filtros = p.getOrNull(3)
                        if (fuente != null && preamp != null && !filtros.isNullOrEmpty()) mediciones += MedicionAudifonos(fuente, preamp, filtros)
                    }
                    else -> { cerrar(); nombre = l }
                }
            }
            cerrar()
            return CatalogoAudifonos(modelos)
        }
    }
}
