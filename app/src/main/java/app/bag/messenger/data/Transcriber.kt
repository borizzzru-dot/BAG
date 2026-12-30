package app.bag.messenger.data

import app.bag.messenger.i18n.tr

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Base64
import app.bag.messenger.crypto.KeyVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** Расшифровка голосовых на устройстве. Аудио не отправляется на сервер. */
object Transcriber {
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
    // Хеш полного архива официального выпуска Vosk 0.22, полученного с MODEL_URL.
    private const val MODEL_SHA256 = "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
    private const val MODEL_DIR = "vosk-ru-0.22"
    private const val MODEL_ROOT = "vosk-model-small-ru-0.22/"
    private const val MAX_ARCHIVE = 60L * 1024 * 1024
    private const val MAX_EXPANDED = 128L * 1024 * 1024
    private const val MAX_AUDIO_SECONDS = 10L * 60
    const val MODEL_MB = 45

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES).followSslRedirects(false).build()
    }
    private val jobs = mutableMapOf<String, Job>()
    private var generation = 0L
    private val guard = Any()
    val texts = MutableStateFlow<Map<String, String>>(emptyMap())
    val busy = MutableStateFlow<Set<String>>(emptySet())
    val download = MutableStateFlow<Int?>(null)
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private var loaded = false

    fun load(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(guard) {
            if (loaded) return
            loaded = true
            val epoch = generation
            scope.launch {
                val prefs = app.getSharedPreferences("transcripts", Context.MODE_PRIVATE)
                val vault = KeyVault(app)
                val loadedTexts = mutableMapOf<String, String>()
                val migrated = mutableMapOf<String, String>()
                for ((key, raw) in prefs.all) {
                    val value = raw as? String ?: continue
                    runCatching {
                        if (value.startsWith("BAGENC:")) {
                            loadedTexts[key] = vault.decryptLocal(Base64.decode(value.removePrefix("BAGENC:"), Base64.NO_WRAP), "transcript:$key").toString(Charsets.UTF_8)
                        } else {
                            loadedTexts[key] = value
                            migrated[key] = encrypted(vault, key, value)
                        }
                    }.onFailure { errors.tryEmit(tr("Не удалось защитить или прочитать сохранённую расшифровку")) }
                }
                synchronized(guard) {
                    if (generation == epoch) {
                        val editor = prefs.edit()
                        migrated.forEach { (key, encrypted) ->
                            if (prefs.getString(key, null) == loadedTexts[key]) editor.putString(key, encrypted)
                        }
                        editor.apply()
                        texts.value = loadedTexts.filterKeys { prefs.contains(it) } + texts.value
                    }
                }
            }
        }
    }
    private fun encrypted(vault: KeyVault, key: String, text: String): String = "BAGENC:" +
        Base64.encodeToString(vault.encryptLocal(text.toByteArray(), "transcript:$key"), Base64.NO_WRAP)

    fun key(path: String) = File(path).name
    fun modelReady(ctx: Context) = File(ctx.applicationContext.filesDir, "$MODEL_DIR/am/final.mdl").isFile
    fun request(ctx: Context, path: String) {
        val app = ctx.applicationContext
        val k = key(path)
        synchronized(guard) {
            if (k in jobs) return
            val epoch = generation
            busy.value = busy.value + k
            jobs[k] = scope.launch {
                try {
                    val text = lock.withLock {
                        try { run(app, path) } finally { download.value = null }
                    }
                    synchronized(guard) {
                        if (generation == epoch && jobs[k] == coroutineContext[Job]) {
                            texts.value = texts.value + (k to text)
                            runCatching {
                                val value = encrypted(KeyVault(app), k, text)
                                app.getSharedPreferences("transcripts", Context.MODE_PRIVATE).edit().putString(k, value).apply()
                            }.onFailure { errors.tryEmit(tr("Не удалось сохранить расшифровку безопасно; текст доступен до выхода")) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors.tryEmit(tr("Не удалось расшифровать: ") + (e.message ?: e.javaClass.simpleName))
                } finally {
                    synchronized(guard) {
                        if (generation == epoch && jobs[k] == coroutineContext[Job]) {
                            jobs.remove(k)
                            busy.value = busy.value - k
                        }
                    }
                }
            }
        }
    }

    fun cancel(path: String) {
        synchronized(guard) {
            val k = key(path)
            jobs.remove(k)?.cancel()
            busy.value = busy.value - k
        }
    }

    fun clear(ctx: Context, path: String) {
        cancel(path)
        synchronized(guard) {
            val k = key(path)
            texts.value = texts.value - k
            ctx.applicationContext.getSharedPreferences("transcripts", Context.MODE_PRIVATE).edit().remove(k).apply()
        }
    }

    /** Вызывается при подтверждённом выходе; отменённая задача не может восстановить текст. */
    fun clearAll(ctx: Context) = synchronized(guard) {
        generation++
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        busy.value = emptySet()
        texts.value = emptyMap()
        download.value = null
        ctx.applicationContext.getSharedPreferences("transcripts", Context.MODE_PRIVATE).edit().clear().apply()
        loaded = true
    }

    private suspend fun run(app: Context, path: String): String = withContext(Dispatchers.IO) {
        if (!File(path).isFile) error(tr("файл голосового не найден"))
        val dir = ensureModel(app)
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val model = Model(dir.path)
        try {
            val rec = Recognizer(model, 16000f)
            try {
                val sb = StringBuilder()
                val samples = decode16k(path) { buf, size ->
                    if (rec.acceptWaveForm(buf, size)) sb.append(JSONObject(rec.result).optString("text")).append(' ')
                    if (sb.length > 150_000) error(tr("слишком много распознанного текста"))
                }
                if (samples == 0L) error(tr("в записи нет звука"))
                sb.append(JSONObject(rec.finalResult).optString("text"))
                val t = sb.toString().trim().replace(Regex("\\s+"), " ")
                if (t.isEmpty()) "(речь не распознана)" else t.replaceFirstChar { it.uppercase() }
            } finally { rec.close() }
        } finally { model.close() }
    }

    private suspend fun ensureModel(app: Context): File {
        val dir = File(app.filesDir, MODEL_DIR)
        if (File(dir, ".verified").isFile && File(dir, "am/final.mdl").isFile) return dir
        // Старые версии могли скачать модель без проверки. Проверяем все файлы по отпечаткам
        // официального архива, чтобы не скачивать исправную существующую модель повторно.
        if (verifyExisting(dir)) {
            File(dir, ".verified").writeText(MODEL_SHA256)
            return dir
        }
        if (app.filesDir.usableSpace < MAX_ARCHIVE + MAX_EXPANDED + 16L * 1024 * 1024) {
            error(tr("недостаточно свободного места для языковой модели"))
        }
        val tmp = File(app.filesDir, "$MODEL_DIR.tmp")
        val archive = File(app.filesDir, "$MODEL_DIR.download")
        tmp.deleteRecursively()
        archive.delete()
        check(tmp.mkdirs()) { tr("не удалось создать каталог модели") }
        download.value = 0
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        try {
            http.newCall(Request.Builder().url(MODEL_URL).build()).execute().use { r ->
                if (!r.isSuccessful) error(tr("модель не скачалась (HTTP ⟦1⟧)", r.code))
                if (!r.request.url.isHttps) error(tr("небезопасный адрес модели"))
                val body = r.body ?: error(tr("пустой ответ сервера"))
                val total = body.contentLength()
                if (total > MAX_ARCHIVE) error(tr("архив модели слишком большой"))
                var got = 0L
                archive.outputStream().use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            got += n
                            if (got > MAX_ARCHIVE) error(tr("архив модели слишком большой"))
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                            if (total > 0) download.value = (got * 100 / total).toInt().coerceIn(0, 99)
                        }
                    }
                }
                if (total >= 0 && total != got) error(tr("скачивание модели прервано"))
            }
            if (digest.digest().hex() != MODEL_SHA256) error(tr("контрольная сумма модели не совпадает"))
            var expanded = 0L
            var entries = 0
            ZipInputStream(archive.inputStream().buffered()).use { z ->
                val root = tmp.canonicalPath + File.separator
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val e = z.nextEntry ?: break
                    if (++entries > 256 || !e.name.startsWith(MODEL_ROOT)) error(tr("повреждённый архив модели"))
                    val rel = e.name.removePrefix(MODEL_ROOT)
                    if (rel.isNotEmpty()) {
                        val out = File(tmp, rel)
                        if (!out.canonicalPath.startsWith(root)) error(tr("повреждённый архив модели"))
                        if (e.isDirectory) out.mkdirs() else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { dst ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = z.read(buffer)
                                    if (n < 0) break
                                    expanded += n
                                    if (expanded > MAX_EXPANDED) error(tr("модель слишком большая"))
                                    dst.write(buffer, 0, n)
                                }
                            }
                        }
                    }
                    z.closeEntry()
                }
            }
            if (!verifyExisting(tmp)) error(tr("повреждённые файлы модели"))
            File(tmp, ".verified").writeText(MODEL_SHA256)
            if (dir.exists() && !dir.deleteRecursively()) error(tr("не удалось заменить старую модель"))
            if (!tmp.renameTo(dir)) error(tr("не удалось сохранить модель"))
            return dir
        } finally {
            tmp.deleteRecursively()
            archive.delete()
        }
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }

    private suspend fun verifyExisting(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val root = dir.canonicalPath + File.separator
        val buf = ByteArray(32 * 1024)
        for ((name, hash) in modelFiles) {
            currentCoroutineContext().ensureActive()
            val f = File(dir, name)
            if (!f.isFile || !f.canonicalPath.startsWith(root) || f.length() > MAX_EXPANDED) return false
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    d.update(buf, 0, n)
                }
            }
            if (d.digest().hex() != hash) return false
        }
        return true
    }

    /** Потоковый декодер: не хранит PCM целиком, ограничивает длительность и зависший кодек. */
    private suspend fun decode16k(path: String, consume: (ByteArray, Int) -> Unit): Long {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        val chunk = ByteArray(8192)
        var used = 0
        var samples = 0L
        var phase = 0L
        var sum = 0.0
        var count = 0
        fun feed(sample: Int, rate: Int) {
            sum += sample
            count++
            phase += 16000
            val value = (sum / count).toInt().coerceIn(-32768, 32767)
            var emitted = false
            while (phase >= rate) {
                phase -= rate
                if (++samples > MAX_AUDIO_SECONDS * 16000) error(tr("запись длиннее 10 минут"))
                chunk[used++] = value.toByte()
                chunk[used++] = (value shr 8).toByte()
                if (used == chunk.size) { consume(chunk, used); used = 0 }
                emitted = true
            }
            if (emitted) { sum = 0.0; count = 0 }
        }
        try {
            ex.setDataSource(path)
            val fmt = (0 until ex.trackCount).firstNotNullOfOrNull { i ->
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    ex.selectTrack(i); f
                } else null
            } ?: error(tr("в файле нет звуковой дорожки"))
            if (fmt.containsKey(MediaFormat.KEY_DURATION) && fmt.getLong(MediaFormat.KEY_DURATION) > MAX_AUDIO_SECONDS * 1_000_000) error(tr("запись длиннее 10 минут"))
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            fun checkFormat() {
                if (rate !in 8000..192000 || channels !in 1..8 || encoding != AudioFormat.ENCODING_PCM_16BIT) error(tr("неподдерживаемый формат аудио"))
            }
            checkFormat()
            val decoder = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(fmt, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var progress = SystemClock.elapsedRealtime()
            val start = progress
            while (!outDone) {
                currentCoroutineContext().ensureActive()
                val now = SystemClock.elapsedRealtime()
                if (now - progress > 15_000 || now - start > 10L * 60 * 1000) error(tr("декодирование аудио не отвечает"))
                if (!inDone) {
                    val i = decoder.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val b = decoder.getInputBuffer(i) ?: error(tr("нет буфера кодека"))
                        val n = ex.readSampleData(b, 0)
                        if (n < 0) { decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { decoder.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                        progress = SystemClock.elapsedRealtime()
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    try {
                        if (info.size > 0) {
                            val b = decoder.getOutputBuffer(o) ?: error(tr("нет буфера звука"))
                            b.position(info.offset); b.limit(info.offset + info.size)
                            b.order(ByteOrder.LITTLE_ENDIAN)
                            if (b.remaining() % (channels * 2) != 0) error(tr("неполный PCM кадр"))
                            while (b.remaining() >= channels * 2) {
                                var frame = 0
                                repeat(channels) { frame += b.short.toInt() }
                                feed(frame / channels, rate)
                            }
                        }
                    } finally { decoder.releaseOutputBuffer(o, false) }
                    outDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    progress = SystemClock.elapsedRealtime()
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = decoder.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    checkFormat()
                    phase = 0; sum = 0.0; count = 0
                    progress = SystemClock.elapsedRealtime()
                }
            }
            if (used > 0) consume(chunk, used)
            return samples
        } finally {
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            ex.release()
        }
    }

    private val modelFiles = mapOf(
        "graph/phones/word_boundary.int" to "23081404fe1cc7338c013a4beec133637147d60472c06ab64ff88ee3d028a7b5",
        "graph/Gr.fst" to "189b4f67c69eb34b9d8b47b12f184665e5445667ca5264579b61c6b9eb2cef1e",
        "graph/HCLr.fst" to "0b096f4676f306aa3e60d2244ef1e24c5c699b8794acf3c3946b59bcc9dca831",
        "graph/disambig_tid.int" to "c3af3dbc5eb301c4b282480d785c04b1642a8db83210a12332e9790e50146fd2",
        "am/final.mdl" to "36d67b53dc90d96ea48097f9e17e7c5937689ad76cb8bed25091317bbaf25919",
        "README" to "b662517cacda14945e159538d6dd8faff23bd706e024c4fb338b6013c9939b9e",
        "conf/model.conf" to "dd7178da0e99fdbe489816c1e9702c3daa28e02accacc2993e0becb7af33b80c",
        "conf/mfcc.conf" to "1e2228006d01d805ad1c267fee9f79709ca87ac51bd82b0e3f5c69ba543f0fc4",
        "ivector/final.dubm" to "7dffe22bd992d7274fba925632bded4756d82dfd9b962d3c703110251fdf35b8",
        "ivector/global_cmvn.stats" to "c600cbf4acfbfac99d587040d48dc31129cd635b112ff15bfa2e9d3b0cece1f8",
        "ivector/final.ie" to "94f2558d00fe199ac01409281352eb16707ec075baaf9cc0d7b53011583cfa0e",
        "ivector/final.mat" to "956577d396b636fe359b4321f10df5ed6a76bdfdec366b4a2b7d3242e524f04f",
        "ivector/splice.conf" to "9f0c5f7c82d18eaf25d8bce470efa9f7741f88411fe428774bc0a9bb69a24756",
        "ivector/online_cmvn.conf" to "a2f3571754b64297cb7efb2e7ca3df61995c5a45fcbb97188f90613552bb2dfe",
    )
}
