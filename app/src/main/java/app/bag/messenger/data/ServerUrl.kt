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

/** Both exact endpoints belong to the same deployment. No other port/path/host is an alias. */
internal const val BAG_PRIMARY_SERVER_URL = "wss://bag.al29bag.site"
internal const val BAG_LEGACY_SERVER_URL = "wss://bag.al29bag.site:8443"

private fun isManagedServerNormalized(url: String): Boolean =
    url == BAG_PRIMARY_SERVER_URL || url == BAG_LEGACY_SERVER_URL

/** Logical account identity: keep custom endpoints strictly separate. */
fun sameServer(a: String, b: String): Boolean {
    val left = normalizeServerUrl(a)
    val right = normalizeServerUrl(b)
    return left.isNotEmpty() && right.isNotEmpty() &&
        (left == right || (isManagedServerNormalized(left) && isManagedServerNormalized(right)))
}

/** Existing first-party accounts keep their stored address/binding, while the
 * transport prefers the new standard port. Never probe an alternate custom endpoint. */
internal fun signalEndpoints(serverUrl: String): List<String> {
    val normalized = normalizeServerUrl(serverUrl)
    return when {
        normalized.isEmpty() -> emptyList()
        isManagedServerNormalized(normalized) -> listOf(BAG_PRIMARY_SERVER_URL, BAG_LEGACY_SERVER_URL)
        else -> listOf(normalized)
    }
}

internal fun signalLoginTimeoutMs(serverUrl: String): Long =
    if (signalEndpoints(serverUrl).size == 2) 25_000L else 12_000L
