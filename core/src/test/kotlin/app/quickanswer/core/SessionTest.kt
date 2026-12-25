package app.quickanswer.core

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SessionTest {
    private class Slow(val before: Long, val text: String, val gap: Long = 5) : Model {
        val asked = CopyOnWriteArrayList<String>(); val stopped = CopyOnWriteArrayList<String>()
        override fun chat(messages: List<Message>, maxTokens: Int, temperature: Double, cancel: Cancel, onPiece: (String) -> Unit): String {
            asked.add(messages.last().content)
            fun rest(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { if (cancel.cancelled) { stopped.add(messages.last().content); throw OllamaError("Stopped.") }; Thread.sleep(2) } }
            rest(before); text.split(Regex("(?<= )")).forEach { rest(gap); onPiece(it) }
            return text
        }
    }
    private class Log : Session.Listener {
        val shown = CopyOnWriteArrayList<Triple<Int, String, Source>>(); val times = CopyOnWriteArrayList<Long>(); val questions = CopyOnWriteArrayList<String>(); val done = CopyOnWriteArrayList<String>(); val problems = CopyOnWriteArrayList<String>()
        override fun hearing(text: String) {}
        override fun question(id: Int, text: String, kind: Kind) { questions.add("$kind $text") }
        override fun answer(id: Int, text: String, source: Source, millis: Long) { shown.add(Triple(id, text, source)); times.add(millis) }
        override fun done(id: Int, text: String, millis: Long) { done.add(text) }
        override fun problem(message: String) { problems.add(message) }
    }
    private fun until(ms: Long = 4000, what: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!what()) { assertTrue("too late", System.currentTimeMillis() < end); Thread.sleep(5) } }

    @Test fun `prepared answer comes at once without the model`() {
        val m = Slow(5000, "x"); val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("so what does this project do"); until { l.done.size == 1 }
        assertEquals(Source.PREPARED, l.shown[0].third); assertTrue("${l.times[0]} ms", l.times[0] < 100); assertTrue(m.asked.isEmpty()); s.close()
    }

    @Test fun `slow model gets a true line from the notes within a second and then adds to it`() {
        val m = Slow(1200, "Yahh, if payment fails then stock is restored only. That is why we kept one transaction. "); val l = Log(); val s = Session(Samples.PACK, m, l, patience = 300)
        s.final("what happens to the stock when a payment fails"); until { l.done.size == 1 }
        assertEquals(Source.NOTES, l.shown[0].third); assertTrue(l.times[0] in 250..900); assertTrue(l.shown[0].second, "payment fails" in l.shown[0].second)
        assertTrue(l.done[0].startsWith(l.shown[0].second)); assertTrue(l.done[0].contains("one transaction")); assertEquals("said once", 1, Regex("restored").findAll(l.done[0]).count()); s.close()
    }

    @Test fun `cutting in stops the old answer and knows what was said`() {
        val m = Slow(20, "So actually we keep the product list in Redis cache and it is there for some time only. ", 40); val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("how do you make the product list load quickly in the phone"); until { l.shown.size > 4 }
        s.final("we keep the product list in wait but what if redis goes down"); until { l.done.size == 1 }
        assertEquals(1, m.stopped.size); assertEquals(2, l.questions.size); assertTrue(l.questions[1], l.questions[1].startsWith("CHALLENGE")); assertTrue(m.asked[1].contains("doubting you")); assertTrue(m.asked[1].contains("You: So actually")); s.close()
    }

    @Test fun `answers before the pause ends and does not answer twice`() {
        val m = Slow(30, "Hmm, see, we group the orders by area first. "); val l = Log(); val s = Session(Samples.PACK, m, l, steady = 80)
        s.partial("how did you"); s.partial("how did you make route planning faster"); until { l.questions.size == 1 }
        s.final("how did you make route planning faster"); until { l.done.size == 1 }; Thread.sleep(150)
        assertEquals(1, l.questions.size); assertEquals(1, m.asked.size); s.close()
    }

    @Test fun `a question cut by a pause is joined`() {
        val m = Slow(10, "Yahh, we did. "); val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("can you tell me about"); s.final("the row level locking"); until { l.done.size == 1 }
        assertEquals("QUESTION can you tell me about the row level locking", l.questions.single()); s.close()
    }

    @Test fun `reading aloud and small talk start nothing`() {
        val m = Slow(10, "x"); val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("which database do you use"); until { l.done.size == 1 }
        s.final("answer for which database do you use"); s.final("okay good"); Thread.sleep(200)
        assertEquals(1, l.questions.size); s.close()
    }

    @Test fun `invented tool never reaches the screen`() {
        val m = Slow(10, "Yahh, so we use Celery for that. We also use Kafka for events. That is why it is quick. "); val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("how do you send sms alerts to people"); until { l.done.size == 1 }
        assertTrue(l.shown.none { "Kafka" in it.second }); assertTrue(l.done[0].contains("Celery")); assertTrue(l.done[0].contains("quick")); s.close()
    }

    @Test fun `still answers when the model cannot be reached`() {
        val m = object : Model { override fun chat(messages: List<Message>, maxTokens: Int, temperature: Double, cancel: Cancel, onPiece: (String) -> Unit): String = throw OllamaError("Cannot reach") }
        val l = Log(); val s = Session(Samples.PACK, m, l)
        s.final("how long is the jwt token valid"); until { l.done.size == 1 }
        assertTrue(l.done[0], "30 minutes" in l.done[0]); assertEquals(1, l.problems.size)
        s.final("what is quantum tunnelling effect"); until { l.done.size == 2 }; assertEquals(Session.NOTHING_KNOWN, l.done[1]); s.close()
    }
}
