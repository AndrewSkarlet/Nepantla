// Nepantla Sonda: experimento con android::AudioTrack nativo y AUDIO_OUTPUT_FLAG_DIRECT (vía privada).
// Solo se carga en el proceso aislado ":directo". Solo Android 14 (API 34).
//
// SEGURIDAD: se escriben ceros (silencio). La única excepción es la prueba de señal, que el usuario
// confirma en pantalla antes de sonar: ceros, un tono de 1 kHz a −40 dBFS durante 2 s con fundido coseno de
// entrada y salida, y ceros otra vez; solo en PCM_32 estéreo. No se toca el volumen.
//
// MEMORIA (sin mezclar allocators):
//  - La memoria del AudioTrack la reserva el operator new DEL SISTEMA (_Znwm de /system/lib64/libc++.so),
//    con el tamaño que usa el propio framework (lo verifica PatronAudioTrack antes).
//  - La Sonda toma UNA referencia fuerte (RefBase::incStrong sobre el subobjeto RefBase, como hace sp<>)
//    y la suelta UNA vez (RefBase::decStrong). El destructor y el operator delete los llama el sistema.
//  - La Sonda nunca llama delete, free ni el destructor sobre ese objeto.
//  - Cierre: stop() → join del hilo de escritura con tope → solo si terminó, decStrong. Si no terminó,
//    no se hace decStrong (se anota como fuga) y el proceso :directo se cierra.
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cmath>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <vector>
#include <time.h>
#include <thread>
#include <sys/types.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "SondaDirecto", __VA_ARGS__)

namespace {

using FnNew = void* (*)(size_t);
using FnCtor = void (*)(void*);
using FnCallback = void (*)(int, void*, void*);
// status_t AudioTrack::set(audio_stream_type_t, uint32_t sampleRate, audio_format_t, audio_channel_mask_t,
//   size_t frameCount, audio_output_flags_t, callback_t, void* user, int32_t notificationFrames,
//   const sp<IMemory>& sharedBuffer, bool threadCanCallJava, audio_session_t, transfer_type,
//   const audio_offload_info_t*, uid_t, pid_t, const audio_attributes_t*, bool doNotReconnect,
//   float maxRequiredSpeed, audio_port_handle_t selectedDeviceId)   — versión antigua, API 34
using FnSet = int32_t (*)(void*, int32_t, uint32_t, uint32_t, uint32_t, size_t, int32_t, FnCallback, void*, int32_t,
                          const void*, bool, int32_t, int32_t, const void*, uint32_t, int32_t, const void*, bool, float,
                          int32_t);
using FnStart = int32_t (*)(void*);
using FnStop = void (*)(void*);
using FnWrite = ssize_t (*)(void*, const void*, size_t, bool);
using FnRate = uint32_t (*)(const void*);
using FnOutput = int32_t (*)(const void*);
using FnRef = void (*)(const void*, const void*);
using FnCount = int32_t (*)(const void*);

struct Funciones {
    FnNew nuevo = nullptr;
    FnCtor ctor = nullptr;
    FnSet set = nullptr;
    FnStart start = nullptr;
    FnWrite write = nullptr;
    FnStop stop = nullptr;
    FnRate rate = nullptr;
    FnOutput output = nullptr;
    FnRef inc = nullptr;
    FnRef dec = nullptr;
    FnCount count = nullptr;
} g;

// audio_attributes_t (system/media/audio/include/system/audio.h)
struct Atributos {
    uint32_t content_type;
    uint32_t usage;
    uint32_t source;
    uint32_t flags;
    char tags[256];
};

constexpr int32_t STREAM_MUSIC = 3;
constexpr int32_t TRANSFER_SYNC = 3;
const char kEtiqueta = 0;  // id de la referencia (solo para el registro interno de RefBase)

struct Pista {
    void* obj = nullptr;  // AudioTrack (memoria del sistema)
    void* rb = nullptr;   // su subobjeto RefBase
    void* ceros = nullptr;
    size_t bytesCeros = 0;
    bool iniciado = false;
    std::thread escritor;
    std::atomic<bool> parar{false};
    std::atomic<int64_t> escritos{0};
    std::atomic<int64_t> ultimo{0};
    std::mutex m;
    std::condition_variable cv;
    bool termino = false;
    // Prueba de señal (solo PCM_32 estéreo)
    bool tono = false;
    uint32_t tasa = 0;
    int bytesFrame = 0;
    int64_t framesFundido = 0;
    int64_t framesAntes = 0;    // ceros antes del tono
    int64_t framesDespues = 0;  // ceros después del tono
    std::atomic<int64_t> framesTono{0};  // frames del tono ya aceptados por write()
    std::atomic<int32_t> pico{0};        // |muestra| máxima escrita
    // Envolvente medida sobre lo que se entrega a write(): pico por décimo del fundido, al inicio y al final
    std::atomic<int32_t> envolvente[20];
    // Tiempos (ms desde start()) en que write() aceptó el final de cada tramo
    // Señal precargada (experimento DoP): se escribe una vez y después se repite el relleno hasta parar
    std::vector<int32_t> senal;
    std::vector<int32_t> relleno;
    int64_t inicioEpochMs = 0;
    std::atomic<int64_t> msFinAntes{-1}, msFinTono{-1}, msFinDespues{-1};
};

constexpr double TONO_HZ = 1000.0;
constexpr double TONO_DBFS = -40.0;
constexpr double TONO_S = 2.0;

int64_t ahoraMs(clockid_t reloj) {
    timespec ts{};
    clock_gettime(reloj, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000;
}

// Escribe todo [bytes] (write bloqueante puede aceptar menos si se detiene). false si se detuvo o falló.
bool escribirTodo(Pista* t, const char* datos, size_t bytes) {
    size_t hecho = 0;
    while (hecho < bytes) {
        if (t->parar.load()) return false;
        ssize_t n = g.write(t->obj, datos + hecho, bytes - hecho, true);
        t->ultimo = n;
        if (n <= 0) return false;
        hecho += static_cast<size_t>(n);
        t->escritos += n;
    }
    return true;
}

// Frame [n] del tono como PCM_32, con fundido coseno de entrada y salida de [fundido] frames.
int32_t muestraTono(int64_t n, int64_t total, uint32_t tasa, int64_t fundido) {
    const double amplitud = std::pow(10.0, TONO_DBFS / 20.0);  // 0,01 de escala completa
    double env = 1.0;
    if (fundido <= 0) env = 1.0;
    else if (n < fundido) env = 0.5 * (1.0 - std::cos(M_PI * static_cast<double>(n) / fundido));
    else if (n >= total - fundido) env = 0.5 * (1.0 - std::cos(M_PI * static_cast<double>(total - 1 - n) / fundido));
    const double v = amplitud * env * std::sin(2.0 * M_PI * TONO_HZ * static_cast<double>(n) / tasa);
    return static_cast<int32_t>(std::lround(v * 2147483647.0));
}

jlongArray arreglo(JNIEnv* env, std::initializer_list<jlong> v) {
    jlongArray a = env->NewLongArray(static_cast<jsize>(v.size()));
    env->SetLongArrayRegion(a, 0, static_cast<jsize>(v.size()), v.begin());
    return a;
}

}  // namespace

extern "C" {

// direcciones: [new, ctor, set, start, write, stop, getSampleRate, getOutput, incStrong, decStrong, getStrongCount]
JNIEXPORT jboolean JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_configurar(JNIEnv* env, jobject, jlongArray direcciones) {
    if (env->GetArrayLength(direcciones) != 11) return JNI_FALSE;
    jlong d[11];
    env->GetLongArrayRegion(direcciones, 0, 11, d);
    for (jlong x : d) if (x == 0) return JNI_FALSE;
    g.nuevo = reinterpret_cast<FnNew>(d[0]);
    g.ctor = reinterpret_cast<FnCtor>(d[1]);
    g.set = reinterpret_cast<FnSet>(d[2]);
    g.start = reinterpret_cast<FnStart>(d[3]);
    g.write = reinterpret_cast<FnWrite>(d[4]);
    g.stop = reinterpret_cast<FnStop>(d[5]);
    g.rate = reinterpret_cast<FnRate>(d[6]);
    g.output = reinterpret_cast<FnOutput>(d[7]);
    g.inc = reinterpret_cast<FnRef>(d[8]);
    g.dec = reinterpret_cast<FnRef>(d[9]);
    g.count = reinterpret_cast<FnCount>(d[10]);
    return JNI_TRUE;
}

// Devuelve [estadoSet, handle, strongCount tras incStrong, desplazamientoRefBase, codigo]
// codigo: 0 = creado (handle válido); 1 = la vtable no dio un desplazamiento válido (objeto sin
// referencia: se deja sin liberar, fuga anotada; handle 0).
JNIEXPORT jlongArray JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_abrir(JNIEnv* env, jobject, jint tasa, jint formato,
                                                            jint bytesFrame, jint mascara, jint flags, jint sesion,
                                                            jint uid, jint pid, jint dispositivo, jboolean conAtributos,
                                                            jint tamanoObjeto, jint desplazamientoVtable) {
    void* p = g.nuevo(static_cast<size_t>(tamanoObjeto));
    std::memset(p, 0, static_cast<size_t>(tamanoObjeto));
    g.ctor(p);
    // Subobjeto RefBase (base virtual): offset guardado en la vtable, como lo calcula el framework
    auto vtable = *reinterpret_cast<const intptr_t* const*>(p);
    intptr_t off = *reinterpret_cast<const intptr_t*>(reinterpret_cast<const char*>(vtable) + desplazamientoVtable);
    if (off <= 0 || off >= tamanoObjeto || (off % 8) != 0) {
        LOG("Desplazamiento de RefBase inválido: %ld", static_cast<long>(off));
        return arreglo(env, {0, 0, 0, static_cast<jlong>(off), 1});
    }
    auto* t = new Pista();
    t->obj = p;
    t->rb = static_cast<char*>(p) + off;
    g.inc(t->rb, &kEtiqueta);
    int32_t fuertes = g.count(t->rb);

    uint64_t spNulo = 0;  // sp<IMemory> vacío (un solo puntero en nulo)
    Atributos at{};
    at.content_type = 2;  // AUDIO_CONTENT_TYPE_MUSIC
    at.usage = 1;         // AUDIO_USAGE_MEDIA
    int32_t estado = g.set(t->obj, STREAM_MUSIC, static_cast<uint32_t>(tasa), static_cast<uint32_t>(formato),
                           static_cast<uint32_t>(mascara), 0, flags, nullptr, nullptr, 0, &spNulo, false, sesion,
                           TRANSFER_SYNC, nullptr, static_cast<uint32_t>(uid), pid,
                           conAtributos ? &at : nullptr, false, 1.0f, dispositivo);
    // Silencio: un búfer de ceros de 4096 frames
    t->bytesCeros = static_cast<size_t>(bytesFrame) * 4096;
    t->ceros = std::calloc(1, t->bytesCeros);
    LOG("set() = %d, strongCount = %d", estado, fuertes);
    return arreglo(env, {estado, reinterpret_cast<jlong>(t), fuertes, static_cast<jlong>(off), 0});
}

JNIEXPORT jint JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_iniciar(JNIEnv*, jobject, jlong handle, jboolean tono, jint tasa,
                                                              jint bytesFrame, jint fundidoMs, jint cerosAntesMs,
                                                              jint cerosDespuesMs) {
    auto* t = reinterpret_cast<Pista*>(handle);
    // El tono solo existe para PCM_32 estéreo (8 bytes por frame)
    if (tono && bytesFrame != 8) return -22;
    if (fundidoMs < 0 || fundidoMs > 1000 || cerosAntesMs < 0 || cerosAntesMs > 1000 || cerosDespuesMs < 0 ||
        cerosDespuesMs > 1000) return -22;
    t->tono = tono;
    t->tasa = static_cast<uint32_t>(tasa);
    t->bytesFrame = bytesFrame;
    t->framesFundido = static_cast<int64_t>(fundidoMs) * tasa / 1000;
    t->framesAntes = static_cast<int64_t>(cerosAntesMs) * tasa / 1000;
    t->framesDespues = static_cast<int64_t>(cerosDespuesMs) * tasa / 1000;
    for (auto& e : t->envolvente) e = 0;
    t->inicioEpochMs = ahoraMs(CLOCK_REALTIME);
    const int64_t inicio = ahoraMs(CLOCK_MONOTONIC);
    int32_t estado = g.start(t->obj);
    if (estado != 0) return estado;
    t->iniciado = true;
    t->escritor = std::thread([t, inicio] {
        bool sigue = true;
        auto ms = [inicio] { return ahoraMs(CLOCK_MONOTONIC) - inicio; };
        // Escribe [frames] frames de ceros exactos
        auto ceros = [t](int64_t frames) {
            const int64_t porBloque = static_cast<int64_t>(t->bytesCeros) / t->bytesFrame;
            for (int64_t n = 0; n < frames;) {
                const int64_t k = std::min<int64_t>(porBloque, frames - n);
                if (!escribirTodo(t, static_cast<const char*>(t->ceros), static_cast<size_t>(k * t->bytesFrame))) return false;
                n += k;
            }
            return true;
        };
        if (t->tono) {
            sigue = ceros(t->framesAntes);
            if (sigue) t->msFinAntes = ms();
            const int64_t total = static_cast<int64_t>(TONO_S * t->tasa);
            const int64_t f = t->framesFundido;
            const int64_t decimo = std::max<int64_t>(1, f / 10);
            const size_t bloque = 4096;
            int32_t buf[bloque * 2];
            for (int64_t n = 0; n < total && sigue;) {
                const size_t k = static_cast<size_t>(std::min<int64_t>(bloque, total - n));
                int32_t pico = t->pico.load();
                for (size_t i = 0; i < k; i++) {
                    const int64_t m = n + static_cast<int64_t>(i);
                    int32_t v = muestraTono(m, total, t->tasa, f);
                    buf[2 * i] = v;
                    buf[2 * i + 1] = v;
                    const int32_t a = v < 0 ? -v : v;
                    pico = std::max(pico, a);
                    // Envolvente medida sobre el búfer que va a write()
                    int idx = -1;
                    if (f > 0 && m < 10 * decimo) idx = static_cast<int>(m / decimo);
                    else if (f > 0 && m >= total - 10 * decimo) idx = 10 + static_cast<int>((m - (total - 10 * decimo)) / decimo);
                    if (idx >= 0 && idx < 20 && a > t->envolvente[idx].load()) t->envolvente[idx] = a;
                }
                t->pico = pico;
                sigue = escribirTodo(t, reinterpret_cast<const char*>(buf), k * 8);
                if (sigue) {
                    n += static_cast<int64_t>(k);
                    t->framesTono = n;
                }
            }
            if (sigue) t->msFinTono = ms();
            if (sigue) sigue = ceros(t->framesDespues);
            if (sigue) t->msFinDespues = ms();
        }
        if (!t->senal.empty()) {
            // Señal precargada (PCM_32 estéreo): en bloques, anotando los frames aceptados
            const size_t frames = t->senal.size() / 2;
            const size_t bloque = 4096;
            for (size_t n = 0; n < frames && sigue;) {
                const size_t k = std::min(bloque, frames - n);
                sigue = escribirTodo(t, reinterpret_cast<const char*>(t->senal.data() + 2 * n), k * 8);
                if (sigue) {
                    n += k;
                    t->framesTono = static_cast<int64_t>(n);
                }
            }
            if (sigue) t->msFinTono = ms();
            // Después, el relleno (silencio DSD en DoP), nunca ceros PCM
            while (sigue && !t->parar.load()) {
                sigue = escribirTodo(t, reinterpret_cast<const char*>(t->relleno.data()), t->relleno.size() * 4);
            }
        }
        // Después del tono (o siempre, sin tono ni señal): silencio hasta que se pida parar
        while (sigue && !t->parar.load()) {
            sigue = escribirTodo(t, static_cast<const char*>(t->ceros), t->bytesCeros);
        }
        {
            std::lock_guard<std::mutex> l(t->m);
            t->termino = true;
        }
        t->cv.notify_all();
    });
    return 0;
}

// [tasa, output (I/O handle), strongCount, bytes escritos, último resultado de write, frames del tono, pico]
JNIEXPORT jlongArray JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_info(JNIEnv* env, jobject, jlong handle) {
    auto* t = reinterpret_cast<Pista*>(handle);
    return arreglo(env, {g.rate(t->obj), g.output(t->obj), g.count(t->rb), t->escritos.load(), t->ultimo.load(),
                         t->framesTono.load(), t->pico.load()});
}

// Precarga una señal PCM_32 estéreo (y su relleno) antes de iniciar. Solo si el track es PCM_32 estéreo.
JNIEXPORT jint JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_cargarSenal(JNIEnv* env, jobject, jlong handle, jintArray senal,
                                                                  jintArray relleno, jint bytesFrame) {
    auto* t = reinterpret_cast<Pista*>(handle);
    if (bytesFrame != 8 || t->iniciado) return -22;
    const jsize ns = env->GetArrayLength(senal);
    const jsize nr = env->GetArrayLength(relleno);
    if (ns <= 0 || nr <= 0 || ns % 2 != 0 || nr % 2 != 0) return -22;
    t->senal.resize(static_cast<size_t>(ns));
    t->relleno.resize(static_cast<size_t>(nr));
    env->GetIntArrayRegion(senal, 0, ns, reinterpret_cast<jint*>(t->senal.data()));
    env->GetIntArrayRegion(relleno, 0, nr, reinterpret_cast<jint*>(t->relleno.data()));
    return 0;
}

// [inicioEpochMs, msFinAntes, msFinTono, msFinDespues, framesFundido, envolvente×20]
JNIEXPORT jlongArray JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_detalleTono(JNIEnv* env, jobject, jlong handle) {
    auto* t = reinterpret_cast<Pista*>(handle);
    jlong v[25];
    v[0] = t->inicioEpochMs; v[1] = t->msFinAntes.load(); v[2] = t->msFinTono.load(); v[3] = t->msFinDespues.load();
    v[4] = t->framesFundido;
    for (int i = 0; i < 20; i++) v[5 + i] = t->envolvente[i].load();
    jlongArray a = env->NewLongArray(25);
    env->SetLongArrayRegion(a, 0, 25, v);
    return a;
}

// [cierre (0 = liberado, 1 = fuga: el hilo no terminó y no se hizo decStrong), strongCount antes de decStrong, bytes escritos]
JNIEXPORT jlongArray JNICALL
Java_com_project_nepantla_sonda_directo_NativoDirecto_cerrar(JNIEnv* env, jobject, jlong handle, jint topeJoinMs) {
    auto* t = reinterpret_cast<Pista*>(handle);
    if (t->iniciado) {
        t->parar = true;
        g.stop(t->obj);  // desbloquea el write() en curso
        std::unique_lock<std::mutex> l(t->m);
        bool termino = t->cv.wait_for(l, std::chrono::milliseconds(topeJoinMs), [t] { return t->termino; });
        l.unlock();
        if (!termino) {
            // No se toca el objeto: sin decStrong. El proceso :directo se cierra y el sistema lo descarta.
            t->escritor.detach();
            LOG("El hilo de escritura no terminó en %d ms: fuga anotada, sin decStrong", topeJoinMs);
            return arreglo(env, {1, g.count(t->rb), t->escritos.load()});
        }
        t->escritor.join();
    }
    int32_t antes = g.count(t->rb);
    int64_t escritos = t->escritos.load();
    g.dec(t->rb, &kEtiqueta);  // única liberación: el sistema destruye y libera si era la última referencia
    std::free(t->ceros);
    delete t;  // solo la estructura propia de la Sonda (memoria propia)
    LOG("Cerrado: strongCount antes de decStrong = %d", antes);
    return arreglo(env, {0, antes, escritos});
}

}  // extern "C"
