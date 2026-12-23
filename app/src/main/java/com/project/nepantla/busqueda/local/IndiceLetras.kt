package com.project.nepantla.busqueda.local

import com.project.nepantla.busqueda.Buscador
import com.project.nepantla.busqueda.Campo
import com.project.nepantla.busqueda.CoincidenciaPalabra
import com.project.nepantla.busqueda.Distancia
import com.project.nepantla.busqueda.Documento
import com.project.nepantla.busqueda.IndiceBusqueda
import com.project.nepantla.busqueda.Normalizacion
import com.project.nepantla.busqueda.TipoCampo
import java.nio.ByteBuffer
import kotlin.math.abs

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

    // El mismo índice con unas letras cambiadas: `quitar` incluye las que cambian. Las demás no se vuelven a normalizar
    fun con(nuevas: List<LetraIndexable>, quitar: Set<Long>): IndiceLetras {
        val quedan = ids.indices.filter { ids[it] !in quitar }
        val otras = nuevas.map { it.id to normalizar(it) }
        return armar(LongArray(quedan.size) { ids[quedan[it]] } + otras.map { it.first }, (quedan.map { textos[it] } + otras.map { it.second }).toTypedArray())
    }

    // ---------- En un archivo ----------
    //
    // Hacerlo entero cuesta segundos en un teléfono y casi nunca cambia: se guarda y al abrir se lee tal cual.
    // `firma`: con qué letras se hizo (TablasBiblioteca.firmaDeLetras).

    fun aBytes(firma: String): ByteArray {
        val textosB = textos.map(::empacar)
        val vocabularioB = indice.vocabulario.map(::empacar)
        val firmaB = firma.toByteArray()
        val enteros = 6 + textosB.size + vocabularioB.size + indice.desplazamientos.size + indice.documentos.size + 1
        val b = ByteBuffer.allocate(enteros * 4 + firmaB.size + ids.size * 8 + textosB.sumOf { it.second.size } + vocabularioB.sumOf { it.second.size })
        b.putInt(FORMATO).putInt(firmaB.size).put(firmaB).putInt(ids.size).putInt(vocabularioB.size).putInt(indice.desplazamientos.size).putInt(indice.documentos.size)
        ids.forEach { b.putLong(it) }
        for (l in listOf(textosB, vocabularioB)) l.forEach { b.putInt(it.first) }
        indice.desplazamientos.forEach { b.putInt(it) }
        indice.documentos.forEach { b.putInt(it) }
        for (l in listOf(textosB, vocabularioB)) l.forEach { b.put(it.second) }
        b.putInt(FORMATO)
        return b.array()
    }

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

        private const val FORMATO = 0x4E4C5431 // «NLT1»: cambia si cambia el archivo o Normalizacion

        private fun normalizar(l: LetraIndexable) = l.lineas.joinToString("\n") { Normalizacion.normalizar(it) }

        private fun armar(ids: LongArray, textos: Array<String>) = IndiceLetras(
            ids, textos, IndiceBusqueda.construir(textos.map { t -> Documento(listOf(Campo(TipoCampo.LETRA, t, normalizado = true))) })
        )

        fun construir(letras: Sequence<LetraIndexable>): IndiceLetras {
            val ids = ArrayList<Long>()
            val textos = ArrayList<String>()
            for (l in letras) {
                ids += l.id
                textos += normalizar(l)
            }
            return armar(ids.toLongArray(), textos.toTypedArray())
        }

        // Un byte por letra si cabe (lo normal, y lo más rápido de leer), con el largo en negativo; si no, UTF-8
        private fun empacar(t: String): Pair<Int, ByteArray> =
            if (t.all { it.code < 0x100 }) t.toByteArray(Charsets.ISO_8859_1).let { -it.size to it } else t.toByteArray().let { it.size to it }

        // null = no es de esas letras, es de otra versión o está dañado: se hace de nuevo
        fun deBytes(bytes: ByteArray, firma: String): IndiceLetras? = runCatching {
            val b = ByteBuffer.wrap(bytes)
            if (b.getInt() != FORMATO || b.getInt(bytes.size - 4) != FORMATO) return null
            val firmaB = ByteArray(b.getInt().also { require(it in 0..1_000) }).also { b.get(it) }
            if (String(firmaB) != firma) return null
            fun cuantos() = b.getInt().also { require(it >= 0 && it <= bytes.size) }
            val (n, palabras, saltos, apariciones) = List(4) { cuantos() }
            fun enteros(k: Int) = IntArray(k).also { b.asIntBuffer().get(it); b.position(b.position() + k * 4) }
            val ids = LongArray(n).also { b.asLongBuffer().get(it); b.position(b.position() + n * 8) }
            val (largosTextos, largosPalabras) = enteros(n) to enteros(palabras)
            val desplazamientos = enteros(saltos)
            val documentos = enteros(apariciones)
            fun textos(largos: IntArray) = Array(largos.size) {
                val l = largos[it]
                val t = String(bytes, b.position(), abs(l), if (l <= 0) Charsets.ISO_8859_1 else Charsets.UTF_8)
                b.position(b.position() + abs(l))
                t
            }
            val textos = textos(largosTextos)
            val vocabulario = textos(largosPalabras)
            require(saltos == palabras + 1 && desplazamientos.last() == apariciones && documentos.all { it in 0 until n })
            IndiceLetras(ids, textos, IndiceBusqueda.restaurar(n, vocabulario, desplazamientos, documentos, TipoCampo.LETRA.peso))
        }.getOrNull()
    }
}
