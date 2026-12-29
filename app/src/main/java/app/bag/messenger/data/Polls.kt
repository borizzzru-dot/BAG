package app.bag.messenger.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.security.MessageDigest

/** Encrypted poll metadata. Legacy `opts` and integer `votes` stay readable by older clients. */
internal object Polls {
    const val MAX_OPTIONS = 12
    const val MAX_PHOTO_BASE64 = 80_000
    private const val MAX_PROPOSALS = 64
    private val proposalId = Regex("n_[a-f0-9-]{36}")
    data class DraftOption(val label: String, val photo: String? = null)
    data class Config(
        val names: Boolean = false, val multiple: Boolean = false,
        val adding: Boolean = false, val changing: Boolean = true,
        val shuffle: Boolean = false, val correct: Int? = null, val deadline: Long? = null,
    )
    data class Option(val id: String, val label: String, val photo: String? = null)
    data class Ballot(val ids: Set<String>, val at: Long, val revision: String)

    fun photo(value: String?): String? = value?.takeIf {
        it.length in 4..MAX_PHOTO_BASE64 && it.length % 4 == 0 &&
            it.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '+' || c == '/' || c == '=' }
    }

    private fun norm(s: String) = s.trim().lowercase(Locale.ROOT)
    private fun arrayStrings(a: JSONArray?, maximum: Int): List<String> =
        if (a == null) emptyList() else (0 until minOf(a.length(), maximum)).mapNotNull { a.opt(it) as? String }

    fun create(question: String, description: String, options: List<DraftOption>, cfg: Config,
               questionPhoto: String? = null, now: Long = System.currentTimeMillis()): JSONObject? {
        val labels = options.map { it.label.trim() }
        if (question.isBlank() || question.trim().length > 120 || description.length > 500 ||
            options.size !in 2..MAX_OPTIONS || labels.any { it.isBlank() || it.length > 60 } ||
            labels.map(::norm).toSet().size != labels.size ||
            cfg.correct != null && cfg.correct !in options.indices ||
            cfg.deadline != null && cfg.deadline <= now) return null
        val settings = JSONObject().put("names", cfg.names).put("multiple", cfg.multiple)
            .put("adding", cfg.adding).put("changing", cfg.changing).put("shuffle", cfg.shuffle)
        cfg.correct?.let { settings.put("correct", "o_$it") }
        cfg.deadline?.let { settings.put("deadline", it) }
        val images = JSONObject()
        options.forEachIndexed { i, o -> photo(o.photo)?.let { images.put("o_$i", it) } }
        return JSONObject().put("q", question.trim()).put("desc", description.trim())
            .put("opts", JSONArray(labels)).put("votes", JSONObject()).put("poll2", settings)
            .put("ballots", JSONObject()).put("proposals", JSONObject()).put("photos", images)
            .apply { photo(questionPhoto)?.let { put("questionPhoto", it) } }
    }

    fun cfg(o: JSONObject): Config {
        val s = o.optJSONObject("poll2") ?: return Config()
        return Config(s.optBoolean("names"), s.optBoolean("multiple"), s.optBoolean("adding"),
            s.optBoolean("changing", true), s.optBoolean("shuffle"),
            s.optString("correct").removePrefix("o_").toIntOrNull()?.takeIf { it in initial(o).indices },
            s.optLong("deadline", 0L).takeIf { it > 0 })
    }
    fun isExtended(o: JSONObject): Boolean = o.has("poll2") && cfg(o) != Config()
    fun closed(o: JSONObject, now: Long) = cfg(o).deadline?.let { now >= it } ?: false
    private fun initial(o: JSONObject): List<Option> =
        arrayStrings(o.optJSONArray("opts"), MAX_OPTIONS).mapIndexed { i, s ->
            Option("o_$i", s.take(60), photo(o.optJSONObject("photos")?.optString("o_$i")))
        }
    fun options(o: JSONObject): List<Option> {
        val base = initial(o)
        val proposals = o.optJSONObject("proposals") ?: return base
        val seen = base.map { norm(it.label) }.toMutableSet()
        return base + proposals.keys().asSequence().filter { proposalId.matches(it) }.sorted()
            .take(MAX_PROPOSALS).mapNotNull { id ->
                val value = proposals.optJSONObject(id) ?: return@mapNotNull null
                val label = value.optString("label").trim()
                if (label.length !in 1..60 || !seen.add(norm(label))) null else Option(id, label)
            }.take((MAX_OPTIONS-base.size).coerceAtLeast(0)).toList()
    }
    fun displayOptions(o: JSONObject, messageId: String, voter: String): List<Option> =
        options(o).let { list -> if (!cfg(o).shuffle) list else list.sortedBy {
            MessageDigest.getInstance("SHA-256").digest((messageId+"|"+voter+"|"+it.id).toByteArray())
                .joinToString("") { b -> "%02x".format(b.toInt() and 255) }
        } }

    private fun rawBallot(o: JSONObject, who: String): Ballot? {
        val b = o.optJSONObject("ballots")?.optJSONObject(who)
        if (b != null) return Ballot(arrayStrings(b.optJSONArray("ids"), MAX_OPTIONS).toSet(),
            b.optLong("at"), b.optString("revision"))
        val opt = o.optJSONObject("votes")?.optInt(who,-1) ?: -1
        return if (opt in initial(o).indices) Ballot(setOf("o_$opt"), 0, "legacy") else null
    }
    fun ballot(o: JSONObject, who: String): Set<String> =
        rawBallot(o, who)?.ids.orEmpty().intersect(options(o).map { it.id }.toSet())
    fun results(o: JSONObject): Map<String, Set<String>> {
        val keys = ((o.optJSONObject("ballots")?.keys()?.asSequence()?.toList().orEmpty()) +
            (o.optJSONObject("votes")?.keys()?.asSequence()?.toList().orEmpty())).distinct()
        return keys.associateWith { ballot(o, it) }.filterValues { it.isNotEmpty() }
    }

    /** An operation records chosen IDs, not toggle deltas; duplicate deliveries are idempotent.
     * Older ballots are interpreted using stable original-option IDs. For a locked poll the
     * earliest valid choice wins even when durable packets arrive out of order.
     */
    fun applyBallot(o: JSONObject, who: String, ids: Set<String>, at: Long, revision: String): Boolean {
        val c = cfg(o)
        if (at <= 0 || revision.length !in 1..128 || who.isBlank() || who.length > 128 ||
            c.deadline?.let { at >= it } == true || ids.size > (if(c.multiple) MAX_OPTIONS else 1) ||
            (!c.changing && ids.isEmpty())) return false
        val initialIds = initial(o).map { it.id }.toSet()
        // A ballot can arrive before a concurrent option proposal; retain bounded IDs until
        // that proposal is received. Unknown IDs are never shown/countable in the meantime.
        if (ids.any { it !in initialIds && !(c.adding && proposalId.matches(it)) }) return false
        val old = rawBallot(o,who)
        if (old != null) {
            val order = compareValuesBy(Ballot(ids,at,revision),old,{it.at},{it.revision})
            if (if(c.changing) order <= 0 else order >= 0) return false
        } else if (ids.isEmpty()) return false
        val ballots = o.optJSONObject("ballots") ?: JSONObject().also { o.put("ballots",it) }
        if (!ballots.has(who) && ballots.length() >= 1024) return false
        ballots.put(who,JSONObject().put("ids",JSONArray(ids.sorted())).put("at",at).put("revision",revision))
        // Legacy clients only render the first chosen original option.
        val votes = o.optJSONObject("votes") ?: JSONObject().also { o.put("votes",it) }
        val original = ids.filter { it in initialIds }.minOrNull()?.removePrefix("o_")?.toIntOrNull()
        if(original == null) votes.remove(who) else votes.put(who,original)
        return true
    }
    fun applyLegacy(o: JSONObject, who: String, opt: Int, at: Long, revision: String): Boolean {
        if (opt !in initial(o).indices) return false
        if (!o.has("poll2") || !isExtended(o)) {
            val votes = o.optJSONObject("votes") ?: JSONObject().also { o.put("votes",it) }
            votes.put(who,opt); return true
        }
        return applyBallot(o,who,setOf("o_$opt"),at,revision)
    }
    fun applyBallotBody(o: JSONObject, who: String, b: JSONObject): Boolean {
        val arr = b.optJSONArray("ids") ?: return false
        if (arr.length() > MAX_OPTIONS) return false
        val ids = arrayStrings(arr,MAX_OPTIONS)
        if (ids.size != arr.length() || ids.toSet().size != ids.size) return false
        return applyBallot(o,who,ids.toSet(),b.optLong("at"),b.optString("rev"))
    }

    fun applyProposal(o: JSONObject, who: String, id: String, label: String, at: Long): Boolean {
        val c = cfg(o)
        val value = label.trim()
        if (!c.adding || at <= 0 || c.deadline?.let { at >= it } == true ||
            !proposalId.matches(id) || value.length !in 1..60 || who.isBlank() || who.length > 128 ||
            initial(o).size >= MAX_OPTIONS || initial(o).any { norm(it.label)==norm(value) }) return false
        val proposals = o.optJSONObject("proposals") ?: JSONObject().also { o.put("proposals",it) }
        if (proposals.has(id)) return false
        // Deterministic bounded set under concurrent suggestions (lexical UUID order).
        if (proposals.length() >= MAX_PROPOSALS) {
            val last = proposals.keys().asSequence().maxOrNull() ?: return false
            if (id >= last) return false
            proposals.remove(last)
        }
        proposals.put(id,JSONObject().put("label",value).put("by",who))
        return true
    }
    fun reset(o: JSONObject) {
        o.put("votes",JSONObject()).remove("ballots")
    }
}
