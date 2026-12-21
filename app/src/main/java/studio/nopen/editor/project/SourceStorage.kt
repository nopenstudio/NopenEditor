package studio.nopen.editor.project

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val MAX_SOURCE_BYTES = 1024 * 1024
internal class SourceConflict : IOException("Dosya açıldıktan sonra değişti. Taslağınız korundu. Bir kopya kaydedebilirsiniz.")

internal fun InputStream.readSource(limit: Int = MAX_SOURCE_BYTES): String {
    val output = java.io.ByteArrayOutputStream(minOf(limit, 8192))
    val chunk = ByteArray(8192)
    while (true) {
        val count = read(chunk)
        if (count < 0) break
        if (count > limit - output.size()) throw IOException("Dosya düzenleme sınırını aşıyor (1 MiB).")
        output.write(chunk, 0, count)
    }
    val bytes = output.toByteArray()
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    } catch (error: CharacterCodingException) {
        throw IOException("Dosya geçerli UTF-8 değil. Özgün içerik korundu.", error)
    }
}

internal fun encodeSource(text: String): ByteArray {
    if (text.length > MAX_SOURCE_BYTES) throw IOException("Dosya düzenleme sınırını aşıyor (1 MiB).")
    val buffer = try {
        Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text))
    } catch (error: CharacterCodingException) {
        throw IOException("İçerik geçerli UTF-8 olarak kaydedilemedi.", error)
    }
    if (buffer.remaining() > MAX_SOURCE_BYTES) throw IOException("Dosya düzenleme sınırını aşıyor (1 MiB).")
    return ByteArray(buffer.remaining()).also { buffer.get(it) }
}

internal fun atomicWrite(target: File, bytes: ByteArray, beforeReplace: () -> Unit = {}) {
    val staging = File.createTempFile(".nopen-", ".tmp", target.parentFile)
    try {
        staging.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        beforeReplace()
        Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        staging.delete()
    }
}

internal fun editorText(raw: String) = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')

internal fun sourceText(baseline: String, edited: String): String {
    val original = editorText(baseline)
    if (original == edited) return baseline
    val body = baseline.removePrefix("\uFEFF")
    val bom = if (baseline.startsWith('\uFEFF')) "\uFEFF" else ""
    val lineEnd = Regex("\\r\\n|\\r|\\n")
    val newline = lineEnd.find(body)?.value ?: "\n"
    val prefix = original.commonPrefixWith(edited).length
    val suffix = minOf(original.commonSuffixWith(edited).length, original.length - prefix, edited.length - prefix)
    val from = rawOffset(body, prefix)
    val until = rawOffset(body, original.length - suffix)
    val replacement = edited.substring(prefix, edited.length - suffix)
    val previousEndings = lineEnd.findAll(body.substring(from, until)).iterator()
    val updated = buildString {
        append(bom)
        append(body, 0, from)
        for (char in replacement) {
            if (char == '\n') append(if (previousEndings.hasNext()) previousEndings.next().value else newline)
            else append(char)
        }
        append(body, until, body.length)
    }
    return updated
}

private fun rawOffset(text: String, normalizedOffset: Int): Int {
    var index = 0
    repeat(normalizedOffset) {
        if (text[index] == '\r' && text.getOrNull(index + 1) == '\n') index++
        index++
    }
    return index
}

internal data class Draft(val workspaceId: String, val path: String, val baseline: String, val text: String)

internal class DraftStore(private val directory: File) {
    private fun file(id: String, path: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$id\u0000$path".toByteArray())
        return File(directory, digest.joinToString("") { "%02x".format(it.toInt() and 255) } + ".json")
    }

    fun read(id: String, path: String): Draft? {
        val target = file(id, path)
        return if (target.exists()) read(target).also { check(it.workspaceId == id && it.path == path) } else null
    }

    fun write(draft: Draft) {
        encodeSource(sourceText(draft.baseline, draft.text))
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Taslak dizini açılamadı.")
        val json = JSONObject().put("workspace", draft.workspaceId).put("path", draft.path)
            .put("baseline", draft.baseline).put("text", draft.text)
        atomicWrite(file(draft.workspaceId, draft.path), json.toString().toByteArray(Charsets.UTF_8))
    }

    fun remove(id: String, path: String) {
        Files.deleteIfExists(file(id, path).toPath())
    }

    fun paths(): List<Pair<String, String>> = directory.listFiles().orEmpty()
        .filter { it.extension == "json" }.mapNotNull { target ->
            runCatching { read(target).let { it.workspaceId to it.path } }.getOrNull()
        }

    private fun read(file: File): Draft {
        // JSON escapes control characters, so its size can exceed two source snapshots.
        val json = JSONObject(file.inputStream().use { it.readSource(12 * MAX_SOURCE_BYTES + 8192) })
        return Draft(json.getString("workspace"), json.getString("path"), json.getString("baseline"), json.getString("text"))
    }
}
