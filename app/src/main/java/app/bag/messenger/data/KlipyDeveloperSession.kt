package app.bag.messenger.data

import org.json.JSONObject

/** In-memory only; never include credentials in diagnostic strings. */
class KlipyDeveloperSession(val key: String, val accounts: List<String>, val session: String) {
    override fun toString() = "KlipyDeveloperSession(redacted)"
    companion object {
        internal fun parse(value: JSONObject?): KlipyDeveloperSession? {
            if (value == null || value.has("reason")) return null
            val key = value.optString("key")
            val token = value.optString("session")
            val list = value.optJSONArray("accounts") ?: return null
            if (!key.matches(Regex("[A-Za-z0-9_-]{8,200}")) || !token.matches(Regex("[a-f0-9]{64}")) ||
                list.length() !in 1..10) return null
            val accounts = (0 until list.length()).map { list.optString(it) }
            if (accounts.distinct().size != accounts.size || accounts.any { !it.matches(Regex("[a-z0-9_]{4,20}")) }) return null
            return KlipyDeveloperSession(key, accounts, token)
        }
    }
}
