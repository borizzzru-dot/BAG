package app.bag.messenger.data

import java.util.Locale
import org.json.JSONObject

/** Local appearance only. Older versions safely ignore this object. */
data class GlassCustomization(
    val color: String = "theme",
    val scale: Int = 100,        // measured window heights, never text scaling
    val corners: Int = 100,      // relative radius (circles keep their shape)
    val transparency: Int = 50, // 50 = selected preset's standard material
    val blur: Int = 50,
    val depth: Int = 50,
    val highlight: Int = 100,
    val readable: Boolean = false,
) {
    fun normalized() = copy(
        color = normalizeGlassColor(color) ?: "theme",
        scale = scale.coerceIn(85, 120),
        corners = corners.coerceIn(60, 150),
        transparency = transparency.coerceIn(0, 100),
        blur = blur.coerceIn(0, 100),
        depth = depth.coerceIn(0, 100),
        highlight = highlight.coerceIn(0, 100),
    )
    internal fun toJson(): JSONObject {
        val v = normalized()
        return JSONObject().put("color", v.color).put("scale", v.scale).put("corners", v.corners)
            .put("transparency", v.transparency).put("blur", v.blur).put("depth", v.depth)
            .put("highlight", v.highlight).put("readable", v.readable)
    }
    companion object {
        internal fun fromJson(o: JSONObject?): GlassCustomization = GlassCustomization(
            color = o?.optString("color", "theme") ?: "theme",
            scale = o?.optInt("scale", 100) ?: 100,
            corners = o?.optInt("corners", 100) ?: 100,
            transparency = o?.optInt("transparency", 50) ?: 50,
            blur = o?.optInt("blur", 50) ?: 50,
            depth = o?.optInt("depth", 50) ?: 50,
            highlight = o?.optInt("highlight", 100) ?: 100,
            readable = o?.optBoolean("readable", false) ?: false,
        ).normalized()
    }
}

internal fun normalizeGlassColor(raw: String): String? {
    val value = raw.trim()
    return when {
        value == "theme" -> value
        value.matches(Regex("#?[0-9a-fA-F]{6}")) -> "#" + value.removePrefix("#").uppercase(Locale.ROOT)
        else -> null
    }
}
