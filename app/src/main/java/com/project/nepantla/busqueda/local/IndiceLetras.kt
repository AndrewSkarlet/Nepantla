package com.project.nepantla.busqueda.local

import com.project.nepantla.busqueda.Buscador
import com.project.nepantla.busqueda.Campo
import com.project.nepantla.busqueda.CoincidenciaPalabra
import com.project.nepantla.busqueda.Distancia
import com.project.nepantla.busqueda.Documento
import com.project.nepantla.busqueda.IndiceBusqueda
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.busqueda.TipoCampo

// ---------- Índice de las letras (0.27.0) ----------
//
// Usa el mismo Buscador, la misma normalización y la misma tolerancia a erratas que el resto. Cada canción
// es un documento: el Buscador dice en qué canciones están todas las palabras, y aquí se encuentra la línea.
// Que estén repartidas por la canción no cuenta: tienen que ir en una línea, o en dos seguidas (una frase
// puede partirse). Los tiempos no se indexan: solo sirven para saber desde dónde reproducir.
//
// No guarda el texto que se muestra, solo el normalizado: el original se pide a la base para lo encontrado.

// Una letra para indexar: el texto de cada línea, en orden (las vacías cuentan: conservan el número de línea)
class LetraIndexable(val id: Long, val lineas: List<String>)

// `lineas`: 1 si está en una sola, 2 si la frase sigue en la siguiente
class AciertoLetra(val id: Long, val linea: Int, val lineas: Int, val relevancia: Double)

class IndiceLetras private constructor(
    private val ids: LongArray,
    private val textos: Array<String>,   // normalizados, una línea por renglón
    private val indice: IndiceBusqueda
) {
    val cantidad: Int get() = ids.size

    fun estimarBytes(): Long = indice.estimarBytes() + textos.sumOf { 48L + it.length } + ids.size * 8L

    // `continuar` se llama cada tanto: puede lanzar una cancelación
    fun buscar(consulta: String, incluir: (Long) -> Boolean = { true }, continuar: () -> Unit = {}): List<AciertoLetra> {
        val q = Normalizacion.normalizar(consulta)
        // Con una o dos letras saldría media biblioteca
        if (q.count { it != ' ' } < MINIMO_LETRAS) return emptyList()
        val palabras = Normalizacion.palabras(q).distinct()
        val candidatas = Buscador.buscar(consulta, listOf(indice), limite = ids.size)
        continuar()
        val parecido = Parecido(palabras)
        val aciertos = ArrayList<AciertoLetra>()
        var frases = 0
        for ((i, c) in candidatas.withIndex()) {
            if (i % 200 == 199) continuar()
            // Van primero las que tienen todas las palabras; lo demás no sirve aquí. Una palabra muy común
            // está en miles de letras: con tantas frases exactas ya hay de sobra para mostrar
            if (!c.completa || frases >= FRASES_DE_SOBRA) break
            val id = ids[c.documento]
            if (!incluir(id)) continue
            val a = mejorLinea(id, textos[c.documento], q, parecido) ?: continue
            aciertos += a
            if (a.relevancia >= FRASE) frases++
        }
        aciertos.sortByDescending { it.relevancia }
        return aciertos
    }

    // La primera línea que mejor coincide, o null si ninguna reúne la consulta
    private fun mejorLinea(id: Long, texto: String, q: String, parecido: Parecido): AciertoLetra? {
        var mejor: AciertoLetra? = null
        fun probar(linea: Int, lineas: Int, relevancia: Double) {
            if (relevancia > (mejor?.relevancia ?: 0.0)) mejor = AciertoLetra(id, linea, lineas, relevancia)
        }
        var previa: String? = null
        var nPrevia = -1
        var calidadPrevia: FloatArray? = null
        texto.split('\n').forEachIndexed { n, linea ->
            if (linea.isEmpty()) return@forEachIndexed
            val calidad = parecido.de(linea)
            val una = if (tieneFrase(linea, q)) FRASE + 0.05 * q.length / linea.length else promedio(calidad)
            probar(n, 1, una)
            val antes = previa
            val calidadAntes = calidadPrevia
            // Solo si cada línea aporta algo: si no, ya contó por su cuenta
            if (una == 0.0 && antes != null && calidadAntes != null) {
                if (tieneFrase("$antes $linea", q)) probar(nPrevia, n - nPrevia + 1, FRASE - 0.1)
                else probar(nPrevia, n - nPrevia + 1, promedio(FloatArray(calidad.size) { maxOf(calidad[it], calidadAntes[it]) }) * 0.8)
            }
            previa = linea; nPrevia = n; calidadPrevia = calidad
        }
        return mejor
    }

    // La consulta tal cual, empezando en una palabra (la última puede estar a medio escribir)
    private fun tieneFrase(linea: String, q: String) = linea.startsWith(q) || linea.contains(" $q")

    // 0 si falta alguna palabra o el parecido es flojo
    private fun promedio(calidad: FloatArray): Double =
        if (calidad.any { it <= 0f }) 0.0 else calidad.average().let { if (it >= UMBRAL - 1e-4) it else 0.0 }

    // Cuánto se parece cada palabra de la consulta a la mejor de una línea. Las palabras de las letras se
    // repiten mucho: cada una distinta se compara una sola vez por búsqueda
    private class Parecido(private val palabras: List<String>) {
        private val vistas = HashMap<String, FloatArray>()
        private val distancia = Distancia()

        fun de(linea: String): FloatArray {
            val mejor = FloatArray(palabras.size)
            for (t in linea.split(' ')) {
                val s = vistas.getOrPut(t) { FloatArray(palabras.size) { CoincidenciaPalabra.puntuar(palabras[it], t, distancia) } }
                for (i in s.indices) if (s[i] > mejor[i]) mejor[i] = s[i]
            }
            return mejor
        }
    }

    companion object {
        const val MINIMO_LETRAS = 3
        private const val FRASE = 2.0
        private const val FRASES_DE_SOBRA = 200
        // Más exigente que el de los títulos: una letra tiene cientos de palabras («ida» está en «vida»)
        private const val UMBRAL = 0.7

        fun construir(letras: Sequence<LetraIndexable>): IndiceLetras {
            val ids = ArrayList<Long>()
            val textos = ArrayList<String>()
            for (l in letras) {
                ids += l.id
                textos += l.lineas.joinToString("\n") { Normalizacion.normalizar(it) }
            }
            return IndiceLetras(
                ids.toLongArray(), textos.toTypedArray(),
                IndiceBusqueda.construir(textos.map { t -> Documento(listOf(Campo(TipoCampo.LETRA, t, normalizado = true))) })
            )
        }
    }
}
