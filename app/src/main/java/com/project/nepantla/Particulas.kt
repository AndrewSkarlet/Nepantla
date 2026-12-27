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

class Particulas(semilla: Int = 11) {
    val x = FloatArray(PARTICULAS_MAX)
    val y = FloatArray(PARTICULAS_MAX)
    val vx = FloatArray(PARTICULAS_MAX)
    val vy = FloatArray(PARTICULAS_MAX)
    val tamano = FloatArray(PARTICULAS_MAX)
    // De 0 (recién salida) a 1 (se acaba)
    val edad = FloatArray(PARTICULAS_MAX)
    private val dura = FloatArray(PARTICULAS_MAX)
    var vivas = 0
        private set

    private val azar = Random(semilla)
    private var tipo = TipoParticula.NINGUNA
    private var debe = 0f
    private var tiempo = 0f

    private fun entre(a: Float, b: Float) = a + (b - a) * azar.nextFloat()

    // `empuje`: cuánto sube la música ahora, de 0 a 1. `golpe`: qué tan de repente. En silencio no sale ninguna, y las que hay terminan
    fun avanzar(tipo: TipoParticula, dt: Float, empuje: Float, golpe: Float, suena: Boolean, alto: Float) {
        if (tipo != this.tipo) { this.tipo = tipo; vivas = 0; debe = 0f }
        if (tipo == TipoParticula.NINGUNA || dt <= 0f || alto <= 0f) return
        tiempo = (tiempo + dt) % 1000f
        if (suena) debe += dt * (porSegundo(tipo) * (0.25f + 1.6f * empuje.pow(1.5f) + 1.4f * golpe))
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
        TipoParticula.FUEGO -> 110f
        TipoParticula.CHISPAS -> 60f
        TipoParticula.LLUVIA -> 110f
        TipoParticula.ARENA -> 80f
        TipoParticula.NIEVE -> 24f
        TipoParticula.NINGUNA -> 0f
    }

    private fun nacer(i: Int, empuje: Float, alto: Float) {
        edad[i] = 0f
        when (tipo) {
            TipoParticula.FUEGO -> {
                x[i] = entre(-0.05f, 1.05f); y[i] = alto + 0.05f
                vx[i] = entre(-0.04f, 0.04f); vy[i] = -entre(0.25f, 0.65f) * (0.6f + 0.9f * empuje)
                tamano[i] = entre(0.10f, 0.24f); dura[i] = entre(0.7f, 1.5f)
            }
            TipoParticula.CHISPAS -> {
                x[i] = entre(0f, 1f); y[i] = alto + 0.02f
                vx[i] = entre(-0.30f, 0.30f); vy[i] = -entre(0.7f, 1.7f) * (0.65f + 0.6f * empuje)
                tamano[i] = entre(0.003f, 0.007f); dura[i] = entre(1f, 2.2f)
            }
            TipoParticula.LLUVIA -> {
                x[i] = entre(-0.25f, 1.05f); y[i] = -0.1f
                vx[i] = 0.16f; vy[i] = entre(1.7f, 2.7f)
                tamano[i] = entre(0.02f, 0.05f); dura[i] = 4f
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
        val vaiven = sin(tiempo * 2.6f + i * 1.7f)
        // Con el ritmo, todo corre más
        val prisa = when (tipo) { TipoParticula.LLUVIA -> 0.8f + 0.5f * empuje; TipoParticula.ARENA, TipoParticula.NIEVE -> 0.6f + 1.3f * empuje; else -> 1f }
        when (tipo) {
            TipoParticula.FUEGO -> vx[i] += vaiven * 0.35f * dt
            TipoParticula.CHISPAS -> { vy[i] += 0.75f * dt; vx[i] += vaiven * 0.5f * dt }
            TipoParticula.ARENA -> vy[i] += vaiven * 0.30f * dt
            TipoParticula.NIEVE -> vx[i] += vaiven * 0.10f * dt
            else -> Unit
        }
        x[i] += vx[i] * dt * prisa
        y[i] += vy[i] * dt * prisa
        edad[i] += dt / max(dura[i], 0.1f)
    }

    private fun quitar(i: Int) {
        val u = --vivas
        for (a in arrayOf(x, y, vx, vy, tamano, edad, dura)) a[i] = a[u]
    }
}
