package com.project.nepantla

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

// Bloque 7: correcciones de las pruebas de la #6.14
class BusquedasDiagnosticoTest {
    @Test
    fun sinBusquedas() {
        assertEquals("Ninguna", textoBusquedas(null))
        assertEquals("Ninguna", textoBusquedas(JSONObject("""{"cantidad":0,"ms_ultima":null,"ms_max":null,"ms_promedio":null}""")))
    }

    @Test
    fun conBusquedas() {
        val b = JSONObject("""{"cantidad":3,"ms_ultima":210,"ms_max":1050,"ms_promedio":400}""")
        assertEquals("3 · última 210 ms · máx 1050 ms · prom 400 ms", textoBusquedas(b))
    }
}

class MedidorHiloPrincipalTest {
    @Test
    fun anotaVecesUltimaYMaxima() {
        MedidorHiloPrincipal.olvidar()
        assertEquals("Sin mediciones", MedidorHiloPrincipal.resumen())
        MedidorHiloPrincipal.anotar("cambio_de_pista", 3.0)
        MedidorHiloPrincipal.anotar("cambio_de_pista", 12.5)
        MedidorHiloPrincipal.anotar("cambio_de_pista", 1.0)
        val m = MedidorHiloPrincipal.medida("cambio_de_pista")!!
        assertEquals(3L, m.veces)
        assertEquals(1.0, m.ultimaMs, 0.0)
        assertEquals(12.5, m.maxMs, 0.0)
        assertEquals("cambio_de_pista 3× · máx 12.5 ms · última 1.0 ms", MedidorHiloPrincipal.resumen())
    }

    @Test
    fun loLentoSeAvisa() {
        MedidorHiloPrincipal.olvidar()
        val avisos = mutableListOf<String>()
        MedidorHiloPrincipal.alPasarDelLimite = { n, _ -> avisos += n }
        try {
            val r = MedidorHiloPrincipal.medir("rapido") { 7 }
            assertEquals(7, r)
            MedidorHiloPrincipal.medir("lento") { Thread.sleep(MedidorHiloPrincipal.LIMITE_MS + 10) }
            assertEquals(listOf("lento"), avisos)
            assertEquals(1L, MedidorHiloPrincipal.medida("rapido")?.veces)
        } finally {
            MedidorHiloPrincipal.alPasarDelLimite = null
        }
    }
}

class CalidadDirectaTest {
    private fun perfil() = listOf(ReglaSalida.Perfil(ReglaSalida.PCM_32, listOf(352_800, 384_000), listOf(0xC)))

    @Test
    fun altaPorDefectoYViajaEnElPlan() {
        val p = ReglaSalida.plan(perfil(), 48_000, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(ReglaSalida.Ruta.DIRECTA, p.ruta)
        assertEquals(ReglaSalida.CalidadDirecta.ALTA, p.calidadDirecta)
        assertEquals("ALTA", JSONObject(p.aJson()).getString("calidad_directa"))
        val muy = p.copy(calidadDirecta = ReglaSalida.CalidadDirecta.MUY_ALTA)
        assertEquals("MUY_ALTA", JSONObject(muy.aJson()).getString("calidad_directa"))
        // Cambiarla reabre la salida directa (se oye otro filtro)
        org.junit.Assert.assertFalse(p.mismaSalidaQue(muy))
        assertEquals(ReglaSalida.CalidadDirecta.ALTA, ReglaSalida.CalidadDirecta.desdeClave(null))
        assertEquals(ReglaSalida.CalidadDirecta.MUY_ALTA, ReglaSalida.CalidadDirecta.desdeClave("MUY_ALTA"))
    }

    @Test
    fun enElMezcladorLaCalidadDirectaNoReabre() {
        val p = ReglaSalida.plan(emptyList(), 48_000, ReglaSalida.ALTAVOZ, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(ReglaSalida.Ruta.MEZCLADOR, p.ruta)
        org.junit.Assert.assertTrue(p.mismaSalidaQue(p.copy(calidadDirecta = ReglaSalida.CalidadDirecta.MUY_ALTA)))
    }
}

// Punto 6: el título se incluye por defecto al exportar; solo se anonimizan los Bluetooth
class ExportarInformeTest {
    private fun informe(conCancion: Boolean): InformeDiagnostico.Informe {
        val j = JSONObject().apply {
            put("schema_version", InformeDiagnostico.VERSION_ESQUEMA)
            put("creado", "2026-12-11T10:00:00-06:00")
            put("privacidad", JSONObject().put("nombre_de_archivo_incluido", conCancion).put("rutas_incluidas", false))
            put("cancion", if (conCancion) JSONObject().put("titulo", "Pretty Savage").put("artista", "BLACKPINK") else JSONObject.NULL)
            put("audio_android", JSONObject().put("dispositivos_salida", org.json.JSONArray().put(
                JSONObject().put("nombre", "Galaxy Buds2 Pro").put("tipo", "BLUETOOTH_A2DP"))))
            put("motor", JSONObject.NULL)
        }
        return InformeDiagnostico.Informe(j, InformeDiagnostico.aTexto(j), "nepantla-diagnostico-prueba")
    }

    @Test
    fun porDefectoIncluyeElTituloYQuitaElBluetooth() {
        PrivacidadDispositivos.recordar("Galaxy Buds2 Pro", 8)
        // Como al exportar desde el Laboratorio o el panel: incluir nombre = true (predeterminado)
        val exportado = InformeDiagnostico.paraCompartir(informe(true), incluirNombre = true)
        org.junit.Assert.assertTrue(exportado.texto, exportado.texto.contains("Canción: Pretty Savage — BLACKPINK"))
        org.junit.Assert.assertFalse(exportado.texto.contains("no incluida"))
        org.junit.Assert.assertFalse("el nombre Bluetooth no sale", exportado.json.toString().contains("Galaxy Buds2 Pro"))
        assertEquals("Pretty Savage", exportado.json.getJSONObject("cancion").getString("titulo"))
    }

    @Test
    fun losInterruptoresCambianLoExportado() {
        val sinTitulo = InformeDiagnostico.paraCompartir(informe(true), incluirNombre = false)
        org.junit.Assert.assertTrue(sinTitulo.texto.contains("Canción: (no incluida al exportar)"))
        org.junit.Assert.assertFalse(sinTitulo.json.toString().contains("Pretty Savage"))
        PrivacidadDispositivos.recordar("Galaxy Buds2 Pro", 8)
        val conDispositivos = InformeDiagnostico.paraCompartir(informe(true), incluirNombre = true, incluirDispositivos = true)
        org.junit.Assert.assertTrue(conDispositivos.json.toString().contains("Galaxy Buds2 Pro"))
    }

    @Test
    fun sinCancionConocidaNoDiceQueSeQuito() {
        val exportado = InformeDiagnostico.paraCompartir(informe(false), incluirNombre = true)
        org.junit.Assert.assertTrue(exportado.texto, exportado.texto.contains("Canción: desconocida"))
    }

    @Test
    fun elInformeDeReproduccionMuestraLosTitulos() {
        val j = JSONObject().apply {
            put("schema_version", 5)
            put("privacidad", JSONObject().put("nombres_incluidos", true))
            put("cancion", JSONObject().put("titulo", "Eyes Closed").put("artista", "Imagine Dragons"))
            put("eventos", org.json.JSONArray().put(JSONObject().put("t_ms", 55024).put("nivel", "INFO").put("origen", "AUTOMATICO")
                .put("motor", "NEPANTLA_CORE").put("categoria", "REPRODUCCION").put("codigo", "CAMBIO_PISTA_AUTOMATICO")
                .put("descripcion", "Cambio de pista").put("datos", JSONObject().put("cancion",
                    JSONObject().put("titulo", "Pretty Savage").put("artista", "BLACKPINK")))))
        }
        val texto = InformeReproduccion.aTexto(InformeReproduccion.paraCompartir(j, incluirNombres = true))
        org.junit.Assert.assertTrue(texto, texto.contains("Canción al empezar: Eyes Closed — Imagine Dragons"))
        org.junit.Assert.assertTrue(texto, texto.contains("Cambio de pista · «Pretty Savage — BLACKPINK»"))
        val oculto = InformeReproduccion.aTexto(InformeReproduccion.paraCompartir(j, incluirNombres = false))
        org.junit.Assert.assertFalse(oculto.contains("Pretty Savage"))
        org.junit.Assert.assertTrue(oculto, oculto.contains("Canción al empezar: (no incluida al exportar)"))
    }
}

// Punto 8: portada de la carpeta cuando el archivo no trae
class PortadaCarpetaTest {
    @Test
    fun eligeLaPortadaPorNombre() {
        assertEquals("cover.jpg", elegirPortadaDeCarpeta(listOf("01.ape", "folder.jpg", "cover.jpg", "scan.png")))
        assertEquals("Folder.JPG", elegirPortadaDeCarpeta(listOf("02.dsf", "Folder.JPG", "booklet.pdf")))
        assertEquals("cover.jpg", elegirPortadaDeCarpeta(listOf("cover.png", "cover.jpg")))
        assertEquals("AlbumArt.png", elegirPortadaDeCarpeta(listOf("AlbumArt.png")))
        org.junit.Assert.assertNull(elegirPortadaDeCarpeta(listOf("01.flac", "notas.txt", "cover.txt", ".cover.jpg", "scan1.jpg")))
    }

    @Test
    fun carpetaPadreDeUnDocumento() {
        assertEquals("primary:Música/Álbum", carpetaPadre("primary:Música/Álbum/01.ape"))
        assertEquals("1234-ABCD:Hi-Res", carpetaPadre("1234-ABCD:Hi-Res/pista.dsf"))
        assertEquals("primary:", carpetaPadre("primary:suelta.wv"))
    }
}

// Perfil eficiente: siempre el mezclador, en el plan y en el JSON para Core
class PerfilEficienteTest {
    @Test
    fun conAudifonosVaAlMezclador() {
        val perfil = listOf(ReglaSalida.Perfil(ReglaSalida.PCM_32, listOf(352_800, 384_000), listOf(0xC)))
        val calidad = ReglaSalida.plan(perfil, 48_000, ReglaSalida.AUDIFONOS_CABLE, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        assertEquals(ReglaSalida.Ruta.DIRECTA, calidad.ruta)
        val eficiente = calidad.conPerfil(ReglaSalida.PerfilSalida.EFICIENTE)
        assertEquals(ReglaSalida.Ruta.MEZCLADOR, eficiente.ruta)
        assertEquals("EFICIENTE", JSONObject(eficiente.aJson()).getString("perfil"))
        assertEquals("CALIDAD", JSONObject(calidad.conPerfil(ReglaSalida.PerfilSalida.CALIDAD).aJson()).getString("perfil"))
        org.junit.Assert.assertFalse("cambiar de perfil reabre", calidad.mismaSalidaQue(eficiente))
        assertEquals(ReglaSalida.PerfilSalida.CALIDAD, ReglaSalida.PerfilSalida.desdeClave(null))
    }
}

// Pruebas de la #7.20: el mismo dispositivo vuelve antes de 30 s; play en el altavoz
class ReconexionSalidaTest {
    @Test
    fun microcorteSigueSonando() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 1_000)
        org.junit.Assert.assertTrue(r.pausaPorDesconexion)
        assertEquals("otro dispositivo", ReconexionSalida.Reconexion.NO, r.reconectado("Galaxy Buds", 8, 2_000))
        assertEquals(ReconexionSalida.Reconexion.SEGUIR, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, 1_000 + RECONEXION_MICROCORTE_MS))
        assertEquals("solo una vez", ReconexionSalida.Reconexion.NO, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, 3_000))
    }

    @Test
    fun entre5y30sQuedaEnPausa() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        assertEquals(ReconexionSalida.Reconexion.EN_PAUSA, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, RECONEXION_MICROCORTE_MS + 1))
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        assertEquals(ReconexionSalida.Reconexion.EN_PAUSA, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, RECONEXION_MAXIMA_MS))
    }

    @Test
    fun microcorteConPausaDelUsuarioQuedaEnPausa() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        r.ordenDelUsuario()
        assertEquals(ReconexionSalida.Reconexion.EN_PAUSA, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, 2_000))
    }

    @Test
    fun despuesDe30sYaNo() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        assertEquals(ReconexionSalida.Reconexion.NO, r.reconectado("EarPods", ReglaSalida.USB_DIADEMA, RECONEXION_MAXIMA_MS + 1))
    }

    @Test
    fun playEnElAltavozAvisaUnaVez() {
        val r = ReconexionSalida()
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        r.ordenDelUsuario()
        org.junit.Assert.assertFalse(r.pausaPorDesconexion)
        org.junit.Assert.assertFalse("en otros audífonos no", r.avisarAltavoz(ReglaSalida.AUDIFONOS_CABLE, 2_000))
        org.junit.Assert.assertTrue(r.avisarAltavoz(ReglaSalida.ALTAVOZ, 2_000))
        org.junit.Assert.assertFalse(r.avisarAltavoz(ReglaSalida.ALTAVOZ, 3_000))
        r.desconectado("EarPods", ReglaSalida.USB_DIADEMA, 0)
        org.junit.Assert.assertFalse("pasados los 10 min", r.avisarAltavoz(ReglaSalida.ALTAVOZ, AVISO_ALTAVOZ_MS + 1))
    }

    @Test
    fun elAltavozNoCuentaComoDesconexion() {
        val r = ReconexionSalida()
        r.desconectado("Altavoz", ReglaSalida.ALTAVOZ, 0)
        org.junit.Assert.assertNull(r.ido)
    }

    @Test
    fun elPlanLlevaElDispositivo() {
        val p = ReglaSalida.plan(emptyList(), 48_000, ReglaSalida.USB_DIADEMA, ReglaSalida.FrecuenciaDirecta.FIJA_384)
        val earpods = p.copy(dispositivoId = 255)
        assertEquals(255, JSONObject(earpods.aJson()).getInt("dispositivo_id"))
        org.junit.Assert.assertFalse("otro dispositivo reabre", earpods.mismaSalidaQue(p.copy(dispositivoId = 2)))
        org.junit.Assert.assertTrue(earpods.mismaSalidaQue(p.copy(dispositivoId = 255)))
    }
}
