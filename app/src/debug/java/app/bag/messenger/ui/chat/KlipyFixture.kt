package app.bag.messenger.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in emulator-only fixtures, compiled into debug variants only. The
 * interceptor never proceeds to the network; every byte is synthetic. */
internal object KlipyFixture {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("bag_klipy_fixture", Context.MODE_PRIVATE)
    fun key(ctx: Context): String? = if (prefs(ctx).getBoolean("enabled", false)) "mock-key-123" else null
    private val names = listOf("wide", "tall", "square")
    private fun dimensions(name: String) = when (name) {
        "wide" -> 96 to 48
        "tall" -> 48 to 96
        else -> 72 to 72
    }
    private fun gif(name: String): ByteArray {
        val (w, h) = dimensions(name)
        val frames = listOf(Color.RED, Color.BLUE, Color.GREEN).map { color -> IntArray(w * h) { color } }
        return LocalGifEncoder.encode(w, h, frames, 20)
    }
    private fun png(large: Boolean = false): ByteArray {
        val bitmap = Bitmap.createBitmap(if (large) 1200 else 64, if (large) 800 else 48, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(0xff087e82.toInt())
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { bitmap.recycle() }
    }
    private fun url(name: String) = "https://static.klipy.com/ii/bag-test/fixture-$name.gif"
    private fun item(name: String): JSONObject {
        val (w, h) = dimensions(name)
        val variant = JSONObject().put("url", url(name)).put("size", gif(name).size).put("width", w).put("height", h)
        return JSONObject().put("slug", "fixture-$name").put("type", "gif").put("title", "Fixture GIF $name")
            .put("username", "Fixture creator").put("file", JSONObject().put("xs", JSONObject().put("gif", variant))
                .put("md", JSONObject().put("gif", variant)))
    }
    fun client(ctx: Context): KlipyClient? {
        if (key(ctx) == null) return null
        val prefs = prefs(ctx)
        return KlipyClient(OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).addInterceptor { chain ->
            val req = chain.request()
            val path = req.url.encodedPath
            synchronized(this) {
                val edit = prefs.edit().putInt("requests", prefs.getInt("requests", 0) + 1)
                if (path.contains("/share/")) edit.putInt("shares", prefs.getInt("shares", 0) + 1)
                edit.commit()
            }
            val payload: ByteArray
            val contentType: String
            var status = 200
            when {
                req.url.host == "static.klipy.com" && path.startsWith("/ii/bag-test/fixture-") && path.endsWith(".gif") -> {
                    val name = path.substringAfterLast("fixture-").removeSuffix(".gif")
                    if (name !in names) throw IOException("Unknown fixture")
                    payload = gif(name); contentType = "image/gif"
                }
                req.url.host == "api.klipy.com" && path.startsWith("/assets/images/category/") -> {
                    // A valid provider cover may be a PNG behind a URL ending
                    // in .jpg and exceed the old generic thumbnail dimensions.
                    // A missing cover must NOT disable the category itself.
                    when (path.substringAfterLast('/')) {
                        "hello.jpg" -> { payload = png(large = true); contentType = "image/png" }
                        "lol.png" -> { status = 404; payload = "{}".toByteArray(); contentType = "application/json" }
                        else -> { payload = png(); contentType = "image/png" }
                    }
                }
                req.url.host == "api.klipy.com" && path.endsWith("/gifs/categories") -> {
                    val categories = listOf("Hello", "Lol", "Love", "Happy birthday").map { title ->
                        JSONObject().put("category", title).put("query", title.lowercase(java.util.Locale.ROOT))
                            .apply {
                                when (title) {
                                    "Hello" -> put("preview_url", "https://api.klipy.com/assets/images/category/hello.jpg")
                                    "Lol" -> put("preview_url", "https://api.klipy.com/assets/images/category/lol.png")
                                    "Love" -> Unit // no cover supplied: category remains usable
                                    else -> put("preview_url", "https://api.klipy.com/assets/images/category/birthday.png")
                                }
                            }
                    }
                    payload = JSONObject().put("result", true).put("data", JSONObject().put("categories", JSONArray(categories)))
                        .toString().toByteArray(Charsets.UTF_8)
                    contentType = "application/json"
                }
                req.url.host == "api.klipy.com" && (path.endsWith("/gifs/trending") || path.endsWith("/gifs/search")) -> {
                    payload = JSONObject().put("result", true).put("data", JSONObject()
                        .put("current_page", req.url.queryParameter("page")?.toIntOrNull() ?: 1)
                        .put("has_next", false).put("data", JSONArray(names.map(::item))))
                        .toString().toByteArray(Charsets.UTF_8)
                    contentType = "application/json"
                }
                req.url.host == "api.klipy.com" && (path.contains("/gifs/share/") || path.contains("/gifs/report/")) -> {
                    payload = "{\"result\":true}".toByteArray(Charsets.UTF_8); contentType = "application/json"
                }
                else -> throw IOException("Fixture blocked all other requests")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("Fixture")
                .body(payload.toResponseBody(contentType.toMediaType())).build()
        }.build())
    }
}
