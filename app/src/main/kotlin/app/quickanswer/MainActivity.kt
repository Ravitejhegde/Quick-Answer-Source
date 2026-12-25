package app.quickanswer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.quickanswer.core.Cancel
import app.quickanswer.core.Ollama
import app.quickanswer.core.Pack
import app.quickanswer.core.Prepared
import app.quickanswer.core.Source
import app.quickanswer.core.Turn
import java.net.Inet4Address
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var settings: Settings
    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private var back: (() -> Unit)? = null
    private var waitingStart: String? = null
    private var draft = Draft()
    private var refreshDraft: (() -> Unit)? = null

    private class Draft { var topic = ""; var typed = ""; val files = ArrayList<Pair<String, String>>(); var reading = 0; var error = "" }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ui = Ui(this); settings = Settings(this); store = Store(this); root = FrameLayout(this); setContentView(root)
        if (Live.running) live() else home()
    }

    override fun onDestroy() { Live.changed = null; Study.changed = null; super.onDestroy() }

    @Deprecated("Kept because it works the same on every Android version this app supports")
    override fun onBackPressed() { back?.invoke() ?: super.onBackPressed() }

    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun away(work: () -> Unit) = Thread(work).start()
    private fun screen(run: () -> Unit) = runOnUiThread { if (!isDestroyed) run() }

    private fun show(v: View, onBack: (() -> Unit)?) {
        Live.changed = null; Study.changed = null; refreshDraft = null; back = onBack
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        root.removeAllViews(); root.addView(v)
    }

    private fun page(title: String, onBack: (() -> Unit)?): Pair<View, LinearLayout> {
        val col = ui.column(20)
        onBack?.let { f -> col.put(ui.link("Back", f), 0, ViewGroup.LayoutParams.WRAP_CONTENT) }
        col.put(ui.text(title, 28f, bold = true).apply { if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, 4)
        return ui.scroll(col) to col
    }

    // ---------- Home ----------

    private fun home() {
        val (v, col) = page("Quick Answer", null)
        col.put(ui.text("Give your topic and notes. Then keep the phone near you, and answers come when a question is asked.", 16f, R.color.soft), 6)
        if (!settings.ready) col.put(ui.card { settings() }.apply {
            put(ui.text("First step: connect your PC", 18f, bold = true)); put(ui.text("Ollama runs on your PC. The phone reaches it over the same Wi-Fi.", 15f, R.color.soft), 4); put(ui.text("Set up", 16f, R.color.brand, true), 10)
        }, 20)
        val packs = store.all()
        col.put(ui.button("New topic", packs.isEmpty() || settings.ready) { draft = Draft(); compose() }, 20)
        if (packs.isNotEmpty()) col.put(ui.text("Your topics", 18f, bold = true), 28)
        for (p in packs) col.put(ui.card { topic(p.id) }.apply {
            put(ui.text(p.topic, 18f, bold = true))
            put(ui.text(when { Study.id == p.id -> "Studying now"; p.studied -> "Ready, ${p.bank.size} prepared answers"; p.bank.isNotEmpty() -> "Partly studied, ${p.bank.size} prepared answers"; else -> "Not studied yet" }, 15f, R.color.soft), 4)
        }, 12)
        col.put(ui.link("Settings") { settings() }, 20)
        show(v, null)
    }

    // ---------- New topic ----------

    private fun compose() {
        val (v, col) = page("New topic") { if (draft.typed.length + draft.files.size > 0) ask("Leave without saving?", "Leave") { home() } else home() }
        col.put(ui.text("Topic", 15f, R.color.soft, true), 20)
        val name = ui.field("Example: My dairy delivery project", draft.topic).apply { imeOptions = EditorInfo.IME_ACTION_NEXT }; col.put(name, 6)
        col.put(ui.text("Documents", 15f, R.color.soft, true), 20)
        val files = ui.column(); col.put(files, 6)
        col.put(ui.button("Add document") {
            draft.topic = name.text.toString()
            runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK) }.onFailure { say("This phone has no file picker.") }
        }, 8)
        col.put(ui.text("PDF, Word, PowerPoint, HTML or text", 14f, R.color.soft), 6)
        col.put(ui.text("Notes", 15f, R.color.soft, true), 20)
        val typed = ui.field("Type or paste: what it does, tools used, your work, problems and how you solved them", draft.typed, 6); col.put(typed, 6)
        val error = ui.text("", 15f, R.color.warn); col.put(error, 10)
        col.put(ui.button("Save and study", true) {
            draft.topic = name.text.toString().trim(); draft.typed = typed.text.toString()
            val notes = (listOf(draft.typed.trim()) + draft.files.map { it.second }).filter { it.isNotEmpty() }.joinToString("\n\n").take(400_000)
            draft.error = when { draft.reading > 0 -> "Wait, a document is still being read."; draft.topic.isEmpty() -> "Write the topic name."; notes.length < 40 -> "Add a document or some notes first."; else -> "" }
            error.text = draft.error
            if (draft.error.isEmpty()) {
                val pack = Pack(UUID.randomUUID().toString(), draft.topic, notes, sources = draft.files.map { it.first }, created = System.currentTimeMillis())
                runCatching { store.save(pack) }.onSuccess { study(pack.id); topic(pack.id) }.onFailure { error.text = it.message }
            }
        }, 10)
        show(v) { if (typed.text.length + draft.files.size > 0) ask("Leave without saving?", "Leave") { home() } else home() }
        refreshDraft = {
            files.removeAllViews(); error.text = draft.error
            for (f in draft.files.toList()) files.put(ui.row().apply { put(ui.text("${f.first}\n${f.second.split(Regex("\\s+")).size} words", 15f), 0, 0, weight = 1f); put(ui.link("Remove") { draft.files.remove(f); refreshDraft?.invoke() }, 8, ViewGroup.LayoutParams.WRAP_CONTENT) }, 4)
            if (draft.reading > 0) files.put(ui.text("Reading the document", 15f, R.color.soft), 4)
        }
        refreshDraft?.invoke()
    }

    @Deprecated("Kept because it works the same on every Android version this app supports")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        if (code != PICK || result != RESULT_OK || data == null) return
        val uris: List<Uri> = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        val target = draft
        for (u in uris) {
            target.reading++; target.error = ""; refreshDraft?.invoke()
            away {
                val r = try { Result.success(Reader.name(this, u) to Reader.read(this, u)) } catch (e: Throwable) { Result.failure(e) }
                screen { target.reading--; r.onSuccess { target.files.add(it) }.onFailure { target.error = it.message ?: "The document could not be read." }; if (target === draft) refreshDraft?.invoke() }
            }
        }
    }

    // ---------- One topic ----------

    private fun study(id: String) {
        if (!settings.ready) { say("Connect your PC in Settings first. Then press Study."); return }
        if (Study.running) { say("Another topic is being studied. Wait for it to finish."); return }
        startForegroundService(Intent(this, StudyService::class.java).putExtra("id", id))
    }

    private fun topic(id: String) {
        val pack = store.load(id) ?: return home()
        val (v, col) = page(pack.topic) { home() }
        val busy = Study.id == id
        if (busy) {
            val step = ui.text(Study.step, 16f); val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
            col.put(ui.card().apply { put(ui.text("Studying your notes", 18f, bold = true)); put(step, 6); put(bar, 10); put(ui.text("This takes some minutes. You can leave the app.", 14f, R.color.soft), 6); put(ui.link("Stop") { startService(Intent(this@MainActivity, StudyService::class.java).setAction("stop")) }, 4, ViewGroup.LayoutParams.WRAP_CONTENT) }, 16)
            bar.progress = (Study.part * 100).toInt()
            show(v) { home() }
            Study.changed = { if (Study.id == id) { step.text = Study.step; bar.progress = (Study.part * 100).toInt() } else topic(id) }
            return
        }
        if (Study.error.isNotEmpty()) { col.put(ui.text(Study.error, 15f, R.color.warn), 12); Study.error = "" }
        if (!pack.studied) col.put(ui.card().apply { put(ui.text(if (pack.bank.isEmpty()) "Not studied yet" else "Study is not complete", 18f, bold = true)); put(ui.text("Studying prepares the answers, so they come at once.", 15f, R.color.soft), 4); put(ui.button("Study now", true) { study(id); topic(id) }, 12) }, 16)
        col.put(ui.button("Start interview", pack.studied) { start(id) }, 16)
        if (pack.bank.isNotEmpty()) {
            col.put(ui.text("Prepared answers", 18f, bold = true), 28)
            col.put(ui.text("Read these once. Tap one to correct it in your own words.", 15f, R.color.soft), 4)
            pack.bank.forEachIndexed { i, p -> col.put(ui.card { edit(id, i) }.apply { put(ui.text(p.question, 16f, bold = true)); put(ui.text(p.answer, 16f), 6) }, 10) }
        }
        col.put(ui.button("Add your own question") { edit(id, -1) }, 14)
        if (pack.brief.isNotEmpty()) { col.put(ui.text("What it understood", 18f, bold = true), 28); col.put(ui.card().apply { put(ui.text(pack.brief, 15f).apply { setTextIsSelectable(true) }) }, 10) }
        col.put(ui.row().apply {
            if (pack.studied) put(ui.link("Study again") { ask("Study again? Your corrected answers will be replaced.", "Study again") { study(id); topic(id) } }, 0, ViewGroup.LayoutParams.WRAP_CONTENT)
            put(ui.link("Delete topic") { ask("Delete this topic and its answers?", "Delete") { store.delete(id); home() } }, 8, ViewGroup.LayoutParams.WRAP_CONTENT)
        }, 20)
        show(v) { home() }
        Study.changed = { if (Study.id == id || Study.error.isNotEmpty()) topic(id) }
    }

    private fun edit(id: String, at: Int) {
        val pack = store.load(id) ?: return; val old = pack.bank.getOrNull(at)
        val box = ui.column(20); val q = ui.field("Question", old?.question.orEmpty(), 2); val a = ui.field("Your answer", old?.answer.orEmpty(), 5)
        box.put(q); box.put(a, 10)
        val d = AlertDialog.Builder(this).setTitle(if (old == null) "Add question" else "Correct the answer").setView(ui.scroll(box)).setPositiveButton("Save") { _, _ ->
            val question = q.text.toString().trim(); val answer = a.text.toString().trim()
            if (question.isEmpty() || answer.isEmpty()) say("Write both the question and the answer.")
            else { val item = Prepared(question, if (question == old?.question) old.also else emptyList(), answer); store.save(pack.copy(bank = if (old == null) listOf(item) + pack.bank else pack.bank.mapIndexed { i, p -> if (i == at) item else p })); topic(id) }
        }.setNegativeButton("Cancel", null)
        if (old != null) d.setNeutralButton("Delete") { _, _ -> store.save(pack.copy(bank = pack.bank.filterIndexed { i, _ -> i != at })); topic(id) }
        d.show()
    }

    private fun ask(q: String, yes: String, run: () -> Unit) { AlertDialog.Builder(this).setMessage(q).setPositiveButton(yes) { _, _ -> run() }.setNegativeButton("Cancel", null).show() }

    // ---------- Interview ----------

    private fun start(id: String) {
        val need = listOf(Manifest.permission.RECORD_AUDIO) + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.contains(Manifest.permission.RECORD_AUDIO)) { waitingStart = id; requestPermissions(missing.toTypedArray(), MIC); return }
        LiveService.send(this, LiveService.START) { putExtra("id", id) }
        Live.running = true; Live.items.clear(); Live.topic = store.load(id); live()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        val id = waitingStart ?: return; waitingStart = null
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start(id)
        else say("The app needs the microphone to hear questions. Allow it in the phone settings.")
    }

    private fun live() {
        val col = ui.column(16)
        val status = ui.text("", 14f, R.color.soft, true); val note = ui.text("", 14f, R.color.warn)
        val end = ui.link("End") { LiveService.send(this, LiveService.END) }
        col.put(ui.row().apply { put(status, 0, 0, weight = 1f); put(end, 8, ViewGroup.LayoutParams.WRAP_CONTENT) }); col.put(note)
        val list = ui.column(); val scroll: ScrollView = ui.scroll(list); col.put(scroll, 4, height = 0, weight = 1f)
        val hearing = ui.text("", 15f, R.color.soft).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.START; minHeight = ui.dp(40); gravity = Gravity.CENTER_VERTICAL }; col.put(hearing, 6)
        val type = ui.field("Type a question").apply { imeOptions = EditorInfo.IME_ACTION_SEND; setOnEditorActionListener { t, a, _ -> if (a == EditorInfo.IME_ACTION_SEND && t.text.isNotBlank()) { LiveService.send(this@MainActivity, LiveService.ASK) { putExtra("text", t.text.toString()) }; t.text = "" }; true } }
        lateinit var pause: TextView
        pause = ui.button("Pause") { LiveService.send(this, LiveService.PAUSE) }
        col.put(ui.row().apply { put(type, 0, 0, weight = 1f); put(pause, 10, ViewGroup.LayoutParams.WRAP_CONTENT) }, 6)
        show(col) { ask("End the interview?", "End") { LiveService.send(this, LiveService.END) } }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        class Card(val box: LinearLayout, val q: TextView, val a: TextView, val from: TextView)
        val cards = HashMap<Int, Card>(); var newest = -1
        val size = settings.size.toFloat()
        val update = update@{
            if (!Live.running) { finished(Live.topic, Live.ended); return@update }
            status.text = when { Live.paused -> "Microphone is off"; Live.listening -> "Listening"; else -> "Starting the microphone" }; status.setTextColor(ui.color(if (Live.listening && !Live.paused) R.color.brand else R.color.soft))
            note.text = Live.note; note.visibility = if (Live.note.isEmpty()) View.GONE else View.VISIBLE
            hearing.text = Live.hearing; pause.text = if (Live.paused) "Resume" else "Pause"
            val ids = Live.items.map { it.id }.toSet()
            cards.keys.filter { it !in ids }.forEach { k -> list.removeView(cards.remove(k)!!.box) }
            if (Live.items.isEmpty() && list.childCount == 0) list.put(ui.text("Waiting for the first question.", size, R.color.soft), 24)
            for (item in Live.items) {
                val latest = item === Live.items.last()
                val k = cards.getOrPut(item.id) {
                    if (cards.isEmpty()) list.removeAllViews()
                    val box = ui.column(); val q = ui.text("", 15f, R.color.soft); val a = ui.text("", size); val from = ui.text("", 13f, R.color.soft)
                    box.put(q); box.put(a, 6); box.put(from, 6)
                    // The newest answer is on top, where the eyes already are.
                    list.addView(box, 0, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10); bottomMargin = ui.dp(18) }); Card(box, q, a, from)
                }
                if (k.q.text.toString() != item.question) k.q.text = item.question
                if (k.a.text.toString() != item.text) k.a.text = item.text
                k.a.textSize = if (latest) size else size * 0.72f; k.a.setTextColor(ui.color(if (latest) R.color.ink else R.color.soft)); k.a.typeface = if (latest) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
                k.from.text = if (item.text.isEmpty()) "Thinking" else when (item.source) { Source.PREPARED -> "Prepared answer"; Source.NOTES -> "From your notes"; Source.HOLD -> "Say this while the answer comes"; Source.MODEL -> "From your notes, worded by the AI" } + ", ${"%.1f".format(item.first / 1000.0)} s"
            }
            Live.items.lastOrNull()?.let { if (it.id != newest) { newest = it.id; scroll.post { scroll.scrollTo(0, 0) } } }
        }
        Live.changed = update; update()
    }

    private fun finished(pack: Pack?, turns: List<Turn>) {
        val (v, col) = page("Interview ended") { home() }
        if (turns.isEmpty()) col.put(ui.text("No questions were answered.", 16f, R.color.soft), 10)
        else {
            col.put(ui.text("This record is kept only until you leave this page.", 15f, R.color.soft), 8)
            for (t in turns) col.put(ui.card().apply { put(ui.text(t.question, 15f, R.color.soft)); put(ui.text(t.answer, 16f).apply { setTextIsSelectable(true) }, 6); if (pack != null) put(ui.link("Keep as a prepared answer") { store.load(pack.id)?.let { p -> store.save(p.copy(bank = listOf(Prepared(t.question, emptyList(), t.answer)) + p.bank.filter { it.question != t.question })) }; say("Saved.") }, 4, ViewGroup.LayoutParams.WRAP_CONTENT) }, 12)
            col.put(ui.button("Share as text") { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, turns.joinToString("\n\n") { "Question: ${it.question}\nAnswer: ${it.answer}" }), "Share")) }, 16)
        }
        col.put(ui.button("Done", true) { home() }, 12)
        show(v) { home() }
    }

    // ---------- Settings ----------

    private fun settings() {
        val (v, col) = page("Settings") { home() }
        fun head(s: String) = col.put(ui.text(s, 18f, bold = true), 28)
        head("Ollama on your PC")
        col.put(ui.text("On the PC, let Ollama accept the phone: open Ollama settings and turn on \"Expose Ollama to the network\". Keep the phone on the same Wi-Fi.", 15f, R.color.soft), 4)
        val address = ui.field("PC address, example 192.168.1.5", settings.address, type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI); col.put(address, 10)
        val result = ui.text("", 15f, R.color.soft); val models = ui.column(); var job: Cancel? = null
        fun list() {
            result.text = "Connecting"; settings.address = address.text.toString()
            away {
                val r = runCatching { settings.ollama().models() }
                screen {
                    models.removeAllViews()
                    r.onFailure { result.text = it.message }.onSuccess { found ->
                        if (found.none { it.name == settings.model }) settings.model = (found.firstOrNull { it.name.startsWith(Ollama.SUGGESTED) } ?: found.firstOrNull())?.name.orEmpty()
                        result.text = if (found.isEmpty()) "Connected. No model is on the PC yet." else "Connected. Choose the model. A smaller one is faster."
                        for (m in found) models.put(ui.button((if (m.name == settings.model) "✓ " else "") + m.name + if (m.bytes > 0) "  ${"%.1f".format(m.bytes / 1e9)} GB" else "") { settings.model = m.name; list() }, 8)
                        if (found.none { it.name.startsWith(Ollama.SUGGESTED) }) models.put(ui.link("Download ${Ollama.SUGGESTED} on the PC") {
                            if (job == null) { val c = Cancel(); job = c; away { val done = runCatching { settings.ollama().pull(Ollama.SUGGESTED, c) { s -> screen { result.text = "Downloading: $s" } } }; screen { job = null; done.onSuccess { list() }.onFailure { result.text = it.message } } } }
                        }, 6)
                        if (settings.model.isNotEmpty()) models.put(ui.link("Test the speed") {
                            result.text = "Loading the model and testing. This can take a minute."
                            away { val t = runCatching { settings.ollama().measure() }; screen { t.onSuccess { settings.speed = it; result.text = "First words in ${"%.1f".format(it / 1000.0)} seconds. " + if (it <= 1000) "This is good for a live talk." else "Prepared answers still come at once. For other questions a line from your notes comes first. A smaller model or a graphics card makes it faster." }.onFailure { result.text = it.message } } }
                        }, 0)
                    }
                }
            }
        }
        col.put(ui.row().apply {
            put(ui.button("Connect", true) { list() }, 0, 0, weight = 1f)
            put(ui.button("Find my PC") {
                result.text = "Looking on this Wi-Fi"
                away {
                    val cm = getSystemService(ConnectivityManager::class.java)
                    val ip = cm.getLinkProperties(cm.activeNetwork)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
                    val found = if (ip == null) emptyList() else Ollama.find(ip)
                    screen { if (found.isEmpty()) result.text = "No PC found. Check that Ollama is open to the network, the Windows firewall allows it, and the phone is on the same Wi-Fi." else { address.setText(found.first()); list() } }
                }
            }, 10, 0, weight = 1f)
        }, 10)
        col.put(result, 10); col.put(models, 2)
        val key = ui.field("Access key (optional)", if (settings.key.isEmpty()) "" else HIDDEN, type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).apply { typeface = Typeface.DEFAULT }; col.put(key, 14)
        key.setOnFocusChangeListener { _, has -> val t = key.text.toString(); if (has && t == HIDDEN) key.setText("") else if (!has && t != HIDDEN) { runCatching { settings.key = t }.onFailure { say("The key could not be saved safely on this phone.") } } }

        head("Hearing")
        val ears = ui.column(); col.put(ears, 4)
        fun hearing() {
            ears.removeAllViews()
            fun choice(id: String, name: String, about: String, click: () -> Unit) = ears.put(ui.card { click() }.apply { if (settings.ear == id) background = ui.box(R.color.tint, 16, R.color.brand); put(ui.text((if (settings.ear == id) "✓ " else "") + name, 16f, bold = true)); put(ui.text(about, 15f, R.color.soft), 4) }, 8)
            choice(Settings.PHONE, "Phone's own voice recognition", "Best with technology words. It may use the internet. Media sound is off while it listens.") { settings.ear = Settings.PHONE; hearing() }
            val status = ui.text("", 15f, R.color.soft)
            choice(Settings.OFFLINE, "Offline Indian English", if (OfflineEar.installed(this)) "Never stops between sentences. Your voice stays on the phone." else "Never stops between sentences. Your voice stays on the phone. Needs one small download.") {
                if (OfflineEar.installed(this)) { settings.ear = Settings.OFFLINE; hearing() }
                else if (job == null) { job = Cancel(); status.text = "Starting the download"; away { val r = runCatching { OfflineEar.download(this) { s -> screen { status.text = s } } }; screen { job = null; r.onSuccess { settings.ear = Settings.OFFLINE; hearing() }.onFailure { status.text = it.message ?: "The download failed." } } } }
            }
            ears.put(status, 6)
        }
        hearing()

        head("Answer text size")
        val sample = ui.text("Yahh, so basically this is the size.", settings.size.toFloat()); col.put(sample, 6)
        col.put(ui.row().apply { for ((n, d) in listOf("Smaller" to -2, "Bigger" to 2)) put(ui.button(n) { settings.size = (settings.size + d).coerceIn(18, 36); sample.textSize = settings.size.toFloat() }, if (d > 0) 10 else 0, 0, weight = 1f) }, 10)

        head("Privacy")
        col.put(ui.text("Notes and answers stay on this phone and go only to your Ollama. No sound is recorded or saved. Tell the other person if you use this in a real interview, because many companies do not allow live help.", 15f, R.color.soft), 4)
        col.put(ui.link("Delete all topics and settings") { ask("Delete everything in this app?", "Delete") { store.all().forEach { store.delete(it.id) }; settings.clear(); home() } }, 8)
        show(v) { currentFocus?.clearFocus(); if (address.text.toString().trim() != settings.address) settings.address = address.text.toString(); home() }
        if (settings.address.isNotEmpty()) list()
    }

    companion object { private const val PICK = 1; private const val MIC = 2; private const val HIDDEN = "saved-key" }
}
