package app.quickanswer.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OllamaError(message: String, val code: Int = 0) : Exception(message)

data class Message(val role: String, val content: String)
data class ModelInfo(val name: String, val bytes: Long)

/** Lets another thread stop a request. Closing the connection also makes Ollama stop writing, so the next question is not kept waiting. */
class Cancel {
    @Volatile var cancelled = false; private set
    @Volatile private var connection: HttpURLConnection? = null
    fun cancel() { cancelled = true; connection?.let { c -> Thread { runCatching { c.disconnect() } }.start() } }
    internal fun attach(c: HttpURLConnection) { connection = c; if (cancelled) c.disconnect() }
}

/** What the answering code needs from a language model. Tests use a fake one. */
interface Model {
    /** Streams a reply. Calls [onPiece] for every piece of text and returns the whole reply. */
    fun chat(messages: List<Message>, maxTokens: Int, temperature: Double, cancel: Cancel = Cancel(), onPiece: (String) -> Unit = {}): String
}

class Ollama(address: String, var model: String, private val key: String = "") : Model {
    val base = normalise(address)
    @Volatile private var plainThinking = false

    private fun open(path: String, body: JSONObject?, readTimeout: Int, cancel: Cancel?): HttpURLConnection {
        if (base.isEmpty()) throw OllamaError("The Ollama address is not set.")
        val c = URL(base + path).openConnection() as HttpURLConnection
        cancel?.attach(c)
        c.connectTimeout = 4000; c.readTimeout = readTimeout
        c.setRequestProperty("Accept", "application/json")
        if (key.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $key")
        if (body != null) {
            val bytes = body.toString().toByteArray()
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json"); c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
        }
        if (c.responseCode !in 200..299) {
            val text = runCatching { c.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
            val why = runCatching { JSONObject(text).getString("error") }.getOrDefault("Ollama answered with code ${c.responseCode}.")
            throw OllamaError(why, c.responseCode)
        }
        return c
    }

    private fun <T> guarded(cancel: Cancel? = null, work: () -> T): T = try { work() } catch (e: IOException) {
        throw OllamaError(if (cancel?.cancelled == true) "Stopped." else "Cannot reach Ollama at $base. Check that the PC is on, Ollama is running, and both are on the same Wi-Fi.")
    }

    fun models(): List<ModelInfo> = guarded {
        val list = JSONObject(open("/api/tags", null, 8000, null).inputStream.bufferedReader().use { it.readText() }).optJSONArray("models") ?: JSONArray()
        (0 until list.length()).map { list.getJSONObject(it) }.map { ModelInfo(it.getString("name"), it.optLong("size")) }.filter { "embed" !in it.name && !it.name.startsWith("bge-") }.sortedBy { it.bytes }
    }

    /** The first bytes can take a while when the model is still being loaded, so the read limit is long and callers use [cancel]. */
    override fun chat(messages: List<Message>, maxTokens: Int, temperature: Double, cancel: Cancel, onPiece: (String) -> Unit): String = guarded(cancel) {
        val body = JSONObject().put("model", model).put("stream", true).put("keep_alive", "60m")
            .put("messages", JSONArray(messages.map { JSONObject().put("role", it.role).put("content", it.content) }))
            // The context size must stay the same in every call. Ollama reloads the model when it changes.
            .put("options", JSONObject().put("num_predict", maxTokens).put("temperature", temperature).put("num_ctx", CONTEXT).put("repeat_penalty", 1.1))
        if (!plainThinking) body.put("think", false)
        val c = try { open("/api/chat", body, 240_000, cancel) } catch (e: OllamaError) {
            if (e.code != 400 || plainThinking || "think" !in e.message.orEmpty()) throw e
            plainThinking = true; body.remove("think"); open("/api/chat", body, 240_000, cancel)
        }
        val out = StringBuilder()
        c.inputStream.bufferedReader().use { reader ->
            while (!cancel.cancelled) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val event = JSONObject(line)
                if (event.has("error")) throw OllamaError(event.getString("error"))
                val piece = event.optJSONObject("message")?.optString("content").orEmpty()
                if (piece.isNotEmpty()) { out.append(piece); onPiece(piece) }
                if (event.optBoolean("done")) break
            }
        }
        if (cancel.cancelled) throw OllamaError("Stopped.")
        out.toString()
    }

    /** Downloads a model on the PC. */
    fun pull(name: String, cancel: Cancel, onProgress: (String) -> Unit) = guarded(cancel) {
        open("/api/pull", JSONObject().put("model", name).put("stream", true), 240_000, cancel).inputStream.bufferedReader().use { r ->
            while (true) {
                val e = JSONObject(r.readLine() ?: break)
                if (e.has("error")) throw OllamaError(e.getString("error"))
                val total = e.optLong("total")
                onProgress(if (total > 0) "${100 * e.optLong("completed") / total}% of ${"%.1f".format(total / 1e9)} GB" else e.optString("status"))
            }
        }
    }

    /** Milliseconds to the first words, with the model already loaded. */
    fun measure(): Long {
        chat(listOf(Message("user", "Say ok.")), 2, 0.0)
        val start = System.nanoTime(); var first = 0L
        chat(listOf(Message("system", "Answer in one short sentence."), Message("user", "What is a database?")), 24, 0.0) { if (first == 0L) first = System.nanoTime() - start }
        return first / 1_000_000
    }

    companion object {
        const val CONTEXT = 4096
        const val PORT = 11434
        const val SUGGESTED = "gemma4:e2b"

        fun normalise(address: String): String {
            var a = address.trim().trimEnd('/').removeSuffix("/api")
            if (a.isEmpty()) return ""
            if (!a.contains("://")) a = "http://$a"
            val rest = a.substringAfter("://")
            return if (a.startsWith("http://") && !rest.substringAfterLast(']').contains(':') && !rest.contains('/')) "$a:$PORT" else a
        }

        /** Looks for Ollama on the phone's own Wi-Fi network. [ip] is the phone's address, such as 192.168.1.7. */
        fun find(ip: String): List<String> {
            val prefix = ip.substringBeforeLast('.', "").ifEmpty { return emptyList() }
            val pool = Executors.newFixedThreadPool(48)
            val found = java.util.Collections.synchronizedList(ArrayList<String>())
            for (n in 1..254) pool.execute {
                val host = "$prefix.$n"
                val open = runCatching { Socket().use { it.connect(InetSocketAddress(host, PORT), 700) } }.isSuccess
                if (open && runCatching { Ollama(host, "").models() }.isSuccess) found.add(host)
            }
            pool.shutdown(); pool.awaitTermination(20, TimeUnit.SECONDS)
            return found.sorted()
        }
    }
}
