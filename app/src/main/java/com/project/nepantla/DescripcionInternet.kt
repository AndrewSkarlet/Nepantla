package com.project.nepantla

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.project.nepantla.artistas.fichas.Ficha
import com.project.nepantla.artistas.fichas.TipoFicha

// Lo que se bajó de internet, al final de la página del artista y del álbum. El texto y la foto son de otros: siempre se dice de
// quién y con qué licencia, con sus enlaces (lo piden las licencias Creative Commons)
@Composable
fun DescripcionInternet(titulo: String, ficha: Ficha, fondo: Color, colorTarjeta: Color) {
    val abrir = rememberAbrirEnlace()
    var completa by remember(ficha.clave) { mutableStateOf(false) }
    var recortada by remember(ficha.clave) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().background(fondo).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(esquina(24))).background(colorTarjeta).animateContentSize().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(titulo, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            ficha.texto?.let { texto ->
                Text(
                    texto, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (completa) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!completa) recortada = it.hasVisualOverflow }
                )
                if (recortada || completa) Text(
                    if (completa) "Leer menos" else "Leer más",
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { completa = !completa }.padding(vertical = 10.dp)
                )
                Origen(
                    "Texto:", if (ficha.idioma == "en") "Wikipedia, en inglés" else "Wikipedia", ficha.urlTexto,
                    "CC BY-SA 4.0", "https://creativecommons.org/licenses/by-sa/4.0/deed.es", abrir
                )
            }
            ficha.credito?.let { Origen("Foto:", it.autor ?: "Wikimedia Commons", it.url, it.licencia, it.urlLicencia, abrir) }
            if (ficha.tipo == TipoFicha.ALBUM && ficha.conImagen) Origen("Portada:", "Cover Art Archive", "https://coverartarchive.org", null, null, abrir)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Origen(que: String, fuente: String, url: String?, licencia: String?, urlLicencia: String?, abrir: (String) -> Unit) {
    val estilo = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    @Composable
    fun enlace(texto: String, destino: String?) = Text(
        texto, style = estilo, color = color, textDecoration = if (destino != null) TextDecoration.Underline else null,
        modifier = (if (destino != null) Modifier.clickable { abrir(destino) } else Modifier).padding(vertical = 6.dp)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        enlace(que, null)
        enlace(fuente, url)
        if (licencia != null) { enlace("·", null); enlace(licencia, urlLicencia) }
    }
}
