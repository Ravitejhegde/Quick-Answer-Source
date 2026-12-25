package app.quickanswer.core

enum class Kind { QUESTION, FOLLOW_UP, CHALLENGE, UNFINISHED, OWN_VOICE, NOTHING }

data class Heard(val kind: Kind, val text: String) {
    val needsAnswer get() = kind == Kind.QUESTION || kind == Kind.FOLLOW_UP || kind == Kind.CHALLENGE
}

/**
 * Decides what a piece of speech is. One microphone hears both people, so it must tell the interviewer's question
 * from you reading the answer aloud, and find the question when they cut in while you are speaking.
 */
object Detector {
    private val STARTS = Regex("^(?:(?:so|and|but|okay|ok|yeah|yes|no|right|fine|good|great|nice|alright|well|now|then|actually|also|hmm|um|uh|basically|wait|sorry|next|hello|hi|see|cool|thanks|thank you|one second|hold on|one more thing|one more question)\\W+)*" +
        "(what|whats|why|how|hows|who|whose|where|when|which|is|are|was|were|do|does|did|can|could|would|will|should|shall|have|has|had|may|isnt|arent|dont|doesnt|didnt|wont|cant|wouldnt|couldnt)\\b")
    private val ASKS = Regex("\\b(tell (me|us)|explain|describe|walk (me|us) through|talk (me through|about)|give (me|us) (a|an|some|the|one)|elaborate|can you|could you|would you|have you|did you|do you|are you|i want to know|i would like to know|" +
        "what about|how about|what is|what are|what if|what was|what did|what do|why did|why do|why not|why is|how did|how do|how does|how is|how will|how would|how can|which one|share (your|some|an)|introduce yourself|compare|suppose|let us say|difference between)\\b")
    private val DOUBTS = Regex("\\b(i (dont|do not) (think|agree|see|believe|understand)|are you sure|that is (wrong|not)|thats (wrong|not)|thats not|not correct|incorrect|doesnt make sense|does not make sense|not a good|bad (idea|choice)|wont (work|scale)|will not (work|scale)|" +
        "isnt (it|that)|is not it|not convinced|but (that|this|it|you|then|why|if|what|how)|you (said|told|mentioned)|wrong|better (option|choice|way|to use)|overkill|outdated|too (slow|costly|complex|simple)|could have (used|done)|should have (used|done)|why not)\\b")
    private val FOLLOWS = Regex("^(?:(?:so|and|but|okay|ok|yeah|right|hmm)\\W+)*(why|how|how so|why so|why is that|how is that|how come|like what|such as|for example|any example|give an example|give me an example|can you give an example|(can|could) you elaborate( (on )?(that|it|this))?|" +
        "elaborate( (on )?(that|it|this))?|(please )?explain (that|it|this|more|in detail)|(can|could) you explain (that|it|this|more)( in detail| again)?|what do you mean( by that)?|in detail|tell me more|go on|really|what else|anything else|and then|then what|say that again|come again|(can|could) you repeat( that)?|are you sure( about that| about it)?)$")
    private val CHATTER = Regex("^(ok|okay|hmm+|yeah|yes|no|right|fine|good|great|nice|alright|sure|cool|i see|got it|understood|thank you|thanks|hello|hi|good (morning|afternoon|evening)|very good|makes sense|perfect|one second|one minute|carry on|continue|go ahead|sir|madam|\\W)+$")
    private val OPEN_END = setOf("about", "the", "a", "an", "your", "of", "in", "and", "or", "to", "for", "with", "which", "is", "are", "did", "does", "can", "could", "would", "like", "that", "if", "from", "on", "but", "because", "by", "you", "my", "this", "between")
    private val ENDS_WELL = setOf("this", "that", "you", "do", "in", "with", "for", "about", "from", "on", "to") // fine at the end of a full question

    fun read(utterance: String, answers: List<String> = emptyList()): Heard {
        val said = withoutOwnVoice(utterance.trim(), answers) ?: return Heard(Kind.OWN_VOICE, utterance)
        val plain = Text.raw(said).joinToString(" ")
        val words = plain.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty() || CHATTER.matches(plain) && !said.endsWith("?")) return Heard(Kind.NOTHING, said)
        val talked = answers.isNotEmpty()
        if (FOLLOWS.matches(plain)) return if (talked) Heard(if ("sure" in words || plain == "really") Kind.CHALLENGE else Kind.FOLLOW_UP, said) else Heard(Kind.NOTHING, said)
        val starts = STARTS.containsMatchIn(plain); val asks = ASKS.containsMatchIn(plain)
        if (words.last() in OPEN_END && !said.endsWith("?")) {
            val full = words.size >= 4 && (starts || talked && DOUBTS.containsMatchIn(plain)) && words.last() in ENDS_WELL && !Regex("\\b(tell|explain|know|talk|say|something|more) ((me|us|to|it|bit|little|more|something) )*about$|\\b(did|do|have|are|can|would|will|could) you$").containsMatchIn(plain)
            if (!full) return Heard(if (starts || asks || words.size <= 4) Kind.UNFINISHED else Kind.NOTHING, said)
        }
        if (talked && (DOUBTS.containsMatchIn(plain) && words.size >= 3 || words.first() == "but" && words.size >= 4)) return Heard(Kind.CHALLENGE, said)
        if (said.endsWith("?") || (starts && words.size >= 3) || (asks && words.size >= 3)) return Heard(Kind.QUESTION, said)
        // "You are storing passwords in plain text": a statement about your work also waits for a reply.
        if (talked && words.size >= 5 && words.any { it == "you" || it == "your" }) return Heard(Kind.CHALLENGE, said)
        return Heard(Kind.NOTHING, said)
    }

    fun chatter(text: String) = CHATTER.matches(Text.raw(text).joinToString(" "))

    /**
     * Removes the part that is you reading an answer. Null when all of it is you. Speech recognition makes mistakes, so words are
     * compared in runs of three, and a few misheard words in between do not matter.
     */
    fun withoutOwnVoice(utterance: String, answers: List<String>): String? {
        val shown = utterance.split(Regex("\\s+")).filter { Text.raw(it).isNotEmpty() }
        val words = shown.map { Text.raw(it).joinToString("") }
        if (words.size < 3 || answers.isEmpty()) return utterance
        val runs = HashSet<String>()
        for (a in answers) Text.raw(a).windowed(3).forEach { runs.add(it.joinToString(" ")) }
        val own = BooleanArray(words.size)
        for (i in 0..words.size - 3) if (words.subList(i, i + 3).joinToString(" ") in runs) for (j in i..i + 2) own[j] = true
        val count = own.count { it }
        if (count < 4 && !(count == words.size)) return utterance // three words in a row can match by chance
        val first = own.indexOfFirst { it }; val last = own.indexOfLast { it }
        val inside = (first..last).count { own[it] }.toDouble() / (last - first + 1)
        if (inside < 0.5) return utterance
        val after = shown.drop(last + 1).joinToString(" "); val before = shown.take(first).joinToString(" ")
        if (first >= 3 && STARTS.containsMatchIn(Text.raw(before).joinToString(" "))) return utterance // they are asking about your words
        val rest = if (after.split(" ").size >= before.split(" ").size) after else before
        val n = Text.raw(rest).size
        // What is left must stand on its own as something they said, not as a leftover of your sentence.
        return if (n >= 2 && (STARTS.containsMatchIn(Text.raw(rest).joinToString(" ")) || (n >= 4 && (ASKS.containsMatchIn(Text.raw(rest).joinToString(" ")) || DOUBTS.containsMatchIn(Text.raw(rest).joinToString(" ")))))) rest else null
    }
}
