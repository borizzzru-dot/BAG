package app.bag.messenger

import app.bag.messenger.net.UpdateMetadata
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdateMetadataTest {
    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false, apk: Boolean = true,
                        metadata: Boolean = true, wrongUrl: Boolean = false): JSONObject {
        val assets = JSONArray()
        for ((suffix, size, include) in listOf(Triple("apk", 1000, apk), Triple("json", 200, metadata))) {
            if (!include) continue
            val name = "BAG-$tag.$suffix"
            val url = if (wrongUrl) "https://example.com/$name"
            else "https://github.com/${UpdateMetadata.REPO}/releases/download/$tag/$name"
            assets.put(JSONObject().put("name", name).put("size", size).put("browser_download_url", url)
                .put("digest", if (suffix == "apk") "sha256:" + "ab".repeat(32) else ""))
        }
        return JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", pre).put("assets", assets)
    }

    @Test fun stableAndroidExactAssets() {
        val releases = JSONArray().put(release("win-v2.0.0")).put(release("v9.0.0", draft = true))
            .put(release("v8.0.0", pre = true)).put(release("v7.0.0", apk = false))
            .put(release("v6.0.0", metadata = false)).put(release("v5.0.0", wrongUrl = true))
            .put(release("v0.9.4")).put(release("v0.10.0")).put(release("v0.9.1"))
        assertEquals(listOf("v0.10.0", "v0.9.4"), UpdateMetadata.candidates(releases, "0.9.3").map { it.tag })
    }

    @Test fun validateMetadataAndRejectWrongSignerAndDigest() {
        val candidate = UpdateMetadata.candidates(JSONArray().put(release("v0.9.4")), "0.9.3").single()
        val metadata = JSONObject().put("schema", 1).put("packageName", "app.bag.messenger")
            .put("tag", "v0.9.4").put("versionName", "0.9.4").put("versionCode", 23)
            .put("apk", "BAG-v0.9.4.apk").put("size", 1000).put("sha256", "ab".repeat(32))
            .put("signerSha256", UpdateMetadata.CERT)
        assertEquals(23L, UpdateMetadata.parse(candidate, metadata, 22).versionCode)
        assertTrue(runCatching { UpdateMetadata.parse(candidate, metadata, 23) }.isFailure)
        metadata.put("sha256", "cd".repeat(32))
        assertTrue(runCatching { UpdateMetadata.parse(candidate, metadata, 22) }.isFailure)
        metadata.put("sha256", "ab".repeat(32)).put("signerSha256", "0".repeat(64))
        assertTrue(runCatching { UpdateMetadata.parse(candidate, metadata, 22) }.isFailure)
    }

    @Test fun numericOrderOnly() {
        assertTrue(UpdateMetadata.isNewer("v0.10.0", "0.9.9"))
        assertFalse(UpdateMetadata.isNewer("v1.0.0-beta", "0.9.9"))
        assertFalse(UpdateMetadata.isNewer("v999999999999999999999.0.0", "0.9.9"))
    }
}
