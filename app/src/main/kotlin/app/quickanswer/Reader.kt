package app.quickanswer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.quickanswer.core.Documents
import app.quickanswer.core.UnreadableDocument
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper

/** Reads a file the user picked. Call it away from the screen thread. */
object Reader {
    fun name(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "document"

    fun read(context: Context, uri: Uri): String {
        val name = name(context, uri)
        val bytes = (context.contentResolver.openInputStream(uri) ?: throw UnreadableDocument("Could not open $name.")).use { Documents.readAll(it) }
        if (Documents.kind(name, bytes.copyOf(minOf(8, bytes.size))) != "pdf") return Documents.read(name, bytes)
        PDFBoxResourceLoader.init(context.applicationContext)
        val text = try {
            PDDocument.load(bytes, "", null, null, MemoryUsageSetting.setupMixed(32L * 1024 * 1024)).use { PDFTextStripper().apply { sortByPosition = true }.getText(it) }
        } catch (e: InvalidPasswordException) { throw UnreadableDocument("$name has a password. Please remove it and try again.") }
        return Documents.tidy(text).ifBlank { throw UnreadableDocument("$name has only pictures, no text. Please type or paste the notes.") }
    }
}
