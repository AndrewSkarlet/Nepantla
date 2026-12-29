package com.project.nepantla

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

// Respaldos .nep: lo que se guarda vuelve igual, cada canción se busca en el teléfono nuevo, y un archivo malo no cambia nada.
// Con el SQL real; lo que toca Android (los ajustes, el selector y volver a abrir la app) hay que verlo en un teléfono
class RespaldoTest {
    private val base = BaseSqlPrueba()
    @After fun cerrar() = base.close()

    private fun senas(id: Long, nombre: String, ruta: String? = "/storage/emulated/0/Music/$nombre", tamano: Long = 1_000, titulo: String = "T $nombre", artista: String = "Ana", ms: Long = 60_000) =
        SenasArchivo(id, nombre, tamano, 5, ms, titulo, artista, ruta)
    private fun guardada(s: SenasArchivo, album: String = "Uno", inicio: Int? = null) = SenasRespaldo(s, album, inicio)
    private fun aqui(s: SenasArchivo, album: String = "Uno", presente: Boolean = true) = CancionDeAqui(s, album, presente)

    private val ajustes: AjustesGuardados = mapOf(
        "nepantla_ajustes" to mapOf("tema" to "OSCURO", "rg_preamp" to -3.5f, "crossfade_s" to 4, "limitador_suave" to false),
        COLECCIONES_NEP to mapOf("favoritos" to setOf("1", "2"), "listas" to """{"Mía":[2,1,3]}""", "listas_avanzadas" to setOf("Mía"), "sonido_listas" to """{"Mía":{"mezcla_s":4}}"""),
        HISTORIAL_NEP to mapOf("recientes" to "2,1", "veces_1" to 3, "veces_2" to 4, "mes_2026-12" to "1:3:90;2:4:80"),
        CORRECCIONES_NEP to mapOf("1" to "128.0;"),
        AUDIOLIBROS_NEP to mapOf("marcados" to setOf("3"))
    )

    private fun respaldo(a: AjustesGuardados = ajustes, eq: JSONObject = JSONObject(), canciones: Map<Long, SenasRespaldo> = emptyMap()) =
        Respaldo(1_000, "Prueba", "aquí", a, eq, canciones)
    private fun nep(r: Respaldo = respaldo(), imagenes: Map<String, ByteArray> = emptyMap()) =
        ByteArrayOutputStream().also { s -> escribirNep(s, r, imagenes.mapValues { (_, b) -> { b.inputStream() } }) }.toByteArray()
    private fun zip(vararg entradas: Pair<String, ByteArray>) = ByteArrayOutputStream().also { s ->
        ZipOutputStream(s).use { z -> entradas.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun lo_guardado_vuelve_igual() {
        val canciones = mapOf(1L to guardada(senas(1, "a")), 7L to guardada(senas(9, "disco.iso", ruta = null), inicio = 4500))
        val imagenes = HashMap<String, ByteArrayOutputStream>()
        val l = leerNep(nep(respaldo(canciones = canciones), mapOf("imagenes/listas/TcOtYQ.jpg" to byteArrayOf(1, 2, 3))).inputStream()) { n -> ByteArrayOutputStream().also { imagenes[n] = it } }
        val r = (l as LecturaNep.Bien).respaldo
        for ((archivo, valores) in ajustes) assertEquals(archivo, valores, r.ajustes[archivo])
        assertEquals("aquí", r.instalacion)
        assertEquals(canciones.getValue(1), r.canciones[1])
        assertEquals(4500, r.canciones.getValue(7).inicio)
        assertArrayEquals(byteArrayOf(1, 2, 3), imagenes.getValue("imagenes/listas/TcOtYQ.jpg").toByteArray())
        assertEquals("2 favoritas · 1 lista · 0 ecualizadores", resumenDeRespaldo(r))
    }

    // Un ajuste con otro tipo cerraría la app al abrirse, y uno que no se guarda no puede llegar por aquí
    @Test
    fun solo_entra_lo_conocido_y_con_su_tipo() {
        val j = JSONObject(respaldo().aJson())
        j.getJSONObject("ajustes").put("nepantla_red", JSONObject().put("datos", "x"))
            .put("nepantla_ajustes", JSONObject().put("tema", 5).put("crossfade_s", "4").put("limitador_suave", 1).put("otra", true).put("rg_preamp", 2))
            .put("nepantla_artistas", JSONObject().put("musicbrainz", true).put("portadasDeAlbum", false))
        val a = (Respaldo.deJson(j.toString()) as LecturaNep.Bien).respaldo.ajustes
        assertEquals(mapOf("rg_preamp" to 2f), a["nepantla_ajustes"])
        assertEquals(mapOf("portadasDeAlbum" to false), a["nepantla_artistas"])
        assertFalse("nepantla_red" in a)
    }

    // Si alguien agrega un ajuste y no decide si va en el respaldo, falla aquí
    @Test
    fun todo_ajuste_de_la_app_se_guarda_o_dice_por_que_no() {
        val fuentes = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()
        val constantes = fuentes.flatMap { f -> Regex("""const val (\w+)(?::\s*String)? = "([^"]+)"""").findAll(f.readText()).map { it.groupValues[1] to it.groupValues[2] } }.groupBy({ it.first }) { it.second }
        val conocidas = AJUSTES_NEP.values.flatMap { it.keys } + AJUSTES_FUERA.keys.map { it.substringAfter('/') }
        // Los archivos que se quedan fuera enteros, y el que no guarda ajustes
        val fuera = setOf("PiezasAndroid.kt", "Depuracion.kt", "MedidorConsumo.kt", "InformesComunes.kt", "RespaldoAndroid.kt", "RespaldoAutomatico.kt", "WidgetNepantla.kt")
        var vistas = 0
        for (f in fuentes) if (f.name !in fuera && "SharedPreferences" in f.readText())
            for (m in Regex("""\.put(?:String|StringSet|Boolean|Int|Float|Long)\(\s*("([^"$]+)|[A-Z_]+\b)""").findAll(f.readText())) {
                val claves = m.groupValues[2].ifEmpty { null }?.let(::listOf) ?: constantes[m.groupValues[1]] ?: continue
                vistas++
                assertTrue("${f.name}: «$claves» no está en AJUSTES_NEP ni en AJUSTES_FUERA", claves.any { c -> conocidas.any { it == c || it != "*" && it.startsWith(c) } })
            }
        assertTrue("Se vieron muy pocas: $vistas", vistas > 40)
        val archivos = fuentes.flatMap { f -> Regex(""""(nepantla_[a-z_]+)", Context.MODE_PRIVATE|PREFS = "(nepantla_[a-z_]+)"""").findAll(f.readText()).map { it.groupValues[1] + it.groupValues[2] } }.toSet()
        for (a in archivos) assertTrue(a, a in AJUSTES_NEP || "$a/*" in AJUSTES_FUERA)
    }

    // ---------- Buscar cada canción ----------

    @Test
    fun en_el_mismo_sitio_aunque_la_memoria_se_llame_distinto() {
        val e = emparejar(
            mapOf(1L to guardada(senas(1, "a.flac", "/storage/1A2B-3C4D/Música/a.flac")), 2L to guardada(senas(2, "b.ape", "primary:Music/b.ape"))),
            listOf(aqui(senas(50, "a.flac", "/storage/9999-AAAA/música/A.flac")), aqui(senas(-8, "b.ape", "/storage/emulated/0/Music/b.ape")))
        )
        assertEquals(mapOf(1L to 50L, 2L to -8L), e.ids)
        assertEquals(0, e.faltan)
    }

    @Test
    fun en_otra_carpeta_con_otras_etiquetas_o_en_otro_formato() {
        val e = emparejar(
            mapOf(1L to guardada(senas(1, "a.flac")), 2L to guardada(senas(2, "b.flac", titulo = "Sol")), 3L to guardada(senas(3, "c.flac", titulo = "Mar"))),
            listOf(
                aqui(senas(51, "a.flac", "/storage/emulated/0/Otra/a.flac", titulo = "Corregido")),
                aqui(senas(52, "b.flac", "/storage/emulated/0/Otra/b.flac", tamano = 2_000, titulo = "Sol", ms = 60_900)),
                aqui(senas(53, "03 mar.mp3", "/storage/emulated/0/Otra/03 mar.mp3", tamano = 300, titulo = "mar", ms = 59_000))
            )
        )
        assertEquals(mapOf(1L to 51L, 2L to 52L, 3L to 53L), e.ids)
    }

    // El id 1 de aquí es de otra: ni por el id, ni por el sitio, ni por un título repetido
    @Test
    fun ante_la_duda_no_elige_otra_cancion() {
        val falta = senas(1, "a.flac", titulo = "Intro")
        val e = emparejar(
            mapOf(1L to guardada(falta)),
            listOf(
                aqui(senas(1, "z.flac")), aqui(senas(60, "a.flac", tamano = 77, titulo = "Otra")),
                aqui(senas(61, "x.flac", tamano = 5, titulo = "Intro"), "Dos"), aqui(senas(62, "y.flac", tamano = 6, titulo = "Intro"), "Tres"),
                aqui(senas(63, "w.flac", tamano = 7, titulo = "Intro", ms = 200_000))
            )
        )
        assertEquals(1, e.faltan)
        assertTrue(e.ids.getValue(1) < 0)
        assertEquals(listOf(falta.copy(id = e.ids.getValue(1))), e.recordar)
    }

    @Test
    fun de_dos_iguales_la_que_comparte_mas_carpetas() {
        val e = emparejar(
            mapOf(1L to guardada(senas(1, "01.flac", "/storage/emulated/0/Music/Ana/Uno/01.flac"))),
            listOf(aqui(senas(70, "01.flac", "/storage/emulated/0/M/Ana/Dos/01.flac")), aqui(senas(71, "01.flac", "/storage/emulated/0/M/Ana/Uno/01.flac")))
        )
        assertEquals(71L, e.ids[1])
    }

    @Test
    fun las_pistas_de_un_disco() {
        val iso = senas(9, "d.iso")
        val r = mapOf(100L to guardada(iso, inicio = 0), 101L to guardada(iso, inicio = 4500), 102L to guardada(iso, inicio = 9999))
        val e = emparejar(r, listOf(aqui(senas(40, "d.iso", "/storage/emulated/0/SACD/d.iso"))), mapOf((40L to 0) to -1L, (40L to 4500) to -2L))
        assertEquals(mapOf(100L to -1L, 101L to -2L), e.ids)
        assertEquals(1, e.faltan)
        assertTrue(e.recordar.isEmpty())
    }

    // Se restaura antes de copiar la música: al llegar, la biblioteca la reconoce
    @Test
    fun la_que_falta_se_reconoce_cuando_llega() {
        val tablas = TablasBiblioteca(base)
        val e = emparejar(mapOf(1L to guardada(senas(1, "a"))), emptyList())
        tablas.recordar(e.recordar)
        // Restaurar otra vez no la apunta con otro id
        assertEquals(e.ids, emparejar(mapOf(1L to guardada(senas(1, "a"))), emptyList(), perdidas = tablas.desaparecidos()).ids)
        val llega = FilaArchivo(
            88, OrigenArchivo.MEDIASTORE, null, "/storage/emulated/0/Otra/a", "external_primary", "Otra/", null, "a", 1_000, 70, 9,
            true, false, "T a", "Ana", "Uno", null, 7, 1, 0, null, 60_000
        )
        assertEquals(mapOf(e.ids.getValue(1) to 88L), tablas.aplicar(compararBiblioteca(emptyList(), listOf(llega), setOf(88L)) { true }))
    }

    // ---------- Los ids ----------

    @Test
    fun todo_pasa_a_los_ids_de_aqui() {
        assertEquals(setOf(1L, 2L, 3L), idsEnAjustes(ajustes))
        // El 1 y el 2 se cruzan; el 3 no se sabe cuál es
        val a = conIdsDeAqui(ajustes, mapOf(1L to 2L, 2L to 1L)::get)
        assertEquals(setOf("1", "2"), a.getValue(COLECCIONES_NEP)["favoritos"])
        assertEquals(mapOf("Mía" to listOf(1L, 2L)), leerListas(a.getValue(COLECCIONES_NEP)["listas"] as String))
        assertEquals("1,2", a.getValue(HISTORIAL_NEP)["recientes"])
        assertEquals(4 to 3, a.getValue(HISTORIAL_NEP).let { it["veces_1"] to it["veces_2"] })
        assertEquals(mapOf(2L to Escucha(3, 90), 1L to Escucha(4, 80)), Historial.leerMes(a.getValue(HISTORIAL_NEP)["mes_2026-12"] as String))
        assertEquals(mapOf("2" to "128.0;"), a[CORRECCIONES_NEP])
        assertEquals(emptySet<String>(), a.getValue(AUDIOLIBROS_NEP)["marcados"])
        assertEquals(ajustes["nepantla_ajustes"], a["nepantla_ajustes"])
    }

    @Test
    fun dos_copias_que_aqui_son_una_suman_su_historial() {
        val h = conIdsDeAqui(ajustes) { 9L }.getValue(HISTORIAL_NEP)
        assertEquals("9", h["recientes"])
        assertEquals(7, h["veces_9"])
        assertEquals(mapOf(9L to Escucha(7, 170)), Historial.leerMes(h["mes_2026-12"] as String))
    }

    // ---------- Ecualizadores ----------

    private fun perfil(db: Double) = PerfilEq(modo = ModoEq.GRAFICO, graficoDb = List(BANDAS_GRAFICO_EQ) { db })

    @Test
    fun los_ecualizadores_vuelven_con_quien_los_usa() {
        val p = PerfilesEq(base)
        val a = AsignacionesEqSql(base)
        val rock = p.crear("Rock", perfil(2.0)).valor!!
        val voz = p.crear("Voz", perfil(-1.0)).valor!!
        a.fijarGlobal(rock.id); a.fijarCancion(1, voz.id); a.fijarPlaylist("Mía", voz.id); a.fijarAlbum("uno|ana", rock.id); a.fijarDispositivo("CABLE", rock.id)
        BorradoresEqSql(base).poner(ObjetivoEq.cancion(2), BorradorEq(perfil(3.0), "Prueba", rock.id, suena = false))
        val j = JSONObject(RespaldoEq(base).leer().toString())
        assertEquals(setOf(1L, 2L), RespaldoEq.idsDeCanciones(j))

        BaseSqlPrueba().use { otra ->
            PerfilesEq(otra).crear("El que había", perfil(1.0))
            RespaldoEq(otra).poner(j, mapOf(1L to 91L, 2L to 92L)::get)
            assertEquals(listOf("Rock", "Voz"), PerfilesEq(otra).listar().map { it.nombre })
            val b = AsignacionesEqSql(otra)
            assertEquals(listOf(rock.id, voz.id, voz.id, rock.id, rock.id, null), listOf(b.global(), b.deCancion(91), b.dePlaylist("Mía"), b.deAlbum("uno|ana"), b.deDispositivo("CABLE"), b.deCancion(1)))
            assertEquals(mapOf(ObjetivoEq.cancion(92) to BorradorEq(perfil(3.0), "Prueba", rock.id, suena = false)), BorradoresEqSql(otra).todos())
            assertEquals(rock.perfil.aJson(), RespaldoEq(otra).textoGlobal())
        }
    }

    @Test
    fun un_ecualizador_danado_se_salta_y_los_demas_siguen() {
        PerfilesEq(base).crear("Rock", perfil(2.0))
        val j = RespaldoEq(base).leer()
        val bueno = j.getJSONArray("perfiles").getJSONObject(0)
        fun con(vararg cambios: Pair<String, Any>) = JSONObject(bueno.toString()).apply { cambios.forEach { (k, v) -> put(k, v) } }
        j.put("perfiles", JSONArray(listOf(bueno, con("id" to 2), con("id" to 3, "nombre" to "Roto", "perfil" to "{"), con("id" to "x"), con("id" to 5, "nombre" to ""), "nada")))
        j.put("usos", JSONArray(listOf(JSONObject().put("nivel", "GLOBAL").put("perfil", 3), JSONObject().put("nivel", "CANCION").put("clave", "x").put("perfil", bueno.get("id")), JSONObject().put("nivel", "NADA"))))
        RespaldoEq(base).poner(j) { it }
        assertEquals(listOf("Rock"), PerfilesEq(base).listar().map { it.nombre })
        assertEquals("", RespaldoEq(base).textoGlobal())
    }

    // ---------- Archivos malos ----------

    @Test
    fun lo_que_no_es_un_respaldo_se_dice() {
        fun leer(b: ByteArray) = leerNep(b.inputStream(), null)
        assertEquals(LecturaNep.NoEsRespaldo, leer(ByteArray(0)))
        assertEquals(LecturaNep.NoEsRespaldo, leer("hola".toByteArray()))
        assertEquals(LecturaNep.NoEsRespaldo, leer(zip("otra.txt" to ByteArray(9))))
        assertEquals(LecturaNep.NoEsRespaldo, leer(zip("respaldo.json" to "{}".toByteArray())))
        assertEquals(LecturaNep.Danado, leer(zip("respaldo.json" to "{\"formato\":".toByteArray())))
        assertEquals(LecturaNep.Danado, leer(zip("respaldo.json" to "[".repeat(1_000_000).toByteArray())))
        assertEquals(LecturaNep.MasNuevo, leer(zip("respaldo.json" to JSONObject(respaldo().aJson()).put("version", VERSION_NEP + 1).toString().toByteArray())))
    }

    @Test
    fun una_imagen_no_se_escribe_fuera_de_su_carpeta() {
        val json = respaldo().aJson().toByteArray()
        val vistas = ArrayList<String>()
        val malas = listOf("imagenes/../../x.jpg", "imagenes/listas/../a.jpg", "/imagenes/perfil.jpg", "imagenes/otra/a.jpg", "imagenes/listas/a.sh", "fuentes/a.ttf", "fuentes/../${"ab".repeat(32)}.ttf")
        val l = leerNep(zip("respaldo.json" to json, *malas.map { it to ByteArray(3) }.toTypedArray(), "imagenes/perfil.jpg" to ByteArray(3), "fin" to ByteArray(0)).inputStream()) { vistas += it; ByteArrayOutputStream() }
        assertTrue(l is LecturaNep.Bien)
        assertEquals(listOf("imagenes/perfil.jpg"), vistas)
    }

    @Test
    fun una_imagen_enorme_no_llena_el_telefono() {
        val b = zip("respaldo.json" to respaldo().aJson().toByteArray(), "imagenes/perfil.jpg" to ByteArray(20_000_000), "fin" to ByteArray(0))
        assertTrue(b.size < 100_000)
        assertEquals(LecturaNep.Danado, leerNep(b.inputStream(), null))
    }

    @Test(timeout = 60_000)
    fun los_danados_no_fallan_ni_se_quedan() {
        val bueno = nep(respaldo(canciones = (1L..40L).associateWith { guardada(senas(it, "c$it")) }), mapOf("imagenes/perfil.jpg" to Random(1).nextBytes(5_000)))
        assertTrue(leerNep(bueno.inputStream(), null) is LecturaNep.Bien)
        for (corte in 0 until bueno.size - 300 step 37) assertFalse("cortado en $corte", leerNep(bueno.copyOf(corte).inputStream(), null) is LecturaNep.Bien)
        val r = Random(7)
        repeat(3_000) { leerNep(bueno.copyOf().also { b -> repeat(1 + r.nextInt(6)) { b[r.nextInt(b.size)] = r.nextInt().toByte() } }.inputStream(), null) }
        // El texto cambiado sin que el ZIP lo note
        val texto = respaldo(canciones = mapOf(1L to guardada(senas(1, "a")))).aJson()
        repeat(3_000) {
            val t = StringBuilder(texto).also { s -> repeat(1 + r.nextInt(4)) { s.setCharAt(r.nextInt(s.length), "{}[]\",:0x-"[r.nextInt(10)]) } }.toString()
            (Respaldo.deJson(t) as? LecturaNep.Bien)?.respaldo?.let { x -> idsEnAjustes(x.ajustes); conIdsDeAqui(x.ajustes) { it }; resumenDeRespaldo(x); emparejar(x.canciones, emptyList()) }
        }
    }
}
