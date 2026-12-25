package app.quickanswer.core

import org.json.JSONArray
import org.json.JSONObject

/** One prepared question, its other wordings, and the ready answer. */
data class Prepared(val question: String, val also: List<String>, val answer: String)

/** Everything known about one topic after the notes were studied. */
data class Pack(
    val id: String, val topic: String, val notes: String, val brief: String = "", val bank: List<Prepared> = emptyList(),
    val sources: List<String> = emptyList(), val studied: Boolean = false, val created: Long = 0,
) {
    val chunks by lazy { Chunker.split(notes) }
    val index by lazy { NotesIndex(chunks) }
    /** Short notes fit in the prompt as they are. That is more exact than a summary, and nothing has to be added to each question. */
    val short get() = notes.length <= SHORT
    val known get() = if (short) notes else brief.ifBlank { notes.take(SHORT) }
    val vocabulary by lazy { Tech.vocabulary("$topic\n$notes") }

    fun toJson(): String = JSONObject().put("v", 1).put("id", id).put("topic", topic).put("notes", notes).put("brief", brief).put("studied", studied).put("created", created)
        .put("sources", JSONArray(sources))
        .put("bank", JSONArray(bank.map { JSONObject().put("q", it.question).put("also", JSONArray(it.also)).put("a", it.answer) })).toString()

    companion object {
        const val SHORT = 3800
        private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
        fun fromJson(s: String): Pack {
            val o = JSONObject(s); val b = o.optJSONArray("bank") ?: JSONArray()
            return Pack(o.getString("id"), o.getString("topic"), o.getString("notes"), o.optString("brief"),
                (0 until b.length()).map { b.getJSONObject(it) }.map { Prepared(it.getString("q"), strings(it.optJSONArray("also")), it.getString("a")) },
                strings(o.optJSONArray("sources")), o.optBoolean("studied"), o.optLong("created"))
        }
    }
}
