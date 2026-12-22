package app.bag.messenger.net

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.bag.messenger.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class Installing(val info: UpdateInfo) : UpdateState
    data class Error(val message: String) : UpdateState
}

/** Проверка и установка обновлений из GitHub Releases (репозиторий borizzzru-dot/BAG). */
class Updater(private val ctx: Context, private val scope: CoroutineScope) {
    private val http = OkHttpClient()
    private val prefs = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    private val busy get() = _state.value.let { it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Installing }

    /** Ручная проверка (кнопка). */
    fun check() {
        if (busy) return
        _state.value = UpdateState.Checking
        scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                runCatching { fetchLatest() }.fold(
                    onSuccess = { it?.let { i -> UpdateState.Available(i) } ?: UpdateState.UpToDate },
                    onFailure = { UpdateState.Error(it.message ?: "Не удалось проверить обновления") },
                )
            }
            prefs.edit().putLong("last", System.currentTimeMillis()).apply()
        }
    }

    /** Автоматическая проверка при запуске: не чаще раза в 6 часов, без показа ошибок. */
    fun autoCheck() {
        if (busy) return
        if (System.currentTimeMillis() - prefs.getLong("last", 0) < 6 * 3600_000L) return
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { fetchLatest() }.getOrNull() }
            prefs.edit().putLong("last", System.currentTimeMillis()).apply()
            if (r != null && !busy) _state.value = UpdateState.Available(r)
        }
    }

    fun dismiss() { if (_state.value is UpdateState.Available) _state.value = UpdateState.Idle }

    private fun fetchLatest(): UpdateInfo? =
        // API GitHub без токена ограничен по числу запросов с одного адреса (мобильные сети делят адрес) и отвечает 403/429:
        // тогда берём версию с обычной страницы релизов без API
        try { fetchViaApi() } catch (e: ApiLimited) { fetchViaRedirect() } catch (e: java.io.IOException) { fetchViaRedirect() }

    private class ApiLimited : Exception()

    private fun fetchViaRedirect(): UpdateInfo? {
        val c = http.newBuilder().followRedirects(false).build()
        c.newCall(Request.Builder().url("https://github.com/$REPO/releases/latest").build()).execute().use { r ->
            val loc = r.header("Location") ?: error("Не удалось проверить обновления (код ${r.code})")
            val tag = loc.substringAfterLast("/tag/", "").substringBefore('?')
            if (!Regex("^v[0-9]+(\\.[0-9]+)*$").matches(tag)) error("Не удалось определить последнюю версию")
            if (!isNewer(tag, BuildConfig.VERSION_NAME)) return null
            return UpdateInfo(tag.removePrefix("v"), "", "https://github.com/$REPO/releases/download/$tag/BAG-$tag.apk", 0L)
        }
    }

    private fun fetchViaApi(): UpdateInfo? {
        // /releases/latest может указывать на релиз Windows (win-v…), поэтому берём список и ищем свежий релиз Android (тег vX.Y.Z)
        val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases?per_page=30")
            .header("Accept", "application/vnd.github+json").build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) error("Релизы не найдены")
            if (r.code == 403 || r.code == 429) throw ApiLimited()
            if (!r.isSuccessful) error("Сервер обновлений вернул ошибку ${r.code}")
            val arr = org.json.JSONArray(r.body!!.string())
            val tagRe = Regex("^v[0-9]+(\\.[0-9]+)*$")
            var best: JSONObject? = null
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                val t = j.optString("tag_name")
                if (j.optBoolean("draft") || !tagRe.matches(t)) continue
                if (best == null || isNewer(t, best.getString("tag_name"))) best = j
            }
            val j = best ?: error("Релизы Android не найдены")
            val tag = j.getString("tag_name")
            if (!isNewer(tag, BuildConfig.VERSION_NAME)) return null
            val assets = j.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return UpdateInfo(tag.removePrefix("v"), j.optString("body").trim().take(600), a.getString("browser_download_url"), a.optLong("size"))
                }
            }
            error("В релизе $tag нет APK-файла")
        }
    }

    /** Скачивает APK и передаёт его системному установщику. */
    fun install(info: UpdateInfo) {
        if (busy) return
        _state.value = UpdateState.Downloading(info, 0f)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { download(info) } }
            result.onSuccess { file ->
                _state.value = UpdateState.Installing(info)
                runCatching { withContext(Dispatchers.IO) { commit(file) } }
                    .onFailure { _state.value = UpdateState.Error(it.message ?: "Не удалось начать установку") }
            }.onFailure { _state.value = UpdateState.Error(it.message ?: "Не удалось скачать обновление") }
        }
    }

    fun fail(message: String?) {
        _state.value = UpdateState.Error(message?.takeIf { it.isNotBlank() }
            ?: "Установка не удалась. Если приложение было установлено из другого источника, удалите его и поставьте новую версию вручную.")
    }

    private fun download(info: UpdateInfo): File {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val file = File(dir, "BAG-${info.version}.apk")
        http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) error("Ошибка загрузки: ${r.code}")
            val body = r.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: info.size.coerceAtLeast(1)
            var sum = 0L; var last = -1
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); sum += n
                        val p = (sum.toFloat() / total).coerceIn(0f, 1f)
                        if ((p * 100).toInt() != last) { last = (p * 100).toInt(); _state.value = UpdateState.Downloading(info, p) }
                    }
                }
            }
        }
        return file
    }

    private fun commit(file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        // Android 12+: обновление без подтверждения, если приложение само установлено этим же способом
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("bag", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) }
            }
            val pending = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
    }

    companion object {
        const val REPO = "borizzzru-dot/BAG"

        /** "v0.10.1" новее "0.9.0"? */
        fun isNewer(remote: String, local: String): Boolean {
            fun parts(v: String) = v.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
            val a = parts(remote); val b = parts(local)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
