package app.bag.messenger.ui.chat

import java.util.Locale

internal fun gardenCoordinates(lat: String, lon: String): Pair<Double, Double>? {
    val a = lat.trim().replace(',', '.').toDoubleOrNull() ?: return null
    val b = lon.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (!a.isFinite() || !b.isFinite() || a !in -90.0..90.0 || b !in -180.0..180.0) return null
    return a to b
}
internal fun gardenLocationMessage(lat: Double, lon: Double): String {
    require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0)
    val a = String.format(Locale.US, "%.6f", lat)
    val b = String.format(Locale.US, "%.6f", lon)
    return "📍 Геопозиция\n$a, $b\nhttps://www.openstreetmap.org/?mlat=$a&mlon=$b#map=16/$a/$b"
}
internal fun gardenArticleMessage(title: String, body: String, link: String): String? {
    val t = title.trim()
    val b = body.trim()
    val u = link.trim()
    if (t.isBlank() || (b.isBlank() && u.isBlank())) return null
    if (u.isNotBlank()) {
        val uri = runCatching { java.net.URI(u) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
    }
    val result = listOf("📝 $t", b, u).filter { it.isNotBlank() }.joinToString("\n\n")
    return result.takeIf { it.length <= 4000 }
}
