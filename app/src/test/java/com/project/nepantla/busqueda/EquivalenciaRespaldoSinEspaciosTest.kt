package com.project.nepantla.busqueda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min
import kotlin.random.Random

// Interfaz 1.0.1 #3: el respaldo «sin espacios» usa los textos principales sin espacios que el
// índice guarda una vez, en lugar de quitar los espacios por canción y por tecla.
// Compara el Buscador nuevo contra la versión anterior (copiada aquí tal cual).
class EquivalenciaRespaldoSinEspaciosTest {

    // ---- Copia literal de Buscador.buscar y bonos antes del cambio ----
    private fun buscarAnterior(consulta: String, capas: List<IndiceBusqueda>, limite: Int = 100): List<Coincidencia> {
        val UMBRAL_PROMEDIO = 0.6f
        val UMBRAL_COMPENSADO = 0.5f
        val CALIDAD_FUERTE = 0.9f
        val EPS = 1e-4f
        val ESCALON_COMPLETA = 2.0
        if (capas.isEmpty() || limite <= 0) return emptyList()
        val total = capas[0].numDocumentos
        require(capas.all { it.numDocumentos == total }) { "Las capas del índice deben tener los mismos documentos" }
        val q = Normalizacion.normalizar(consulta)
        val palabras = Normalizacion.palabras(q).distinct()
        if (palabras.isEmpty() || total == 0) return emptyList()
        val n = palabras.size

        val calidad = Array(n) { FloatArray(total) }
        val ponderada = Array(n) { FloatArray(total) }
        val distancia = Distancia()
        for (capa in capas) {
            for (v in capa.vocabulario.indices) {
                val palabraIndice = capa.vocabulario[v]
                for (i in 0 until n) {
                    val s = CoincidenciaPalabra.puntuar(palabras[i], palabraIndice, distancia)
                    if (s <= 0f) continue
                    val cal = calidad[i]
                    val pon = ponderada[i]
                    for (k in capa.desplazamientos[v] until capa.desplazamientos[v + 1]) {
                        val d = capa.documentos[k]
                        if (s > cal[d]) cal[d] = s
                        val p = s * capa.pesos[k]
                        if (p > pon[d]) pon[d] = p
                    }
                }
            }
        }

        val titulos = capas[0].titulos
        val aciertos = ArrayList<Coincidencia>()
        for (d in 0 until total) {
            var sumaCalidad = 0f
            var mayor = 0f
            var sumaPonderada = 0f
            var todas = true
            for (i in 0 until n) {
                val c = calidad[i][d]
                sumaCalidad += c
                if (c > mayor) mayor = c
                if (c <= 0f) todas = false
                sumaPonderada += ponderada[i][d]
            }
            if (mayor <= 0f) continue
            val promedio = sumaCalidad / n
            val coincide = promedio >= UMBRAL_PROMEDIO - EPS ||
                (n >= 2 && promedio >= UMBRAL_COMPENSADO - EPS && mayor >= CALIDAD_FUERTE)
            if (!coincide) continue
            val escalon = if (todas) ESCALON_COMPLETA else 0.0
            aciertos += Coincidencia(d, escalon + sumaPonderada.toDouble() / n + bonosAnterior(q, titulos[d]))
        }

        if (aciertos.isEmpty()) {
            val bloque = q.replace(" ", "")
            if (bloque.length >= 4) {
                val principales = capas[0].principales
                for (d in 0 until total) {
                    if (principales[d].replace(" ", "").contains(bloque)) aciertos += Coincidencia(d, 0.7)
                }
            }
        }

        aciertos.sortWith(
            compareByDescending<Coincidencia> { it.relevancia }
                .thenBy { titulos[it.documento].length }
                .thenBy { it.documento }
        )
        return if (aciertos.size > limite) aciertos.subList(0, limite).toList() else aciertos
    }

    private fun bonosAnterior(q: String, titulo: String): Double {
        if (titulo.isEmpty()) return 0.0
        var b = when {
            titulo == q -> 0.30
            titulo.startsWith(q) -> 0.15
            titulo.contains(q) -> 0.08
            else -> 0.0
        }
        b += 0.05 * min(1.0, q.length.toDouble() / titulo.length)
        return b
    }

    // ---- Datos variados ----
    private val textos = listOf(
        "", "TÍMIDA SANTA Y PELIGROSA", "Tímida", "Santa Lucía", "Bohemian Rhapsody", "Queen",
        "A Night at the Opera", "Queen of Hearts", "Juice Newton", "Ñandú Azul", "Straße der Liebe",
        "Ørsted", "Łódź Nocturno", "Don't Stop Me Now", "Don’t Stop", "AC/DC", "Æon Flux", "Björk",
        "Café Tacvba", "Cafe Tacuba", "100 Años de Soledad", "2Pac", "¡Ay, Amor!", "...", "🎵 Canción",
        "Zoé", "Los Ángeles Azules", "Éxitos", "日本語 の 歌", "Русский Рок", "Ελληνικά", "a b c d",
        "abcd", "Sin  espacios   dobles", "Peligro", "Vasos Vacíos", "Mon Laferte", "Bad Bunny feat. J Balvin"
    )
    private val consultas = listOf(
        "timidasanta", "timidasantaypeligrosa", "santaypeli", "bohemianrhapsody", "queenof", "nightattheopera",
        "nandu", "nanduazul", "strassederliebe", "orsted", "lodznoc", "dontstopme", "acdc", "aeonflux",
        "cafetacvba", "cafetacuba", "100anos", "2pac", "ayamor", "cancion", "zoelos", "losangelesazules",
        "exitos", "日本語の歌", "русскийрок", "abcd", "abc", "a b c d", "sinespaciosdobles", "  timida   santa ",
        "peligrovasos", "monlaferte", "badbunnyfeat", "jbalvin", "xyzw", "zzzz", "q", "", "TÍMIDA", "santa",
        "timda santa", "queen", "rhapsody bohemian", "vasosvacios", "opera", "ACDC", "café", "cafétacvba"
    )

    private fun <T> Random.de(l: List<T>) = l[nextInt(l.size)]

    private fun documentoAzar(r: Random): Documento {
        val campos = ArrayList<Campo>()
        campos += Campo(TipoCampo.TITULO, r.de(textos))
        if (r.nextInt(4) != 0) campos += Campo(TipoCampo.ARTISTA, r.de(textos))
        if (r.nextInt(3) != 0) campos += Campo(TipoCampo.ALBUM, r.de(textos))
        if (r.nextInt(4) == 0) campos += Campo(TipoCampo.ARTISTA_ALBUM, r.de(textos))
        if (r.nextInt(3) == 0) campos += Campo(TipoCampo.SECUNDARIO, r.de(textos))
        if (r.nextInt(6) == 0) campos += Campo(TipoCampo.TITULO, r.de(textos))   // dos títulos
        return Documento(campos)
    }

    private fun mismas(contexto: String, a: List<Coincidencia>, b: List<Coincidencia>) {
        assertEquals(contexto, a.map { it.documento }, b.map { it.documento })
        assertEquals(contexto, a.map { it.relevancia }, b.map { it.relevancia })
    }

    @Test
    fun `las busquedas dan exactamente lo mismo que antes`() {
        val r = Random(20261216)
        var respaldos = 0
        repeat(150) { ronda ->
            val tamano = when (ronda % 5) { 0 -> 0; 1 -> 1; else -> r.nextInt(2, 60) }
            val docs = List(tamano) { documentoAzar(r) }
            val principal = IndiceBusqueda.construir(docs)
            val secundaria = IndiceBusqueda.construir(List(tamano) {
                Documento(listOf(Campo(TipoCampo.SECUNDARIO, r.de(textos))))
            })
            for (capas in listOf(listOf(principal), listOf(principal, secundaria))) {
                for (q in consultas) for (limite in listOf(100, 3, 0)) {
                    val antes = buscarAnterior(q, capas, limite)
                    val ahora = Buscador.buscar(q, capas, limite)
                    mismas("«$q» ronda=$ronda capas=${capas.size} limite=$limite", antes, ahora)
                    if (antes.isNotEmpty() && antes.all { it.relevancia == 0.7 }) respaldos++
                }
            }
        }
        // Que el respaldo de verdad se haya ejercitado, no solo la búsqueda normal
        assertTrue("el respaldo sin espacios casi no se probó: $respaldos", respaldos > 100)
    }

    @Test
    fun `el indice guarda los principales sin espacios iguales a quitarlos al vuelo`() {
        val r = Random(7)
        repeat(100) {
            val docs = List(r.nextInt(0, 40)) { documentoAzar(r) }
            val indice = IndiceBusqueda.construir(docs)
            assertEquals(indice.principales.map { it.replace(" ", "") }, indice.principalesSinEspacios.toList())
        }
        assertEquals(0, IndiceBusqueda.VACIO.principalesSinEspacios.size)
    }

    @Test
    fun `estimarBytes suma tambien los principales sin espacios`() {
        val indice = IndiceBusqueda.construir(listOf(
            Documento(listOf(Campo(TipoCampo.TITULO, "Tímida Santa"), Campo(TipoCampo.ARTISTA, "Cachirula")))
        ))
        // «timida santa cachirula» (22) y «timidasantacachirula» (20)
        var sinElCampoNuevo = 0L
        for (p in indice.vocabulario) sinElCampoNuevo += 48 + p.length + 8
        sinElCampoNuevo += indice.desplazamientos.size * 4L + indice.documentos.size * 4L + indice.pesos.size * 4L
        for (t in indice.titulos) sinElCampoNuevo += 48 + t.length + 8
        for (p in indice.principales) sinElCampoNuevo += 48 + p.length + 8
        assertEquals(sinElCampoNuevo + 48 + 20 + 8, indice.estimarBytes())
    }
}
