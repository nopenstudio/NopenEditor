package studio.nopen.editor.project

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal object ProjectArchive {
    private const val MAX_ENTRIES = 10_000
    private const val MAX_DEPTH = 64
    private const val MAX_BYTES = 128L * 1024 * 1024

    fun write(root: WorkspaceNode, output: OutputStream, drafts: Map<String, String> = emptyMap()) {
        var written = 0L
        val names = mutableSetOf<String>()
        ZipOutputStream(output).use { zip ->
            fun walk(folder: WorkspaceNode, parent: String, depth: Int) {
                if (depth > MAX_DEPTH) throw IOException("Proje dizin derinliği sınırı aşıldı.")
                for (node in folder.children().sortedBy { it.name }) {
                    if (!isWorkspaceName(node.name)) throw IOException("Arşive eklenemeyen dosya adı: ${node.name}")
                    val path = parent + node.name
                    if (!names.add(path) || names.size > MAX_ENTRIES) throw IOException("Geçersiz veya çok büyük proje ağacı.")
                    zip.putNextEntry(ZipEntry(if (node.isDirectory) "$path/" else path))
                    if (!node.isDirectory) {
                        val text = drafts[path]
                        val input = if (text == null) node.openRead() else encodeSource(text).inputStream()
                        written += input.use { it.copyBounded(zip, MAX_BYTES - written) }
                    }
                    zip.closeEntry()
                    if (node.isDirectory) walk(node, "$path/", depth + 1)
                }
            }
            walk(root, "", 0)
        }
    }

    /** [directory] is a freshly created private staging directory. */
    fun extract(input: InputStream, directory: File): File {
        require(directory.isDirectory && directory.list().orEmpty().isEmpty()) { "Arşiv hedefi boş olmalı." }
        val root = directory.toPath().toAbsolutePath().normalize()
        val seen = mutableSetOf<String>()
        var written = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = if (entry.isDirectory) entry.name.removeSuffix("/") else entry.name
                val parts = path.split('/')
                if (parts.size > MAX_DEPTH || !parts.all(::isWorkspaceName) ||
                    parts.first().contains(':') || !seen.add(path) || seen.size > MAX_ENTRIES) {
                    throw IOException("Güvensiz veya yinelenen ZIP yolu: ${entry.name}")
                }
                val destination = root.resolve(path).normalize()
                if (!destination.startsWith(root) || destination == root) throw IOException("ZIP yolu proje dışına çıkıyor.")
                if (entry.isDirectory) {
                    Files.createDirectories(destination)
                    if (zip.read() != -1) throw IOException("ZIP klasör kaydı veri içeriyor.")
                } else {
                    Files.createDirectories(destination.parent)
                    val target = Files.createFile(destination)
                    written += Files.newOutputStream(target).use { zip.copyBounded(it, MAX_BYTES - written) }
                }
                zip.closeEntry()
            }
        }
        val direct = File(directory, ProjectManifest.FILE_NAME)
        if (direct.isFile) return directory
        val wrapped = directory.listFiles()?.singleOrNull()?.takeIf { it.isDirectory }
        return wrapped?.takeIf { File(it, ProjectManifest.FILE_NAME).isFile }
            ?: throw IOException("ZIP içinde ${ProjectManifest.FILE_NAME} bulunamadı.")
    }
}

internal fun InputStream.copyBounded(output: OutputStream, limit: Long): Long {
    val bytes = ByteArray(16 * 1024)
    var copied = 0L
    while (true) {
        val size = read(bytes)
        if (size < 0) return copied
        if (size > limit - copied) throw IOException("Aktarım boyutu sınırı aşıldı.")
        output.write(bytes, 0, size)
        copied += size
    }
}

internal fun WorkspaceNode.readBinary(limit: Int = 16 * 1024 * 1024): ByteArray =
    openRead().use { input -> ByteArrayOutputStream().use { buffer -> input.copyBounded(buffer, limit.toLong()); buffer.toByteArray() } }
