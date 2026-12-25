package app.quickanswer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Listens without stopping until [stop]. */
interface Ear {
    interface Listener { fun partial(text: String); fun final(text: String); fun state(listening: Boolean, note: String = ""); fun failed(message: String) }
    fun start(); fun stop()
}

/**
 * The phone's own speech recognition. It understands technology words best. It ends after every pause, so it is started again at once.
 * All calls must come from the main thread.
 */
class PhoneEar(private val context: Context, private val words: List<String>, private val out: Ear.Listener) : Ear, RecognitionListener {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val settings = Settings(context)
    private var recognizer: SpeechRecognizer? = null
    private var running = false; private var pending = ""; private var failures = 0; private var language = "en-IN"; private var lastSign = 0L

    private val again = Runnable { listen() }
    /** Some phones go quiet without any error. */
    private val watch = object : Runnable { override fun run() { if (!running) return; if (SystemClock.elapsedRealtime() - lastSign > 15_000) { renew(); listen() }; main.postDelayed(this, 5000) } }

    override fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { out.failed("This phone has no speech recognition. Choose the offline voice in Settings."); return }
        running = true; quiet(true); renew(); listen(); main.postDelayed(watch, 5000)
    }

    override fun stop() { running = false; main.removeCallbacks(again); main.removeCallbacks(watch); recognizer?.destroy(); recognizer = null; quiet(false) }

    /** The phone plays a beep at every start. Media sound is turned off while listening so that it does not disturb the talk. */
    private fun quiet(on: Boolean) = runCatching {
        if (on && !audio.isStreamMute(AudioManager.STREAM_MUSIC)) { settings.muted = true; audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0) }
        else if (!on && settings.muted) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0); settings.muted = false }
    }

    private fun renew() { recognizer?.destroy(); recognizer = SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(this) } }

    private fun listen() {
        if (!running) return
        lastSign = SystemClock.elapsedRealtime(); pending = ""
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L).putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
        if (Build.VERSION.SDK_INT >= 33) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words.take(100)))
        try { recognizer?.startListening(i) } catch (e: Exception) { retry(true, 500) }
    }

    private fun retry(fresh: Boolean, delay: Long) { if (!running) return; if (fresh) renew(); main.removeCallbacks(again); main.postDelayed(again, delay) }

    private fun text(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    private fun sign() { lastSign = SystemClock.elapsedRealtime() }

    override fun onReadyForSpeech(p: Bundle?) { sign(); out.state(true) }
    override fun onBeginningOfSpeech() = sign()
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() = sign()
    override fun onEvent(t: Int, p: Bundle?) {}
    override fun onPartialResults(b: Bundle?) { sign(); failures = 0; val t = text(b); if (t.isNotBlank()) { pending = t; out.partial(t) } }
    override fun onResults(b: Bundle?) { sign(); failures = 0; val t = text(b).ifBlank { pending }; pending = ""; if (t.isNotBlank()) out.final(t); retry(false, 0) }

    override fun onError(code: Int) {
        sign()
        if (!running) return
        if (pending.isNotBlank()) { out.final(pending); pending = "" }
        when (code) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { failures = 0; retry(false, 0) }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> { stop(); out.failed("The microphone is not allowed. Allow it in the phone settings for this app.") }
            12, 13 -> if (language == "en-IN") { language = "en-US"; retry(true, 100) } else { stop(); out.failed("The phone's speech recognition has no English installed. Add it in the phone settings, or choose the offline voice.") }
            else -> {
                failures++
                if (failures == 3) out.state(false, if (code == SpeechRecognizer.ERROR_NETWORK || code == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) "Speech recognition needs internet. Trying again." else "The microphone is busy. Trying again.")
                if (failures >= 8) { stop(); out.failed("The phone's speech recognition is not working now. Use the offline voice in Settings.") } else retry(true, 200L * failures)
            }
        }
    }
}

/** Offline Indian English recognition. It never stops between sentences and nothing leaves the phone. */
class OfflineEar(private val folder: File, private val out: Ear.Listener) : Ear {
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // asked for before the service starts
    override fun start() {
        running = true
        thread = Thread({
            var record: AudioRecord? = null
            try {
                out.state(false, "Getting the offline voice ready.")
                Model(folder.path).use { model -> Recognizer(model, RATE.toFloat()).use { r ->
                    r.setEndpointerDelays(5f, 0.6f, 20f)
                    val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE)
                    record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size).also { it.startRecording() }
                    if (record!!.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("The microphone is used by another app.")
                    out.state(true)
                    val buffer = ShortArray(RATE / 10); var last = ""
                    while (running) {
                        val n = record!!.read(buffer, 0, buffer.size)
                        if (n < 0) throw IllegalStateException("The microphone stopped.")
                        if (r.acceptWaveForm(buffer, n)) { val t = JSONObject(r.result).optString("text"); last = ""; if (t.isNotBlank() && t != "the" && t != "huh") out.final(t) }
                        else { val t = JSONObject(r.partialResult).optString("partial"); if (t != last) { last = t; if (t.isNotBlank()) out.partial(t) } }
                    }
                } }
            } catch (e: Throwable) { if (running) out.failed(e.message ?: "The offline voice could not start.") } finally { record?.let { runCatching { it.stop() }; it.release() }; running = false }
        }, "offline-ear").also { it.start() }
    }

    override fun stop() { running = false; thread?.join(1500); thread = null }

    companion object {
        const val RATE = 16000
        private const val NAME = "vosk-model-small-en-in-0.4"
        private const val ADDRESS = "https://alphacephei.com/vosk/models/$NAME.zip"

        fun folder(context: Context) = File(context.filesDir, "voice/$NAME")
        fun installed(context: Context) = File(folder(context), "ready").exists()

        fun download(context: Context, report: (String) -> Unit) {
            val root = File(context.filesDir, "voice"); root.deleteRecursively(); root.mkdirs()
            val c = URL(ADDRESS).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 30_000
            if (c.responseCode != 200) throw java.io.IOException("The voice could not be downloaded (code ${c.responseCode}).")
            val total = c.contentLengthLong; var got = 0L; var shown = -1L
            val counted = object : java.io.FilterInputStream(c.inputStream) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) { got += it; val p = if (total > 0) 100 * got / total else 0; if (p != shown) { shown = p; report("Downloading the voice: $p%") } } }
            }
            ZipInputStream(counted.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val f = File(root, e.name)
                    if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw java.io.IOException("The voice file is damaged.")
                    if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
                }
            }
            if (!File(folder(context), "am").exists() && !File(folder(context), "final.mdl").exists() && folder(context).list().isNullOrEmpty()) throw java.io.IOException("The voice file is not complete. Try again.")
            File(folder(context), "ready").writeText("ok")
        }
    }
}
