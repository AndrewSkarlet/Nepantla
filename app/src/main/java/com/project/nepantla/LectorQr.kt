package com.project.nepantla

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

// ---------- Leer el QR del otro teléfono (Interfaz 1.3.0) ----------
//
// Algunas cámaras muestran «nepantla://…» solo como texto, así que la app lo lee ella misma. Con camera2, que ya viene en Android,
// y ZXing, que ya dibujaba el QR: sin librerías nuevas. La cámara solo está abierta mientras se ve esta hoja, y nada se guarda.

// `luz`: el plano Y de la imagen. null = no hay ningún QR
fun leerQr(luz: ByteArray, paso: Int, ancho: Int, alto: Int): String? = try {
    val fuente = PlanarYUVLuminanceSource(luz, paso, alto, 0, 0, ancho, alto, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(fuente)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (_: ReaderException) {
    null
}

@Composable
fun HojaLectorQr(onCerrar: () -> Unit) {
    val context = LocalContext.current
    fun tiene() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var permiso by remember { mutableStateOf(tiene()) }
    var aviso by remember { mutableStateOf<String?>(null) }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permiso = it
        if (!it) aviso = "Sin el permiso de cámara no se puede leer el QR. También puedes escribir el código."
    }
    LaunchedEffect(Unit) { if (!permiso) pedir.launch(Manifest.permission.CAMERA) }
    val cerrar by rememberUpdatedState(onCerrar)

    HojaConTitulo("Leer un QR", "Apunta al QR que muestra el otro teléfono", onCerrar = onCerrar, completa = true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (permiso) VistaDeCamara(
                // Aquí no se conecta: queda pendiente y la app pregunta (NepantlaApp)
                alLeer = { texto -> if (Telefonos.conexion.recibirEnlace(texto)) cerrar() else aviso = "Ese QR no es de Nepantla." },
                alFallar = { aviso = "La cámara no se pudo abrir. También puedes escribir el código." }
            ) else BotonTonal("Permitir la cámara") { pedir.launch(Manifest.permission.CAMERA) }
            aviso?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun VistaDeCamara(alLeer: (String) -> Unit, alFallar: () -> Unit) {
    val leer by rememberUpdatedState(alLeer)
    val fallar by rememberUpdatedState(alFallar)
    AndroidView(
        factory = { c ->
            TextureView(c).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var camara: CamaraQr? = null
                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { camara = CamaraQr(c, { leer(it) }, { fallar() }).also { it.abrir(t) } }
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { camara?.cerrar(); camara = null; return true }
                }
            }
        },
        // La app va siempre en vertical: la imagen de la cámara, girada, es de 3 por 4
        modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(RoundedCornerShape(24.dp))
    )
}

// Abre la cámara de atrás y busca un QR en cada imagen. Avisa en el hilo principal
private class CamaraQr(private val context: Context, private val alLeer: (String) -> Unit, private val alFallar: () -> Unit) {
    private val principal = Handler(Looper.getMainLooper())
    private val hilo = HandlerThread("nepantla-qr").apply { start() }
    private val fondo = Handler(hilo.looper)
    // Solo se tocan en `fondo`
    private var camara: CameraDevice? = null
    private var lector: ImageReader? = null
    private var vista: Surface? = null
    private var ultimo: String? = null
    @Volatile private var cerrada = false

    fun abrir(textura: SurfaceTexture) { fondo.post { runCatching { empezar(textura) }.onFailure(::fallo) } }

    fun cerrar() {
        cerrada = true
        fondo.post {
            runCatching { camara?.close() }
            runCatching { lector?.close() }
            runCatching { vista?.release() }
            hilo.quitSafely()
        }
    }

    private fun fallo(e: Throwable) { Log.w("NepantlaQr", "Cámara", e); if (!cerrada) principal.post(alFallar) }

    @SuppressLint("MissingPermission") // La hoja solo lo muestra con el permiso dado
    private fun empezar(textura: SurfaceTexture) {
        if (cerrada) return
        val m = context.getSystemService(CameraManager::class.java)
        val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?: m.cameraIdList.firstOrNull() ?: throw IllegalStateException("sin cámara")
        val tamanos = m.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val t = tamanoParaQr(tamanos.map { it.width to it.height })?.let { Size(it.first, it.second) } ?: throw IllegalStateException("sin tamaños")
        textura.setDefaultBufferSize(t.width, t.height)
        val salida = Surface(textura).also { vista = it }
        val imagenes = ImageReader.newInstance(t.width, t.height, ImageFormat.YUV_420_888, 2).also { lector = it }
        imagenes.setOnImageAvailableListener({ r ->
            val texto = runCatching {
                r.acquireLatestImage()?.use { img ->
                    val y = img.planes[0]
                    val luz = ByteArray(y.buffer.remaining()).also { y.buffer.get(it) }
                    // La última fila puede venir sin su relleno
                    val completa = if (luz.size >= y.rowStride * img.height) luz else luz.copyOf(y.rowStride * img.height)
                    leerQr(completa, y.rowStride, img.width, img.height)
                }
            }.getOrNull()
            // El mismo se ve muchas veces por segundo: se avisa una
            if (texto != null && texto != ultimo && !cerrada) { ultimo = texto; principal.post { if (!cerrada) alLeer(texto) } }
        }, fondo)
        m.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(c: CameraDevice) {
                if (cerrada) { c.close(); return }
                camara = c
                runCatching { ver(c, salida, imagenes.surface) }.onFailure(::fallo)
            }
            override fun onDisconnected(c: CameraDevice) = c.close()
            override fun onError(c: CameraDevice, error: Int) { c.close(); fallo(IllegalStateException("error $error")) }
        }, fondo)
    }

    @Suppress("DEPRECATION") // La forma nueva es de Android 9
    private fun ver(c: CameraDevice, vararg salidas: Surface) = c.createCaptureSession(salidas.toList(), object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(s: CameraCaptureSession) {
            runCatching {
                val pedido = c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                salidas.forEach(pedido::addTarget)
                pedido.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                s.setRepeatingRequest(pedido.build(), null, fondo)
            }.onFailure(::fallo)
        }
        override fun onConfigureFailed(s: CameraCaptureSession) = fallo(IllegalStateException("sin sesión"))
    }, fondo)
}

// De 4 a 3, como la vista, y de unos 1280 de ancho: basta para el QR y no cansa al procesador. (ancho, alto)
fun tamanoParaQr(tamanos: List<Pair<Int, Int>>): Pair<Int, Int>? =
    (tamanos.filter { it.first * 3 == it.second * 4 }.ifEmpty { tamanos }).minByOrNull { kotlin.math.abs(it.first - 1280) }
