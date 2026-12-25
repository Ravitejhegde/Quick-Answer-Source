package app.quickanswer.core

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class Turn(val question: String, val answer: String)

/** Where the words on the screen came from. */
enum class Source { PREPARED, NOTES, MODEL, HOLD }

/**
 * One live interview. Speech goes in, answers come out.
 *
 * The answer is shown in three steps, whichever is ready first: a prepared answer at once, else the model's words as they are written,
 * else after [patience] a line made from the notes, which the model then continues.
 */
class Session(private val pack: Pack, private val model: Model, private val out: Listener, private val patience: Long = 700, private val steady: Long = 450) {
    interface Listener {
        /** Live words from the microphone. */
        fun hearing(text: String)
        fun question(id: Int, text: String, kind: Kind)
        /** The whole answer so far. */
        fun answer(id: Int, text: String, source: Source, millis: Long)
        fun done(id: Int, text: String, millis: Long)
        fun problem(message: String)
    }

    private class Live(val id: Int, val question: String, val kind: Kind, val start: Long) {
        val cancel = Cancel(); var text = ""; var source = Source.HOLD; var closed = false; var own = ""
    }

    private val line = Executors.newSingleThreadScheduledExecutor { Thread(it, "session").apply { isDaemon = true } }
    private val matcher = Matcher(pack.bank)
    private val turns = ArrayList<Turn>()
    private val notes = pack.topic + " " + pack.notes
    private var now: Live? = null
    private var ids = 0
    private var early: Pair<String, Int>? = null      // a question answered before the speaker's pause was confirmed
    private var waiting: ScheduledFuture<*>? = null
    private var held = ""; private var heldAt = 0L     // the first half of a question that was cut by a pause
    private var holds = 0
    @Volatile private var closed = false

    val history: List<Turn> get() = synchronized(turns) { turns.toList() }

    /** Makes the model read the brief now, so the first answer does not wait for it. */
    fun warmUp() = Thread({
        try { model.chat(listOf(Message("system", Prompts.live(pack)), Message("user", "Say ok.")), 1, 0.0) } catch (e: Exception) { if (!closed) out.problem(e.message ?: "The model did not start.") }
    }, "warm-up").start()

    private fun run(work: () -> Unit) { if (!closed) runCatching { line.execute { runCatching(work).onFailure { out.problem(it.message ?: it.toString()) } } } }

    /** Words while the person is still speaking. */
    fun partial(text: String) = run {
        if (text.isBlank()) return@run
        val fixed = Tech.repair(text, pack.vocabulary)
        out.hearing(fixed)
        waiting?.cancel(false)
        waiting = line.schedule({ settle(fixed) }, steady, TimeUnit.MILLISECONDS)
    }

    private fun settle(text: String) {
        val heard = Detector.read(joined(text), spoken())
        if (heard.needsAnswer && Text.raw(heard.text).size >= 4) { early = heard.text to begin(heard) }
    }

    /** Words after the pause. */
    fun final(text: String) = run {
        waiting?.cancel(false)
        if (text.isBlank()) return@run
        val fixed = Tech.repair(text, pack.vocabulary)
        out.hearing(fixed)
        val sentence = joined(fixed)
        val heard = Detector.read(sentence, spoken())
        val before = early; early = null
        when {
            heard.kind == Kind.UNFINISHED -> { held = heard.text; heldAt = System.currentTimeMillis() }
            heard.needsAnswer -> {
                held = ""
                val same = before != null && now?.id == before.second && Text.raw(before.first).let { a -> val b = Text.raw(heard.text); a == b || (kotlin.math.abs(a.size - b.size) <= 1 && Text.similar(before.first, heard.text) >= 0.99) }
                if (!same) begin(heard)
            }
            heard.kind == Kind.NOTHING -> extend(fixed)
            else -> held = ""
        }
    }

    /** "Which database" ... pause ... "in that login part". The rest belongs to the question before it. */
    private fun extend(text: String) {
        val live = now ?: return
        if (System.currentTimeMillis() - live.start < 2500 && !Detector.chatter(text) && Text.content(text).isNotEmpty() && Text.raw(text).size in 2..8) begin(Heard(live.kind, live.question + " " + text))
    }

    private fun joined(text: String) = if (held.isNotEmpty() && System.currentTimeMillis() - heldAt < 5000) "$held $text" else text

    /** What you may be reading aloud now. */
    private fun spoken(): List<String> = listOfNotNull(now?.text?.takeIf { it.isNotEmpty() }) + synchronized(turns) { turns.takeLast(2).map { it.answer } }

    /** A typed question, or the "Answer now" button. */
    fun ask(text: String) = run { if (text.isNotBlank()) { held = ""; val h = Detector.read(text, emptyList()); begin(Heard(if (h.kind == Kind.FOLLOW_UP || h.kind == Kind.CHALLENGE) h.kind else Kind.QUESTION, text.trim())) } }

    private fun finish(live: Live) {
        if (live.closed) return
        live.closed = true
        live.cancel.cancel()
        if (live.text.isNotEmpty() && live.source != Source.HOLD) synchronized(turns) { turns.add(Turn(live.question, live.text)) }
    }

    private fun begin(heard: Heard): Int {
        // An answer to the first half of the same question is not a real turn, so it is dropped.
        now?.let { if (heard.text.startsWith(it.question) && System.currentTimeMillis() - it.start < 6000) { it.closed = true; it.cancel.cancel() } else finish(it) }
        val live = Live(++ids, heard.text, heard.kind, System.currentTimeMillis()); now = live
        out.question(live.id, live.question, live.kind)
        val ready = if (live.kind == Kind.QUESTION || history.isEmpty()) matcher.best(live.question)?.item else matcher.best(live.question)?.takeIf { it.score > 0.9 }?.item
        // Asked again: say it in a new way instead of the same words.
        if (ready != null && history.none { it.answer == ready.answer }) { show(live, ready.answer, Source.PREPARED); complete(live); return live.id }
        line.schedule({ if (now === live && !live.closed && live.text.isEmpty()) stopgap(live) }, patience, TimeUnit.MILLISECONDS)
        val past = history.takeLast(3)
        Thread({ write(live, past) }, "answer-${live.id}").start()
        return live.id
    }

    private fun show(live: Live, text: String, source: Source) {
        live.text = text; live.source = source
        out.answer(live.id, text, source, System.currentTimeMillis() - live.start)
    }

    private fun complete(live: Live) { if (!live.closed) { finish(live); out.done(live.id, live.text, System.currentTimeMillis() - live.start) } }

    /** The model is slow, so say something true from the notes first. */
    private fun stopgap(live: Live) {
        val last = history.lastOrNull()
        // "Why not MongoDB" is about the database we did use. A bare "why" is about the last question.
        val about = live.question + " " + Tech.used(live.question, notes) + if (live.kind == Kind.FOLLOW_UP) " " + last?.question.orEmpty() else ""
        val used = history.joinToString(" ") { it.answer }
        val facts = pack.index.sentences(about, 3).filter { Text.similar(it, used) < 0.8 }.take(1)
        if (facts.isEmpty()) { live.own = HOLDS[holds++ % HOLDS.size]; show(live, live.own, Source.HOLD); return }
        val opener = (if (live.kind == Kind.CHALLENGE) DOUBT_OPENERS else OPENERS).let { it[holds++ % it.size] }
        live.own = opener + facts.joinToString(" ") { Voice.lower(it, notes) }
        show(live, live.own, Source.NOTES)
    }

    private fun write(live: Live, past: List<Turn>) {
        val query = live.question + " " + Tech.used(live.question, notes) + if (live.kind == Kind.QUESTION) "" else " " + past.lastOrNull()?.question.orEmpty()
        val parts = if (pack.short) emptyList() else pack.index.search(query, 2, past.lastOrNull()?.question.orEmpty()).map { it.second }
        val allowed = notes + " " + live.question + " " + past.joinToString(" ") { it.question }
        val messages = listOf(Message("system", Prompts.live(pack)), Message("user", Prompts.question(live.question, live.kind, parts, past)))
        val buffer = StringBuilder()
        fun update(end: Boolean) = run {
            if (live.closed) return@run
            val raw = synchronized(buffer) { buffer.toString() }
            val all = Text.sentences(Text.clean(raw))
            // Only finished sentences can be checked. The one being written is shown once it has no unknown word so far.
            val checked = all.filterIndexed { i, s -> (Grounding.problem(s, allowed) == null) && !(live.own.isNotEmpty() && (Text.similar(s, live.own) > 0.75 || (!end && i == all.lastIndex))) }
            val good = if (live.own.isEmpty() || live.own in HOLDS) checked.mapIndexed { i, s -> if (i == 0) Voice.speak(s, live.id, notes) else Voice.plain(s) } else checked.map(Voice::plain)
            // A word that is half written can look like another word, so the last one waits.
            val text = good.joinToString(" ").let { if (!end && good.isNotEmpty() && checked.last() == all.last() && raw.lastOrNull()?.isWhitespace() != true) it.substringBeforeLast(' ', "") else it }
            val base = if (live.own.isEmpty()) "" else if (live.source == Source.HOLD || live.own in HOLDS) "" else live.own + " "
            if (text.isNotBlank()) show(live, base + text, Source.MODEL)
            if (end) {
                if (live.text.isEmpty() || live.source == Source.HOLD) show(live, NOTHING_KNOWN, Source.NOTES)
                complete(live)
            }
        }
        try {
            model.chat(messages, 150, 0.6, live.cancel) { piece -> synchronized(buffer) { buffer.append(piece) }; update(false) }
            update(true)
        } catch (e: Exception) {
            if (live.cancel.cancelled) return
            out.problem(e.message ?: "The model stopped.")
            run { if (!live.closed) { if (live.text.isEmpty() || live.source == Source.HOLD) stopgap(live); if (live.source == Source.HOLD) show(live, NOTHING_KNOWN, Source.NOTES); complete(live) } }
        }
    }

    fun close() {
        closed = true; now?.cancel?.cancel(); line.shutdownNow()
        now?.let { if (!it.closed) { it.closed = true; if (it.text.isNotEmpty() && it.source != Source.HOLD) synchronized(turns) { turns.add(Turn(it.question, it.text)) } } }
    }

    companion object {
        val HOLDS = listOf("Hmm, okay, one second, let me think how to put this.", "Yahh, good question. See,", "Hmm, so for that one,")
        private val OPENERS = listOf("Yahh, so basically ", "Hmm, see, ", "So actually, ", "Yes, so ", "Okay, so what we did is, ")
        private val DOUBT_OPENERS = listOf("Yes, I understand your point, but see, ", "Hmm, correct, but for us ", "Yahh, that is a fair point, but ")
        const val NOTHING_KNOWN = "Hmm, honestly I am not fully sure on that part, so I don't want to tell something wrong."
    }
}
