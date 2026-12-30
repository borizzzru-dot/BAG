package app.bag.messenger.net

import app.bag.messenger.i18n.tr

import org.json.JSONArray
import org.json.JSONObject

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val size: Long,
                      val versionCode: Long, val sha256: String)

internal object UpdateMetadata {
    const val REPO = "borizzzru-dot/BAG"
    const val APK_MAX = 300L * 1024 * 1024
    const val CERT = "1765dadccc82a1cc1801cb59c06fa6b50c7082922ce604233dcfaf7faf92f976"
    private val version = Regex("^v?([0-9]+)\\.([0-9]+)\\.([0-9]+)$")
    private val digest = Regex("^[a-fA-F0-9]{64}$")

    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String): List<Long>? {
            val groups = version.matchEntire(v)?.groupValues?.drop(1) ?: return null
            return groups.map { it.toLongOrNull() ?: return null }
        }
        val a = parts(remote) ?: return false
        val b = parts(local) ?: return false
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    data class Candidate(val tag: String, val notes: String, val apk: String, val size: Long,
                         val meta: String, val apiDigest: String?)

    /** Only explicit stable Android tags, exact canonical asset names and repository URLs. */
    fun candidates(arr: JSONArray, local: String): List<Candidate> {
        val candidates = mutableListOf<Candidate>()
        for (i in 0 until arr.length()) {
            val release = arr.optJSONObject(i) ?: continue
            val tag = release.optString("tag_name")
            if (!tag.startsWith("v") || !isNewer(tag, local) || release.optBoolean("draft") ||
                release.optBoolean("prerelease")) continue
            val assets = release.optJSONArray("assets") ?: continue
            val stem = "BAG-$tag"
            fun asset(name: String): JSONObject? = (0 until assets.length())
                .mapNotNull { assets.optJSONObject(it) }
                .singleOrNull { it.optString("name") == name && it.optString("state", "uploaded") == "uploaded" &&
                    it.optString("browser_download_url") == "https://github.com/$REPO/releases/download/$tag/$name" }
            val apk = asset("$stem.apk") ?: continue
            val meta = asset("$stem.json") ?: continue
            val size = apk.optLong("size")
            if (size !in 1..APK_MAX || meta.optLong("size") !in 1..32768) continue
            val apiDigest = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            if (apiDigest != null && !digest.matches(apiDigest)) continue
            candidates += Candidate(tag, release.optString("body").trim().take(600),
                apk.getString("browser_download_url"), size, meta.getString("browser_download_url"), apiDigest)
        }
        return candidates.sortedWith { a, b ->
            when { isNewer(a.tag, b.tag) -> -1; isNewer(b.tag, a.tag) -> 1; else -> 0 }
        }
    }

    fun parse(candidate: Candidate, metadata: JSONObject, localCode: Long): UpdateInfo {
        require(metadata.optInt("schema") == 1) { tr("Неподдерживаемый формат обновления") }
        val name = candidate.tag.removePrefix("v")
        val code = metadata.optLong("versionCode")
        val sha = metadata.optString("sha256").lowercase()
        require(metadata.optString("packageName") == "app.bag.messenger" &&
            metadata.optString("tag") == candidate.tag &&
            metadata.optString("versionName") == name &&
            metadata.optString("apk") == "BAG-${candidate.tag}.apk" &&
            metadata.optLong("size") == candidate.size &&
            metadata.optString("signerSha256").equals(CERT, ignoreCase = true) &&
            code in (localCode + 1)..Int.MAX_VALUE.toLong() && digest.matches(sha) &&
            (candidate.apiDigest == null || candidate.apiDigest.equals(sha, ignoreCase = true))) {
            tr("Метаданные обновления не прошли проверку")
        }
        return UpdateInfo(name, candidate.notes, candidate.apk, candidate.size, code, sha)
    }
}
