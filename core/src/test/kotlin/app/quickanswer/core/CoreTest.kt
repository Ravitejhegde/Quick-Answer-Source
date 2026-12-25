package app.quickanswer.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreTest {
    private val matcher = Matcher(Samples.BANK)
    private fun hit(q: String) = matcher.best(q)?.item?.question

    @Test fun `common questions find their prepared answer in many wordings`() {
        val cases = mapOf(
            "so what this project does" to "What does this project do?", "okay tell me about your project" to "What does this project do?", "can you explain about this application" to "What does this project do?",
            "which database are you using" to "Which database do you use?", "what is the database you used in this project" to "Which database do you use?", "why did you choose this database" to "Why did you choose this database?",
            "what technologies have you used in this project" to "Which technologies did you use?", "what is the tech stack of this app" to "Which technologies did you use?",
            "what was your role in this project" to "What was your role in this project?", "what are the challenges you faced" to "What was the biggest challenge you faced?",
            "how did you deploy the application" to "Where is it deployed?", "can you explain the architecture" to "Explain the architecture of this project.",
            "how are you handling authentication" to "How do you handle security and login?", "what are the future enhancements" to "What will you improve in this project?", "why did you build this project" to "Why did you build this project?",
        )
        val wrong = cases.filter { (q, a) -> hit(q) != a }.map { "${it.key} -> ${hit(it.key)}" }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `a different question never gets a prepared answer`() {
        for (q in listOf("why did you use postgres and not mongodb", "what happens if redis goes down", "how do you handle payment failure", "why not use microservices", "what is polymorphism", "how much time did the route planning take",
            "what is your salary expectation", "how do you handle errors in the database transaction")) assertNull("$q -> ${hit(q)}", hit(q))
    }

    @Test fun `tells questions from other talk`() {
        val said = listOf("Yahh, so basically FreshRoute connects small farmers with homes. For the backend we use Python with FastAPI and for database we use PostgreSQL.")
        fun kind(s: String, a: List<String> = said) = Detector.read(s, a).kind
        for (q in listOf("what does this project do", "okay so which database are you using", "can you tell me about yourself", "tell me about the architecture", "how do you handle errors", "so you are using redis or not?")) assertEquals(q, Kind.QUESTION, kind(q))
        for (q in listOf("why", "okay but why", "can you elaborate on that", "give me an example", "how so")) assertEquals(q, Kind.FOLLOW_UP, kind(q))
        for (q in listOf("but why not mongodb for this", "i dont think that will scale", "are you sure", "but redis can also lose data no", "that is wrong you cannot do that", "you are storing passwords in plain text")) assertEquals(q, Kind.CHALLENGE, kind(q))
        for (q in listOf("okay", "hmm okay good", "yes sir thank you", "nice", "good morning", "the weather is nice today")) assertEquals(q, Kind.NOTHING, kind(q))
        for (q in listOf("so tell me about", "what is the", "and how did you")) assertEquals(q, Kind.UNFINISHED, kind(q))
        assertEquals(Kind.NOTHING, kind("why", emptyList()))
    }

    @Test fun `ignores you reading the answer and hears a cut in`() {
        val a = listOf("Yahh, so basically FreshRoute connects small farmers with homes. For the backend we use Python with FastAPI and for database we use PostgreSQL. What we did is keep it simple.")
        assertEquals(Kind.OWN_VOICE, Detector.read("yah so basically freshroute connects small farmers with homes", a).kind)
        assertEquals(Kind.OWN_VOICE, Detector.read("for the backend we use python with fast api and for database we use postgresql", a).kind)
        assertEquals(Kind.OWN_VOICE, Detector.read("what we did is keep it simple", a).kind)
        val cut = Detector.read("for the backend we use python with wait why python and not java", a)
        assertEquals(Kind.CHALLENGE, Detector.read("for the backend we use python with fastapi and for but why not java", a).kind)
        assertEquals("wait why python and not java", cut.text); assertTrue(cut.needsAnswer)
        assertEquals("a question that repeats three of your words", Kind.QUESTION, Detector.read("what do you mean by small farmers with homes in the city", a).kind)
    }

    @Test fun `repairs technology words`() {
        val v = Samples.PACK.vocabulary
        assertEquals("why did you use postgres", Tech.repair("why did you use post grass", v))
        assertEquals("how does the rest api work", Tech.repair("how does the rest a p i work", v))
        assertEquals("what is freshroute", Tech.repair("what is fresh route", v))
        assertEquals("what is the design", Tech.repair("what is the design", v))
        assertEquals("i will post great things", Tech.repair("i will post great things", v))
    }

    @Test fun `invented tools and figures are removed`() {
        assertNull(Grounding.problem("We use Postgres and Redis, and wastage is 7% now.", Samples.NOTES))
        assertEquals("mongodb", Grounding.problem("We use MongoDB for storage.", Samples.NOTES))
        assertEquals("99", Grounding.problem("It is 99% accurate.", Samples.NOTES))
        assertEquals("We use Redis.", Grounding.keep("We use Redis. We also use Kafka. It has 5000 users.", Samples.NOTES))
        assertNull(Grounding.problem("See, MongoDB is also good.", Samples.NOTES + " why not mongodb"))
        assertNull("ordinary words are not tools", Grounding.problem("We had to react fast and go step by step.", Samples.NOTES))
    }

    @Test fun `search finds the right part`() {
        val i = Samples.PACK.index
        assertTrue(i.search("what if two people order the last item").first().second.text.contains("last item"))
        assertTrue(i.sentences("how long is the token valid").first().contains("JWT"))
        assertTrue(i.sentences("quantum physics").isEmpty())
    }

    @Test fun `reads word, slides, html and text`() {
        fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { z.putNextEntry(ZipEntry(it.first)); z.write(it.second.toByteArray()); z.closeEntry() } } }.toByteArray()
        assertEquals("Hello & welcome\nSecond", Documents.read("a.docx", zip("word/document.xml" to "<w:p><w:r><w:t>Hello &amp; </w:t></w:r><w:r><w:t>welcome</w:t></w:r></w:p><w:p><w:t>Second</w:t></w:p>")))
        val slides = Documents.read("a.pptx", zip("ppt/slides/slide10.xml" to "<a:p><a:t>Ten</a:t></a:p>", "ppt/slides/slide2.xml" to "<a:p><a:t>Two</a:t></a:p>"))
        assertTrue(slides.indexOf("Two") < slides.indexOf("Ten"))
        assertEquals("Hi there\nYou", Documents.read("a.html", "<head><title>x</title></head><p>Hi there</p><script>bad()</script><div>You</div>".toByteArray()))
        assertThrows(UnreadableDocument::class.java) { Documents.read("a.bin", ByteArray(500)) }
        assertThrows(UnreadableDocument::class.java) { Documents.read("a.txt", "  ".toByteArray()) }
    }

    @Test fun `pack survives saving`() { assertEquals(Samples.PACK, Pack.fromJson(Samples.PACK.toJson())) }

    @Test fun `address forms`() {
        assertEquals("http://192.168.1.5:11434", Ollama.normalise("192.168.1.5")); assertEquals("http://192.168.1.5:11434", Ollama.normalise(" http://192.168.1.5:11434/api/ "))
        assertEquals("https://ai.example.com", Ollama.normalise("https://ai.example.com/")); assertEquals("", Ollama.normalise(" "))
    }

    @Test fun `study builds a bank and drops invented facts`() {
        val fake = object : Model {
            override fun chat(messages: List<Message>, maxTokens: Int, temperature: Double, cancel: Cancel, onPiece: (String) -> Unit): String = when (messages[0].content) {
                Prompts.BRIEF -> "What it is: FreshRoute delivers milk.\nDatabase: PostgreSQL\nTechnology: Python, Kafka"
                Prompts.LIKELY -> "1. How does the OTP login work?\n- Why is the cache kept for 5 minutes?\nWhat does this project do?\nnot a question"
                else -> Regex("Q(\\d+): (.*)").findAll(messages[1].content).joinToString("\n") { "Q${it.groupValues[1]}: ${it.groupValues[2]}\n**A${it.groupValues[1]}:** " + if ("test" in it.groupValues[2]) "SKIP" else "Yahh, so basically for this we use PostgreSQL for the orders. We use Kafka also." }
            }
        }
        val p = Analyzer(fake).study(Samples.PACK.copy(bank = emptyList(), brief = "", studied = false))
        assertTrue(p.studied)
        assertTrue(p.bank.none { it.question.startsWith("How will this scale") })
        for (q in listOf("What are the main features?", "What was the biggest challenge you faced?", "Explain the architecture of this project.")) assertTrue(q, p.bank.any { it.question == q })
        val long = Analyzer(fake).study(Samples.PACK.copy(notes = Samples.NOTES.repeat(3), bank = emptyList(), brief = ""))
        assertTrue("PostgreSQL" in long.brief); assertFalse("an invented tool in the brief", "Kafka" in long.brief)
        assertTrue(p.bank.none { "Kafka" in it.answer }); assertTrue(p.bank.none { it.question.contains("test") })
        assertEquals(1, p.bank.count { it.question == "What does this project do?" }); assertTrue(p.bank.any { "OTP" in it.question })
    }

    @Test fun `keeps the speaking style`() {
        assertEquals("Hmm, we use Redis.", Voice.speak("Hmm, we utilize Redis.", 3))
        assertEquals("Yahh, so basically the backend is in Python.", Voice.speak("The backend is in Python.", 0))
        assertEquals("Yahh, so basically wastage came down.", Voice.speak("Wastage came down.", 0, Samples.NOTES))
        assertEquals("Hmm, see, FreshRoute is live.", Voice.speak("FreshRoute is live.", 1, Samples.NOTES))
        assertEquals("Yeahh, so it works.", Voice.speak("Yeahh, so it works.", 1))
        assertEquals("postgres", Tech.used("but why not mongodb for this", Samples.NOTES))
        assertEquals("Hmm, see, PostgreSQL was better.", Voice.speak("PostgreSQL was better.", 1))
    }

    @Test fun `why not another tool has a prepared answer`() {
        val choices = Tech.choices(Samples.NOTES)
        assertTrue(choices.any { it.first() == "Why did you use PostgreSQL?" || it.first() == "Why did you use Postgres?" })
        val m = Matcher(Samples.BANK + choices.map { Prepared(it.first(), it.drop(1), "x") })
        for ((q, tool) in listOf("why did you use postgres and not mongodb" to "Postgres", "why fastapi and not django" to "FastAPI", "why did you choose redis" to "Redis", "why not flask" to "FastAPI")) assertTrue("$q -> ${m.best(q)?.item?.question}", m.best(q)?.item?.question.orEmpty().contains(tool, true))
        assertNull(m.best("why did you use kafka"))
    }

    @Test fun `why questions find the reason in the notes`() {
        assertTrue(Samples.PACK.index.sentences("why did you use postgres and not mongodb").first().contains("because"))
    }
}
