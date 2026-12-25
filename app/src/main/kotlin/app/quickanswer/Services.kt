package app.quickanswer

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import app.quickanswer.core.Analyzer
import app.quickanswer.core.Cancel
import app.quickanswer.core.Kind
import app.quickanswer.core.Pack
import app.quickanswer.core.Session
import app.quickanswer.core.Source
import app.quickanswer.core.Turn

private fun Service.note(text: String): Notification = Notification.Builder(this, App.CHANNEL).setSmallIcon(R.drawable.ic_mic).setContentTitle(getString(R.string.app_name)).setContentText(text).setOngoing(true)
    .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()

private fun Service.front(id: Int, text: String, type: Int) { if (Build.VERSION.SDK_INT >= 29) startForeground(id, note(text), type) else startForeground(id, note(text)) }

/** What the live screen shows. Read and changed on the main thread only. */
object Live {
    class Item(val id: Int, var question: String, val kind: Kind) { var text = ""; var source = Source.HOLD; var first = 0L; var done = false }

    var topic: Pack? = null
    val items = ArrayList<Item>()
    var hearing = ""; var listening = false; var paused = false; var note = ""; var running = false
    var ended: List<Turn> = emptyList()
    var changed: (() -> Unit)? = null
}

/** Holds the microphone and the interview, so both go on when the screen is locked or another app is open. */
class LiveService : Service(), Session.Listener, Ear.Listener {
    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null
    private var ear: Ear? = null
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            START -> begin(i.getStringExtra("id").orEmpty())
            PAUSE -> { Live.paused = !Live.paused; if (Live.paused) { ear?.stop(); ear = null; Live.listening = false; Live.hearing = "" } else listen(); tell() }
            ASK -> session?.ask(i.getStringExtra("text").orEmpty())
            END -> stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(id: String) {
        try { front(1, "Listening for questions", ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (e: Exception) { Live.note = "The microphone could not start. Open the app and try again."; tell(); stopSelf(); return }
        val pack = Store(this).load(id) ?: return stopSelf()
        ear?.stop(); session?.close()
        Live.topic = pack; Live.items.clear(); Live.note = ""; Live.hearing = ""; Live.paused = false; Live.running = true; Live.ended = emptyList()
        lock = lock ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "quickanswer:live").apply { acquire(4 * 60 * 60 * 1000L) }
        val settings = Settings(this)
        Thread {
            val model = settings.ollama()
            main.post { if (Live.running && Live.topic?.id == id) { session = Session(pack, model, this); if (settings.ready) session?.warmUp() else Live.note = "Ollama is not set up. Only prepared answers and notes are used."; listen(); tell() } }
        }.start()
        tell()
    }

    private fun listen() {
        val pack = Live.topic ?: return
        val offline = Settings(this).ear == Settings.OFFLINE
        ear = if (offline && OfflineEar.installed(this)) OfflineEar(OfflineEar.folder(this), this) else PhoneEar(this, pack.vocabulary.toList(), this)
        ear?.start()
    }

    private fun tell() { main.post { Live.changed?.invoke() } }
    private fun on(work: () -> Unit) { main.post { work(); Live.changed?.invoke() } }
    private fun item(id: Int) = Live.items.lastOrNull { it.id == id }

    override fun partial(text: String) { session?.partial(text) }
    override fun final(text: String) { session?.final(text) }
    override fun state(listening: Boolean, note: String) = on { Live.listening = listening; if (listening) { if (Live.note.startsWith("Speech") || Live.note.startsWith("The microphone") || Live.note.startsWith("Getting")) Live.note = "" } else Live.note = note }
    override fun failed(message: String) = on {
        Live.listening = false
        if (ear is PhoneEar && OfflineEar.installed(this)) { Live.note = "Changed to the offline voice."; ear?.stop(); ear = OfflineEar(OfflineEar.folder(this), this).also { it.start() } }
        else { Live.note = message; Live.paused = true }
    }

    override fun hearing(text: String) = on { Live.hearing = text }
    override fun question(id: Int, text: String, kind: Kind) = on {
        // A question that grew longer replaces its own first half.
        Live.items.lastOrNull()?.let { if (!it.done && text.startsWith(it.question)) Live.items.remove(it) }
        Live.items.add(Live.Item(id, text, kind))
    }
    override fun answer(id: Int, text: String, source: Source, millis: Long) = on { item(id)?.let { if (it.text.isEmpty()) it.first = millis; it.text = text; it.source = source } }
    override fun done(id: Int, text: String, millis: Long) = on { item(id)?.done = true }
    override fun problem(message: String) = on { Live.note = message }

    override fun onDestroy() {
        ear?.stop(); session?.close(); Live.ended = session?.history.orEmpty()
        session = null; ear = null; lock?.let { if (it.isHeld) it.release() }; lock = null
        Live.running = false; Live.listening = false; Live.hearing = ""; tell()
        super.onDestroy()
    }

    companion object {
        const val START = "start"; const val PAUSE = "pause"; const val ASK = "ask"; const val END = "end"
        fun send(c: Context, action: String, fill: Intent.() -> Unit = {}) { val i = Intent(c, LiveService::class.java).setAction(action).apply(fill); if (action == START) c.startForegroundService(i) else c.startService(i) }
    }
}

object Study {
    var id = ""; var step = ""; var part = 0f; var error = ""; val running get() = id.isNotEmpty()
    var changed: (() -> Unit)? = null
}

/** Studies the notes. It takes some minutes, so it goes on when you leave the app. */
class StudyService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var cancel: Cancel? = null
    private var lock: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { cancel?.cancel(); return START_NOT_STICKY }
        val id = i?.getStringExtra("id").orEmpty()
        try { front(2, "Studying your notes", ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) } catch (e: Exception) { Study.error = "Studying could not start. Try again with the app open."; Study.changed?.invoke(); stopSelf(); return START_NOT_STICKY }
        if (Study.running) return START_NOT_STICKY
        val store = Store(this); val pack = store.load(id) ?: run { stopSelf(); return START_NOT_STICKY }
        Study.id = id; Study.error = ""; Study.step = "Starting the model. The first time can take a minute."; Study.part = 0f; Study.changed?.invoke()
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "quickanswer:study").apply { acquire(60 * 60 * 1000L) }
        val stop = Cancel().also { cancel = it }
        Thread({
            val error = try {
                Analyzer(Settings(this).ollama()).study(pack, stop, { p -> main.post { Study.step = p.step; Study.part = p.done.toFloat() / p.total; Study.changed?.invoke() } }) { if (store.load(id) != null) store.save(it) }
                ""
            } catch (e: Exception) { if (stop.cancelled) "Stopped. What is ready so far is kept." else e.message ?: "Studying failed." }
            main.post { Study.id = ""; Study.error = error; Study.changed?.invoke(); stopSelf() }
        }, "study").start()
        return START_NOT_STICKY
    }

    override fun onDestroy() { cancel?.cancel(); lock?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
