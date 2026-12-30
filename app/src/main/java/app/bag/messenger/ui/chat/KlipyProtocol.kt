package app.bag.messenger.ui.chat

import app.bag.messenger.i18n.tr

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** References remain ordinary end-to-end encrypted chat text for older BAG
 * clients. The first line and literal provider URL are a readable fallback.
 * No API key, device/customer id or search term is encoded in the reference. */
internal data class KlipyReference(val mediaUrl: String, val slug: String, val title: String, val credit: String) {
    fun message(): String {
        require(KlipyProtocol.mediaUrl(mediaUrl, "gif") && KlipyProtocol.slug(slug))
        return "🎞 GIF · KLIPY\n$mediaUrl\nНазвание: " + KlipyProtocol.label(title) +
            "\nИсточник: " + KlipyProtocol.label(credit) + "\nKLIPY-ID: $slug"
    }
    companion object {
        fun parse(text: String): KlipyReference? {
            if (text.length > 3900 || !text.startsWith("🎞 GIF · KLIPY\n")) return null
            val lines = text.split('\n')
            if (lines.size != 5 || lines[0] != "🎞 GIF · KLIPY" ||
                !lines[2].startsWith("Название: ") || !lines[3].startsWith("Источник: ") ||
                !lines[4].startsWith("KLIPY-ID: ")) return null
            val url = lines[1]; val slug = lines[4].removePrefix("KLIPY-ID: ")
            if (!KlipyProtocol.mediaUrl(url, "gif") || !KlipyProtocol.slug(slug)) return null
            val title = lines[2].removePrefix("Название: ")
            val credit = lines[3].removePrefix("Источник: ")
            if (title != KlipyProtocol.label(title) || credit != KlipyProtocol.label(credit)) return null
            return KlipyReference(url,slug,title,credit)
        }
    }
}

internal data class KlipyResult(
    val slug: String, val title: String, val credit: String,
    val previewUrl: String?, val gifUrl: String?,
    val previewGifUrl: String? = null, val previewWidth: Int = 1, val previewHeight: Int = 1,
) {
    fun reference(): KlipyReference? = gifUrl?.let { KlipyReference(it, slug, title, credit) }
    val thumbnailUrl: String? get() = previewGifUrl ?: previewUrl
    val thumbnailFormat: String get() = if (previewGifUrl != null) "gif" else "jpg"
    val aspect: Float get() = klipyAspect(previewWidth, previewHeight)
}
internal data class KlipyCategory(val title: String, val query: String, val previewUrl: String?, val format: String?)
internal fun mayLoadKlipyMedia(consented: Boolean, visible: Boolean): Boolean = consented && visible
internal fun klipyAspect(width: Int, height: Int): Float =
    if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(.45f, 2.8f) else 1f
internal data class KlipyPage(val items: List<KlipyResult>, val next: Boolean)
internal object KlipyProtocol {
    const val API = "api.klipy.com"
    const val PAGE_SIZE = 16
    const val MAX_GIF = 8 * 1024 * 1024
    const val MAX_THUMB = 512 * 1024
    // Category cover images are distinct from search thumbnails; CDN covers
    // can be larger or encoded differently from the filename extension.
    const val MAX_CATEGORY_IMAGE = 2 * 1024 * 1024
    const val MAX_CATEGORY_DIMENSION = 2048
    val categoryImageMimeTypes = setOf("image/jpeg", "image/png", "image/gif", "image/webp")
    const val MAX_JSON = 512 * 1024
    private val mediaHosts = setOf("static.klipy.com","static1.klipy.com","static2.klipy.com")
    fun key(s: String) = s.matches(Regex("[A-Za-z0-9_-]{8,200}"))
    fun slug(s: String) = s.matches(Regex("[A-Za-z0-9_-]{1,200}"))
    fun customerId(s: String) = s.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
    fun label(s: String): String = s.filter {
        !it.isISOControl() && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' &&
            it != '\u2028' && it != '\u2029'
    }.take(180).trim()
    /** Do not rewrite exact provider URLs or signed parameters. Reject rather
     * than normalize URLs which OkHttp cannot transmit unchanged. */
    fun mediaUrl(raw: String, format: String): Boolean {
        if (raw.length !in 12..2800 || !raw.startsWith("https://") || raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
        val u = raw.toHttpUrlOrNull() ?: return false
        return u.isHttps && u.port == 443 && u.host in mediaHosts && u.username.isEmpty() &&
            u.password.isEmpty() && u.fragment == null && u.toString() == raw &&
            u.encodedPath.lowercase(Locale.ROOT).endsWith(".$format")
    }
    /** Category artwork can use the documented public API asset path, in
     * addition to the media delivery hosts. No arbitrary API paths allowed. */
    fun categoryImageFormat(raw: String): String? {
        if (raw.length !in 12..2800 || !raw.startsWith("https://") ||
            raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val u = raw.toHttpUrlOrNull() ?: return null
        if (!u.isHttps || u.port != 443 || u.username.isNotEmpty() || u.password.isNotEmpty() ||
            u.fragment != null || u.toString() != raw) return null
        val ext = u.encodedPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in setOf("png", "jpg", "jpeg", "gif", "webp")) return null
        if (u.host in mediaHosts) return ext
        return ext.takeIf {
            u.host == API && u.pathSegments.size == 4 && u.pathSegments.take(3) == listOf("assets", "images", "category") &&
                u.pathSegments.last().matches(Regex("[\\p{L}\\p{N} _-]{1,100}\\.(png|jpg|jpeg|gif|webp)"))
        }
    }
    fun categoriesUrl(appKey: String, locale: String): HttpUrl {
        require(key(appKey))
        return HttpUrl.Builder().scheme("https").host(API).addPathSegments("api/v1").addPathSegment(appKey)
            .addPathSegments("gifs/categories").addQueryParameter("locale", locale.take(5)).build()
    }
    private fun legacyCategoryPreview(query: String): String? =
        query.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }
            ?.let { "https://api.klipy.com/assets/images/category/$it.png" }

    fun trendingCategory(): KlipyCategory = KlipyCategory(tr("Популярные"), "", legacyCategoryPreview("trending"), "png")

    /** Both category response shapes are documented in KLIPY's official
     * Android demo. Preserve the provided separate label, query and URL.
     * An invalid preview remains a category in its original slot. */
    fun parseCategories(body: JSONObject): List<KlipyCategory> {
        require(body.optBoolean("result"))
        val payload = body.opt("data")
        val legacy = payload is org.json.JSONArray
        val entries = when (payload) {
            is org.json.JSONArray -> payload
            is JSONObject -> requireNotNull(payload.optJSONArray("categories"))
            else -> error("Unexpected categories response")
        }
        require(entries.length() <= 64)
        return (0 until entries.length()).map { index ->
            val title: String
            val query: String
            val raw: String?
            if (legacy) {
                val value = entries.opt(index) as? String ?: error("Unexpected category")
                title = value; query = value; raw = legacyCategoryPreview(value)
            } else {
                val row = requireNotNull(entries.optJSONObject(index))
                title = row.opt("category") as? String ?: error("Missing category")
                query = row.opt("query") as? String ?: error("Missing query")
                raw = row.opt("preview_url") as? String
            }
            require(query.isNotBlank() && query.length <= 120 && query.none { it.isISOControl() })
            val label = label(title)
            require(label.isNotBlank())
            val format = raw?.let(::categoryImageFormat)
            KlipyCategory(label, query, raw?.takeIf { format != null }, format)
        }
    }

    fun resultsUrl(appKey: String, customer: String, query: String, page: Int, locale: String): HttpUrl {
        require(key(appKey) && customerId(customer) && query.length <= 120 && page in 1..10)
        val path = if (query.isBlank()) "trending" else "search"
        return HttpUrl.Builder().scheme("https").host(API).addPathSegments("api/v1").addPathSegment(appKey)
            .addPathSegments("gifs/$path")
            .addQueryParameter("page",page.toString()).addQueryParameter("per_page",PAGE_SIZE.toString())
            .addQueryParameter("customer_id",customer).addQueryParameter("locale",locale.take(5))
            .addQueryParameter("content_filter","high").addQueryParameter("format_filter","gif,jpg")
            .apply { if (query.isNotBlank()) addQueryParameter("q",query) }.build()
    }
    fun eventUrl(appKey: String, action: String, id: String): HttpUrl {
        require(key(appKey) && slug(id) && action in setOf("share","report"))
        return HttpUrl.Builder().scheme("https").host(API).addPathSegments("api/v1").addPathSegment(appKey)
            .addPathSegments("gifs/$action").addPathSegment(id).build()
    }
    val reasons = listOf("nudity","violence","hate_speech","harassment","spam","misinformation","copyright",
        "offensive","illegal","broken","low_quality","not_relevant","impersonation","other")
    private data class Variant(val url: String, val width: Int, val height: Int)
    private fun variant(item: JSONObject, sizes: List<String>, ext: String, max: Int): Variant? =
        sizes.firstNotNullOfOrNull { size ->
            val v = item.optJSONObject("file")?.optJSONObject(size)?.optJSONObject(ext) ?: return@firstNotNullOfOrNull null
            val url = v.optString("url")
            val bytes = v.optLong("size",0)
            val w = v.optInt("width",0); val h = v.optInt("height",0)
            if (mediaUrl(url,ext) && bytes in 1..max.toLong() && w in 1..1024 && h in 1..1024) Variant(url, w, h)
            else null
        }
    /** Keep the exact order and row count from the API. An unavailable variant
     * has its original slot (not removed or replaced by local media). Reject a
     * wholly unsupported payload; do not silently strip ads. */
    fun parsePage(body: JSONObject, expectedPage: Int): KlipyPage {
        require(body.optBoolean("result"))
        val data = requireNotNull(body.optJSONObject("data"))
        val rows = requireNotNull(data.optJSONArray("data"))
        require(data.optInt("current_page") == expectedPage && rows.length() <= PAGE_SIZE)
        val parsed = (0 until rows.length()).map { i ->
            val item = requireNotNull(rows.optJSONObject(i))
            require(item.optString("type") == "gif") { "Unexpected provider result type" }
            val id = item.optString("slug")
            require(slug(id))
            val credit = listOf(item.optString("username"),item.optString("user_name"),
                item.optJSONObject("creator")?.optString("username").orEmpty(),
                item.optJSONObject("author")?.optString("name").orEmpty(),
                (item.opt("author") as? String).orEmpty(), (item.opt("creator") as? String).orEmpty(),
                (item.opt("source") as? String).orEmpty()).map(::label).firstOrNull { it.isNotBlank() }.orEmpty()
            val still = variant(item, listOf("sm","xs","md","hd"), "jpg", MAX_THUMB)
            val motion = variant(item, listOf("xs","sm","md","hd"), "gif", MAX_THUMB)
            val delivery = variant(item, listOf("md","sm","hd","xs"), "gif", MAX_GIF)
            val preview = motion ?: still ?: delivery
            KlipyResult(id, label(item.optString("title")).ifBlank { "GIF" }, credit,
                still?.url, delivery?.url, motion?.url, preview?.width ?: 1, preview?.height ?: 1)
        }
        return KlipyPage(parsed,data.optBoolean("has_next"))
    }
}

/** No cookies, cache, redirect following, auth interceptor or logging. All
 * traffic is direct from the phone; no BAG account/chat identifiers. */
internal class KlipyClient(private val http: OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS).callTimeout(20,TimeUnit.SECONDS).build()) {
    private suspend fun bytes(request: Request, limit: Int, types: Set<String>): ByteArray = suspendCancellableCoroutine { c ->
        val call = http.newCall(request)
        c.invokeOnCancellation { call.cancel() }
        call.enqueue(object: Callback {
            override fun onFailure(call:Call,e:IOException) {
                // Never surface URLs or exception messages (API key is a path segment).
                if(c.isActive)c.resumeWithException(IOException("Недоступен сервис KLIPY"))
            }
            override fun onResponse(call:Call,response:Response) {
                val result = runCatching {
                    response.use { r ->
                        if (r.code == 429) throw KlipyLimited()
                        require(r.isSuccessful)
                        val body = requireNotNull(r.body)
                        require(body.contentLength() == -1L || body.contentLength() in 1..limit.toLong())
                        val type = body.contentType()?.let { it.type + "/" + it.subtype }
                        require(type in types)
                        body.byteStream().use { input ->
                            val out = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while(true) {
                                val n = input.read(buffer)
                                if(n<0)break
                                total+=n;require(total<=limit)
                                out.write(buffer,0,n)
                            }
                            out.toByteArray()
                        }
                    }
                }
                if(c.isActive) result.fold({c.resume(it)},{ e ->
                    c.resumeWithException(if(e is KlipyLimited)e else IOException("Не удалось загрузить данные KLIPY"))
                })
            }
        })
    }
    suspend fun results(key:String,customer:String,q:String,page:Int,locale:String):KlipyPage {
        val url=KlipyProtocol.resultsUrl(key,customer,q,page,locale)
        val request=Request.Builder().url(url).header("Cache-Control","no-store").build()
        val body=bytes(request,KlipyProtocol.MAX_JSON,setOf("application/json"))
        return KlipyProtocol.parsePage(JSONObject(body.toString(Charsets.UTF_8)),page)
    }
    suspend fun categories(key: String, locale: String): List<KlipyCategory> {
        val request = Request.Builder().url(KlipyProtocol.categoriesUrl(key, locale)).header("Cache-Control", "no-store").build()
        val body = bytes(request, KlipyProtocol.MAX_JSON, setOf("application/json"))
        return KlipyProtocol.parseCategories(JSONObject(body.toString(Charsets.UTF_8)))
    }
    private suspend fun event(key:String,customer:String,action:String,id:String,fields:JSONObject):Boolean {
        require(KlipyProtocol.customerId(customer))
        fields.put("customer_id",customer)
        val request=Request.Builder().url(KlipyProtocol.eventUrl(key,action,id))
            .header("Cache-Control","no-store").post(fields.toString().toRequestBody("application/json".toMediaType())).build()
        return JSONObject(bytes(request,8192,setOf("application/json")).toString(Charsets.UTF_8)).optBoolean("result")
    }
    suspend fun share(key:String,customer:String,slug:String,q:String):Boolean {
        require(q.length<=120)
        return event(key,customer,"share",slug,JSONObject().put("q",q))
    }
    suspend fun report(key:String,customer:String,slug:String,reason:String):Boolean {
        require(reason in KlipyProtocol.reasons)
        return event(key,customer,"report",slug,JSONObject().put("reason",reason))
    }
    suspend fun media(raw:String,animated:Boolean,thumbnailOnly:Boolean=false):ByteArray {
        val ext=if(animated)"gif" else "jpg"
        require(KlipyProtocol.mediaUrl(raw,ext))
        val request=Request.Builder().url(raw).header("Cache-Control","no-store").build()
        return bytes(request,if(animated && !thumbnailOnly)KlipyProtocol.MAX_GIF else KlipyProtocol.MAX_THUMB,
            setOf(if(animated)"image/gif" else "image/jpeg"))
    }
    suspend fun categoryMedia(raw: String, format: String): ByteArray {
        require(KlipyProtocol.categoryImageFormat(raw) == format)
        val request = Request.Builder().url(raw).header("Cache-Control", "no-store").build()
        // Do not rewrite the provider URL; accept only known image content types
        // and validate the actual decoded image header in the category renderer.
        return bytes(request, KlipyProtocol.MAX_CATEGORY_IMAGE, KlipyProtocol.categoryImageMimeTypes)
    }
}
internal class KlipyLimited: IOException("Лимит запросов KLIPY")
