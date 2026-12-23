package studio.nopen.runner

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import studio.nopen.editor.runtime.RuntimeLink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal data class AppDocument(
    val uri: Uri,
    val name: String,
    val libraries: List<Uri> = emptyList(),
    val workers: Map<String, Uri> = emptyMap(),
    val generated: Map<String, GeneratedLibraries> = emptyMap(),
)
internal data class GeneratedLibraries(val index: Uri, val versions: Map<String, List<Uri>>)
internal data class PackageFiles(val app: ByteArray, val libraries: List<ByteArray>, val workers: Map<String, ByteArray> = emptyMap())

internal class Packages(private val resolver: ContentResolver) {
    fun fromUri(uri: Uri, libraries: List<Uri> = emptyList(), workers: Map<String, Uri> = emptyMap()): AppDocument {
        requireContent(uri)
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: throw IOException("Dosyanın adı okunamadı.")
        if (!name.endsWith(".app", ignoreCase = true)) throw IOException("Bir NopenScript .app dosyası seçin.")
        require(workers.size <= 16 && workers.keys.all(RuntimeLink::validWorkerName))
        workers.values.forEach(::requireContent)
        return AppDocument(uri, name, libraries, workers)
    }

    fun scan(tree: Uri): List<AppDocument> {
        requireContent(tree)
        val root = DocumentsContract.getTreeDocumentId(tree)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val queue = ArrayDeque<Folder>()
        queue.add(Folder(root))
        val visited = HashSet<String>()
        val apps = mutableListOf<Entry>()
        val libraries = mutableMapOf<String, MutableList<Uri>>()
        val directories = mutableMapOf<String, MutableMap<String, String>>()
        val indexes = mutableMapOf<String, Uri>()
        var count = 0
        while (queue.isNotEmpty()) {
            val folder = queue.removeFirst()
            if (!visited.add(folder.id)) continue
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder.id)
            val cursor = resolver.query(children, columns, null, null, null)
                ?: throw IOException("Klasör listesi okunamadı.")
            cursor.use {
                while (it.moveToNext()) {
                    if (++count > 4_000) throw IOException("Klasör çok büyük. Daha küçük bir proje klasörü seçin.")
                    val id = it.getString(0)
                    val name = it.getString(1)
                    if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        queue.add(Folder(id, folder.id))
                        directories.getOrPut(folder.id, ::mutableMapOf)[name] = id
                    } else if (name == "current.txt") {
                        indexes[folder.id] = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    } else if (name.endsWith(".app", ignoreCase = true) || name.endsWith(".nbl", ignoreCase = true)) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        if (name.endsWith(".app", ignoreCase = true)) apps += Entry(uri, name, folder)
                        else libraries.getOrPut(folder.id, ::mutableListOf).add(uri)
                    }
                }
            }
        }
        return apps.sortedBy { it.name.lowercase() }.map { entry ->
            val libraryFolders = listOfNotNull(entry.folder.id, entry.folder.parent).mapNotNull { directories[it]?.get("libs") }
            val providers = (libraries[entry.folder.id].orEmpty() + libraryFolders.flatMap { libraries[it].orEmpty() }).distinct()
            val companion = directories[entry.folder.id]?.get("${entry.name}.libraries")
            val generated = directories[companion].orEmpty().mapNotNull { (fingerprint, id) ->
                val index = indexes[id] ?: return@mapNotNull null
                fingerprint to GeneratedLibraries(index, directories[id].orEmpty().mapValues { libraries[it.value].orEmpty() })
            }.toMap()
            val workers = apps.filter { it.folder.id == entry.folder.id && it.uri != entry.uri && RuntimeLink.validWorkerName(it.name) }
            if (workers.map { it.name }.distinct().size != workers.size) throw IOException("Yinelenen işçi paketi adı.")
            AppDocument(entry.uri, entry.name, providers, workers.associate { it.name to it.uri }, generated)
        }
    }

    fun read(document: AppDocument): PackageFiles {
        val app = read(document.uri, RuntimeLink.MAX_PACKAGE_BYTES)
        val generated = document.generated[RuntimeLink.digest(app)]?.let {
            val generation = read(it.index, 128).toString(Charsets.UTF_8)
            it.versions[generation] ?: throw IOException("Derlemenin kitaplık kaydı geçersiz.")
        }.orEmpty()
        val providers = (document.libraries + generated).distinct()
        if (providers.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 .nbl paketi yüklenebilir.")
        var remaining = RuntimeLink.MAX_LIBRARY_BYTES
        val libraries = providers.map { uri ->
            read(uri, minOf(remaining, RuntimeLink.MAX_PACKAGE_BYTES)).also { remaining -= it.size }
        }
        if (document.workers.size > 16) throw IOException("En fazla 16 işçi paketi yüklenebilir.")
        var workerBudget = RuntimeLink.MAX_LIBRARY_BYTES
        val workers = document.workers.mapValues { (_, uri) ->
            read(uri, minOf(workerBudget, RuntimeLink.MAX_PACKAGE_BYTES)).also { workerBudget -= it.size }
        }
        return PackageFiles(app, libraries.distinctBy(RuntimeLink::digest), workers)
    }

    private fun read(uri: Uri, limit: Int): ByteArray {
        requireContent(uri)
        return resolver.openInputStream(uri)?.use { it.readPackage(limit) } ?: throw IOException("Dosya açılamadı.")
    }

    private fun requireContent(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrEmpty()) {
            throw IOException("Android dosya seçicisinden okunabilir bir belge gerekiyor.")
        }
    }

    private data class Folder(val id: String, val parent: String? = null)
    private data class Entry(val uri: Uri, val name: String, val folder: Folder)
}

internal fun InputStream.readPackage(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return output.toByteArray()
        if (read > limit - output.size()) throw IOException("Nopen paketi boyut sınırını aşıyor.")
        output.write(buffer, 0, read)
    }
}
