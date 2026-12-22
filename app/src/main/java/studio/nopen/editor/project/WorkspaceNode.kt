package studio.nopen.editor.project

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal interface WorkspaceNode {
    val name: String
    val isDirectory: Boolean
    val writable: Boolean
    val lastModified: Long
    fun child(name: String): WorkspaceNode?
    fun children(): List<WorkspaceNode>
    fun createDirectory(name: String): WorkspaceNode
    fun createFile(name: String): WorkspaceNode
    val canRename: Boolean
    val canDelete: Boolean
    fun rename(name: String): WorkspaceNode
    fun delete()
    fun openRead(): InputStream
    fun readText(): String = openRead().use { it.readSource() }
    fun writeText(text: String, expected: String) = writeBinary(encodeSource(text), encodeSource(expected))
    fun writeBinary(bytes: ByteArray, expected: ByteArray)
}

internal class LocalNode(private val file: File, private val root: File = file) : WorkspaceNode {
    override val name get() = file.name
    override val isDirectory get() = Files.isDirectory(checked(file).toPath(), NOFOLLOW_LINKS)
    override val writable get() = checked(file).canWrite()
    override val lastModified get() = checked(file).lastModified()
    override val canRename get() = file != root && file.parentFile?.canWrite() == true
    override val canDelete get() = canRename

    override fun rename(name: String): WorkspaceNode {
        require(isWorkspaceName(name)) { "Geçersiz dosya veya klasör adı." }
        if (!canRename) throw IOException("Öğe yeniden adlandırılamıyor.")
        val target = checked(File(file.parentFile, name))
        synchronized(writeLock) { Files.move(checked(file).toPath(), target.toPath()) }
        return LocalNode(target, root)
    }

    override fun delete() {
        if (!canDelete) throw IOException("Öğe silinemiyor.")
        synchronized(writeLock) {
            Files.walk(checked(file).toPath()).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
            }
        }
    }

    override fun child(name: String): LocalNode? {
        val target = namedChild(name)
        return if (Files.exists(target.toPath(), NOFOLLOW_LINKS)) LocalNode(target, root) else null
    }

    override fun children() = (checked(file).listFiles() ?: throw IOException("Dizin okunamadı."))
        .filter { isWorkspaceName(it.name) && !Files.isSymbolicLink(it.toPath()) }
        .map { LocalNode(it, root) }

    override fun createDirectory(name: String): WorkspaceNode {
        val directory = namedChild(name)
        Files.createDirectory(directory.toPath())
        return LocalNode(directory, root)
    }

    override fun createFile(name: String): WorkspaceNode {
        val target = namedChild(name)
        Files.createFile(target.toPath())
        return LocalNode(target, root)
    }

    override fun openRead(): InputStream = Files.newInputStream(checked(file).toPath(), NOFOLLOW_LINKS)

    override fun writeBinary(bytes: ByteArray, expected: ByteArray) {
        synchronized(writeLock) {
            val target = checked(file)
            if (!Files.isRegularFile(target.toPath(), NOFOLLOW_LINKS)) throw SourceConflict()
            atomicWrite(target, bytes) {
                val same = openRead().use { stream -> stream.sameBytes(expected) }
                if (!same) throw SourceConflict()
            }
        }
    }

    private fun namedChild(name: String): File {
        require(isWorkspaceName(name)) { "Geçersiz dosya veya klasör adı." }
        if (!isDirectory) throw IOException("Üst dizin bulunamadı.")
        return checked(File(file, name))
    }

    private fun checked(target: File): File {
        val base = root.absoluteFile.toPath().normalize()
        val path = target.absoluteFile.toPath().normalize()
        if (!path.startsWith(base)) throw IOException("Proje dışındaki yola erişilemez.")
        var component = base
        if (Files.isSymbolicLink(component)) throw IOException("Sembolik bağlantı açılamaz.")
        for (name in base.relativize(path)) {
            component = component.resolve(name)
            if (Files.isSymbolicLink(component)) throw IOException("Sembolik bağlantı açılamaz.")
        }
        return target
    }

    private companion object {
        val writeLock = Any()
    }
}

internal class DocumentNode private constructor(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val writeGranted: Boolean,
    override val name: String,
    override val isDirectory: Boolean,
    private val flags: Int,
    override val lastModified: Long,
    private val createdHere: Boolean = false,
) : WorkspaceNode {
    override val writable: Boolean
        get() {
            val requiredFlag = if (isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
            return writeGranted && flags and requiredFlag != 0
        }

    override val canRename get() = writeGranted && flags and Document.FLAG_SUPPORTS_RENAME != 0
    override val canDelete get() = writeGranted && flags and Document.FLAG_SUPPORTS_DELETE != 0

    override fun rename(name: String): WorkspaceNode {
        require(isWorkspaceName(name)) { "Geçersiz dosya veya klasör adı." }
        if (!canRename) throw IOException("Sağlayıcı yeniden adlandırmayı desteklemiyor.")
        val result = DocumentsContract.renameDocument(resolver, uri, name) ?: throw IOException("Ad değiştirilemedi.")
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getDocumentId(result))
        return query(resolver, documentUri, writeGranted).single()
    }

    override fun delete() {
        if (!canDelete || !DocumentsContract.deleteDocument(resolver, uri)) throw IOException("Öğe silinemedi.")
    }

    override fun child(name: String): WorkspaceNode? {
        require(isWorkspaceName(name)) { "Geçersiz dosya veya klasör adı." }
        val matches = children().filter { it.name == name }
        if (matches.size > 1) throw IOException("Bu adla birden fazla öğe var. Dosya seçimi belirsiz.")
        return matches.singleOrNull()
    }

    override fun children(): List<WorkspaceNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        return query(resolver, childrenUri, writeGranted).filter { isWorkspaceName(it.name) }
    }

    override fun createDirectory(name: String) = create(name, Document.MIME_TYPE_DIR)

    override fun createFile(name: String) = create(name, "application/octet-stream")

    private fun create(name: String, mimeType: String): WorkspaceNode {
        if (!writable) throw IOException("Bu klasör salt okunur.")
        val existing = children()
        require(isWorkspaceName(name)) { "Geçersiz dosya veya klasör adı." }
        if (existing.any { it.name == name }) throw IOException("Bu ad zaten kullanılıyor.")
        val created = DocumentsContract.createDocument(resolver, uri, mimeType, name)
            ?: throw IOException("Öğe oluşturulamadı.")
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getDocumentId(created))
        if (existing.any { (it as DocumentNode).uri == documentUri }) throw IOException("Sağlayıcı mevcut bir dosya döndürdü.")
        val node = query(resolver, documentUri, writeGranted).single()
        if (node.name != name) throw IOException("Sağlayıcı dosya adını değiştirdi. Yeni öğe doğrulanamadı.")
        return DocumentNode(resolver, documentUri, writeGranted, node.name, node.isDirectory, node.flags,
            node.lastModified, createdHere = true)
    }

    override fun openRead(): InputStream =
        resolver.openInputStream(uri) ?: throw IOException("Dosya okunamadı.")

    fun isSameDocument(other: Uri): Boolean = other.authority == uri.authority &&
        runCatching { DocumentsContract.getDocumentId(other) == DocumentsContract.getDocumentId(uri) }.getOrDefault(false)

    override fun writeBinary(bytes: ByteArray, expected: ByteArray) {
        // SAF has no portable atomic replace. Only populate a file just created by this operation.
        if (!createdHere || expected.isNotEmpty()) throw IOException("Bu sağlayıcıda mevcut dosya üzerine yazılamaz.")
        writeNewBytes(resolver, uri, bytes)
    }

    companion object {
        private val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_LAST_MODIFIED,
        )

        fun open(resolver: ContentResolver, treeUri: Uri, writeGranted: Boolean): WorkspaceNode {
            val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            return query(resolver, root, writeGranted).single().also {
                if (!it.isDirectory) throw IOException("Seçilen öğe klasör değil.")
            }
        }

        private fun query(resolver: ContentResolver, uri: Uri, writeGranted: Boolean): List<DocumentNode> {
            val nodes = mutableListOf<DocumentNode>()
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    nodes += DocumentNode(
                        resolver, DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0)),
                        writeGranted, cursor.getString(1), cursor.getString(2) == Document.MIME_TYPE_DIR,
                        cursor.getInt(3), cursor.getLong(4),
                    )
                }
            } ?: throw IOException("Dizin okunamadı.")
            return nodes
        }
    }
}

internal fun writeNewDocument(resolver: ContentResolver, uri: Uri, text: String) =
    writeNewBytes(resolver, uri, encodeSource(text))

private fun writeNewBytes(resolver: ContentResolver, uri: Uri, bytes: ByteArray) {
    requireEmptyTarget(resolver, uri)
    val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Kopya yazılamadı.")
    output.use { it.write(bytes) }
    if (resolver.openInputStream(uri)?.use { it.sameBytes(bytes) } != true) {
        throw IOException("Sağlayıcı kopyayı doğrulayamadı. Özgün içerik korundu.")
    }
}

internal fun requireEmptyTarget(resolver: ContentResolver, uri: Uri) {
    val empty = resolver.openInputStream(uri)?.use { it.read() == -1 } ?: throw IOException("Hedef okunamadı.")
    if (!empty) throw IOException("Hedef boş değil. Üzerine yazılmadı.")
}

private fun InputStream.sameBytes(expected: ByteArray): Boolean {
    val chunk = ByteArray(8192)
    var offset = 0
    while (true) {
        val length = read(chunk)
        if (length < 0) return offset == expected.size
        if (length > expected.size - offset) return false
        for (i in 0 until length) if (chunk[i] != expected[offset + i]) return false
        offset += length
    }
}
