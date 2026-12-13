// Nepantla Sonda: pruebas de apertura con AAudio.
// SEGURIDAD: el callback solo escribe ceros (silencio). No se toca el volumen.
#include <jni.h>
#include <aaudio/AAudio.h>
#include <atomic>
#include <cstring>
#include <cstdint>

namespace {

struct Stream {
    AAudioStream* stream = nullptr;
    std::atomic<int32_t> bytesPorFrame{0};
    std::atomic<int64_t> callbacks{0};
    std::atomic<int32_t> error{0};
};

int32_t bytesPorMuestra(aaudio_format_t f) {
    switch (f) {
        case AAUDIO_FORMAT_PCM_I16: return 2;
        case AAUDIO_FORMAT_PCM_FLOAT: return 4;
        case 3 /* AAUDIO_FORMAT_PCM_I24_PACKED */: return 3;
        case 4 /* AAUDIO_FORMAT_PCM_I32 */: return 4;
        default: return 4;
    }
}

aaudio_data_callback_result_t alPedirDatos(AAudioStream*, void* usuario, void* datos, int32_t frames) {
    auto* s = static_cast<Stream*>(usuario);
    // Silencio: todo en ceros
    std::memset(datos, 0, static_cast<size_t>(frames) * static_cast<size_t>(s->bytesPorFrame.load()));
    s->callbacks++;
    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void alError(AAudioStream*, void* usuario, aaudio_result_t error) {
    static_cast<Stream*>(usuario)->error = error;
}

}  // namespace

extern "C" {

// Devuelve [resultado, handle]. resultado < 0 = código de error de AAudio.
JNIEXPORT jlongArray JNICALL
Java_com_project_nepantla_sonda_pruebas_AAudioNativo_abrir(JNIEnv* env, jobject, jint tasa, jint formato,
                                                           jint sharing, jint performance, jint deviceId,
                                                           jint canales, jboolean fijarContenido) {
    jlong salida[2] = {0, 0};
    AAudioStreamBuilder* builder = nullptr;
    aaudio_result_t r = AAudio_createStreamBuilder(&builder);
    auto* s = new Stream();
    if (r == AAUDIO_OK) {
        AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
        AAudioStreamBuilder_setSampleRate(builder, tasa);
        AAudioStreamBuilder_setFormat(builder, formato);
        AAudioStreamBuilder_setChannelCount(builder, canales);
        AAudioStreamBuilder_setSharingMode(builder, sharing);
        AAudioStreamBuilder_setPerformanceMode(builder, performance);
        if (deviceId > 0) AAudioStreamBuilder_setDeviceId(builder, deviceId);
        AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
        // Prueba de control: sin fijar el tipo de contenido (AAudio usa su valor por defecto)
        if (fijarContenido) AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
        // Sesión propia: así se encuentra el stream en dumpsys. Pero AAudio no usa MMAP si se pide una sesión
        // («MMAP not used because sessionId specified»), así que con LOW_LATENCY (la única petición que puede ir
        // por MMAP) no se pide: el hilo se encuentra por el pid o por el hilo MMAP activo.
        if (performance != AAUDIO_PERFORMANCE_MODE_LOW_LATENCY) {
            AAudioStreamBuilder_setSessionId(builder, AAUDIO_SESSION_ID_ALLOCATE);
        }
        AAudioStreamBuilder_setDataCallback(builder, alPedirDatos, s);
        AAudioStreamBuilder_setErrorCallback(builder, alError, s);
        r = AAudioStreamBuilder_openStream(builder, &s->stream);
        AAudioStreamBuilder_delete(builder);
    }
    if (r != AAUDIO_OK || s->stream == nullptr) {
        delete s;
        salida[0] = r != AAUDIO_OK ? r : AAUDIO_ERROR_INTERNAL;
    } else {
        s->bytesPorFrame = bytesPorMuestra(AAudioStream_getFormat(s->stream)) *
                           AAudioStream_getChannelCount(s->stream);
        salida[0] = AAUDIO_OK;
        salida[1] = reinterpret_cast<jlong>(s);
    }
    jlongArray arr = env->NewLongArray(2);
    env->SetLongArrayRegion(arr, 0, 2, salida);
    return arr;
}

// [tasa, formato, canales, sharing, performance, deviceId, framesPerBurst, bufferCapacity,
//  bufferSize, sessionId, estado, error, callbacks]
JNIEXPORT jintArray JNICALL
Java_com_project_nepantla_sonda_pruebas_AAudioNativo_info(JNIEnv* env, jobject, jlong handle) {
    auto* s = reinterpret_cast<Stream*>(handle);
    jint v[13] = {0};
    if (s != nullptr && s->stream != nullptr) {
        AAudioStream* st = s->stream;
        v[0] = AAudioStream_getSampleRate(st);
        v[1] = AAudioStream_getFormat(st);
        v[2] = AAudioStream_getChannelCount(st);
        v[3] = AAudioStream_getSharingMode(st);
        v[4] = AAudioStream_getPerformanceMode(st);
        v[5] = AAudioStream_getDeviceId(st);
        v[6] = AAudioStream_getFramesPerBurst(st);
        v[7] = AAudioStream_getBufferCapacityInFrames(st);
        v[8] = AAudioStream_getBufferSizeInFrames(st);
        v[9] = AAudioStream_getSessionId(st);
        v[10] = AAudioStream_getState(st);
        v[11] = s->error.load();
        v[12] = static_cast<jint>(s->callbacks.load());
    }
    jintArray arr = env->NewIntArray(13);
    env->SetIntArrayRegion(arr, 0, 13, v);
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_project_nepantla_sonda_pruebas_AAudioNativo_iniciar(JNIEnv*, jobject, jlong handle) {
    auto* s = reinterpret_cast<Stream*>(handle);
    if (s == nullptr || s->stream == nullptr) return AAUDIO_ERROR_NULL;
    return AAudioStream_requestStart(s->stream);
}

// Detiene, cierra y libera. Siempre se llama (también si algo falló).
JNIEXPORT void JNICALL
Java_com_project_nepantla_sonda_pruebas_AAudioNativo_cerrar(JNIEnv*, jobject, jlong handle) {
    auto* s = reinterpret_cast<Stream*>(handle);
    if (s == nullptr) return;
    if (s->stream != nullptr) {
        AAudioStream_requestStop(s->stream);
        AAudioStream_close(s->stream);
        s->stream = nullptr;
    }
    delete s;
}

JNIEXPORT jstring JNICALL
Java_com_project_nepantla_sonda_pruebas_AAudioNativo_textoResultado(JNIEnv* env, jobject, jint codigo) {
    return env->NewStringUTF(AAudio_convertResultToText(codigo));
}

}  // extern "C"
