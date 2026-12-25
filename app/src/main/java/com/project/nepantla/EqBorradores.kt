package com.project.nepantla

// ---------- Editar un ecualizador sin tocar el perfil (Interfaz 1.2.0 #19) ----------
//
// Mover un control suena al instante, pero el perfil guardado solo cambia con «Guardar perfil» (o «Establecer a esta
// lista / canción»). Mientras tanto lo movido es un BORRADOR de ese nivel: se guarda en la misma base, así que salir de la
// pantalla o cerrar la app no lo pierde. Lógica pura (con pruebas); la memoria y el hilo los pone AlmacenEq.

// Qué se está ajustando: el global, una canción, un álbum, una playlist o un dispositivo. `clave`: la misma con que se asigna su EQ
data class ObjetivoEq(val nivel: FuenteEq, val clave: String = "") {
    companion object {
        val GLOBAL = ObjetivoEq(FuenteEq.GLOBAL)
        fun cancion(id: Long) = ObjetivoEq(FuenteEq.CANCION, id.toString())
        fun album(clave: String) = ObjetivoEq(FuenteEq.ALBUM, clave)
        fun playlist(nombre: String) = ObjetivoEq(FuenteEq.PLAYLIST, nombre)
        fun dispositivo(clave: String) = ObjetivoEq(FuenteEq.DISPOSITIVO, clave)
    }
}

data class BorradorEq(
    val perfil: PerfilEq,
    // Cómo se llamaría: el del archivo importado, o el del perfil elegido
    val nombre: String? = null,
    // El perfil guardado del que salió
    val baseId: Long? = null,
    // false: lista o canción aún sin «Establecer»; solo se oye mientras se ajusta (AlmacenEq.escuchar)
    val suena: Boolean = true
)

// Los niveles que le tocan a una canción, del que más manda al que menos (PrecedenciaEq.kt)
fun objetivosDe(c: ContextoEq): List<ObjetivoEq> = listOfNotNull(
    c.playlist?.let(ObjetivoEq::playlist), c.mediaId?.let(ObjetivoEq::cancion), c.album?.let(ObjetivoEq::album),
    c.dispositivo?.let(ObjetivoEq::dispositivo), ObjetivoEq.GLOBAL
)

private fun AsignacionesEq.de(nivel: FuenteEq): Long? = when (nivel) {
    FuenteEq.PLAYLIST -> playlist
    FuenteEq.CANCION -> cancion
    FuenteEq.ALBUM -> album
    FuenteEq.DISPOSITIVO -> dispositivo
    FuenteEq.GLOBAL -> global
    FuenteEq.NINGUNO -> null
}

fun eqDeBorrador(o: ObjetivoEq, b: BorradorEq): EqDePista =
    EqDePista(o.nivel, b.baseId, listOfNotNull(b.nombre, "(sin guardar)").joinToString(" "), b.perfil.aJson())

// La misma regla de perfilEfectivo, contando lo que está sin guardar: en cada nivel, el borrador va antes que el perfil
fun eqConBorradores(c: ContextoEq, a: AsignacionesEq, borrador: (ObjetivoEq) -> BorradorEq?, perfil: (Long) -> PerfilGuardado?): EqDePista {
    for (o in objetivosDe(c)) {
        borrador(o)?.takeIf { it.suena }?.let { return eqDeBorrador(o, it) }
        a.de(o.nivel)?.let(perfil)?.let { return EqDePista(o.nivel, it.id, it.nombre, it.perfil.aJson()) }
    }
    return EqDePista.NINGUNO
}

class BorradoresEqSql(private val base: BaseSql) {
    init { EsquemaEq.crear(base) }

    // Uno que ya no se pudiera leer se omite
    fun todos(): Map<ObjetivoEq, BorradorEq> = base.consultar("SELECT nivel, clave, perfil, nombre, base_id, suena FROM eq_borrador").mapNotNull { r ->
        val nivel = FuenteEq.entries.firstOrNull { it.name == r[0] } ?: return@mapNotNull null
        val perfil = PerfilEq.desdeJson(r[2] as String).valor ?: return@mapNotNull null
        ObjetivoEq(nivel, r[1] as String) to BorradorEq(perfil, r[3] as String?, (r[4] as Number?)?.toLong(), (r[5] as Number).toInt() == 1)
    }.toMap()

    fun poner(o: ObjetivoEq, b: BorradorEq) = base.ejecutar(
        "INSERT OR REPLACE INTO eq_borrador (nivel, clave, perfil, nombre, base_id, suena) VALUES (?, ?, ?, ?, ?, ?)",
        o.nivel.name, o.clave, b.perfil.aJson(), b.nombre, b.baseId, if (b.suena) 1 else 0
    )

    fun quitar(o: ObjetivoEq) = base.ejecutar("DELETE FROM eq_borrador WHERE nivel = ? AND clave = ?", o.nivel.name, o.clave)
}

// Cuántos ecualizadores hay y quién los usa
data class ResumenEq(val perfiles: List<PerfilGuardado>, val usos: Map<ObjetivoEq, Long>) {
    fun cuantos(nivel: FuenteEq): Int = usos.keys.count { it.nivel == nivel }

    // «Global · 2 canciones · 1 lista»
    fun usosDe(id: Long): String {
        val suyos = usos.filterValues { it == id }.keys.groupBy { it.nivel }
        return listOfNotNull(
            "Global".takeIf { FuenteEq.GLOBAL in suyos },
            suyos[FuenteEq.CANCION]?.let { contar(it.size, "canción", "canciones") },
            suyos[FuenteEq.ALBUM]?.let { contar(it.size, "álbum", "álbumes") },
            suyos[FuenteEq.PLAYLIST]?.let { contar(it.size, "lista", "listas") },
            suyos[FuenteEq.DISPOSITIVO]?.let { contar(it.size, "dispositivo", "dispositivos") }
        ).joinToString(" · ").ifEmpty { "Sin usar" }
    }
}

// «Rock» si está libre; si no, «Rock (lista)», «Rock (lista 2)»… Nunca se pisa un perfil que no es suyo
fun nombreLibreEq(titulo: String, detalle: String, ocupado: (String) -> Boolean): String {
    val limpio = limpiarNombreEq(titulo).ifEmpty { "Sin nombre" }
    limpio.take(NOMBRE_EQ_MAX).trim().let { if (!ocupado(it)) return it }
    val corto = limpiarNombreEq(detalle).take(NOMBRE_EQ_MAX / 2)
    var n = 1
    while (true) {
        val sufijo = if (n == 1) " ($corto)" else " ($corto $n)"
        val candidato = limpio.take(NOMBRE_EQ_MAX - sufijo.length).trim() + sufijo
        if (!ocupado(candidato)) return candidato
        n++
    }
}

// Guardar, establecer y restablecer. Síncrono: fuera del hilo principal
class EdicionEq(private val base: BaseSql, private val perfiles: PerfilesEq, private val asignaciones: AsignacionesEqSql) {
    fun asignado(o: ObjetivoEq): PerfilGuardado? = when (o.nivel) {
        FuenteEq.GLOBAL -> asignaciones.global()
        FuenteEq.CANCION -> asignaciones.deCancion(o.clave.toLong())
        FuenteEq.ALBUM -> asignaciones.deAlbum(o.clave)
        FuenteEq.DISPOSITIVO -> asignaciones.deDispositivo(o.clave)
        FuenteEq.PLAYLIST -> asignaciones.dePlaylist(o.clave)
        FuenteEq.NINGUNO -> null
    }?.let(perfiles::obtener)

    // null = quitarlo de ahí; el perfil sigue guardado
    fun asignar(o: ObjetivoEq, id: Long?): ResultadoEq<Unit> = when (o.nivel) {
        FuenteEq.GLOBAL -> asignaciones.fijarGlobal(id)
        FuenteEq.CANCION -> asignaciones.fijarCancion(o.clave.toLong(), id)
        FuenteEq.ALBUM -> asignaciones.fijarAlbum(o.clave, id)
        FuenteEq.DISPOSITIVO -> asignaciones.fijarDispositivo(o.clave, id)
        FuenteEq.PLAYLIST -> asignaciones.fijarPlaylist(o.clave, id)
        FuenteEq.NINGUNO -> ResultadoEq.ok(Unit)
    }

    // «Guardar perfil»: con el nombre de `actual` lo actualiza; con otro crea uno. Queda asignado
    fun guardar(o: ObjetivoEq, perfil: PerfilEq, nombre: String, actual: Long?): ResultadoEq<PerfilGuardado> = base.transaccion {
        val mismo = actual?.let(perfiles::obtener)?.takeIf { claveNombreEq(it.nombre) == claveNombreEq(nombre) }
        (if (mismo != null) perfiles.guardar(mismo.id, perfil) else perfiles.crear(nombre, perfil))
            .also { r -> r.valor?.let { asignar(o, it.id) } }
    }

    // «Establecer a esta lista», «a esta canción» o «a este dispositivo»: un perfil con su nombre. Si ya tiene el suyo, se actualiza ese.
    // `elegido`: el perfil guardado del que salió; sin cambios, se usa tal cual y no se copia
    fun establecer(o: ObjetivoEq, perfil: PerfilEq, titulo: String, detalle: String, elegido: Long?): ResultadoEq<PerfilGuardado> = base.transaccion {
        elegido?.let(perfiles::obtener)?.takeIf { it.perfil == perfil }?.let { asignar(o, it.id); return@transaccion ResultadoEq.ok(it) }
        val suyo = propio(o) ?: asignado(o)?.takeIf { claveNombreEq(it.nombre) == claveNombreEq(titulo) }
        val r = if (suyo != null) perfiles.guardar(suyo.id, perfil) else perfiles.crear(nombreLibreEq(titulo, detalle) { perfiles.nombreOcupado(it) }, perfil)
        r.valor?.let {
            base.ejecutar("INSERT OR REPLACE INTO eq_propio (nivel, clave, perfil_id) VALUES (?, ?, ?)", o.nivel.name, o.clave, it.id)
            asignar(o, it.id)
        }
        r
    }

    // El que se creó para él, aunque ahora no lo use
    fun propio(o: ObjetivoEq): PerfilGuardado? =
        (base.consultar("SELECT perfil_id FROM eq_propio WHERE nivel = ? AND clave = ?", o.nivel.name, o.clave).firstOrNull()?.get(0) as Number?)
            ?.toLong()?.let(perfiles::obtener)

    fun resumen(): ResumenEq {
        fun de(tabla: String, columna: String, objetivo: (String) -> ObjetivoEq) =
            base.consultar("SELECT $columna, perfil_id FROM $tabla ORDER BY $columna").associate { objetivo(it[0].toString()) to (it[1] as Number).toLong() }
        return ResumenEq(
            perfiles.listar(),
            de("eq_global", "id") { ObjetivoEq.GLOBAL } + de("eq_playlist", "playlist", ObjetivoEq::playlist) +
                de("eq_album", "album", ObjetivoEq::album) + de("eq_dispositivo", "dispositivo", ObjetivoEq::dispositivo) + de("eq_cancion", "media_id") { ObjetivoEq.cancion(it.toLong()) }
        )
    }

    // Nada queda ecualizado. Los perfiles guardados no se tocan
    fun restablecerTodo() = base.transaccion {
        for (tabla in listOf("eq_playlist", "eq_cancion", "eq_album", "eq_dispositivo", "eq_borrador")) base.ejecutar("DELETE FROM $tabla")
        asignaciones.fijarGlobal(null)
        Unit
    }
}

// ---------- Cambios rápidos ----------

// Solo cambian las 12 bandas del gráfico: los filtros del paramétrico siguen ahí
val AJUSTES_RAPIDOS_EQ: List<Pair<String, List<Double>>> = listOf(
    "Plano" to List(BANDAS_GRAFICO_EQ) { 0.0 },
    "Graves" to listOf(5.5, 5.0, 4.5, 2.5, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    "Agudos" to listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.5, 2.0, 3.5, 4.5, 5.5),
    "Voz" to listOf(-1.5, -1.0, -1.0, -0.5, 0.0, 1.5, 2.5, 3.5, 3.5, 1.5, 0.0, -0.5),
    "Rock" to listOf(4.5, 4.0, 3.5, 2.5, 0.5, -1.0, -1.0, 0.0, 2.0, 3.0, 3.5, 4.0)
)

// «Restablecer»: deja plano lo que se está viendo (gráfico o paramétrico) sin tocar lo otro ni quitar filtros. Los que no
// tienen ganancia (paso alto, notch…) se apagan: a 0 dB seguirían cortando
fun aplanar(p: PerfilEq): PerfilEq = p.copy(preampAutomatico = true, preampDb = 0.0).let { q ->
    if (q.modo == ModoEq.GRAFICO) q.copy(graficoDb = List(BANDAS_GRAFICO_EQ) { 0.0 })
    else q.copy(bandas = q.bandas.map { if (it.tipo.usaGanancia) it.copy(gananciaDb = 0.0) else it.copy(activa = false) })
}

// Un archivo solo trae un modo: del otro se conserva lo que había
fun conImportado(actual: PerfilEq, nuevo: PerfilEq): PerfilEq =
    if (nuevo.modo == ModoEq.GRAFICO) nuevo.copy(bandas = actual.bandas) else nuevo.copy(graficoDb = actual.graficoDb)
