package com.project.nepantla.busqueda

import kotlin.math.abs

// ---------- Coincidencia difusa entre palabras ----------

// Distancia de edición con transposiciones (Damerau-Levenshtein «óptima»): insertar,
// borrar, sustituir o intercambiar dos letras contiguas cuesta 1. Está acotada: en cuanto
// se sabe que superará `max` deja de calcular y devuelve max + 1. Reutiliza sus filas:
// una instancia por búsqueda (no es segura entre hilos).
class Distancia {
    private var anterior2 = IntArray(32)
    private var anterior = IntArray(32)
    private var actual = IntArray(32)

    fun acotada(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        val n = a.length
        val m = b.length
        if (abs(n - m) > max) return max + 1
        if (n == 0) return if (m <= max) m else max + 1
        if (m == 0) return if (n <= max) n else max + 1
        if (m + 1 > anterior.size) {
            anterior2 = IntArray(m + 1); anterior = IntArray(m + 1); actual = IntArray(m + 1)
        }
        var p2 = anterior2
        var p1 = anterior
        var c = actual
        for (j in 0..m) p1[j] = j
        for (i in 1..n) {
            c[0] = i
            var minimaFila = c[0]
            val ai = a[i - 1]
            for (j in 1..m) {
                val costo = if (ai == b[j - 1]) 0 else 1
                var d = minOf(p1[j] + 1, c[j - 1] + 1, p1[j - 1] + costo)
                if (i > 1 && j > 1 && ai == b[j - 2] && a[i - 2] == b[j - 1]) d = minOf(d, p2[j - 2] + 1)
                c[j] = d
                if (d < minimaFila) minimaFila = d
            }
            // Ninguna celda de esta fila queda dentro del límite: ya no puede mejorar
            if (minimaFila > max) return max + 1
            val libre = p2
            p2 = p1; p1 = c; c = libre
        }
        return minOf(p1[m], max + 1)
    }
}

// Cuánto se parece una palabra de la consulta (q) a una palabra del catálogo (t).
// 0 = nada; 1 = idéntica. Escala:
//   1.00        idéntica
//   0.85–0.92   q es el comienzo de t («sant» → «santa»); una sola letra vale 0.60
//   0.55–0.65   q está dentro de t («ida» → «timida»), desde 3 letras
//   0.75 / 0.62 una o dos erratas en toda la palabra («timda» → «timida»)
//   0.66 / 0.60 erratas en el comienzo, para cuando aún se está escribiendo («timdi» → «timida»)
//   Hasta 4 letras no hay tolerancia, salvo dos letras contiguas cambiadas («amro» → «amor», 0.75)
object CoincidenciaPalabra {

    // Cuántos errores se toleran según el largo de la palabra buscada. Los números no
    // se difuminan («2019» no es «2018»).
    // Hasta 4 letras no se tolera ningún error (y el cambio de dos letras contiguas se trata aparte):
    // con tan pocas letras casi toda palabra está a un error de otra («love» / «live» / «move»).
    fun tolerancia(q: String): Int {
        if (q.length <= 4) return 0
        if (q.all { it.isDigit() }) return 0
        return if (q.length <= 7) 1 else 2
    }

    // «amro» por «amor»: las mismas cuatro letras con dos contiguas cambiadas de sitio
    internal fun transposicionDeCuatro(q: String, t: String): Boolean {
        if (q.length != 4 || t.length != 4) return false
        var i = 0
        while (i < 4 && q[i] == t[i]) i++
        return i < 3 && q[i] == t[i + 1] && q[i + 1] == t[i] && q.substring(i + 2) == t.substring(i + 2)
    }

    fun puntuar(q: String, t: String, distancia: Distancia): Float {
        if (q == t) return 1f
        if (t.startsWith(q)) {
            return if (q.length == 1) 0.60f else 0.85f + 0.07f * q.length / t.length
        }
        if (q.length >= 3 && t.contains(q)) return 0.55f + 0.10f * q.length / t.length
        if (transposicionDeCuatro(q, t)) return 0.75f
        val tol = tolerancia(q)
        if (tol == 0) return 0f
        if (abs(t.length - q.length) <= tol) {
            val d = distancia.acotada(q, t, tol)
            if (d <= tol) return if (d <= 1) 0.75f else 0.62f
        }
        // Errata en el comienzo mientras se escribe. Desde 5 letras y con la misma inicial:
        // con menos, «nove» se confunde con «love» y «amer» con «amor».
        if (q.length >= 5 && t.length > q.length && q[0] == t[0]) {
            val d = distancia.acotada(q, t.substring(0, q.length), tol)
            if (d in 1..tol) return if (d == 1) 0.66f else 0.60f
        }
        return 0f
    }
}
