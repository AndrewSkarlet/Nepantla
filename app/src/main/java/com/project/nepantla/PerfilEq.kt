package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject

// ---------- Perfil de ecualizador v1: modelo, validación y edición (0.16.0 #1) ----------
//
// El mismo formato que lee Core (motor/ECUALIZADOR.md): modo gráfico (12 bandas) o paramétrico
// (hasta 16 bandas, 8 tipos). La validación usa los mismos rangos y códigos de error que
// `ecualizador::leer_perfil` del motor; los archivos de motor/pruebas/ecualizador/perfiles los
// prueban los dos lados. Core vuelve a validar al recibirlo. Lógica pura (sin Android).

const val VERSION_PERFIL_EQ = 1
const val MAX_BANDAS_EQ = 16
const val BANDAS_GRAFICO_EQ = 12
const val FRECUENCIA_MIN_EQ = 20.0
const val FRECUENCIA_MAX_EQ = 20_000.0
const val Q_MIN_EQ = 0.1
const val Q_MAX_EQ = 10.0
const val Q_MAX_NOTCH_EQ = 30.0
const val PENDIENTE_MIN_EQ = 0.1
const val PENDIENTE_MAX_EQ = 1.0
const val GANANCIA_GRAFICO_MAX_DB = 12.0
const val GANANCIA_PARAMETRICO_MAX_DB = 15.0
const val PREAMP_MIN_EQ_DB = -24.0
const val PREAMP_MAX_EQ_DB = 12.0
const val Q_BUTTERWORTH = 0.7071067811865476

// Los 8 tipos del motor, con su código de Equalizer APO / AutoEq
enum class TipoFiltroEq(val nombre: String, val codigoApo: String) {
    PICO("Pico", "PK"),
    SHELF_BAJO("Shelf bajo", "LSC"),
    SHELF_ALTO("Shelf alto", "HSC"),
    PASO_BAJO("Paso bajo", "LPQ"),
    PASO_ALTO("Paso alto", "HPQ"),
    PASO_BANDA("Paso banda", "BP"),
    NOTCH("Notch", "NO"),
    PASO_TODO("Paso todo", "AP");

    // Solo pico y shelves tienen ganancia; en los demás se ignora (como en Core)
    val usaGanancia: Boolean get() = this == PICO || this == SHELF_BAJO || this == SHELF_ALTO
    val esShelf: Boolean get() = this == SHELF_BAJO || this == SHELF_ALTO
    val qMax: Double get() = if (this == NOTCH) Q_MAX_NOTCH_EQ else Q_MAX_EQ

    companion object {
        fun desdeClave(clave: String?): TipoFiltroEq? = entries.firstOrNull { it.name == clave }
    }
}

enum class ModoEq { GRAFICO, PARAMETRICO }

data class BandaEq(
    val tipo: TipoFiltroEq = TipoFiltroEq.PICO,
    val frecuenciaHz: Double = 1000.0,
    val q: Double = Q_BUTTERWORTH,
    // Solo shelves: pendiente S de RBJ en lugar de Q (si viene, manda sobre Q)
    val pendiente: Double? = null,
    val gananciaDb: Double = 0.0,
    // Inactiva: se valida pero no suena
    val activa: Boolean = true
)

data class PerfilEq(
    val activo: Boolean = true,
    val modo: ModoEq = ModoEq.PARAMETRICO,
    val preampAutomatico: Boolean = true,
    val preampDb: Double = 0.0,
    // Las dos secciones se conservan: cambiar de modo no pierde ajustes (solo suena la del modo)
    val graficoDb: List<Double> = List(BANDAS_GRAFICO_EQ) { 0.0 },
    val bandas: List<BandaEq> = emptyList()
) {
    // Perfil v1 para Core. `nombre` viaja como dato extra (Core lo ignora; sirve al exportar).
    fun aJson(nombre: String? = null): String = JSONObject().apply {
        put("version", VERSION_PERFIL_EQ)
        nombre?.let { put("nombre", it) }
        put("activo", activo)
        put("modo", modo.name)
        put("preamp", if (preampAutomatico) JSONObject().put("modo", "AUTOMATICO") else JSONObject().put("modo", "MANUAL").put("db", preampDb))
        put("grafico", JSONObject().put("ganancias_db", JSONArray().apply { graficoDb.forEach { put(it) } }))
        put("parametrico", JSONObject().put("bandas", JSONArray().apply {
            bandas.forEach { b ->
                put(JSONObject().apply {
                    put("tipo", b.tipo.name)
                    put("frecuencia_hz", b.frecuenciaHz)
                    put("q", b.q)
                    b.pendiente?.let { put("pendiente", it) }
                    if (b.tipo.usaGanancia) put("ganancia_db", b.gananciaDb)
                    if (!b.activa) put("activa", false)
                })
            }
        }))
    }.toString()

    companion object {
        // Lee un perfil v1 como Core: los campos desconocidos se ignoran; lo que no es válido
        // devuelve los errores (no se ajusta en silencio)
        fun desdeJson(texto: String): ResultadoEq<PerfilEq> {
            val j = runCatching { JSONObject(texto) }.getOrElse {
                return ResultadoEq.error(ErrorEq("JSON_INVALIDO", it.message ?: "JSON inválido"))
            }
            if (!j.has("version") || j.opt("version") !is Number) return ResultadoEq.error(ErrorEq("SIN_VERSION", "El perfil no dice su versión"))
            val version = j.optInt("version")
            if (version != VERSION_PERFIL_EQ) return ResultadoEq.error(ErrorEq("VERSION_DESCONOCIDA", "Perfil versión $version; se entiende la $VERSION_PERFIL_EQ"))
            fun invalido(m: String) = ResultadoEq.error<PerfilEq>(ErrorEq("PERFIL_INVALIDO", m))
            val modo = runCatching { ModoEq.valueOf(j.getString("modo")) }.getOrElse { return invalido("modo ausente o desconocido") }
            val preamp = j.optJSONObject("preamp")
            val manual = preamp?.optString("modo") == "MANUAL"
            if (preamp != null && !manual && preamp.optString("modo") != "AUTOMATICO") return invalido("preamp.modo desconocido")
            if (manual && preamp?.opt("db") !is Number) return invalido("preamp MANUAL sin db")
            val grafico = j.optJSONObject("grafico")?.let { g ->
                val a = g.optJSONArray("ganancias_db") ?: return invalido("grafico sin ganancias_db")
                List(a.length()) { i -> (a.opt(i) as? Number)?.toDouble() ?: return invalido("ganancias_db[$i] no es un número") }
            }
            val bandas = j.optJSONObject("parametrico")?.let { p ->
                val a = p.optJSONArray("bandas") ?: return invalido("parametrico sin bandas")
                List(a.length()) { i ->
                    val b = a.optJSONObject(i) ?: return invalido("banda $i no es un objeto")
                    val tipo = TipoFiltroEq.desdeClave(b.optString("tipo")) ?: return invalido("banda $i: tipo «${b.optString("tipo")}» desconocido")
                    val f = (b.opt("frecuencia_hz") as? Number)?.toDouble() ?: return invalido("banda $i sin frecuencia_hz")
                    // Opcionales, pero si vienen deben ser números (como en Core)
                    for (campo in listOf("q", "pendiente", "ganancia_db")) {
                        if (b.has(campo) && !b.isNull(campo) && b.opt(campo) !is Number) return invalido("banda $i: $campo no es un número")
                    }
                    BandaEq(
                        tipo = tipo, frecuenciaHz = f,
                        q = (b.opt("q") as? Number)?.toDouble() ?: Q_BUTTERWORTH,
                        pendiente = (b.opt("pendiente") as? Number)?.toDouble(),
                        gananciaDb = (b.opt("ganancia_db") as? Number)?.toDouble() ?: 0.0,
                        activa = b.optBoolean("activa", true)
                    )
                }
            }
            if (modo == ModoEq.GRAFICO && grafico == null) return ResultadoEq.error(ErrorEq("FALTA_SECCION", "modo GRAFICO sin la sección «grafico»"))
            if (modo == ModoEq.PARAMETRICO && bandas == null) return ResultadoEq.error(ErrorEq("FALTA_SECCION", "modo PARAMETRICO sin la sección «parametrico»"))
            val perfil = PerfilEq(
                activo = j.optBoolean("activo", true), modo = modo,
                preampAutomatico = !manual, preampDb = if (manual) preamp!!.getDouble("db") else 0.0,
                graficoDb = grafico?.let(::aDoceBandas) ?: List(BANDAS_GRAFICO_EQ) { 0.0 },
                bandas = bandas ?: emptyList()
            )
            return ResultadoEq.de(perfil, validarPerfilEq(perfil))
        }
    }
}

// Un error, con la banda y el campo si aplica (para marcarlo en la interfaz)
// `linea`: la línea del archivo importado (0.16.0 #3), 1 = la primera
data class ErrorEq(val codigo: String, val mensaje: String, val banda: Int? = null, val campo: String? = null, val linea: Int? = null)

// Valor o errores (nunca los dos)
data class ResultadoEq<T>(val valor: T?, val errores: List<ErrorEq>) {
    val ok: Boolean get() = errores.isEmpty() && valor != null

    companion object {
        fun <T> ok(valor: T) = ResultadoEq(valor, emptyList())
        fun <T> error(vararg e: ErrorEq) = ResultadoEq<T>(null, e.toList())
        fun <T> de(valor: T, errores: List<ErrorEq>) = if (errores.isEmpty()) ok(valor) else ResultadoEq<T>(null, errores)
    }
}

private fun fueraDeRango(nombre: String, v: Double, min: Double, max: Double, banda: Int? = null): ErrorEq? =
    if (v.isFinite() && v >= min && v <= max) null
    else ErrorEq("FUERA_DE_RANGO", "$nombre = $v fuera de [$min, $max]", banda, nombre)

// Todos los errores del perfil (Core se detiene en el primero; aquí se listan todos para la
// interfaz). Como Core: solo se revisan los rangos de la sección del modo; las bandas
// inactivas también; la ganancia de los tipos sin ganancia se ignora.
fun validarPerfilEq(p: PerfilEq): List<ErrorEq> {
    val e = mutableListOf<ErrorEq>()
    if (!p.preampAutomatico) fueraDeRango("preamp.db", p.preampDb, PREAMP_MIN_EQ_DB, PREAMP_MAX_EQ_DB)?.let(e::add)
    when (p.modo) {
        ModoEq.GRAFICO -> {
            if (p.graficoDb.size != BANDAS_GRAFICO_EQ) {
                e += ErrorEq("BANDAS_NO_ADMITIDAS", "El gráfico tiene ${p.graficoDb.size} bandas; v1 admite $BANDAS_GRAFICO_EQ")
            } else p.graficoDb.forEachIndexed { i, db ->
                fueraDeRango("ganancias_db", db, -GANANCIA_GRAFICO_MAX_DB, GANANCIA_GRAFICO_MAX_DB, i)?.let(e::add)
            }
        }
        ModoEq.PARAMETRICO -> {
            if (p.bandas.size > MAX_BANDAS_EQ) e += ErrorEq("DEMASIADAS_BANDAS", "${p.bandas.size} bandas; el máximo es $MAX_BANDAS_EQ")
            p.bandas.forEachIndexed { i, b -> e += erroresBanda(b, i) }
        }
    }
    return e
}

fun erroresBanda(b: BandaEq, i: Int? = null): List<ErrorEq> = listOfNotNull(
    fueraDeRango("frecuencia_hz", b.frecuenciaHz, FRECUENCIA_MIN_EQ, FRECUENCIA_MAX_EQ, i),
    fueraDeRango("q", b.q, Q_MIN_EQ, b.tipo.qMax, i),
    b.pendiente?.let { s ->
        if (!b.tipo.esShelf) ErrorEq("FUERA_DE_RANGO", "pendiente solo existe en los shelves", i, "pendiente")
        else fueraDeRango("pendiente", s, PENDIENTE_MIN_EQ, PENDIENTE_MAX_EQ, i)
    },
    if (b.tipo.usaGanancia) fueraDeRango("ganancia_db", b.gananciaDb, -GANANCIA_PARAMETRICO_MAX_DB, GANANCIA_PARAMETRICO_MAX_DB, i) else null
)

// ---------- Edición (cada operación devuelve el perfil nuevo o sus errores; nunca a medias) ----------
object EditorEq {
    // Banda nueva por defecto: pico de 1 kHz, Q 1, 0 dB
    val BANDA_NUEVA = BandaEq(TipoFiltroEq.PICO, 1000.0, 1.0, null, 0.0)

    private fun validado(p: PerfilEq) = ResultadoEq.de(p, validarPerfilEq(p))

    fun agregarBanda(p: PerfilEq, banda: BandaEq = BANDA_NUEVA): ResultadoEq<PerfilEq> {
        if (p.bandas.size >= MAX_BANDAS_EQ) return ResultadoEq.error(ErrorEq("DEMASIADAS_BANDAS", "El máximo es $MAX_BANDAS_EQ bandas"))
        erroresBanda(banda, p.bandas.size).takeIf { it.isNotEmpty() }?.let { return ResultadoEq(null, it) }
        return validado(p.copy(bandas = p.bandas + banda))
    }

    fun quitarBanda(p: PerfilEq, i: Int): ResultadoEq<PerfilEq> =
        if (i !in p.bandas.indices) ResultadoEq.error(ErrorEq("BANDA_INEXISTENTE", "No hay banda $i"))
        else validado(p.copy(bandas = p.bandas.filterIndexed { j, _ -> j != i }))

    fun cambiarBanda(p: PerfilEq, i: Int, banda: BandaEq): ResultadoEq<PerfilEq> {
        if (i !in p.bandas.indices) return ResultadoEq.error(ErrorEq("BANDA_INEXISTENTE", "No hay banda $i"))
        erroresBanda(banda, i).takeIf { it.isNotEmpty() }?.let { return ResultadoEq(null, it) }
        return validado(p.copy(bandas = p.bandas.toMutableList().also { it[i] = banda }))
    }

    // Cambiar de tipo conserva lo que se pueda: la Q se acota al máximo del tipo nuevo (un notch
    // de Q 30 pasa a 10) y la pendiente solo queda en los shelves
    fun cambiarTipo(p: PerfilEq, i: Int, tipo: TipoFiltroEq): ResultadoEq<PerfilEq> {
        val b = p.bandas.getOrNull(i) ?: return ResultadoEq.error(ErrorEq("BANDA_INEXISTENTE", "No hay banda $i"))
        return cambiarBanda(p, i, b.copy(tipo = tipo, q = b.q.coerceIn(Q_MIN_EQ, tipo.qMax), pendiente = b.pendiente.takeIf { tipo.esShelf }))
    }

    fun moverBanda(p: PerfilEq, de: Int, a: Int): ResultadoEq<PerfilEq> {
        if (de !in p.bandas.indices || a !in p.bandas.indices) return ResultadoEq.error(ErrorEq("BANDA_INEXISTENTE", "No hay banda $de o $a"))
        val l = p.bandas.toMutableList()
        l.add(a, l.removeAt(de))
        return validado(p.copy(bandas = l))
    }

    // Ordena por frecuencia (como las muestra un gráfico de respuesta)
    fun ordenarPorFrecuencia(p: PerfilEq): PerfilEq = p.copy(bandas = p.bandas.sortedBy { it.frecuenciaHz })

    fun cambiarGrafico(p: PerfilEq, i: Int, db: Double): ResultadoEq<PerfilEq> {
        if (i !in 0 until BANDAS_GRAFICO_EQ) return ResultadoEq.error(ErrorEq("BANDA_INEXISTENTE", "El gráfico tiene $BANDAS_GRAFICO_EQ bandas"))
        val g = p.graficoDb.let { if (it.size == BANDAS_GRAFICO_EQ) it else List(BANDAS_GRAFICO_EQ) { 0.0 } }
        return validado(p.copy(graficoDb = g.toMutableList().also { it[i] = db }))
    }

    fun cambiarModo(p: PerfilEq, modo: ModoEq): ResultadoEq<PerfilEq> = validado(p.copy(modo = modo))

    fun preampAutomatico(p: PerfilEq): PerfilEq = p.copy(preampAutomatico = true)

    fun preampManual(p: PerfilEq, db: Double): ResultadoEq<PerfilEq> = validado(p.copy(preampAutomatico = false, preampDb = db))

    fun activar(p: PerfilEq, activo: Boolean): PerfilEq = p.copy(activo = activo)
}

// Centros y Q del modo gráfico, como Core (ecualizador.rs). A la misma distancia, 0.83 de octava
val CENTROS_GRAFICO_EQ: List<Double> = listOf(25.0, 45.0, 80.0, 140.0, 250.0, 450.0, 800.0, 1400.0, 2500.0, 4500.0, 8000.0, 14000.0)
const val Q_GRAFICO_EQ = 1.71

// Los de antes de la 0.32.0: 10 bandas de una octava
val CENTROS_10_BANDAS_EQ: List<Double> = List(10) { 1000.0 * Math.pow(2.0, (it - 5).toDouble()) }
val Q_10_BANDAS_EQ: Double = Math.sqrt(2.0)

// Un gráfico de 10 bandas, con lo que le toca a cada una de las 12 entre sus dos vecinas (en medios dB). No suena idéntico:
// medido a 48 kHz, la curva se aparta hasta 2.4 dB en los ajustes rápidos, y 3.6 arriba de 16 kHz. Con una sola banda al máximo,
// unos 5 dB, y 7.6 si es la de 16 kHz. Se convierte al leer y lo guardado no se toca: solo cambia
// cuando el perfil se vuelve a guardar, así que una APK anterior lo sigue abriendo. Otra cantidad se queda igual (y es un error)
fun aDoceBandas(db: List<Double>): List<Double> {
    if (db.size != CENTROS_10_BANDAS_EQ.size) return db
    return CENTROS_GRAFICO_EQ.map { hz ->
        // Posición entre las viejas, que van de octava en octava desde 31.25 Hz
        val x = (Math.log(hz / CENTROS_10_BANDAS_EQ[0]) / Math.log(2.0)).coerceIn(0.0, 9.0)
        val i = x.toInt().coerceAtMost(8)
        // + 0.0: que no quede un −0
        Math.round((db[i] + (db[i + 1] - db[i]) * (x - i)) * 2) / 2.0 + 0.0
    }
}

// ---------- Curva de respuesta (0.16.0 #2b) ----------
// La calcula Core (MotorNepantla.respuestaEcualizador) con los mismos coeficientes que suenan.
data class CurvaEq(
    val frecuenciaReferencia: Int,
    // Frecuencias logarítmicas de 20 Hz a min(20 kHz, 0.49·fs)
    val frecuenciasHz: List<Double>,
    // Cada banda activa del modo, por separado (para dibujarlas)
    val porBandaDb: List<List<Double>>,
    // La suma de las bandas, sin preamp
    val bandasDb: List<Double>,
    val preampDb: Double,
    val picoDb: Double,
    // Lo que suena: bandas + preamp; todo 0 si el perfil está apagado o plano (se salta)
    val totalDb: List<Double>,
    val suena: Boolean
) {
    companion object {
        private fun lista(a: JSONArray?): List<Double> = a?.let { List(it.length()) { i -> it.optDouble(i) } } ?: emptyList()

        fun desdeJson(j: JSONObject): ResultadoEq<CurvaEq> {
            j.optJSONObject("error")?.let { return ResultadoEq.error(ErrorEq(it.optString("codigo"), it.optString("mensaje"))) }
            val por = j.optJSONArray("por_banda_db")
            return ResultadoEq.ok(CurvaEq(
                frecuenciaReferencia = j.optInt("frecuencia_referencia"),
                frecuenciasHz = lista(j.optJSONArray("frecuencias_hz")),
                porBandaDb = por?.let { List(it.length()) { i -> lista(it.optJSONArray(i)) } } ?: emptyList(),
                bandasDb = lista(j.optJSONArray("bandas_db")),
                preampDb = j.optDouble("preamp_db", 0.0),
                picoDb = j.optDouble("pico_db", 0.0),
                totalDb = lista(j.optJSONArray("total_db")),
                suena = j.optBoolean("suena")
            ))
        }
    }
}
