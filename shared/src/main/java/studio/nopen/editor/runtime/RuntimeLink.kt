package studio.nopen.editor.runtime

import android.content.ClipData
import android.content.Intent
import android.net.Uri

object RuntimeLink {
    const val EDITOR_PACKAGE = "studio.nopen.editor"
    const val RUNTIME_PACKAGE = "studio.nopen.runner"
    const val MIME_TYPE = "application/vnd.nopen.app"
    const val LIBRARIES = "studio.nopen.extra.LIBRARIES"
    const val WORKERS = "studio.nopen.extra.WORKERS"
    const val WORKER_NAMES = "studio.nopen.extra.WORKER_NAMES"
    const val MAX_PACKAGE_BYTES = 8 * 1024 * 1024
    const val MAX_LIBRARY_BYTES = 32 * 1024 * 1024
    const val MAX_LIBRARIES = 16

    fun open(app: Uri, libraries: List<Uri> = emptyList(), workers: Map<String, Uri> = emptyMap()) = Intent(Intent.ACTION_VIEW).apply {
        require(app.scheme == "content" && libraries.all { it.scheme == "content" })
        require(libraries.size <= MAX_LIBRARIES && workers.size <= 16)
        require(workers.all { (name, uri) -> validWorkerName(name) && uri.scheme == "content" })
        setPackage(RUNTIME_PACKAGE)
        setDataAndType(app, MIME_TYPE)
        putParcelableArrayListExtra(LIBRARIES, ArrayList(libraries))
        putParcelableArrayListExtra(WORKERS, ArrayList(workers.values))
        putStringArrayListExtra(WORKER_NAMES, ArrayList(workers.keys))
        clipData = ClipData.newRawUri("NopenScript", app).apply {
            libraries.forEach { addItem(ClipData.Item(it)) }
            workers.values.forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun validWorkerName(name: String) = name.length >= 5 && name.toByteArray(Charsets.UTF_8).size <= 255 && name.endsWith(".app") &&
        name.none { it == '/' || it == '\\' || it == '\u0000' }

    fun digest(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    fun editor() = launcher(EDITOR_PACKAGE)
    fun runtime() = launcher(RUNTIME_PACKAGE)

    private fun launcher(packageName: String) = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        setPackage(packageName)
    }
}
