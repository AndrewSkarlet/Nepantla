package com.project.nepantla

import java.io.ByteArrayOutputStream
import java.io.OutputStream

// ---------- Un GIF animado, para la invitación de la fiesta ----------
//
// Escrito desde la especificación pública GIF89a. Android sabe mostrar GIF, pero no hacerlos. Sin Android aquí: se prueba en la PC
// (GifAnimadoTest) con el lector de Java.
//
// Una sola paleta para todos los cuadros: cada cuadro solo escribe lo que cambió desde el anterior, y así un dibujo pesa poco.
object GifAnimado {
    private const val COLORES = 255      // y uno más para «igual que antes»
    private const val IGUAL = 255

    // `cuadro`: los pixeles de cada uno (0xAARRGGBB; el alfa no cuenta). `cadaMs`: cuánto dura cada uno. `siempre`: colores que van exactos, como
    // el blanco y el negro del QR
    fun hacer(ancho: Int, alto: Int, cuadros: Int, cadaMs: Int, siempre: List<Int> = emptyList(), cuadro: (Int) -> IntArray): ByteArray {
        require(ancho in 1..4096 && alto in 1..4096 && cuadros >= 1)
        // La paleta sale de unos cuantos repartidos
        val cuenta = IntArray(1 shl 15)
        val paso = maxOf(1, cuadros / 4)
        for (i in 0 until cuadros step paso) for (p in cuadro(i)) cuenta[a15(p)]++
        val paleta = paletaDe(cuenta, siempre.map { it and 0xFFFFFF }.distinct())
        val cercano = ShortArray(1 shl 18) { -1 }
        fun indice(p: Int): Int {
            val c = (p shr 18 and 63 shl 12) or (p shr 10 and 63 shl 6) or (p shr 2 and 63)
            if (cercano[c] < 0) cercano[c] = masCercano(paleta, p).toShort()
            return cercano[c].toInt()
        }

        val s = ByteArrayOutputStream(ancho * alto / 2)
        fun dos(n: Int) { s.write(n and 255); s.write(n shr 8 and 255) }
        s.write("GIF89a".toByteArray(Charsets.US_ASCII))
        dos(ancho); dos(alto); s.write(0xF7); s.write(0); s.write(0)
        for (i in 0..255) { val c = paleta.getOrElse(i) { 0 }; s.write(c shr 16 and 255); s.write(c shr 8 and 255); s.write(c and 255) }
        // Sin fin
        s.write(0x21); s.write(0xFF); s.write(11); s.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII)); s.write(3); s.write(1); dos(0); s.write(0)

        var antes: ByteArray? = null
        for (i in 0 until cuadros) {
            val pixeles = cuadro(i)
            val ahora = ByteArray(ancho * alto) { indice(pixeles[it]).toByte() }
            val a = antes
            // Solo el rectángulo que cambió
            var x0 = ancho; var y0 = alto; var x1 = -1; var y1 = -1
            if (a == null) { x0 = 0; y0 = 0; x1 = ancho - 1; y1 = alto - 1 }
            else for (y in 0 until alto) for (x in 0 until ancho) if (a[y * ancho + x] != ahora[y * ancho + x]) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; y1 = y }
            if (x1 < 0) { x0 = 0; y0 = 0; x1 = 0; y1 = 0 }
            s.write(0x21); s.write(0xF9); s.write(4); s.write(0x04 or if (a != null) 1 else 0); dos(cadaMs / 10); s.write(IGUAL); s.write(0)
            s.write(0x2C); dos(x0); dos(y0); dos(x1 - x0 + 1); dos(y1 - y0 + 1); s.write(0)
            val trozo = ByteArray((x1 - x0 + 1) * (y1 - y0 + 1))
            var n = 0
            for (y in y0..y1) for (x in x0..x1) { val k = y * ancho + x; trozo[n++] = if (a != null && a[k] == ahora[k]) IGUAL.toByte() else ahora[k] }
            comprimir(trozo, s)
            antes = ahora
        }
        s.write(0x3B)
        return s.toByteArray()
    }

    private fun a15(p: Int) = (p shr 19 and 31 shl 10) or (p shr 11 and 31 shl 5) or (p shr 3 and 31)

    private fun masCercano(paleta: IntArray, p: Int): Int {
        var mejor = 0; var d = Int.MAX_VALUE
        for (i in paleta.indices) {
            val r = (paleta[i] shr 16 and 255) - (p shr 16 and 255); val g = (paleta[i] shr 8 and 255) - (p shr 8 and 255); val b = (paleta[i] and 255) - (p and 255)
            val e = 2 * r * r + 4 * g * g + b * b
            if (e < d) { d = e; mejor = i }
        }
        return mejor
    }

    // Corte por la mediana: el grupo más extenso se parte en dos, hasta tener los que caben
    private fun paletaDe(cuenta: IntArray, fijos: List<Int>): IntArray {
        fun canal(c: Int, k: Int) = c shr (10 - 5 * k) and 31
        val grupos = arrayListOf(cuenta.indices.filter { cuenta[it] > 0 })
        fun extension(g: List<Int>) = (0..2).maxOf { k -> g.maxOf { canal(it, k) } - g.minOf { canal(it, k) } }
        while (grupos.size < COLORES - fijos.size) {
            val g = grupos.filter { it.size > 1 }.maxByOrNull { extension(it).toLong() * (1 + it.sumOf { c -> cuenta[c].toLong() }.coerceAtMost(20_000)) } ?: break
            val k = (0..2).maxBy { k -> g.maxOf { canal(it, k) } - g.minOf { canal(it, k) } }
            val orden = g.sortedBy { canal(it, k) }
            val mitad = orden.sumOf { cuenta[it].toLong() } / 2
            var suma = 0L
            val corte = (orden.indexOfFirst { suma += cuenta[it]; suma >= mitad } + 1).coerceIn(1, orden.size - 1)
            grupos -= g
            grupos += orden.subList(0, corte).toList(); grupos += orden.subList(corte, orden.size).toList()
        }
        val medios = grupos.filter { it.isNotEmpty() }.map { g ->
            val n = g.sumOf { cuenta[it].toLong() }
            fun medio(k: Int) = (g.sumOf { canal(it, k).toLong() * cuenta[it] } * 255 / (31 * n)).toInt()
            (medio(0) shl 16) or (medio(1) shl 8) or medio(2)
        }
        return (fijos + medios).toIntArray()
    }

    // LZW, con códigos de 9 a 12 bits
    private fun comprimir(datos: ByteArray, s: OutputStream) {
        s.write(8)
        val bloque = ByteArray(255); var enBloque = 0
        var bits = 0; var cuantos = 0
        fun byte(b: Int) { bloque[enBloque++] = b.toByte(); if (enBloque == 255) { s.write(255); s.write(bloque); enBloque = 0 } }
        var tamano = 9
        fun codigo(c: Int) { bits = bits or (c shl cuantos); cuantos += tamano; while (cuantos >= 8) { byte(bits and 255); bits = bits ushr 8; cuantos -= 8 } }
        val limpiar = 256; val fin = 257
        val tabla = HashMap<Int, Int>(8192)
        var siguiente = 258
        codigo(limpiar)
        var prefijo = datos[0].toInt() and 255
        for (i in 1 until datos.size) {
            val b = datos[i].toInt() and 255
            val clave = (prefijo shl 8) or b
            val hay = tabla[clave]
            if (hay != null) { prefijo = hay; continue }
            codigo(prefijo)
            if (siguiente < 4096) {
                if (siguiente == 1 shl tamano) tamano++
                tabla[clave] = siguiente++
            } else { codigo(limpiar); tabla.clear(); siguiente = 258; tamano = 9 }
            prefijo = b
        }
        codigo(prefijo); codigo(fin)
        if (cuantos > 0) byte(bits and 255)
        if (enBloque > 0) { s.write(enBloque); s.write(bloque, 0, enBloque) }
        s.write(0)
    }
}
