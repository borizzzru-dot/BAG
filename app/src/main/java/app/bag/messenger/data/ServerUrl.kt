package app.bag.messenger.data

import java.net.URI
import java.util.Locale

/** Only authenticated TLS transport is supported. The path remains case-sensitive. */
fun normalizeServerUrl(input: String): String {
    val raw = input.trim()
    if (raw.isEmpty() || raw.length > 2048) return ""
    val url = when {
        raw.startsWith("https://", true) -> "wss://" + raw.substring(8)
        raw.startsWith("wss://", true) -> "wss://" + raw.substring(6)
        raw.contains("://") -> return ""
        else -> "wss://$raw"
    }
    return runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return ""
        if (uri.userInfo != null || uri.fragment != null || uri.port !in -1..65535 || uri.port == 0) return ""
        val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        val path = uri.rawPath.orEmpty().let { if (it == "/") "" else it }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        "wss://$host$port$path$query"
    }.getOrDefault("")
}
