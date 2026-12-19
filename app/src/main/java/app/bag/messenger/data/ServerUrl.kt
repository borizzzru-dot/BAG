package app.bag.messenger.data

/**
 * Приводит введённый пользователем адрес к виду ws:// или wss://.
 *  "bag.onrender.com"        -> "wss://bag.onrender.com"
 *  "https://bag.onrender.com/" -> "wss://bag.onrender.com"
 *  "http://192.168.1.5:8080" -> "ws://192.168.1.5:8080"
 */
fun normalizeServerUrl(input: String): String {
    var u = input.trim().trimEnd('/')
    if (u.isEmpty()) return ""
    u = when {
        u.startsWith("wss://", true) || u.startsWith("ws://", true) -> u
        u.startsWith("https://", true) -> "wss://" + u.substring(8)
        u.startsWith("http://", true) -> "ws://" + u.substring(7)
        else -> "wss://$u"
    }
    return u
}
