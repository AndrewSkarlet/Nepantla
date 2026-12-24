package com.project.nepantla.red

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.project.nepantla.Telefonos
import java.io.FileNotFoundException

// ---------- Una canción de otro teléfono, como un archivo cualquiera ----------
//
// content://com.project.nepantla.red/<teléfono>/<id>.<extensión>. Así la abren igual que las demás el motor, la letra y los
// detalles, sin saber de la red. Solo lectura, y solo para esta app.
class ProveedorRemoto : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val p = uri.pathSegments
        if (mode != "r" || p.size != 2 || !esIdDeTelefono(p[0])) throw FileNotFoundException("$mode $uri")
        Telefonos.iniciar(context!!)
        return (Telefonos.red ?: throw FileNotFoundException()).biblioteca.abrir(p[0], p[1].substringBefore('.'))
    }

    override fun getType(uri: Uri): String? = null // La extensión va en la dirección
    override fun query(u: Uri, c: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
