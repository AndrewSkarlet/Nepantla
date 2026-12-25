package com.project.nepantla

// «−6.00 dB» con el signo tipográfico
fun textoDbEq(x: Double?): String =
    x?.let { String.format(java.util.Locale.US, "%+.2f dB", it).replace('-', '−') } ?: "—"
