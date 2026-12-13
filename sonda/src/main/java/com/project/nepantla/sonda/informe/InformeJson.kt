package com.project.nepantla.sonda.informe

import com.project.nepantla.sonda.BuildConfig
import com.project.nepantla.sonda.Escenario
import com.project.nepantla.sonda.acceso.NivelAcceso
import com.project.nepantla.sonda.mapeo.InfoSistema
import com.project.nepantla.sonda.mapeo.PoliticaFabricante
import com.project.nepantla.sonda.pruebas.CapturaCompleta
import com.project.nepantla.sonda.pruebas.ResultadoPrueba
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * El informe en JSON. El formato está documentado en docs/Sonda/Formato.md: si cambia algo que
 * Core lee, se sube [SCHEMA_VERSION] y se actualiza el documento.
 */
object InformeJson {
    const val SCHEMA_VERSION = 1

    /** Todo lo que entra en el informe (una foto de la sesión). */
    class Datos(
        val fecha: OffsetDateTime,
        val generado: OffsetDateTime,
        val nivelUsado: NivelAcceso,
        val detectados: List<NivelAcceso>,
        val nivelCapturas: NivelAcceso?,
        val nivelForzado: NivelAcceso?,
        val uidShizuku: Int?,
        val sistema: InfoSistema?,
        val politica: PoliticaFabricante?,
        val capturas: List<CapturaCompleta>?,
        val escenarios: List<Escenario>,
        val nombreZip: String,
        val directo: List<com.project.nepantla.sonda.directo.CorridaDirecta> = emptyList(),
    )

    fun armar(d: Datos): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("sonda", JSONObject().apply {
            put("version", BuildConfig.VERSION_SONDA)
            put("versionCode", BuildConfig.VERSION_CODE)
            put("commit", BuildConfig.COMMIT_GIT)
            put("applicationId", BuildConfig.APPLICATION_ID)
        })
        put("fecha", d.fecha.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("generado", d.generado.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("nivel", JSONObject().apply {
            put("usado", d.nivelUsado.clave)
            put("numero", d.nivelUsado.numero)
            put("detectados", JSONArray(d.detectados.map { it.clave }))
            put("capturas", d.nivelCapturas?.clave ?: JSONObject.NULL)
            put("forzado", d.nivelForzado?.clave ?: JSONObject.NULL)
            put("uidShizuku", d.uidShizuku ?: JSONObject.NULL)
        })
        put("sistema", d.sistema?.toJson() ?: JSONObject.NULL)
        put("politica", d.politica?.toJson() ?: JSONObject.NULL)
        put("capturas", d.capturas?.let { lista ->
            JSONObject().apply { lista.forEach { put(it.clave, it.toJson()) } }
        } ?: JSONObject.NULL)
        put("escenarios", JSONArray(d.escenarios.map { escenario(it, d.politica, d.capturas) }))
        put("experimentoDirecto", if (d.directo.isEmpty()) JSONObject.NULL else JSONArray(d.directo.map { it.json }))
        put("zip", d.nombreZip)
    }

    fun escenario(e: Escenario, politica: PoliticaFabricante?, capturas: List<CapturaCompleta>?) = JSONObject().apply {
        put("id", e.id)
        put("tipo", e.config.tipo.clave)
        put("etiqueta", e.config.etiqueta)
        put("codec", e.config.codec.ifEmpty { null } ?: JSONObject.NULL)
        put("modo", if (e.observacion != null) "observacion" else e.config.modo.clave)
        put("nivel", e.nivel.clave)
        put("nivelForzado", e.nivelForzado)
        put("inicio", e.inicio.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
        put("duracionMs", e.duracionMs)
        put("completo", e.completo)
        put("dispositivoElegido", e.dispositivo)
        put("propiedades", JSONObject(e.propiedades.toSortedMap() as Map<*, *>))
        put("fuentePropiedades", e.fuentePropiedades)
        put("essReposo", e.essReposo?.toJson() ?: JSONObject.NULL)
        put("android", e.android)
        put("pruebas", JSONArray(e.pruebas.map { prueba(e.id, it) }))
        put("resumen", e.resumen.toJson())
        put("mixPortsClave", JSONArray(mixPortsClave(e, politica, capturas).map { it.toJson() }))
        put("observacion", e.observacion?.toJson(e.id) ?: JSONObject.NULL)
    }

    /** Sección aparte: dop, hifi_playback y direct_pcm en este escenario. */
    fun mixPortsClave(e: Escenario, politica: PoliticaFabricante?, capturas: List<CapturaCompleta>?): List<MixPortClave> =
        MixPortClave.de(
            politica?.politicas.orEmpty(),
            capturas?.firstOrNull { it.clave == "audio_policy" }?.texto,
            e.pruebas,
        )

    fun prueba(idEscenario: Int, r: ResultadoPrueba) = JSONObject().apply {
        put("indice", r.indice)
        put("api", r.combinacion.api.clave)
        put("pedido", r.combinacion.toJson(r.deviceIdPedido))
        put("resultado", r.resultado)
        put("error", r.error ?: JSONObject.NULL)
        put("codigo", r.codigo ?: JSONObject.NULL)
        put("obtenido", r.obtenido ?: JSONObject.NULL)
        put("sesion", r.sesion ?: JSONObject.NULL)
        put("abiertoMs", r.abiertoMs)
        put("esperaPreviaMs", r.esperaPreviaMs)
        put("reintentos", r.reintentos)
        put("dump", r.captura?.let { c ->
            JSONObject().apply {
                put("ms", c.ms)
                put("completo", c.completo)
                put("conStreamAbierto", c.conStreamAbierto)
                put("error", c.error ?: JSONObject.NULL)
            }
        } ?: JSONObject.NULL)
        put("hilo", r.hilo?.toJson() ?: JSONObject.NULL)
        put("ess", r.ess?.toJson() ?: JSONObject.NULL)
        put("es9218", r.registrosEss?.toJson() ?: JSONObject.NULL)
        put("clientePolitica", r.cliente?.toJson() ?: JSONObject.NULL)
        put("veredicto", r.veredicto)
        put("zip", if (r.textoZip != null) rutaHilo(idEscenario, r.indice) else JSONObject.NULL)
    }

    /** Ruta en el ZIP del texto del hilo de una prueba: hilos/e1/p007.txt */
    fun rutaHilo(idEscenario: Int, indice: Int) = "hilos/e$idEscenario/p%03d.txt".format(indice)
}
