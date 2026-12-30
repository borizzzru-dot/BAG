package app.bag.messenger.data

import app.bag.messenger.i18n.tr

import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan
import kotlin.math.cos

/** BAG's existing location text format stays interoperable with older clients.
 * Never trust or open the URL in received text; build the official URL ourselves. */
internal data class BagLocation(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0)
    }
    private val lat get() = String.format(Locale.US, "%.6f", latitude)
    private val lon get() = String.format(Locale.US, "%.6f", longitude)
    fun mapUrl(): String = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=16/$lat/$lon"
    fun message(): String = "📍 Геопозиция\n$lat, $lon\n" + mapUrl()
}

internal fun parseBagLocation(text: String): BagLocation? {
    val lines = text.split('\n')
    if (lines.size != 3 || lines[0] != "📍 Геопозиция") return null
    val coordinates = lines[1].split(", ")
    if (coordinates.size != 2) return null
    val lat = coordinates[0].toDoubleOrNull() ?: return null
    val lon = coordinates[1].toDoubleOrNull() ?: return null
    val point = runCatching { BagLocation(lat, lon) }.getOrNull() ?: return null
    // Only identify generated messages, not arbitrary captions or attacker URLs.
    return point.takeIf { it.message() == text }
}

internal fun locationDisplayText(text: String): String =
    if (parseBagLocation(text) != null) tr("Геопозиция") else text

/** A map viewport uses a coarse fixed zoom. Only tile indices go to the tile server;
 * the precise point is used locally to position the pin. */
internal const val LOCATION_TILE_ZOOM = 14
internal const val LOCATION_MAP_WIDTH = 320
internal const val LOCATION_MAP_HEIGHT = 210
internal data class MapTile(val x: Int, val y: Int, val left: Int, val top: Int) {
    fun url() = "https://tile.openstreetmap.org/$LOCATION_TILE_ZOOM/$x/$y.png"
}
internal data class LocationViewport(val tiles: List<MapTile>, val pinX: Float, val pinY: Float)

internal fun locationViewport(point: BagLocation): LocationViewport? {
    // Mercator cannot represent the poles; decline rather than place a misleading pin.
    if (point.latitude !in -85.05112878..85.05112878) return null
    val count = 1 shl LOCATION_TILE_ZOOM
    val world = count * 256.0
    val radians = point.latitude * PI / 180.0
    val x = (point.longitude + 180.0) / 360.0 * world
    val y = ((1.0 - ln(tan(radians) + 1.0 / cos(radians)) / PI) / 2.0 * world)
        .coerceIn(0.0, world - 1.0)
    val left = floor(x - LOCATION_MAP_WIDTH / 2.0).toInt()
    val top = floor(y - LOCATION_MAP_HEIGHT / 2.0).toInt()
        .coerceIn(0, world.toInt() - LOCATION_MAP_HEIGHT)
    val tiles = buildList {
        for (ty in Math.floorDiv(top, 256)..Math.floorDiv(top + LOCATION_MAP_HEIGHT - 1, 256)) {
            for (tx in Math.floorDiv(left, 256)..Math.floorDiv(left + LOCATION_MAP_WIDTH - 1, 256)) {
                add(MapTile(Math.floorMod(tx, count), ty, tx * 256 - left, ty * 256 - top))
            }
        }
    }
    return LocationViewport(tiles, (x - left).toFloat(), (y - top).toFloat())
}
