package app.quickanswer.core

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

class UnreadableDocument(message: String) : Exception(message)

/** Reads text out of Word, PowerPoint, HTML and plain text files. PDF is read by the Android side, which has the PDF library. */
object Documents {
    const val MAX_BYTES = 25 * 1024 * 1024
    private const val MAX_PART = 40 * 1024 * 1024

    fun kind(name: String, head: ByteArray): String = when {
        head.size > 4 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-" -> "pdf"
        head.size > 3 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> if (name.lowercase().endsWith(".pptx")) "pptx" else "docx"
        name.lowercase().matches(Regex(".*\\.html?$")) -> "html"
        else -> "text"
    }

    fun read(name: String, bytes: ByteArray): String {
        val text = when (kind(name, bytes.copyOf(minOf(8, bytes.size)))) {
            "pdf" -> throw UnreadableDocument("PDF needs the PDF reader")
            "docx", "pptx" -> office(bytes)
            "html" -> html(decode(bytes))
            else -> plain(name, bytes)
        }
        return tidy(text).ifBlank { throw UnreadableDocument("No text was found in $name. If it is a scan, please type or paste the notes.") }
    }

    fun readAll(input: InputStream, limit: Int = MAX_BYTES): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer); if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > limit) throw UnreadableDocument("The file is too big. The limit is ${limit / 1024 / 1024} MB.")
        }
    }

    private fun plain(name: String, bytes: ByteArray): String {
        if (bytes.take(2000).count { it == 0.toByte() } > 20 && !hasMark(bytes)) throw UnreadableDocument("$name is not a type that can be read. Use PDF, Word (.docx), PowerPoint (.pptx), HTML or text.")
        return decode(bytes)
    }

    private fun hasMark(b: ByteArray) = b.size > 1 && ((b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) || (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()))
    private fun decode(b: ByteArray): String = (if (hasMark(b)) String(b, Charsets.UTF_16) else String(b, Charsets.UTF_8)).removePrefix("\uFEFF")

    private fun office(bytes: ByteArray): String {
        val parts = java.util.TreeMap<String, String>(compareBy<String>({ Regex("\\d+").find(it)?.value?.toInt() ?: 0 }, { it }))
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name == "word/document.xml" || Regex("ppt/slides/slide\\d+\\.xml").matches(e.name)) parts[e.name] = String(readAll(zip, MAX_PART), Charsets.UTF_8)
            }
        }
        if (parts.isEmpty()) throw UnreadableDocument("This file is not a Word or PowerPoint document.")
        return parts.values.joinToString("\n\n") { xml ->
            unescape(xml.replace(Regex("<(w:tab|w:br|a:br)\\b[^>]*/>"), " ").replace(Regex("</w:tc>"), " | ").replace(Regex("</(w:p|a:p|w:tr)>"), "\n").replace(Regex("<[^>]+>"), ""))
                .replace(Regex("\n \\| "), " | ")
        }
    }

    private fun html(s: String) = unescape(s.replace(Regex("(?is)<(script|style|head)\\b.*?</\\1>"), " ").replace(Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|tr)>"), "\n").replace(Regex("<[^>]+>"), " "))

    private fun unescape(s: String) = Regex("&#(x?)([0-9a-fA-F]+);").replace(s) { m ->
        runCatching { String(Character.toChars(m.groupValues[2].toInt(if (m.groupValues[1].isEmpty()) 10 else 16))) }.getOrDefault(" ")
    }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    fun tidy(s: String) = s.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ').replace("\u0000", "").replace(Regex("[ \\t]+"), " ").replace(Regex(" *\\n *"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
}
