package com.project.nepantla

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

// ---------- Las partículas de «Tu imagen» ----------
//
// Dónde va cada una; las pinta Visualizadores.kt. Sin nada de Android, para poder probarlo. Las medidas son en anchos de pantalla:
// `x` va de 0 a 1, y `y`, de 0 (arriba) a `alto`.

const val PARTICULAS_MAX = 260
// Cuánto se ladea la lluvia por lo que baja
const val VIENTO_LLUVIA = 0.07f

class Particulas(semilla: Int = 11) {
    val x = FloatArray(PARTICULAS_MAX)
    val y = FloatArray(PARTICULAS_MAX)
    val vx = FloatArray(PARTICULAS_MAX)
    val vy = FloatArray(PARTICULAS_MAX)
    val tamano = FloatArray(PARTICULAS_MAX)
    // De 0 (recién salida) a 1 (se acaba)
    val edad = FloatArray(PARTICULAS_MAX)
    // Un número al azar para cada una, que se lleva consigo: su lugar en la lista cambia
    val sena = FloatArray(PARTICULAS_MAX)
    private val dura = FloatArray(PARTICULAS_MAX)
    // Dónde cae cada gota. Al llegar se queda quieta (vy = 0), y su edad cuenta la salpicadura
    private val piso = FloatArray(PARTICULAS_MAX)
    var vivas = 0
        private set

    private val azar = Random(semilla)
    private var tipo = TipoParticula.NINGUNA
    private var debe = 0f
    private var tiempo = 0f

    private fun entre(a: Float, b: Float) = a + (b - a) * azar.nextFloat()

    // `empuje`: cuánto sube la música, de 0 a 1. `golpe`: qué tan de repente. En silencio no sale ninguna, y las que hay terminan
    fun avanzar(tipo: TipoParticula, dt: Float, empuje: Float, golpe: Float, suena: Boolean, alto: Float) {
        if (tipo != this.tipo) { this.tipo = tipo; vivas = 0; debe = 0f }
        if (tipo == TipoParticula.NINGUNA || dt <= 0f || alto <= 0f) return
        tiempo = (tiempo + dt) % 1000f
        if (suena) debe += dt * (porSegundo(tipo) * (0.10f + 2.2f * empuje.pow(1.6f) + 1.0f * golpe))
        while (debe >= 1f) { debe -= 1f; if (vivas < PARTICULAS_MAX) nacer(vivas++, empuje, alto) }
        var i = 0
        while (i < vivas) {
            mover(i, dt, empuje)
            // El lugar de la que se acaba lo toma la última
            if (edad[i] >= 1f || y[i] > alto + 0.15f || y[i] < -0.3f || x[i] > 1.3f || x[i] < -0.4f) quitar(i) else i++
        }
    }

    // Lo que sale con la música a medias. Las que duran más salen menos, para que quepan
    private fun porSegundo(t: TipoParticula): Float = when (t) {
        TipoParticula.CHISPAS -> 60f
        TipoParticula.LLUVIA -> 34f
        TipoParticula.ARENA -> 80f
        TipoParticula.NIEVE -> 24f
        TipoParticula.NINGUNA -> 0f
    }

    private fun nacer(i: Int, empuje: Float, alto: Float) {
        edad[i] = 0f
        sena[i] = azar.nextFloat()
        piso[i] = 0f
        when (tipo) {
            TipoParticula.CHISPAS -> {
                x[i] = entre(0f, 1f); y[i] = alto + 0.02f
                vx[i] = entre(-0.10f, 0.10f); vy[i] = -entre(0.40f, 1.15f) * (0.7f + 0.6f * empuje)
                // Casi todas chicas, y unas cuantas grandes
                tamano[i] = 0.0025f + 0.0065f * azar.nextFloat().pow(2.5f); dura[i] = entre(1.4f, 3f)
            }
            TipoParticula.LLUVIA -> {
                // `tamano`: qué tan cerca está, de 0 a 1. Las de cerca son más largas y caen más rápido
                val cerca = azar.nextFloat().pow(1.6f)
                x[i] = entre(-0.15f, 1.05f); y[i] = -0.15f
                vy[i] = 1.5f + 1.4f * cerca; vx[i] = vy[i] * VIENTO_LLUVIA
                tamano[i] = cerca; dura[i] = 0.32f; piso[i] = alto * (0.86f + 0.13f * cerca)
            }
            TipoParticula.ARENA -> {
                // Más cerca del piso que arriba
                x[i] = -0.05f; y[i] = alto * (1f - 0.75f * azar.nextFloat() * azar.nextFloat())
                vx[i] = entre(0.35f, 0.95f); vy[i] = entre(-0.05f, 0.03f)
                tamano[i] = entre(0.0015f, 0.0045f); dura[i] = 4f
            }
            else -> {
                x[i] = entre(-0.1f, 1.1f); y[i] = -0.05f
                vx[i] = entre(-0.04f, 0.04f); vy[i] = entre(0.12f, 0.30f)
                tamano[i] = entre(0.010f, 0.030f); dura[i] = 16f
            }
        }
    }

    private fun mover(i: Int, dt: Float, empuje: Float) {
        // Cada una se mece a su modo
        val vaiven = sin(tiempo * 2.6f + sena[i] * 40f)
        // Con el ritmo, todo corre más
        val prisa = when (tipo) { TipoParticula.LLUVIA -> 0.8f + 0.5f * empuje; TipoParticula.ARENA, TipoParticula.NIEVE -> 0.6f + 1.3f * empuje; else -> 1f }
        when (tipo) {
            // Pierden fuerza al subir, y el aire las mueve más cuando ya se deshacen
            TipoParticula.CHISPAS -> { vy[i] -= vy[i] * 0.45f * dt; vx[i] += vaiven * (0.12f + 0.5f * edad[i]) * dt }
            TipoParticula.ARENA -> vy[i] += vaiven * 0.30f * dt
            TipoParticula.NIEVE -> vx[i] += vaiven * 0.10f * dt
            else -> Unit
        }
        x[i] += vx[i] * dt * prisa
        y[i] += vy[i] * dt * prisa
        if (tipo == TipoParticula.LLUVIA) {
            if (vy[i] > 0f && y[i] < piso[i]) return
            y[i] = piso[i]; vx[i] = 0f; vy[i] = 0f
        }
        edad[i] += dt / max(dura[i], 0.1f)
    }

    private fun quitar(i: Int) {
        val u = --vivas
        for (a in arrayOf(x, y, vx, vy, tamano, edad, sena, dura, piso)) a[i] = a[u]
    }
}
