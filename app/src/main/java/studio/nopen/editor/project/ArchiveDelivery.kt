package studio.nopen.editor.project

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import studio.nopen.editor.runtime.RuntimeLink
import java.io.File
import java.io.IOException

internal class ArchiveDelivery(private val context: Context) {
    private val cache = File(context.cacheDir, "project-exports")

    fun prepare(name: String, write: (File) -> Unit): File {
        require(isWorkspaceName(name))
        val folder = File(cache, java.util.UUID.randomUUID().toString())
        if (!folder.mkdirs()) throw IOException("Dışa aktarma önbelleği açılamadı.")
        val target = File(folder, name)
        try {
            write(target)
            return target
        } catch (failure: Exception) {
            target.delete()
            folder.delete()
            throw failure
        }
    }

    fun restore(path: String): File? = File(path).takeIf {
        it.isFile && it.parentFile?.parentFile?.canonicalFile == cache.canonicalFile
    }

    fun save(resolver: ContentResolver, uri: Uri, file: File) {
        requireEmptyTarget(resolver, uri)
        val output = resolver.openOutputStream(uri, "w") ?: throw IOException("Dışa aktarma hedefi açılamadı.")
        output.use { destination -> file.inputStream().use { it.copyTo(destination) } }
        val reference = checksum(file.inputStream())
        val actual = resolver.openInputStream(uri)?.let(::checksum) ?: throw IOException("Dışa aktarma doğrulanamadı.")
        if (!actual.contentEquals(reference)) throw IOException("Sağlayıcı kaydedilen dosyayı doğrulayamadı.")
    }

    fun forRuntime(name: String, app: ByteArray, libraries: List<ByteArray>, workers: Map<String, ByteArray> = emptyMap()): Intent {
        require(app.size <= RuntimeLink.MAX_PACKAGE_BYTES)
        require(libraries.size <= RuntimeLink.MAX_LIBRARIES)
        val file = prepare(name) { it.writeBytes(app) }
        val folder = checkNotNull(file.parentFile)
        try {
            val appUri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
            val libraryUris = libraries.mapIndexed { index, bytes ->
                require(bytes.size <= RuntimeLink.MAX_PACKAGE_BYTES)
                val library = File(folder, "$index.nbl").apply { writeBytes(bytes) }
                FileProvider.getUriForFile(context, "${context.packageName}.share", library)
            }
            require(workers.size <= 16 && workers.values.sumOf { it.size.toLong() } <= RuntimeLink.MAX_LIBRARY_BYTES)
            val workerUris = workers.mapValues { (workerName, bytes) ->
                require(RuntimeLink.validWorkerName(workerName) && workerName != name && bytes.size <= RuntimeLink.MAX_PACKAGE_BYTES)
                val worker = File(folder, workerName).apply { writeBytes(bytes) }
                FileProvider.getUriForFile(context, "${context.packageName}.share", worker)
            }
            return RuntimeLink.open(appUri, libraryUris, workerUris)
        } catch (failure: Exception) {
            folder.deleteRecursively()
            throw failure
        }
    }

    fun share(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = if (file.extension == "zip") "application/zip" else RuntimeLink.MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, file.name)
    }

    private fun checksum(stream: java.io.InputStream): ByteArray = stream.use {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(16384)
        while (true) {
            val count = it.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
        }
        digest.digest()
    }
}
