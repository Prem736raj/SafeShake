package com.premraj.safeshake.core

/** Standard 10-digit Open Location Code pair encoding (about 14 metres at the equator). */
object GeoCode {
    private const val ALPHABET = "23456789CFGHJMPQRVWX"
    fun encode(latitude: Double, longitude: Double): String? {
        if (!latitude.isFinite() || !longitude.isFinite() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        var lat = latitude.coerceAtMost(90.0 - 0.000125) + 90.0
        var lon = (if (longitude == 180.0) -180.0 else longitude) + 180.0
        var resolution = 20.0
        return buildString {
            repeat(5) { pair ->
                val a = kotlin.math.floor(lat / resolution + 1e-10).toInt().coerceIn(0, 19)
                val b = kotlin.math.floor(lon / resolution + 1e-10).toInt().coerceIn(0, 19)
                append(ALPHABET[a]); append(ALPHABET[b])
                lat -= a * resolution; lon -= b * resolution
                resolution /= 20.0
                if (pair == 3) append('+')
            }
        }
    }
}
