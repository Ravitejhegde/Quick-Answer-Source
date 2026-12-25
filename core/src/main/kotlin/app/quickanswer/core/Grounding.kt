package app.quickanswer.core

/** Stops invented facts. A sentence may only use technology names and figures that are in the notes or in the question. */
object Grounding {
    private val FIGURE = Regex("\\d+(?:[.,]\\d+)*")
    private val NUMBER_WORDS = mapOf("hundred" to "100", "thousand" to "1000", "lakh" to "100000", "crore" to "10000000", "million" to "1000000")

    private fun figures(s: String) = FIGURE.findAll(s).map { it.value.replace(",", "") }.toSet() + Text.raw(s).mapNotNull { NUMBER_WORDS[it] }

    fun problem(sentence: String, allowed: String): String? {
        val tech = Tech.find(sentence) - Tech.find(allowed)
        val plain = allowed.lowercase()
        tech.firstOrNull { !Regex("(?<![a-z0-9])${Regex.escape(it)}(?![a-z0-9])").containsMatchIn(plain) }?.let { return it }
        return (figures(sentence) - figures(allowed)).firstOrNull { it.length > 1 || it == "0" }
    }

    /** The sentences that pass. */
    fun keep(answer: String, allowed: String): String = Text.sentences(answer).filter { problem(it, allowed) == null }.joinToString(" ")
}
