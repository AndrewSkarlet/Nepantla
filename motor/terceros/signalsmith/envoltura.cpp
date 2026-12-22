// Lo que el motor usa de Signalsmith Stretch, con interfaz de C (motor/src/tempo.rs). Audio en
// double, entrelazado. Ninguna excepción de C++ sale de aquí: cada función devuelve 0 si algo falló.
#include "signalsmith-stretch.h"

#include <cstddef>

namespace {

using Stretch = signalsmith::stretch::SignalsmithStretch<double>;

struct Estirador {
    Stretch st;
    int canales;
    explicit Estirador(long semilla) : st(semilla), canales(0) {}
};

// buffer[canal][frame] sobre audio entrelazado
template<typename T>
struct Entrelazado {
    T *datos;
    int canales;
    struct Canal {
        T *datos;
        int paso;
        T &operator[](int i) const { return datos[static_cast<std::ptrdiff_t>(i) * paso]; }
    };
    Canal operator[](int c) const { return {datos + c, canales}; }
};

template<typename F>
int seguro(F f) {
    try { f(); return 1; } catch (...) { return 0; }
}

} // namespace

extern "C" {

// Configuración normal del autor (presetDefault: bloque de 120 ms, salto de 30 ms). La semilla solo
// cuenta por debajo de 0.5x: con la misma, el mismo audio.
Estirador *nepantla_st_nuevo(int canales, double frecuencia, long semilla) {
    Estirador *e = nullptr;
    try {
        e = new Estirador(semilla);
        e->canales = canales;
        e->st.presetDefault(canales, frecuencia);
        return e;
    } catch (...) {
        delete e;
        return nullptr;
    }
}

void nepantla_st_borrar(Estirador *e) { delete e; }

int nepantla_st_latencia_entrada(const Estirador *e) { return e->st.inputLatency(); }
int nepantla_st_latencia_salida(const Estirador *e) { return e->st.outputLatency(); }

// factor: 2 = una octava arriba. limite: a partir de qué frecuencia (fracción de la de muestreo) se
// conserva el timbre; 0 = ninguno
int nepantla_st_tono(Estirador *e, double factor, double limite) {
    return seguro([&] { e->st.setTransposeFactor(factor, limite); });
}

// Frames que hay que dar a `empezar` a esa velocidad
int nepantla_st_largo_inicial(const Estirador *e, double velocidad) { return e->st.outputSeekLength(velocidad); }

// Empieza de cero: lo próximo que salga de `procesar` corresponde al primer frame de `entrada`
int nepantla_st_empezar(Estirador *e, const double *entrada, int frames) {
    return seguro([&] { e->st.outputSeek(Entrelazado<const double>{entrada, e->canales}, frames); });
}

int nepantla_st_procesar(Estirador *e, const double *entrada, int frames, double *salida, int frames_salida) {
    return seguro([&] {
        e->st.process(Entrelazado<const double>{entrada, e->canales}, frames, Entrelazado<double>{salida, e->canales}, frames_salida);
    });
}

}
