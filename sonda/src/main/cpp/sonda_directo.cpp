// Nepantla Sonda: experimento con android::AudioTrack nativo y AUDIO_OUTPUT_FLAG_DIRECT (vía privada).
// Solo se carga en el proceso aislado ":directo". Solo Android 14 (API 34).
//
// SEGURIDAD: se escriben ceros (silencio). La única excepción es la prueba de señal, que el usuario
// confirma en pantalla antes de sonar: un tono de 1 kHz a −40 dBFS durante 2 s, con fundido de entrada y
// salida, solo en PCM_32 estéreo; después, ceros otra vez. No se toca el volumen.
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
    std::atomic<int64_t> framesTono{0};  // frames del tono ya aceptados por write()
    std::atomic<int32_t> pico{0};        // |muestra| máxima escrita
};

constexpr double TONO_HZ = 1000.0;
constexpr double TONO_DBFS = -40.0;
constexpr double TONO_S = 2.0;
constexpr double FUNDIDO_S = 0.05;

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

// Frame [n] del tono como PCM_32, con fundido coseno de entrada y salida.
int32_t muestraTono(int64_t n, int64_t total, uint32_t tasa) {
    const double amplitud = std::pow(10.0, TONO_DBFS / 20.0);  // 0,01 de escala completa
    const int64_t fundido = static_cast<int64_t>(FUNDIDO_S * tasa);
    double env = 1.0;
    if (n < fundido) env = 0.5 * (1.0 - std::cos(M_PI * static_cast<double>(n) / fundido));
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
                                                              jint bytesFrame) {
    auto* t = reinterpret_cast<Pista*>(handle);
    // El tono solo existe para PCM_32 estéreo (8 bytes por frame)
    if (tono && bytesFrame != 8) return -22;
    t->tono = tono;
    t->tasa = static_cast<uint32_t>(tasa);
    t->bytesFrame = bytesFrame;
    int32_t estado = g.start(t->obj);
    if (estado != 0) return estado;
    t->iniciado = true;
    t->escritor = std::thread([t] {
        bool sigue = true;
        if (t->tono) {
            const int64_t total = static_cast<int64_t>(TONO_S * t->tasa);
            const size_t bloque = 4096;
            int32_t buf[bloque * 2];
            for (int64_t n = 0; n < total && sigue;) {
                const size_t k = static_cast<size_t>(std::min<int64_t>(bloque, total - n));
                int32_t pico = t->pico.load();
                for (size_t i = 0; i < k; i++) {
                    int32_t v = muestraTono(n + static_cast<int64_t>(i), total, t->tasa);
                    buf[2 * i] = v;
                    buf[2 * i + 1] = v;
                    pico = std::max(pico, v < 0 ? -v : v);
                }
                t->pico = pico;
                sigue = escribirTodo(t, reinterpret_cast<const char*>(buf), k * 8);
                if (sigue) {
                    n += static_cast<int64_t>(k);
                    t->framesTono = n;
                }
            }
        }
        // Después del tono (o siempre, sin tono): silencio hasta que se pida parar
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
