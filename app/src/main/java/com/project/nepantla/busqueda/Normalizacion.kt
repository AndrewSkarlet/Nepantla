package com.project.nepantla.busqueda

import java.text.Normalizer

// ---------- Normalización de texto para buscar ----------
//
// Motor independiente de Android: solo Kotlin / JVM.
//
// «TÍMIDA, Santa & Peligrosa» → «timida santa peligrosa»
//  · Unicode NFD y se quitan las marcas combinantes (acentos, diéresis, la tilde de la ñ…).
//  · Minúsculas.
//  · Todo lo que no sea letra o número separa palabras (espacios, guiones, signos…).
//  · Los apóstrofos no separan: «don't» → «dont».
//  · Letras que NFD no descompone se pliegan a su forma simple (ß → ss, ø → o, ł → l…).
object Normalizacion {

    private val PLEGADOS: Map<Int, String> = mapOf(
        'ß'.code to "ss", 'æ'.code to "ae", 'œ'.code to "oe", 'ø'.code to "o",
        'đ'.code to "d", 'ð'.code to "d", 'ł'.code to "l", 'þ'.code to "th", 'ı'.code to "i"
    )

    fun normalizar(texto: String): String {
        if (texto.isEmpty()) return ""
        // En ASCII no hay nada que descomponer: se ahorra el paso más caro
        val descompuesto = if (texto.all { it.code < 0x80 }) texto else Normalizer.normalize(texto, Normalizer.Form.NFD)
        val salida = StringBuilder(descompuesto.length)
        var separador = false
        var i = 0
        while (i < descompuesto.length) {
            val cp = descompuesto.codePointAt(i)
            i += Character.charCount(cp)
            val tipo = Character.getType(cp)
            when {
                // Marcas combinantes: acentos y similares. No separan palabras.
                tipo == Character.NON_SPACING_MARK.toInt() ||
                    tipo == Character.ENCLOSING_MARK.toInt() ||
                    tipo == Character.COMBINING_SPACING_MARK.toInt() -> Unit
                // Apóstrofos: se ignoran sin partir la palabra
                cp == '\''.code || cp == 0x2019 || cp == 0x2018 || cp == '`'.code -> Unit
                Character.isLetterOrDigit(cp) -> {
                    if (separador && salida.isNotEmpty()) salida.append(' ')
                    separador = false
                    val bajo = Character.toLowerCase(cp)
                    val plegado = PLEGADOS[bajo]
                    if (plegado != null) salida.append(plegado) else salida.appendCodePoint(bajo)
                }
                else -> separador = true
            }
        }
        return salida.toString()
    }

    // Palabras de un texto ya normalizado
    fun palabras(normalizado: String): List<String> =
        if (normalizado.isEmpty()) emptyList() else normalizado.split(' ')
}
