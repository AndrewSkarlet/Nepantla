package com.project.nepantla

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

// Interfaz 1.0.1 #4: interpretarLetra e idDocumentoDeRuta usan Regex compiladas una sola vez.
// Compara contra la versión anterior (copiada aquí tal cual, con sus ayudantes privados).
class EquivalenciaRegexLetrasTest {

    // ---- Copia literal de la versión anterior ----
    private val MARCA_TIEMPO = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val MARCA_PALABRA = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val LINEA_COROS = Regex("""^\[bg:(.*)]$""", RegexOption.IGNORE_CASE)
    private val MARCA_VOZ = Regex("""^(v\d|M|F|D):\s*""")
    private val ETIQUETA_LRC = Regex("""^\[(ar|ti|al|au|by|re|ve|length|offset|la):(.*)]$""", RegexOption.IGNORE_CASE)

    private fun milisegundos(m: MatchResult): Long {
        val (min, seg, frac) = m.destructured
        return min.toLong() * 60_000 + seg.toLong() * 1000 + (if (frac.isEmpty()) 0L else frac.padEnd(3, '0').toLong())
    }

    private fun palabrasDe(texto: String, inicioLinea: Long): List<Palabra> {
        val marcas = MARCA_PALABRA.findAll(texto).toList()
        if (marcas.isEmpty()) return emptyList()
        val salida = mutableListOf<Palabra>()
        val antes = texto.substring(0, marcas.first().range.first)
        if (antes.isNotBlank()) salida += Palabra(inicioLinea, milisegundos(marcas.first()), antes.trimStart())
        marcas.forEachIndexed { i, m ->
            val siguiente = marcas.getOrNull(i + 1)
            val trozo = texto.substring(m.range.last + 1, siguiente?.range?.first ?: texto.length)
            if (trozo.isNotBlank()) {
                salida += Palabra(milisegundos(m), siguiente?.let { milisegundos(it) } ?: 0L, trozo)
            }
        }
        return salida
    }

    private fun interpretarAnterior(texto: String): Letra? {
        if (esTtml(texto)) return interpretarTtml(texto)
        val conTiempo = mutableListOf<LineaLetra>()
        val sueltas = mutableListOf<String>()
        var desfase = 0L
        for (cruda in texto.lineSequence()) {
            var resto = cruda.trim().removePrefix("﻿")
            val etiqueta = ETIQUETA_LRC.find(resto)
            if (etiqueta != null) {
                if (etiqueta.groupValues[1].equals("offset", true)) desfase = etiqueta.groupValues[2].trim().toLongOrNull() ?: 0L
                continue
            }
            val coros = LINEA_COROS.find(resto)
            if (coros != null) {
                val anterior = conTiempo.removeLastOrNull() ?: continue
                conTiempo += anterior.copy(coros = palabrasDe(coros.groupValues[1].trim(), anterior.tiempoMs))
                continue
            }
            val tiempos = mutableListOf<Long>()
            while (true) {
                val m = MARCA_TIEMPO.find(resto)?.takeIf { it.range.first == 0 } ?: break
                tiempos += milisegundos(m)
                resto = resto.substring(m.range.last + 1).trimStart()
            }
            var voz = 1
            MARCA_VOZ.find(resto)?.let {
                val marca = it.groupValues[1]
                if (marca == "F" || (marca.startsWith("v") && marca != "v1")) voz = 2
                resto = resto.substring(it.range.last + 1)
            }
            val limpio = resto.replace(MARCA_PALABRA, "").replace(Regex("\\s{2,}"), " ").trim()
            if (tiempos.isEmpty()) sueltas += limpio
            else tiempos.forEach {
                val palabras = if (tiempos.size == 1) palabrasDe(resto, it) else emptyList()
                conTiempo += LineaLetra(it, limpio, palabras, voz)
            }
        }
        if (conTiempo.isNotEmpty()) {
            fun mover(t: Long) = (t - desfase).coerceAtLeast(0)
            val ordenadas = conTiempo.sortedBy { it.tiempoMs }
            val lineas = ordenadas.mapIndexed { i, linea ->
                val tope = ordenadas.getOrNull(i + 1)?.tiempoMs ?: (linea.tiempoMs + 5_000)
                fun completar(p: List<Palabra>) = p.map {
                    val fin = if (it.finMs > it.inicioMs) it.finMs else maxOf(it.inicioMs + 300, minOf(tope, it.inicioMs + 2_000))
                    Palabra(mover(it.inicioMs), mover(fin), it.texto)
                }
                linea.copy(tiempoMs = mover(linea.tiempoMs), palabras = completar(linea.palabras), coros = completar(linea.coros))
            }
            return if (lineas.any { it.texto.isNotEmpty() }) Letra(lineas, true) else null
        }
        val planas = sueltas.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
        return if (planas.isEmpty()) null else Letra(planas.map { LineaLetra(0, it) }, false)
    }

    private fun idDocumentoAnterior(ruta: String): String? {
        Regex("^/storage/emulated/\\d+/(.+)$").find(ruta)?.let { return "primary:" + it.groupValues[1] }
        return Regex("^/storage/([^/]+)/(.+)$").find(ruta)?.let { "${it.groupValues[1]}:${it.groupValues[2]}" }
    }

    // ---- Datos variados ----
    private val trozos = listOf(
        "[00:10.50]", "[01:00]", "[00:05.000]", "[3:7]", "[120:59.9]", "[00:00.00]", "[99:99]",
        "<00:05.10>", "<00:06>", "<1:02.3>", "[ar:Artista]", "[ti: Título ]", "[offset:500]",
        "[offset:-250]", "[offset:+100]", "[OFFSET:abc]", "[la:es]", "[length: 03:20]",
        "[bg:<00:11.00>uh <00:11.50>oh]", "[bg: coros sin tiempo ]", "[BG:Coro]",
        "v1:", "v2: ", "M:", "F:", "D:", "x:", "Hola", "mundo", "Tímida", "santa", "♥", "🎵",
        "  ", "   ", "\t", "\t\t", "   ", "　　", "﻿", "a  b", "c\t\td", "fin.", "", "[", "]", "<", ">",
        "[00:1x]", "<00:05", "Línea   con    espacios", "日本語", "Русский"
    )

    private fun lineaAzar(r: Random): String =
        buildString { repeat(r.nextInt(0, 7)) { append(trozos[r.nextInt(trozos.size)]); if (r.nextInt(3) == 0) append(' ') } }

    private fun letraAzar(r: Random): String {
        val sep = listOf("\n", "\r\n", "\r")[r.nextInt(3)]
        return List(r.nextInt(0, 25)) { lineaAzar(r) }.joinToString(sep)
    }

    @Test
    fun `interpretarLetra da exactamente lo mismo que antes`() {
        val fijas = listOf(
            "", "\n\n", "Solo texto\n\notra   línea  \n",
            "[ar:X]\n[offset:500]\n[00:10.50][01:00]Coro\n[00:05.000]<00:05.10>Uno",
            "[00:01.00]v2:  <00:01.00>Hola   <00:01.50>mundo  <00:02.00>\n[bg:<00:01.20>uh]",
            "[00:01]\n[00:02]   \n",
            "<tt><body><p begin='1'>", "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div><p begin=\"00:01.000\" end=\"00:02.000\">Hola  mundo</p></div></body></tt>"
        )
        for (t in fijas) assertEquals("«$t»", interpretarAnterior(t), interpretarLetra(t))
        val r = Random(20261216)
        repeat(5000) {
            val t = letraAzar(r)
            assertEquals("«$t»", interpretarAnterior(t), interpretarLetra(t))
        }
    }

    @Test
    fun `idDocumentoDeRuta da exactamente lo mismo que antes`() {
        val rutas = listOf(
            "/storage/emulated/0/Music/a.flac", "/storage/emulated/10/x/y.mp3", "/storage/emulated/0/",
            "/storage/emulated/0", "/storage/emulated//a", "/storage/emulated/abc/a.flac",
            "/storage/1A2B-3C4D/x/a.flac", "/storage/1A2B-3C4D/", "/storage/self/primary/a.ogg",
            "/storage/x", "/sdcard/Music/a.flac", "storage/emulated/0/a", "", "/", "/storage/",
            "/storage/emulated/0/Música/Tímida.flac", "/storage/emulated/0/a\nb", "/storage/AB/c d/e f.m4a",
            "/STORAGE/emulated/0/a", "/storage/emulated/0/a/../b"
        )
        for (ruta in rutas) assertEquals("«$ruta»", idDocumentoAnterior(ruta), idDocumentoDeRuta(ruta))
    }
}
