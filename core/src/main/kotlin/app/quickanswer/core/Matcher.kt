package app.quickanswer.core

/** Finds the prepared answer for a question, whatever words were used to ask it. */
class Matcher(bank: List<Prepared>) {
    private enum class Ask { WHY, HOW, WHO, WHERE, WHAT }
    private class Form(val item: Prepared, val words: Set<String>, val ask: Ask)

    private val forms = bank.flatMap { p -> (listOf(p.question) + p.also).map { Form(p, meaning(it), ask(it)) } }
    private val known = forms.flatMap { it.words }.toSet()

    data class Match(val item: Prepared, val score: Double)

    fun best(question: String): Match? {
        val words = meaning(question)
        if (words.isEmpty()) return null
        val ask = ask(question)
        return forms.map { f ->
            val shared = (words intersect f.words).sumOf(::weight)
            var s = 2 * shared / (words.sumOf(::weight) + f.words.sumOf(::weight)).coerceAtLeast(0.01)
            if ((ask == Ask.WHY) != (f.ask == Ask.WHY)) s *= 0.55 else if (ask != f.ask) s *= if (words == f.words && (words - WEAK).isNotEmpty()) 0.95 else 0.85
            Match(f.item, s)
        }.maxByOrNull { it.score }?.takeIf { it.score >= ENOUGH }
    }

    /** "Project" is in almost every question, so sharing it proves little. A word no prepared question has means they ask something else. */
    private fun weight(w: String) = when { w == "project" -> 0.3; w in WEAK -> 0.45; w !in known -> 1.3; else -> 1.0 }

    companion object {
        const val ENOUGH = 0.74
        private val WEAK = setOf("project", "use", "work", "build", "handle", "choose", "different", "main", "mainly", "purpose", "brief", "overview")
        /** "Why not Kafka" and "why Kafka" are opposite questions, so a word after "not" or "instead of" is marked. */
        private fun meaning(q: String): Set<String> = Text.content(q.lowercase().replace(Regex("\\b(?:not|instead of|rather than)\\s+(?:use |using |go with |choose |just )?([a-z][a-z0-9.+#]*)")) { m ->
            if (Tech.find(m.groupValues[1].replaceFirstChar(Char::uppercase)).isEmpty()) m.value else "not" + Text.canon(m.groupValues[1]).filter(Char::isLetterOrDigit)
        }).toSet()

        private fun ask(q: String): Ask {
            val r = Text.raw(q)
            val first = r.firstOrNull { it in setOf("why", "how", "who", "where", "what", "which", "reason", "motivation") }
            return when (first) { "why", "reason", "motivation" -> Ask.WHY; "how" -> Ask.HOW; "who" -> Ask.WHO; "where" -> Ask.WHERE; else -> if ("reason" in r) Ask.WHY else Ask.WHAT }
        }
    }
}
