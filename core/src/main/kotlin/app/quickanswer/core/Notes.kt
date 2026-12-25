package app.quickanswer.core

import kotlin.math.ln

data class Chunk(val id: Int, val heading: String, val text: String)

/** Splits notes into parts that each cover one thing, keeping the heading with its text. */
object Chunker {
    private val HEADING = Regex("^(#{1,6}\\s+.+|\\d+(\\.\\d+)*[.)]?\\s+[A-Z][^.!?]{2,60}|[A-Z][A-Za-z0-9 &/,'()-]{2,60}:?)$")

    fun split(notes: String, target: Int = 600): List<Chunk> {
        val out = ArrayList<Chunk>()
        var heading = ""
        val buffer = StringBuilder()
        fun flush() { if (buffer.isNotBlank()) out.add(Chunk(out.size, heading, buffer.toString().trim())); buffer.setLength(0) }
        for (line in notes.lines()) {
            val l = line.trim()
            if (l.isEmpty()) { if (buffer.length > target / 2) flush(); continue }
            if (l.length <= 70 && HEADING.matches(l) && !l.endsWith(".") && !l.contains(", ")) { flush(); heading = l.trimStart('#', ' ').trimEnd(':'); continue }
            for (piece in if (l.length > target) Text.sentences(l).flatMap { it.chunked(target) } else listOf(l)) {
                if (buffer.isNotEmpty() && buffer.length + piece.length > target) flush()
                buffer.append(piece).append(if (l.length > target) " " else "\n")
            }
        }
        flush()
        return out
    }
}

/** BM25 search over the notes. Runs on the phone, in about a millisecond. */
class NotesIndex(val chunks: List<Chunk>) {
    private class Doc(val counts: Map<String, Double>, val length: Double)
    private val docs = chunks.map { c ->
        val counts = HashMap<String, Double>()
        for (w in Text.content(c.text)) counts.merge(w, 1.0, Double::plus)
        for (w in Text.content(c.heading)) counts.merge(w, 1.5, Double::plus)
        Doc(counts, counts.values.sum())
    }
    private val seenIn = HashMap<String, Int>().also { m -> docs.forEach { d -> d.counts.keys.forEach { m.merge(it, 1, Int::plus) } } }
    private val average = docs.map { it.length }.average().takeIf { !it.isNaN() && it > 0 } ?: 1.0

    fun idf(word: String): Double { val n = seenIn[word] ?: 0; return ln(1 + (docs.size - n + 0.5) / (n + 0.5)) }
    fun knows(word: String) = word in seenIn

    fun search(query: String, count: Int = 2, also: String = ""): List<Pair<Double, Chunk>> {
        val weights = HashMap<String, Double>()
        for (w in Text.content(also)) weights[w] = 0.35
        for (w in Text.content(query)) weights[w] = 1.0
        return docs.mapIndexed { i, d ->
            weights.entries.sumOf { (w, weight) ->
                val tf = d.counts[w] ?: return@sumOf 0.0
                weight * idf(w) * tf * 2.2 / (tf + 1.2 * (0.4 + 0.6 * d.length / average))
            } to chunks[i]
        }.filter { it.first > 0 }.sortedByDescending { it.first }.take(count)
    }

    /** The sentences of the notes that fit a question best. */
    fun sentences(query: String, count: Int = 2): List<String> {
        val asked = Text.content(query).toSet().filter { knows(it) && it !in VAGUE }
        if (asked.isEmpty()) return emptyList()
        val why = Regex("\\b(why|reason|not)\\b").containsMatchIn(query.lowercase())
        val scored = search(query, 4).flatMap { (s, c) -> c.text.lines().flatMap(Text::sentences).map { it.trimStart('-', '*', '•', ' ') }
            .filter { it.length in 25..260 && !it.endsWith(":") && !it.endsWith("?") }
            .map { line -> val has = Text.content(line).toSet(); (asked.filter { it in has }.sumOf(::idf) + 0.1 * s + if (why && REASON.containsMatchIn(line)) 1.5 else 0.0) to line to asked.count { it in has } } }
        return scored.filter { it.second > 0 }.sortedByDescending { it.first.first }.map { it.first.second }.distinct().take(count)
    }

    private companion object {
        val VAGUE = setOf("use", "project", "work", "build", "choose", "handle", "user", "part", "role", "happen", "different", "good", "better")
        val REASON = Regex("\\b(because|so that|due to|chosen|chose|reason|since|otherwise|must)\\b", RegexOption.IGNORE_CASE)
    }
}
