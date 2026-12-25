package app.quickanswer.core

/** Small models forget the speaking style, so the parts that matter most are made sure here. */
object Voice {
    private val STARTED = Regex("^(y[ae]+a*h+|yes|yep|hmm+|see|so|okay|ok|actually|basically|correct|right|no|honestly|well|haan|good question|that is)\\b", RegexOption.IGNORE_CASE)
    private val STARTS = listOf("Yahh, so basically ", "Hmm, see, ", "So actually ", "Yes, so ", "Okay, so ", "See, ", "Yahh, so ")
    private val BOOKISH = listOf("utili[sz]e[sd]?" to "use", "utili[sz]ing" to "using", "leverag(e|es|ed)" to "use", "leveraging" to "using", "robust" to "strong", "seamless(ly)?" to "smooth", "comprehensive" to "full", "facilitates?" to "help", "in order to" to "to",
        "additionally|furthermore|moreover" to "also", "therefore|consequently|hence" to "so", "however" to "but", "ensures? that" to "makes sure", "numerous" to "many", "approximately" to "around", "subsequently" to "after that")
        .map { Regex("\\b(?:${it.first})\\b", RegexOption.IGNORE_CASE) to it.second }

    fun plain(s: String): String {
        var out = s
        for ((hard, easy) in BOOKISH) out = hard.replace(out) { if (it.value[0].isUpperCase()) easy.replaceFirstChar(Char::uppercase) else easy }
        return out
    }

    /** "The backend is" becomes "the backend is", ready to follow an opener. Names keep their capital. */
    fun lower(s: String, notes: String = ""): String {
        val first = Regex("^[A-Z][a-z]*(?=[ ,])|^I(?= )").find(s)?.value ?: return s
        if (first == "I" || Tech.find(first).isNotEmpty()) return s
        // A word that has a capital in the middle of a sentence of the notes is a name.
        val name = first !in COMMON && (notes.isEmpty() || Regex("[a-z,] ${Regex.escape(first)}\\b").containsMatchIn(notes) || Regex("^#+ .*\\b$first\\b", RegexOption.MULTILINE).containsMatchIn(notes))
        return if (name) s else s.replaceFirstChar { it.lowercase() }
    }

    fun speak(s: String, turn: Int, notes: String = ""): String = plain(s).let { if (STARTED.containsMatchIn(it)) it else STARTS[turn.mod(STARTS.size)] + lower(it, notes) }

    private val COMMON = "The This That These It We Our A An In On For There They Each All When If To My Two With User Users People After Before Because What One Every Most".split(" ").toSet()
}
