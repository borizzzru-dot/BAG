package app.bag.messenger.call

import app.bag.messenger.i18n.tr

import org.webrtc.RTCStatsReport

/**
 * Качество связи в звонке: то же, что на Windows в меню «Качество связи».
 * [level]: 0 — данных ещё нет, 1 — плохо, 2 — средне, 3 — хорошо.
 */
data class LinkQuality(
    val rttMs: Int? = null,
    /** Доля потерянных пакетов за последний интервал, %. */
    val lossPct: Float = 0f,
    val inKbps: Int = 0,
    val outKbps: Int = 0,
    /** Разрешение принимаемого видео («1280×720») или пусто. */
    val res: String = "",
    val fps: Int = 0,
    val jitterMs: Int? = null,
    val level: Int = 0,
)

/** Сырые счётчики из getStats: накопительные, поэтому скорость и потери считаются по разнице. */
data class LinkRaw(
    val rttMs: Int? = null,
    val bytesIn: Long = 0,
    val bytesOut: Long = 0,
    val lost: Long = 0,
    val received: Long = 0,
    val res: String = "",
    val fps: Int = 0,
    val jitterMs: Int? = null,
)

/** Оценка по задержке и потерям: пороги подобраны так, чтобы «плохо» совпадало с заметными искажениями речи и видео. */
fun linkLevel(rttMs: Int?, lossPct: Float, jitterMs: Int?): Int {
    if (rttMs == null && lossPct <= 0f && jitterMs == null) return 0
    val r = rttMs ?: 0
    val j = jitterMs ?: 0
    return when {
        r > 400 || lossPct > 8f || j > 80 -> 1
        r > 200 || lossPct > 3f || j > 40 -> 2
        else -> 3
    }
}

/** Считает скорость и потери по разнице двух снимков счётчиков. Не потокобезопасен: вызывать из одного потока (колбэк getStats). */
class LinkMeter {
    private var prev: LinkRaw? = null
    private var prevAt = 0L

    @Synchronized
    fun update(raw: LinkRaw, nowMs: Long): LinkQuality {
        val p = prev
        val dt = if (p == null) 0.0 else ((nowMs - prevAt) / 1000.0).coerceAtLeast(0.2)
        prev = raw; prevAt = nowMs
        val inK = if (p == null || raw.bytesIn < p.bytesIn) 0 else ((raw.bytesIn - p.bytesIn) * 8 / dt / 1000).toInt()
        val outK = if (p == null || raw.bytesOut < p.bytesOut) 0 else ((raw.bytesOut - p.bytesOut) * 8 / dt / 1000).toInt()
        var loss = 0f
        if (p != null && raw.lost >= p.lost && raw.received >= p.received) {
            val dl = raw.lost - p.lost; val dr = raw.received - p.received
            if (dl + dr > 0) loss = (dl * 1000 / (dl + dr)) / 10f
        }
        return LinkQuality(raw.rttMs, loss, inK, outK, raw.res, raw.fps, raw.jitterMs, linkLevel(raw.rttMs, loss, raw.jitterMs))
    }

    companion object {
        private fun num(v: Any?): Long = (v as? Number)?.toLong() ?: 0L

        /** Достаёт нужные поля из отчёта WebRTC (названия — по стандарту W3C getStats). */
        fun read(report: RTCStatsReport): LinkRaw {
            var rtt: Int? = null
            var bin = 0L; var bout = 0L; var lost = 0L; var recv = 0L
            var res = ""; var fps = 0; var jitter: Int? = null
            for (r in report.statsMap.values) {
                val m = r.members
                when (r.type) {
                    "candidate-pair" -> if (m["state"] == "succeeded" && m["nominated"] == true) {
                        (m["currentRoundTripTime"] as? Number)?.let { rtt = (it.toDouble() * 1000).toInt() }
                    }
                    "inbound-rtp" -> {
                        bin += num(m["bytesReceived"]); lost += num(m["packetsLost"]).coerceAtLeast(0); recv += num(m["packetsReceived"])
                        val kind = (m["kind"] ?: m["mediaType"]) as? String
                        if (kind == "video") {
                            val w = num(m["frameWidth"]); val h = num(m["frameHeight"])
                            if (w > 0 && h > 0) { res = "$w×$h"; fps = ((m["framesPerSecond"] as? Number)?.toDouble() ?: 0.0).toInt() }
                        }
                        if (kind == "audio") (m["jitter"] as? Number)?.let { jitter = (it.toDouble() * 1000).toInt() }
                    }
                    "outbound-rtp" -> bout += num(m["bytesSent"])
                }
            }
            return LinkRaw(rtt, bin, bout, lost, recv, res, fps, jitter)
        }
    }
}

/** Короткое объяснение, почему связь плохая, или null, если жаловаться не на что. [relay] — звонок идёт через TURN-сервер. */
fun qualityHint(q: LinkQuality, relay: Boolean): String? {
    if (q.level == 0 || q.level == 3) return null
    val why = mutableListOf<String>()
    if (q.lossPct > 3f) why += tr("теряется ⟦1⟧% пакетов: сеть нестабильна (слабый Wi-Fi или мобильный сигнал)", "%.1f".format(java.util.Locale.US, q.lossPct))
    val r = q.rttMs
    if (r != null && r > 200) why += tr("высокая задержка ⟦1⟧ мс", r) + if (relay) tr(": звонок идёт через сервер, а не напрямую") else ""
    val j = q.jitterMs
    if (j != null && j > 40) why += tr("звук приходит неравномерно (дрожание ⟦1⟧ мс)", j)
    return if (why.isEmpty()) null else why.joinToString("; ").replaceFirstChar { it.uppercase() }
}
