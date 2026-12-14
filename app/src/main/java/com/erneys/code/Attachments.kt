package com.erneys.code

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream

@Serializable
data class Attachment(val id: String, val name: String, val mime: String, val bytes: Long) {
    val image get() = mime.startsWith("image/")
}
@Serializable
data class PromptImage(val mime: String, val base64: String)

private const val TEXT_LIMIT = 192_000
private const val IMAGE_LIMIT = 12 * 1024 * 1024
private val textTypes = setOf("txt", "md", "json", "xml", "yml", "yaml", "csv", "kt", "kts", "java", "cs", "py",
    "js", "ts", "tsx", "jsx", "html", "css", "sql", "toml", "ini", "properties", "sh", "rs", "go", "c", "h", "cpp",
    "log", "diff", "patch", "shader", "hlsl", "gradle", "cfg", "sln", "gitattributes", "gitignore")

internal fun acceptsText(mime: String, name: String): Boolean = mime.startsWith("text/") ||
    mime in setOf("application/json", "application/xml", "application/yaml", "application/javascript") ||
    name.substringAfterLast('.', "").lowercase() in textTypes

internal fun bounded(input: InputStream, limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= limit) { "Attachment exceeds the size limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

class AttachmentStore(private val context: Context) {
    private val directory = File(context.filesDir, "ai-attachments")
    fun file(entry: Attachment): File {
        require(entry.id.matches(Regex("[a-f0-9-]{36}"))) { "Invalid attachment reference" }
        return File(directory, entry.id)
    }

    fun fromUri(uri: Uri): Attachment {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Document"
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val image = mime in setOf("image/png", "image/jpeg", "image/webp")
        val pdf = mime == "application/pdf" || name.endsWith(".pdf", ignoreCase = true)
        require(image || pdf || acceptsText(mime, name)) { "Unsupported attachment format" }
        val bytes = resolver.openInputStream(uri)?.use { bounded(it, if (image) IMAGE_LIMIT else if (pdf) 5 * 1024 * 1024 else TEXT_LIMIT) }
            ?: error("Attachment unavailable")
        return when {
            image -> photo(name, bytes)
            pdf -> text(name, pdfText(bytes), "application/pdf")
            else -> text(name, Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString(), mime)
        }
    }

    private fun pdfText(bytes: ByteArray): String {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
        return com.tom_roush.pdfbox.pdmodel.PDDocument.load(bytes).use { document ->
            require(!document.isEncrypted && document.numberOfPages in 1..20) { "PDF needs 1–20 unencrypted pages" }
            val result = StringBuilder()
            val output = object : java.io.Writer() {
                override fun write(chars: CharArray, offset: Int, length: Int) {
                    require(result.length + length <= TEXT_LIMIT / 2) { "Attachment exceeds the size limit" }
                    result.append(chars, offset, length)
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
            com.tom_roush.pdfbox.text.PDFTextStripper().writeText(document, output)
            result.toString().also { require(it.isNotBlank()) { "The PDF has no extractable text" } }
        }
    }

    fun text(name: String, content: String, mime: String = "text/plain"): Attachment {
        require('\u0000' !in content) { "Binary files cannot be attached as text" }
        val bytes = content.toByteArray()
        require(bytes.size <= TEXT_LIMIT) { "Attachment exceeds the size limit" }
        return write(name, mime.ifBlank { "text/plain" }, bytes)
    }

    fun photo(name: String, bytes: ByteArray): Attachment {
        require(bytes.size <= IMAGE_LIMIT) { "Attachment exceeds the size limit" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..16000 && bounds.outHeight in 1..16000 &&
            bounds.outMimeType in setOf("image/png", "image/jpeg", "image/webp")) { "Unsupported attachment format" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: error("Attachment unavailable")
        val result = java.io.ByteArrayOutputStream()
        try { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 86, result)) } finally { bitmap.recycle() }
        return write(name.substringBeforeLast('.').ifBlank { "Photo" } + ".jpg", "image/jpeg", result.toByteArray())
    }

    private fun write(name: String, mime: String, bytes: ByteArray): Attachment {
        check(directory.isDirectory || directory.mkdirs())
        val entry = Attachment(id(), name.take(160), mime, bytes.size.toLong())
        file(entry).writeBytes(bytes)
        return entry
    }

    fun context(entries: List<Attachment>, limit: Int): String {
        val result = StringBuilder()
        entries.filterNot(Attachment::image).forEach { entry ->
            val file = file(entry)
            require(file.isFile) { "Attachment unavailable" }
            result.append("\n\n--- Attachment: ").append(entry.name).append(" ---\n")
            result.append(file.readText())
            require(roughTokens(result.toString()) <= limit) { "Attachments exceed the context budget" }
        }
        return result.toString()
    }

    fun images(entries: List<Attachment>): List<PromptImage> = entries.filter(Attachment::image).map { entry ->
        val file = file(entry)
        require(file.isFile && file.length() <= IMAGE_LIMIT) { "Attachment unavailable" }
        PromptImage(entry.mime, android.util.Base64.encodeToString(file.readBytes(), android.util.Base64.NO_WRAP))
    }
}

internal fun attachmentList(value: String): List<Attachment> =
    runCatching { json.decodeFromString<List<Attachment>>(value) }.getOrDefault(emptyList()).take(4)
        .filter { it.id.matches(Regex("[a-f0-9-]{36}")) && it.bytes in 0..IMAGE_LIMIT }
