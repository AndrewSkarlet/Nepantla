package com.project.nepantla

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri

// Lee una imagen elegida por el usuario (galería o cámara) reducida a `ladoMax` px y
// con la orientación que dice su etiqueta EXIF: las fotos de cámara suelen guardarse
// de lado y llevar anotado cuánto girarlas.
internal fun leerImagenOrientada(context: Context, uri: Uri, ladoMax: Int): Bitmap? {
    val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, limites) }
    var muestra = 1
    while (limites.outWidth / (muestra * 2) >= ladoMax && limites.outHeight / (muestra * 2) >= ladoMax) muestra *= 2
    val mapa = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = muestra })
    } ?: return null
    val orientacion = runCatching {
        context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
    return orientar(mapa, orientacion)
}

internal fun matrizDeOrientacion(orientacion: Int): Matrix? = Matrix().apply {
    when (orientacion) {
        ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        else -> return null
    }
}

private fun orientar(mapa: Bitmap, orientacion: Int): Bitmap {
    val matriz = matrizDeOrientacion(orientacion) ?: return mapa
    return Bitmap.createBitmap(mapa, 0, 0, mapa.width, mapa.height, matriz, true)
}
