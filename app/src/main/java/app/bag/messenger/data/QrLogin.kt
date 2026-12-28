package app.bag.messenger.data

import app.bag.messenger.crypto.Crypto

/** Что закодировано в QR-коде входа, который показывает новое устройство (например, BAG для Windows). */
data class QrLoginTarget(val code: String, val serverUrl: String)

/** Разбирает текст QR вида bag://login?c=<20 знаков>&s=<адрес сервера>. null — это не QR входа BAG. */
fun parseQrLogin(raw: String?): QrLoginTarget? {
    val s = raw?.trim().orEmpty()
    if (!s.startsWith("bag://login?", ignoreCase = true)) return null
    val q = s.substringAfter('?').split('&').mapNotNull { p ->
        val i = p.indexOf('=')
        if (i <= 0) return null else p.substring(0, i) to (runCatching { java.net.URLDecoder.decode(p.substring(i + 1), "UTF-8") }.getOrNull() ?: return null)
    }.let { pairs -> if (pairs.map { it.first }.toSet().size != pairs.size || pairs.size != 2) return null else pairs.toMap() }
    val code = Crypto.normalizeCode(q["c"].orEmpty())
    val server = normalizeServerUrl(q["s"].orEmpty())
    return if (code.length == 20 && server.isNotEmpty()) QrLoginTarget(code, server) else null
}

/** Тот же ли это сервер (регистр, «https://» и косая черта в конце не важны). */
fun sameServer(a: String, b: String) = normalizeServerUrl(a).let { it.isNotEmpty() && it == normalizeServerUrl(b) }

/** Что ответил сервер на просмотр QR: какое устройство просит вход. */
data class QrPeek(val found: Boolean, val device: String, val ip: String)

/** Понятный текст для кода ошибки входа по QR. */
fun qrLoginError(code: String?): String = when (code) {
    "expired" -> "QR-код устарел. Покажите на новом устройстве свежий и отсканируйте ещё раз."
    "too-many" -> "К аккаунту уже подключено максимум устройств (5). Отключите ненужное в списке устройств."
    "timeout", null -> "Нет ответа от сервера. Проверьте соединение и попробуйте ещё раз."
    else -> "Не удалось подтвердить вход ($code)."
}
