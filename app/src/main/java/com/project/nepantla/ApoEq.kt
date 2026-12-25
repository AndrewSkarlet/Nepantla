package com.project.nepantla

import java.math.BigDecimal
import kotlin.math.pow
import kotlin.math.sqrt

// ---------- Importar y exportar Equalizer APO / AutoEq (0.16.0 #3) ----------
//
// El formato de texto de Equalizer APO, que también escribe AutoEq («ParametricEQ.txt»):
//
//   Preamp: -6.3 dB
//   Filter 1: ON LSC Fc 105 Hz Gain 6.5 dB Q 0.70
//   Filter 2: ON PK Fc 125 Hz Gain -2.7 dB Q 0.55
//
// Importar da un PerfilEq paramétrico o la lista de TODOS los errores (con su línea); nada se
// aplica a medias. Exportar escribe un texto que este importador vuelve a leer igual (y que
// Equalizer APO entiende). Lógica pura; el DSP no cambia.

data class ImportacionEq(
    val perfil: PerfilEq,
    // El nombre si el archivo lo trae (exportado por Nepantla); AutoEq no lo trae: usar el del archivo
    val nombre: String?,
    // Lo que se ignoró o se interpretó (para mostrarlo; no impide importar)
    val avisos: List<String>
)

object ApoEq {
    // Pistas de Nepantla en comentarios (Equalizer APO los ignora): lo que APO no puede expresar
    private const val PISTA = "# Nepantla-"

    private val numero = Regex("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?$")
    private val comandoFiltro = Regex("^filter\\s*\\d*$", RegexOption.IGNORE_CASE)
    private val pendienteDb = Regex("^\\d+(\\.\\d+)?db$", RegexOption.IGNORE_CASE)

    // Código de APO → tipo de Nepantla
    private val tipos = mapOf(
        "PK" to TipoFiltroEq.PICO, "PEQ" to TipoFiltroEq.PICO,
        "LSC" to TipoFiltroEq.SHELF_BAJO, "HSC" to TipoFiltroEq.SHELF_ALTO,
        "LP" to TipoFiltroEq.PASO_BAJO, "LPQ" to TipoFiltroEq.PASO_BAJO,
        "HP" to TipoFiltroEq.PASO_ALTO, "HPQ" to TipoFiltroEq.PASO_ALTO,
        "BP" to TipoFiltroEq.PASO_BANDA, "NO" to TipoFiltroEq.NOTCH, "AP" to TipoFiltroEq.PASO_TODO
    )

    // Los que necesitan Q (o BW): se definen por su ancho
    private val conAnchoObligatorio = setOf(TipoFiltroEq.PICO, TipoFiltroEq.PASO_BANDA, TipoFiltroEq.NOTCH, TipoFiltroEq.PASO_TODO)

    private fun aNumero(t: String): Double? = t.takeIf { numero.matches(it) }?.toDouble()?.takeIf { it.isFinite() }

    // Ancho de banda en octavas → Q (fórmula de RBJ)
    fun qDeOctavas(n: Double): Double = sqrt(2.0.pow(n)) / (2.0.pow(n) - 1.0)

    // Pendiente S de un shelf → la Q que da el mismo filtro RBJ con esa ganancia
    fun qDePendiente(s: Double, gananciaDb: Double): Double {
        val a = 10.0.pow(gananciaDb / 40.0)
        return 1.0 / sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
    }

    private class Filtro(val linea: Int, val banda: BandaEq)

    fun importar(texto: String): ResultadoEq<ImportacionEq> {
        val errores = mutableListOf<ErrorEq>()
        val avisos = mutableListOf<String>()
        val filtros = mutableListOf<Filtro>()
        var preamp: Double? = null
        var lineaPreamp: Int? = null
        var nombre: String? = null
        var modoGrafico = false
        var activo = true
        // Pistas de bandas con pendiente: número de filtro (1…) → (q, pendiente)
        val pendientes = mutableMapOf<Int, Pair<Double, Double>>()

        val lineas = texto.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        lineas.forEachIndexed { i, cruda ->
            val n = i + 1
            val linea = cruda.trim()
            fun error(codigo: String, mensaje: String) { errores += ErrorEq(codigo, "Línea $n: $mensaje", linea = n) }
            if (linea.isEmpty()) return@forEachIndexed
            if (linea.startsWith("#")) {
                if (linea.startsWith(PISTA)) leerPista(linea.removePrefix(PISTA))?.let { (clave, valor) ->
                    when {
                        clave == "nombre" -> nombre = valor
                        clave == "modo" -> modoGrafico = valor.equals("GRAFICO", ignoreCase = true)
                        clave == "activo" -> activo = !valor.equals("no", ignoreCase = true)
                        clave.startsWith("banda ") -> {
                            val num = clave.removePrefix("banda ").trim().toIntOrNull()
                            val partes = valor.split(Regex("\\s+"))
                            val q = partes.indexOf("q").takeIf { it >= 0 }?.let { partes.getOrNull(it + 1)?.let(::aNumero) }
                            val s = partes.indexOf("pendiente").takeIf { it >= 0 }?.let { partes.getOrNull(it + 1)?.let(::aNumero) }
                            if (num != null && q != null && s != null) pendientes[num] = q to s
                        }
                    }
                }
                return@forEachIndexed
            }
            val dosPuntos = linea.indexOf(':')
            if (dosPuntos < 0) return@forEachIndexed error("LINEA_INVALIDA", "no se entiende «$linea»")
            val comando = linea.substring(0, dosPuntos).trim()
            val resto = linea.substring(dosPuntos + 1).trim()
            when {
                comando.equals("Preamp", ignoreCase = true) -> {
                    val t = resto.split(Regex("\\s+"))
                    val v = t.getOrNull(0)?.let(::aNumero)
                    if (v == null || t.size > 2 || (t.size == 2 && !t[1].equals("dB", ignoreCase = true))) {
                        error("NUMERO_INVALIDO", "Preamp: se esperaba «Preamp: -6.3 dB»")
                    } else {
                        // Equalizer APO suma los Preamp de un mismo archivo
                        preamp = (preamp ?: 0.0) + v
                        lineaPreamp = lineaPreamp ?: n
                    }
                }
                comandoFiltro.matches(comando) -> leerFiltro(resto, n, ::error)?.let { filtros += Filtro(n, it) }
                comando.equals("Device", ignoreCase = true) -> avisos += "Línea $n: «Device» se ignora (el perfil vale para cualquier salida)"
                comando.equals("Channel", ignoreCase = true) -> {
                    val canales = resto.uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
                    if (canales == setOf("ALL") || canales == setOf("L", "R")) avisos += "Línea $n: «Channel: $resto» se ignora (Nepantla ecualiza los dos canales igual)"
                    else error("CANALES_NO_ADMITIDOS", "«Channel: $resto»: Nepantla aplica el mismo EQ a los dos canales; no puede ecualizar uno solo")
                }
                comando.equals("GraphicEQ", ignoreCase = true) ->
                    error("GRAFICO_APO_NO_ADMITIDO", "«GraphicEQ» (curva de puntos) no se puede representar con bandas; usa el «ParametricEQ» de AutoEq")
                comando.lowercase() in setOf("include", "convolution", "copy", "delay", "stage", "if", "elseif", "else", "endif", "eval", "loudnesscorrection") ->
                    error("COMANDO_NO_ADMITIDO", "el comando «$comando» de Equalizer APO no se puede importar")
                else -> error("LINEA_INVALIDA", "comando «$comando» desconocido")
            }
        }

        if (filtros.isEmpty() && preamp == null && errores.isEmpty()) {
            errores += ErrorEq("SIN_FILTROS", "El archivo no tiene «Preamp» ni «Filter»")
        }
        if (filtros.size > MAX_BANDAS_EQ) {
            errores += ErrorEq("DEMASIADAS_BANDAS", "El archivo tiene ${filtros.size} filtros; Nepantla admite hasta $MAX_BANDAS_EQ")
        }
        // Rangos de cada banda (los mismos que Core), con su línea
        filtros.forEachIndexed { i, f ->
            erroresBanda(f.banda, i).forEach { e -> errores += e.copy(mensaje = "Línea ${f.linea}: ${e.mensaje}", linea = f.linea) }
        }
        preamp?.let { p ->
            if (!(p >= PREAMP_MIN_EQ_DB && p <= PREAMP_MAX_EQ_DB)) {
                errores += ErrorEq("FUERA_DE_RANGO", "Línea $lineaPreamp: Preamp $p dB fuera de [$PREAMP_MIN_EQ_DB, $PREAMP_MAX_EQ_DB]", campo = "preamp.db", linea = lineaPreamp)
            }
        }
        if (errores.isNotEmpty()) return ResultadoEq(null, errores)

        var bandas = filtros.mapIndexed { i, f ->
            pendientes[i + 1]?.let { (q, s) -> if (f.banda.tipo.esShelf) f.banda.copy(q = q, pendiente = s) else null } ?: f.banda
        }
        if (preamp == null) avisos += "Sin «Preamp»: se usa el preamp automático de Nepantla (evita saturar)"
        var perfil = PerfilEq(
            activo = activo, modo = ModoEq.PARAMETRICO,
            preampAutomatico = preamp == null, preampDb = preamp ?: 0.0, bandas = bandas
        )
        // Exportado desde el modo gráfico de Nepantla: vuelve a serlo si son sus 12 bandas, o las 10 de antes
        if (modoGrafico) {
            fun son(centros: List<Double>, q: Double) = bandas.size == centros.size && bandas.withIndex().all { (i, b) ->
                b.tipo == TipoFiltroEq.PICO && b.activa && b.frecuenciaHz == centros[i] && b.q == q
            }
            if (son(CENTROS_GRAFICO_EQ, Q_GRAFICO_EQ) || son(CENTROS_10_BANDAS_EQ, Q_10_BANDAS_EQ))
                perfil = perfil.copy(modo = ModoEq.GRAFICO, graficoDb = aDoceBandas(bandas.map { it.gananciaDb }), bandas = emptyList())
        }
        // Lo que se leyó ya pasó los rangos; la validación completa por si acaso (gráfico ±12 dB)
        val finales = validarPerfilEq(perfil)
        return if (finales.isEmpty()) ResultadoEq.ok(ImportacionEq(perfil, nombre, avisos)) else ResultadoEq(null, finales)
    }

    private fun leerPista(texto: String): Pair<String, String>? {
        val i = texto.indexOf(':').takeIf { it > 0 } ?: return null
        return texto.substring(0, i).trim().lowercase() to texto.substring(i + 1).trim()
    }

    // «ON PK Fc 105 Hz Gain 6.5 dB Q 0.70» → banda (o null y los errores)
    private fun leerFiltro(resto: String, n: Int, error: (String, String) -> Unit): BandaEq? {
        val t = resto.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val estado = t.getOrNull(0)?.uppercase()
        if (estado != "ON" && estado != "OFF") { error("LINEA_INVALIDA", "el filtro debe empezar con ON u OFF"); return null }
        val codigo = t.getOrNull(1)?.uppercase() ?: run { error("LINEA_INVALIDA", "falta el tipo de filtro"); return null }
        if (codigo == "LS" || codigo == "HS") {
            val conPendiente = t.getOrNull(2)?.let { pendienteDb.matches(it) } == true
            error("TIPO_NO_ADMITIDO",
                if (conPendiente) "«$codigo ${t[2]}» (pendiente en dB/octava) no tiene equivalente en Nepantla; usa ${codigo}C con Q"
                else "«$codigo» usa la frecuencia central del shelf; Nepantla usa la de esquina (${codigo}C). Usa ${codigo}C")
            return null
        }
        val tipo = tipos[codigo] ?: run {
            error("TIPO_DESCONOCIDO", "tipo de filtro «$codigo» desconocido (se admiten ${tipos.keys.joinToString(", ")})")
            return null
        }
        var fc: Double? = null
        var ganancia: Double? = null
        var q: Double? = null
        var i = 2
        fun valor(nombre: String): Double? {
            val v = t.getOrNull(i + 1)?.let(::aNumero)
            if (v == null) error("NUMERO_INVALIDO", "«$nombre» sin un número válido")
            return v
        }
        while (i < t.size) {
            when (t[i].lowercase()) {
                "fc" -> { fc = valor("Fc") ?: return null; i += 2; if (t.getOrNull(i).equals("Hz", ignoreCase = true)) i++ }
                "gain" -> { ganancia = valor("Gain") ?: return null; i += 2; if (t.getOrNull(i).equals("dB", ignoreCase = true)) i++ }
                "q" -> { q = valor("Q") ?: return null; i += 2 }
                "bw" -> {
                    if (!t.getOrNull(i + 1).equals("Oct", ignoreCase = true)) { error("LINEA_INVALIDA", "ancho de banda: se esperaba «BW Oct 1.0»"); return null }
                    i++
                    val oct = valor("BW Oct") ?: return null
                    if (oct <= 0.0) { error("FUERA_DE_RANGO", "BW Oct $oct debe ser mayor que 0"); return null }
                    q = qDeOctavas(oct); i += 2
                }
                else -> { error("LINEA_INVALIDA", "parámetro «${t[i]}» desconocido"); return null }
            }
        }
        if (fc == null) { error("FALTA_PARAMETRO", "falta «Fc»"); return null }
        if (tipo.usaGanancia && ganancia == null) { error("FALTA_PARAMETRO", "el tipo $codigo necesita «Gain»"); return null }
        if (tipo in conAnchoObligatorio && q == null) { error("FALTA_PARAMETRO", "el tipo $codigo necesita «Q» o «BW Oct»"); return null }
        // LP / HP de APO: 2.º orden Butterworth (Q 0.7071); los shelves sin Q, igual
        return BandaEq(tipo, fc!!, q ?: Q_BUTTERWORTH, null, if (tipo.usaGanancia) ganancia!! else 0.0, activa = estado == "ON")
    }

    // ---------- Exportar ----------

    // Sin «.0» de más y sin notación científica; Double.toString da la representación más corta
    // que se vuelve a leer igual
    private fun num(x: Double): String =
        if (x == Math.rint(x) && kotlin.math.abs(x) < 1e15) x.toLong().toString() else BigDecimal(x.toString()).toPlainString()

    /**
     * Texto de Equalizer APO. Lo que APO no puede expresar va en comentarios «# Nepantla-…» que
     * APO ignora y este importador lee: nombre, modo gráfico, perfil apagado y la pendiente de los
     * shelves (en APO, la Q equivalente). Solo se exporta la sección del modo activo.
     */
    fun exportar(perfil: PerfilEq, nombre: String? = null): String = buildString {
        appendLine("# Ecualizador exportado por Nepantla (Equalizer APO / AutoEq)")
        nombre?.let { appendLine("${PISTA}nombre: ${limpiarNombreEq(it)}") }
        if (perfil.modo == ModoEq.GRAFICO) appendLine("${PISTA}modo: GRAFICO")
        if (!perfil.activo) appendLine("${PISTA}activo: no")
        if (perfil.preampAutomatico) appendLine("# Preamp automático de Nepantla: sin línea «Preamp»")
        else appendLine("Preamp: ${num(perfil.preampDb)} dB")
        val bandas = if (perfil.modo == ModoEq.GRAFICO)
            perfil.graficoDb.mapIndexed { i, db -> BandaEq(TipoFiltroEq.PICO, CENTROS_GRAFICO_EQ[i], Q_GRAFICO_EQ, null, db) }
        else perfil.bandas
        bandas.forEachIndexed { i, b ->
            val n = i + 1
            val q = b.pendiente?.let { s ->
                appendLine("${PISTA}banda $n: q ${num(b.q)} pendiente ${num(s)}")
                qDePendiente(s, b.gananciaDb)
            } ?: b.q
            append("Filter $n: ${if (b.activa) "ON" else "OFF"} ${b.tipo.codigoApo} Fc ${num(b.frecuenciaHz)} Hz")
            if (b.tipo.usaGanancia) append(" Gain ${num(b.gananciaDb)} dB")
            appendLine(" Q ${num(q)}")
        }
    }
}
