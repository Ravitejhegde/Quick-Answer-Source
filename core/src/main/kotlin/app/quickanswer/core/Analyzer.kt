package app.quickanswer.core

/** Studies the notes once, before the interview: facts, then a brief, then ready answers for the questions that are likely to come. */
class Analyzer(private val model: Model) {
    data class Progress(val step: String, val done: Int, val total: Int)

    fun study(pack: Pack, cancel: Cancel = Cancel(), report: (Progress) -> Unit = {}, saved: (Pack) -> Unit = {}): Pack {
        if (pack.notes.length < 40) throw UnreadableDocument("The notes are too short. Please add some details about the topic.")
        val groups = group(pack.chunks, 2600).take(MAX_GROUPS)
        val likelyGroups = groups.take(6)
        val standardBatches = STANDARD.chunked(BATCH)
        val choices = Tech.choices(pack.notes)
        val total = (if (groups.size > 1) groups.size + 1 else 0) + likelyGroups.size + standardBatches.size + (choices.size + BATCH - 1) / BATCH + likelyGroups.size
        var done = 0
        fun step(name: String) { if (cancel.cancelled) throw OllamaError("Stopped."); report(Progress(name, done++, total)) }

        val facts = if (groups.size == 1) "" else groups.mapIndexed { i, g ->
            step("Reading part ${i + 1} of ${groups.size}")
            model.chat(listOf(Message("system", Prompts.FACTS), Message("user", g)), 420, 0.1, cancel).lines().map { it.trim() }
                .filter { it.startsWith("-") && it.length > 8 && Grounding.problem(it, g) == null }.joinToString("\n")
        }.joinToString("\n")
        val brief = if (groups.size == 1) "" else { step("Making a short brief"); brief(pack, facts.ifBlank { pack.notes }, cancel) }
        var current = pack.copy(brief = brief, bank = emptyList())
        saved(current)

        val questions = LinkedHashSet<String>()
        likelyGroups.forEachIndexed { i, g ->
            step("Thinking like the interviewer, ${i + 1} of ${likelyGroups.size}")
            val ask = if (likelyGroups.size == 1) 12 else 6
            model.chat(listOf(Message("system", Prompts.LIKELY), Message("user", "Topic: ${pack.topic}\n\nNotes:\n$g\n\nWrite $ask questions.")), 32 * ask, 0.5, cancel)
                .lines().map { it.trim().replace(Regex("^(\\d+[.)]|[-*•])\\s*"), "").trim('"', '*', ' ') }
                .flatMap { Text.sentences(it) }.filter { it.length in 12..200 && it.endsWith("?") }.take(ask).forEach(questions::add)
        }
        val standard = (STANDARD + choices).associateBy { it.first() }
        val asked = STANDARD.map { Text.content(it.first()).toSet() }
        val fresh = questions.filter { Text.content(it).toSet() !in asked }
        val batches = (standardBatches + choices.chunked(BATCH)).map { b -> b.map { it.first() } } + fresh.chunked(maxOf(BATCH, (fresh.size + likelyGroups.size - 1) / likelyGroups.size.coerceAtLeast(1)))
        done = total - batches.size
        for ((i, batch) in batches.withIndex()) {
            step("Preparing answers, set ${i + 1} of ${batches.size}")
            val ready = answer(current, batch, cancel).map { (q, a) -> Prepared(q, standard[q]?.drop(1).orEmpty(), a) }
                // Small models answer the scaling question with any fact. Without a word about load it is better left to the live answer.
                .filter { p -> !p.question.startsWith("How will this scale") || LOAD.containsMatchIn(p.answer) }
            current = current.copy(bank = current.bank + ready)
            saved(current)
        }
        report(Progress("Ready", total, total))
        return current.copy(studied = true).also(saved)
    }

    private fun brief(pack: Pack, facts: String, cancel: Cancel): String {
        val reply = model.chat(listOf(Message("system", Prompts.BRIEF), Message("user", "Topic: ${pack.topic}\n\nFacts:\n${facts.take(9000)}")), 480, 0.1, cancel)
        val good = reply.lines().map { Text.clean(it) }.filter { it.contains(':') && it.substringAfter(':').isNotBlank() && Grounding.problem(it, pack.topic + " " + pack.notes) == null }
        return if (good.size >= 2) good.joinToString("\n").take(2600) else facts.take(2600)
    }

    private fun answer(pack: Pack, questions: List<String>, cancel: Cancel): List<Pair<String, String>> {
        val parts = questions.flatMap { pack.index.search(it, 2) }.map { it.second }.distinct().take(5).sortedBy { it.id }
        val user = "Notes:\n${pack.known}\n\n" + (if (pack.short) "" else "More from the notes:\n${parts.joinToString("\n") { it.text }.take(3000)}\n\n") + "Questions:\n" + questions.mapIndexed { i, q -> "Q${i + 1}: $q" }.joinToString("\n")
        val reply = model.chat(listOf(Message("system", Prompts.answers(pack)), Message("user", user)), 110 * questions.size + 60, 0.5, cancel)
        return read(reply, questions).mapNotNull { (q, a) ->
            val kept = Grounding.keep(Text.clean(a), "${pack.topic} ${pack.notes} $q")
            if (kept.length < 25 || kept.contains("SKIP")) null else q to Voice.speak(kept, questions.indexOf(q), pack.notes)
        }
    }

    companion object {
        const val BATCH = 4
        private val LOAD = Regex("\\b(scal\\w*|load|traffic|more (users|people|orders|requests|servers)|many (users|people)|cach\\w*|grow\\w*|servers?|instances?|honestly)\\b", RegexOption.IGNORE_CASE)
        const val MAX_GROUPS = 24

        /** About 60 pages are studied in full. The search during the interview always covers everything. */
        fun group(chunks: List<Chunk>, size: Int): List<String> {
            val out = ArrayList<StringBuilder>(); var last = ""
            for (c in chunks) {
                if (out.isEmpty() || out.last().length + c.text.length > size) { out.add(StringBuilder()); last = "" }
                if (c.heading.isNotEmpty() && c.heading != last) { out.last().append(c.heading).append(":\n"); last = c.heading }
                out.last().append(c.text).append("\n")
            }
            return out.map { it.toString().trim() }
        }

        fun read(reply: String, questions: List<String>): List<Pair<String, String>> {
            val marks = Regex("(?m)^\\W*A(\\d+)\\W*[:.)-]\\s*").findAll(reply).toList()
            return marks.mapIndexedNotNull { i, m ->
                val q = questions.getOrNull(m.groupValues[1].toInt() - 1) ?: return@mapIndexedNotNull null
                val end = marks.getOrNull(i + 1)?.range?.first ?: reply.length
                q to reply.substring(m.range.last + 1, end).split(Regex("(?m)^\\W*Q\\d+\\W*[:.)-]")).first().trim()
            }.distinctBy { it.first }
        }

        /** Asked in almost every interview about a project. The first wording is shown, the rest help to recognise the question. */
        val STANDARD: List<List<String>> = listOf(
            listOf("What does this project do?", "what is this project about", "explain your project", "tell me about your project", "can you give me an overview of the project", "describe this application", "walk me through your project", "what is the purpose of this app", "what this project mainly does", "brief about your project", "what have you built"),
            listOf("Which technologies did you use?", "what is the tech stack", "what tools and languages have you used", "which framework are you using", "what technology is used in this project", "which programming language did you use"),
            listOf("Which database do you use?", "what database did you use", "where do you store the data", "how is the data stored", "what is the database here"),
            listOf("Why did you choose this database?", "why this database", "why did you go with that database and not another one", "what is the reason for choosing the database"),
            listOf("What was your role in this project?", "what did you do in this project", "what are your responsibilities", "what is your contribution", "which part did you work on"),
            listOf("What was the biggest challenge you faced?", "what challenges did you face", "what difficulties did you have in this project", "what was the hardest part", "tell me about a problem you solved"),
            listOf("How did you solve that challenge?", "how did you overcome the challenge", "how did you fix that problem"),
            listOf("Explain the architecture of this project.", "how is the system designed", "what is the architecture", "how do the different parts connect", "explain the flow of the application", "how does it work internally", "how does this project work"),
            listOf("How does the API work?", "explain your rest api", "what apis did you build", "how does the frontend talk to the backend"),
            listOf("How do you handle security and login?", "how is the application secured", "how did you implement authentication", "how do users log in", "is it secure"),
            listOf("How will this scale if many users come?", "how do you handle scaling", "what if the traffic increases", "can it handle more users", "is this scalable"),
            listOf("How did you test this project?", "what testing did you do", "did you write test cases"),
            listOf("Where is it deployed?", "how did you deploy this project", "where is it hosted", "what is the deployment process"),
            listOf("What are the main features?", "what features does it have", "what are the modules in this project", "what are the key functionalities"),
            listOf("Why did you build this project?", "what problem does it solve", "what is the motivation behind this project", "what is the need of this project", "how did you get the idea"),
            listOf("Who uses this project?", "who are the users", "who is the target customer", "who is this app for"),
            listOf("What will you improve in this project?", "what are the future plans", "what are the future enhancements", "what is the future scope", "what improvements would you make", "what would you do differently", "what are the limitations"),
            listOf("How is this different from other solutions?", "what is unique in your project", "why not use an existing product", "what is new in this project"),
            listOf("What result did you get from this project?", "what was the impact", "what was the outcome", "did it improve anything"),
            listOf("What did you learn from this project?", "what are your learnings", "what did you take away from this project"),
        )
    }
}
