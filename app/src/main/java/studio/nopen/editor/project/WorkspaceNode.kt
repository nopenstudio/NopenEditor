package studio.nopen.editor.project

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal interface WorkspaceNode {
    val name: String
    val isDirectory: Boolean
    val writable: Boolean
    val lastModified: Long
    fun child(name: String): WorkspaceNode?
    fun children(): List<WorkspaceNode>
    fun createDirectory(name: String): WorkspaceNode
    fun createFile(name: String): WorkspaceNode
    fun readText(): String
    fun writeText(text: String)
}

internal class LocalNode(private val file: File) : WorkspaceNode {
    override val name get() = file.name
    override val isDirectory get() = file.isDirectory
    override val writable get() = file.canWrite()
    override val lastModified get() = file.lastModified()
    override fun child(name: String) = File(file, name).takeIf(File::exists)?.let(::LocalNode)
    override fun children() = (file.listFiles() ?: throw IOException("Dizin okunamadı.")).map(::LocalNode)

    override fun createDirectory(name: String): WorkspaceNode {
        val directory = File(file, name)
        if (!directory.mkdir()) throw IOException("Dizin oluşturulamadı.")
        return LocalNode(directory)
    }

    override fun createFile(name: String): WorkspaceNode {
        val target = File(file, name)
        if (!target.createNewFile()) throw IOException("Dosya zaten var.")
        return LocalNode(target)
    }

    override fun readText() = file.readText()

    override fun writeText(text: String) {
        val staging = File.createTempFile(".nopen-", ".tmp", file.parentFile)
        try {
            staging.writeText(text)
            Files.move(staging.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staging.delete()
        }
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
) : WorkspaceNode {
    override val writable: Boolean
        get() {
            val requiredFlag = if (isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
            return writeGranted && flags and requiredFlag != 0
        }

    override fun child(name: String) = children().firstOrNull { it.name == name }

    override fun children(): List<WorkspaceNode> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        return query(resolver, childrenUri, writeGranted)
    }

    override fun createDirectory(name: String) = create(name, Document.MIME_TYPE_DIR)

    override fun createFile(name: String) = create(name, "application/octet-stream")

    private fun create(name: String, mimeType: String): WorkspaceNode {
        val created = DocumentsContract.createDocument(resolver, uri, mimeType, name)
            ?: throw IOException("Öğe oluşturulamadı.")
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getDocumentId(created))
        return query(resolver, documentUri, writeGranted).single()
    }

    override fun readText(): String =
        resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw IOException("Dosya okunamadı.")

    override fun writeText(text: String) {
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Dosya kaydedilemedi.")
        stream.bufferedWriter().use { it.write(text) }
    }

    companion object {
        private val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS,
            Document.COLUMN_LAST_MODIFIED,
        )

        fun open(resolver: ContentResolver, treeUri: Uri, writeGranted: Boolean): WorkspaceNode {
            val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            return query(resolver, root, writeGranted).single()
        }

        private fun query(resolver: ContentResolver, uri: Uri, writeGranted: Boolean): List<WorkspaceNode> {
            val nodes = mutableListOf<WorkspaceNode>()
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                    nodes += DocumentNode(
                        resolver, documentUri, writeGranted, cursor.getString(1),
                        cursor.getString(2) == Document.MIME_TYPE_DIR, cursor.getInt(3), cursor.getLong(4),
                    )
                }
            } ?: throw IOException("Dizin okunamadı.")
            return nodes
        }
    }
}
