package com.project.nepantla

import android.content.Context
import android.os.Build
import org.json.JSONObject

// ---------- Perfiles de audio por dispositivo ----------
//
// Android no publica el formato de su mezclador ni otras cosas que solo se saben midiendo con
// la Sonda. Lo medido va en assets/perfiles_audio.json, un perfil por teléfono (y ROM, si
// cambia algo). Sin perfil, la regla general: el mezclador se trata como float. Desde 0.26.0 el formato
// se lee de cada salida (PerfilSalida.kt): `mezclador_bits` solo cuenta si Android no lo dice.
//
// Un perfil aplica si Build.MODEL empieza con `modelo_empieza_con` y, si lo pide,
// Build.DISPLAY contiene `rom_contiene` (sin distinguir mayúsculas). Gana el primero que aplique.
// `hilos_dsd`: hilos para convertir una pista DSD (null: los elige el motor, dos si hay más de un
// canal). `rendimiento` tiene su lugar en el archivo pero todavía no se usa.

data class PerfilAudio(
    val id: String,
    val nombre: String,
    val modeloEmpiezaCon: String,
    // null: cualquier ROM
    val romContiene: String? = null,
    // Bits del mezclador medidos (null: no se midió, regla general)
    val mezcladorBits: Int? = null,
    // Reservado: aún no se usa
    val rendimiento: String? = null,
    // Hilos para convertir una pista DSD (null: los elige el motor)
    val hilosDsd: Int? = null
) {
    val mezcladorDe16Bits: Boolean get() = mezcladorBits == 16

    fun aplicaA(modelo: String?, rom: String?): Boolean {
        val m = modelo?.trim() ?: return false
        if (modeloEmpiezaCon.isBlank() || !m.startsWith(modeloEmpiezaCon, ignoreCase = true)) return false
        val r = romContiene?.takeIf { it.isNotBlank() } ?: return true
        return rom?.contains(r, ignoreCase = true) == true
    }
}

object PerfilesAudio {
    const val ARCHIVO = "perfiles_audio.json"

    // Lectura pura del JSON (la usan las pruebas unitarias). Un perfil mal escrito se ignora.
    fun leer(json: String): List<PerfilAudio> {
        val lista = runCatching { JSONObject(json).optJSONArray("perfiles") }.getOrNull() ?: return emptyList()
        return (0 until lista.length()).mapNotNull { i ->
            val o = lista.optJSONObject(i) ?: return@mapNotNull null
            val modelo = o.textoONulo("modelo_empieza_con") ?: return@mapNotNull null
            PerfilAudio(
                id = o.textoONulo("id") ?: modelo,
                nombre = o.textoONulo("nombre") ?: modelo,
                modeloEmpiezaCon = modelo,
                romContiene = o.textoONulo("rom_contiene"),
                mezcladorBits = o.enteroONulo("mezclador_bits"),
                rendimiento = o.textoONulo("rendimiento"),
                hilosDsd = o.enteroONulo("hilos_dsd")
            )
        }
    }

    // El primer perfil que aplica a este modelo y ROM (null: sin perfil, regla general)
    fun buscar(perfiles: List<PerfilAudio>, modelo: String?, rom: String?): PerfilAudio? =
        perfiles.firstOrNull { it.aplicaA(modelo, rom) }

    @Volatile private var cargados: List<PerfilAudio>? = null

    private fun cargar(context: Context): List<PerfilAudio> = cargados ?: runCatching {
        context.applicationContext.assets.open(ARCHIVO).bufferedReader().use { it.readText() }
    }.map(::leer).getOrDefault(emptyList()).also { cargados = it }

    // El perfil de este teléfono (el archivo se lee una vez)
    fun delDispositivo(context: Context): PerfilAudio? = buscar(cargar(context), Build.MODEL, Build.DISPLAY)

    // Lo que recibe el motor: 0 = sin valor (sin perfil, sin el campo o con uno que no sirve)
    fun hilosDsdParaElMotor(perfil: PerfilAudio?): Int = perfil?.hilosDsd?.coerceAtLeast(0) ?: 0

    private fun JSONObject.enteroONulo(clave: String): Int? =
        if (isNull(clave)) null else (opt(clave) as? Number)?.toInt()
}
