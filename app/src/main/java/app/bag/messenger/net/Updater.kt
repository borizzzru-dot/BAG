package app.bag.messenger.net

import app.bag.messenger.i18n.tr

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import app.bag.messenger.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    data class Installing(val info: UpdateInfo, val confirmAvailable: Boolean = false) : UpdateState
    data class Error(val message: String) : UpdateState
}

class Updater(private val ctx: Context, private val scope: CoroutineScope) {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES).build()
    private val prefs = ctx.getSharedPreferences("updater", Context.MODE_PRIVATE)
    private val installer get() = ctx.packageManager.packageInstaller
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var watchdog: Job? = null
    private var confirmation: Intent? = null
    @Volatile private var operation: Job? = null
    @Volatile private var activeCall: okhttp3.Call? = null
    private val busy get() = _state.value.let { it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Installing }
    private val dir get() = File(ctx.cacheDir, "update")

    init {
        val old = prefs.getInt("session", -1)
        val pendingVersion = prefs.getLong("sessionVersionCode", -1)
        val started = prefs.getLong("sessionStarted", 0)
        if (old >= 0) {
            val session = runCatching { installer.getSessionInfo(old) }.getOrNull()
            when {
                pendingVersion in 1..BuildConfig.VERSION_CODE.toLong() -> installed()
                session == null -> {
                    clearSession()
                    _state.value = UpdateState.Error(tr("Предыдущая установка не завершилась. Повторите проверку обновления."))
                }
                System.currentTimeMillis() - started > 10 * 60 * 1000L -> fail(tr("Предыдущая установка не завершилась"))
                else -> {
                    // Preserve Android's already committed confirmation across a process restart.
                    val info = UpdateInfo(prefs.getString("sessionVersion", "") ?: "", "", "",
                        0, pendingVersion, "")
                    _state.value = UpdateState.Installing(info)
                    startWatchdog()
                }
            }
        }
        cleanup()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(10 * 60 * 1000L)
            if (_state.value is UpdateState.Installing) fail(tr("Установка не завершена. Повторите проверку обновления."))
        }
    }

    fun check() = startCheck(false)

    fun autoCheck() {
        if (System.currentTimeMillis() - prefs.getLong("last", 0) < 6 * 3600_000L) return
        startCheck(true)
    }

    private fun startCheck(automatic: Boolean) {
        if (busy) return
        _state.value = UpdateState.Checking
        operation = null
        operation = scope.launch {
            try {
                val info = withContext(Dispatchers.IO) { fetchLatest() }
                prefs.edit().putLong("last", System.currentTimeMillis()).apply()
                _state.value = info?.let { UpdateState.Available(it) } ?: if (automatic) UpdateState.Idle else UpdateState.UpToDate
            } catch (e: CancellationException) {
                _state.value = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                _state.value = if (automatic) UpdateState.Idle else UpdateState.Error(e.message ?: tr("Не удалось проверить обновления"))
            } finally {
                activeCall = null
            }
        }
    }

    fun dismiss() { if (_state.value is UpdateState.Available) _state.value = UpdateState.Idle }

    private fun allowed(url: HttpUrl) = url.isHttps && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty() && url.host in setOf("github.com", "api.github.com",
        "release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")

    /** Redirects are limited to GitHub HTTPS asset hosts; never forward credentials. */
    private fun response(url: String): Response {
        var next = url.toHttpUrl()
        repeat(6) {
            if (operation?.isCancelled == true) throw CancellationException()
            check(allowed(next)) { tr("Недоверенный адрес обновления") }
            val call = http.newCall(Request.Builder().url(next).header("Accept", "application/vnd.github+json").build())
            activeCall = call
            val r = call.execute()
            if (!r.isRedirect) return r
            r.use {
                val location = it.header("Location") ?: error(tr("Недействительное перенаправление"))
                next = next.resolve(location) ?: error(tr("Недействительный адрес обновления"))
            }
        }
        error(tr("Слишком много перенаправлений"))
    }

    private fun readLimited(url: String, max: Int): String = response(url).use { r ->
        if (r.code in listOf(403, 429)) error(tr("GitHub временно ограничил проверку. Попробуйте позже."))
        check(r.isSuccessful) { tr("Сервер обновлений вернул ошибку ⟦1⟧", r.code) }
        val body = checkNotNull(r.body)
        check(body.contentLength() <= max) { tr("Слишком большой ответ сервера обновлений") }
        val data = java.io.ByteArrayOutputStream()
        body.byteStream().use { src ->
            val buf = ByteArray(8192)
            while (true) {
                if (operation?.isCancelled == true) throw CancellationException()
                val n = src.read(buf)
                if (n < 0) break
                check(data.size().toLong() + n <= max) { tr("Слишком большой ответ сервера обновлений") }
                data.write(buf, 0, n)
            }
        }
        data.toString(Charsets.UTF_8.name())
    }

    private fun fetchLatest(): UpdateInfo? {
        // GitHub /latest is also used by Windows; select only stable Android releases and metadata.
        // Bound the API scan to 500 releases. A GitHub outage is not a reason to skip verification.
        val candidates = mutableListOf<UpdateMetadata.Candidate>()
        for (page in 1..5) {
            val arr = JSONArray(readLimited("https://api.github.com/repos/$REPO/releases?per_page=100&page=$page", 8 * 1024 * 1024))
            candidates += UpdateMetadata.candidates(arr, BuildConfig.VERSION_NAME)
            if (arr.length() < 100) break
        }
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedWith { a, b ->
            when { isNewer(a.tag, b.tag) -> -1; isNewer(b.tag, a.tag) -> 1; else -> 0 }
        }
        // The versionCode is authoritative for Android's installation policy.
        // Inspect a bounded set of recent stable manifests; invalid metadata fails closed.
        return sorted.take(20).map { candidate ->
            val metadata = JSONObject(readLimited(candidate.meta, 32768))
            UpdateMetadata.parse(candidate, metadata, BuildConfig.VERSION_CODE.toLong())
        }.maxByOrNull { it.versionCode }
    }

    fun install(info: UpdateInfo) {
        if (busy || (_state.value as? UpdateState.Available)?.info != info) return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            fail(tr("Разрешите установку обновлений для BAG в настройках Android и повторите проверку."))
            return
        }
        _state.value = UpdateState.Downloading(info, 0f)
        operation = null
        operation = scope.launch {
            var file: File? = null
            try {
                val downloaded = withContext(Dispatchers.IO) { download(info) }
                file = downloaded
                _state.value = UpdateState.Installing(info)
                withContext(Dispatchers.IO) { commit(downloaded, info) }
                if (_state.value is UpdateState.Installing) startWatchdog()
            } catch (e: CancellationException) {
                abandon()
                _state.value = UpdateState.Idle
                throw e
            } catch (e: Exception) {
                fail(e.message ?: tr("Не удалось загрузить или установить обновление"))
            } finally {
                file?.delete()
                cleanup()
                activeCall = null
            }
        }
    }

    fun cancel() {
        // During download, stop the transport and coroutine. Confirmation is controlled by Android.
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Checking) {
            operation?.cancel()
            activeCall?.cancel()
        }
    }

    fun ownsSession(id: Int): Boolean = id >= 0 && prefs.getInt("session", -1) == id

    fun receiveConfirmation(intent: Intent, foreground: Boolean) {
        confirmation = intent
        val current = _state.value as? UpdateState.Installing
        if (current != null) _state.value = current.copy(confirmAvailable = true)
        if (foreground) openConfirmation()
    }

    fun openConfirmation() {
        val confirm = confirmation ?: return
        runCatching { ctx.startActivity(Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure {
                // About screen retains its confirmation button; system restrictions are not bypassed.
                val current = _state.value as? UpdateState.Installing
                if (current != null) _state.value = current.copy(confirmAvailable = true)
            }
    }

    fun installed() {
        confirmation = null
        clearSession()
        watchdog?.cancel()
        cleanup()
        _state.value = UpdateState.UpToDate
    }

    fun fail(message: String?) {
        confirmation = null
        watchdog?.cancel()
        abandon()
        cleanup()
        _state.value = UpdateState.Error((message?.takeIf { it.isNotBlank() }?.take(400)
            ?: tr("Установка не удалась. Повторите загрузку")) + tr(". Не удаляйте BAG: это может привести к потере данных."))
    }

    private fun abandon() {
        val id = prefs.getInt("session", -1)
        if (id >= 0) {
            runCatching { installer.abandonSession(id) }
            clearSession()
        }
    }

    private fun clearSession() {
        prefs.edit().remove("session").remove("sessionVersion").remove("sessionVersionCode")
            .remove("sessionStarted").commit()
    }

    private fun cleanup() { dir.listFiles()?.forEach { it.delete() } }

    private fun download(info: UpdateInfo): File {
        check(info.size in 1..UpdateMetadata.APK_MAX) { tr("Недопустимый размер обновления") }
        check(info.versionCode > BuildConfig.VERSION_CODE) { tr("Обновление не новее установленной версии") }
        check(info.apkUrl == "https://github.com/$REPO/releases/download/v${info.version}/BAG-v${info.version}.apk") { tr("Недоверенный APK") }
        check(dir.mkdirs() || dir.isDirectory) { tr("Не удалось подготовить папку обновления") }
        cleanup()
        check(StatFs(dir.absolutePath).availableBytes >= info.size * 2 + 32L * 1024 * 1024) { tr("Недостаточно свободного места") }
        val file = File(dir, "verified.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            response(info.apkUrl).use { r ->
                check(r.isSuccessful) { tr("Ошибка загрузки: ⟦1⟧", r.code) }
                val body = checkNotNull(r.body)
                check(body.contentLength() == -1L || body.contentLength() == info.size) { tr("Размер APK не совпадает") }
                var sum = 0L; var last = -1
                body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (operation?.isCancelled == true) throw CancellationException()
                            val n = input.read(buf)
                            if (n < 0) break
                            sum += n
                            check(sum <= info.size) { tr("APK превышает заявленный размер") }
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            val p = sum.toFloat() / info.size
                            if ((p * 100).toInt() != last) {
                                last = (p * 100).toInt()
                                _state.value = UpdateState.Downloading(info, p)
                            }
                        }
                        out.fd.sync()
                    }
                }
                check(sum == info.size) { tr("APK загружен не полностью") }
            }
            check(hex(digest.digest()) == info.sha256) { tr("Контрольная сумма APK не совпадает") }
            verifyArchive(file, info)
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun signatures(info: PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures)
            ?.map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }?.toSet().orEmpty()

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File, info: UpdateInfo) {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: error(tr("Не удалось проверить APK"))
        val installed = pm.getPackageInfo(ctx.packageName, flags)
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        val expected = setOf(UpdateMetadata.CERT)
        check(archive.packageName == ctx.packageName && archive.versionName == info.version && code == info.versionCode &&
            code > BuildConfig.VERSION_CODE && signatures(archive) == expected && signatures(installed) == expected) {
            tr("Пакет, версия или сертификат APK не совпадают с установленным BAG")
        }
        check((archive.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            tr("Отладочная сборка не подходит для обновления")
        }
    }

    private fun commit(file: File, info: UpdateInfo) {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setSize(file.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        val id = installer.createSession(params)
        if (!prefs.edit().putInt("session", id).putString("sessionVersion", info.version)
                .putLong("sessionVersionCode", info.versionCode).putLong("sessionStarted", System.currentTimeMillis()).commit()) {
            installer.abandonSession(id)
            error(tr("Не удалось сохранить состояние установки"))
        }
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("bag.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val pending = PendingIntent.getBroadcast(ctx, id,
                Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName)
                    .setAction(InstallReceiver.ACTION_RESULT).putExtra(InstallReceiver.EXPECTED_SESSION, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(pending.intentSender)
        }
    }

    companion object {
        const val REPO = UpdateMetadata.REPO
        fun isNewer(remote: String, local: String) = UpdateMetadata.isNewer(remote, local)
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
