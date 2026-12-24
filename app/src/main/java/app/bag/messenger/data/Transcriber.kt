package app.bag.messenger.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/**
 * Расшифровка голосовых прямо на телефоне (Vosk, офлайн). Звук никуда не отправляется:
 * из интернета один раз скачивается только языковая модель, дальше всё работает без сети.
 */
object Transcriber {
    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
    private const val MODEL_DIR = "vosk-ru-0.22"
    const val MODEL_MB = 45

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val http by lazy { OkHttpClient() }

    /** Ключ — имя файла голосового; значение — готовый текст. */
    val texts = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Файлы, которые сейчас расшифровываются. */
    val busy = MutableStateFlow<Set<String>>(emptySet())
    /** Процент загрузки модели; null — не загружается. */
    val download = MutableStateFlow<Int?>(null)
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.applicationContext.getSharedPreferences("transcripts", Context.MODE_PRIVATE)
        texts.value = p.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    }

    fun key(path: String) = File(path).name

    fun modelReady(ctx: Context) = File(ctx.applicationContext.filesDir, "$MODEL_DIR/am/final.mdl").exists()

    fun request(ctx: Context, path: String) {
        val app = ctx.applicationContext
        val k = key(path)
        if (k in busy.value) return
        busy.value = busy.value + k
        scope.launch {
            try {
                val text = lock.withLock { run(app, path) }
                texts.value = texts.value + (k to text)
                app.getSharedPreferences("transcripts", Context.MODE_PRIVATE).edit().putString(k, text).apply()
            } catch (e: Throwable) {
                errors.tryEmit("Не удалось расшифровать: " + (e.message ?: e.javaClass.simpleName))
            } finally {
                busy.value = busy.value - k
                download.value = null
            }
        }
    }

    fun clear(ctx: Context, path: String) {
        val k = key(path)
        texts.value = texts.value - k
        ctx.applicationContext.getSharedPreferences("transcripts", Context.MODE_PRIVATE).edit().remove(k).apply()
    }

    private suspend fun run(app: Context, path: String): String = withContext(Dispatchers.IO) {
        val f = File(path)
        if (!f.exists()) error("файл голосового не найден")
        val dir = ensureModel(app)
        val pcm = decode16k(path)
        if (pcm.isEmpty()) error("в записи нет звука")
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val model = Model(dir.path)
        try {
            val rec = Recognizer(model, 16000f)
            try {
                val sb = StringBuilder()
                val chunk = 4000
                val buf = ByteArray(chunk * 2)
                var off = 0
                while (off < pcm.size) {
                    val n = minOf(chunk, pcm.size - off)
                    for (i in 0 until n) { val v = pcm[off + i].toInt(); buf[i * 2] = v.toByte(); buf[i * 2 + 1] = (v shr 8).toByte() }
                    if (rec.acceptWaveForm(buf, n * 2)) sb.append(JSONObject(rec.result).optString("text")).append(' ')
                    off += n
                }
                sb.append(JSONObject(rec.finalResult).optString("text"))
                val t = sb.toString().trim().replace(Regex("\\s+"), " ")
                if (t.isEmpty()) "(речь не распознана)" else t.replaceFirstChar { it.uppercase() }
            } finally { rec.close() }
        } finally { model.close() }
    }

    private fun ensureModel(app: Context): File {
        val dir = File(app.filesDir, MODEL_DIR)
        if (File(dir, "am/final.mdl").exists()) return dir
        val tmp = File(app.filesDir, "$MODEL_DIR.tmp").also { it.deleteRecursively(); it.mkdirs() }
        download.value = 0
        http.newCall(Request.Builder().url(MODEL_URL).build()).execute().use { r ->
            if (!r.isSuccessful) error("модель не скачалась (HTTP ${r.code})")
            val body = r.body ?: error("пустой ответ сервера")
            val total = body.contentLength()
            var got = 0L
            val counting = object : java.io.InputStream() {
                val src = body.byteStream()
                override fun read(): Int = src.read().also { if (it >= 0) got++ }
                override fun read(b: ByteArray, o: Int, l: Int): Int = src.read(b, o, l).also {
                    if (it > 0) { got += it; if (total > 0) download.value = (got * 100 / total).toInt().coerceIn(0, 99) }
                }
            }
            ZipInputStream(counting).use { z ->
                val root = tmp.canonicalPath + File.separator
                var e = z.nextEntry
                while (e != null) {
                    // верхнюю папку архива («vosk-model-small-ru-0.22/») отбрасываем
                    val rel = e.name.substringAfter('/', "")
                    if (rel.isNotEmpty()) {
                        val out = File(tmp, rel)
                        if (!out.canonicalPath.startsWith(root)) error("повреждённый архив модели")
                        if (e.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); out.outputStream().use { z.copyTo(it) } }
                    }
                    e = z.nextEntry
                }
            }
        }
        if (!File(tmp, "am/final.mdl").exists()) { tmp.deleteRecursively(); error("в архиве нет модели") }
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) error("не удалось сохранить модель")
        return dir
    }

    /** Любой аудиофайл телефона (m4a/AAC) → моно 16 кГц, 16 бит. */
    private fun decode16k(path: String): ShortArray {
        val ex = MediaExtractor()
        ex.setDataSource(path)
        var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { ex.selectTrack(i); fmt = f; break }
        }
        if (fmt == null) { ex.release(); error("в файле нет звуковой дорожки") }
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        val bytes = ByteArrayOutputStream()
        try {
            codec.configure(fmt, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            while (!outDone) {
                if (!inDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val b = codec.getInputBuffer(i)!!
                        val n = ex.readSampleData(b, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    val b = codec.getOutputBuffer(o)!!
                    val chunk = ByteArray(info.size)
                    b.position(info.offset); b.get(chunk, 0, info.size)
                    bytes.write(chunk)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    rate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
        }
        val sh = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val all = ShortArray(sh.remaining()).also { sh.get(it) }
        val frames = all.size / maxOf(1, ch)
        val mono = FloatArray(frames) { f ->
            var s = 0f
            for (c in 0 until ch) s += all[f * ch + c]
            s / ch
        }
        if (rate == 16000) return ShortArray(frames) { mono[it].toInt().coerceIn(-32768, 32767).toShort() }
        // передискретизация: при понижении усредняем окно (грубый НЧ-фильтр), иначе линейная интерполяция
        val outLen = (frames.toLong() * 16000 / rate).toInt()
        val step = rate / 16000.0
        return ShortArray(outLen) { i ->
            val a = i * step
            val v = if (step > 1.0) {
                val s = a.toInt(); val e = minOf(frames, maxOf(s + 1, (a + step).toInt()))
                var sum = 0f; for (k in s until e) sum += mono[k]; sum / (e - s)
            } else {
                val s = a.toInt(); val fr = (a - s).toFloat()
                mono[s] * (1 - fr) + mono[minOf(frames - 1, s + 1)] * fr
            }
            v.toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
