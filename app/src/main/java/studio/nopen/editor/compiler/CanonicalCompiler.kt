package studio.nopen.editor.compiler

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import studio.nopen.editor.project.BuildInputs
import studio.nopen.editor.project.ProjectCompileError
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.RuntimeLink
import java.io.File
import java.io.IOException
import java.nio.file.Files
import androidx.annotation.Keep

@Keep
internal object CanonicalCompilerCalls {
    val available = NativeCalls.available && try {
        System.loadLibrary("nopen_compiler")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun compile(directory: ByteArray): Int
    external fun inspectLibrary(directory: ByteArray): Int
}

internal data class CanonicalOutput(val app: ByteArray, val libraries: Map<String, ByteArray>)

internal class CanonicalCompiler(
    private val cacheDir: File,
    private val openAsset: (String) -> InputStream,
    private val sdkAssets: () -> List<String>,
) {
    constructor(context: Context) : this(context.cacheDir, { context.assets.open(it) },
        { context.assets.list("nopen-sdk").orEmpty().toList() })

    fun inspectLibrary(bytes: ByteArray): JSONObject? {
        if (!CanonicalCompilerCalls.available) return null
        val stage = Files.createTempDirectory(cacheDir.toPath(), "nopen-library-").toFile()
        try {
            File(stage, "library.nbl").writeBytes(bytes)
            if (CanonicalCompilerCalls.inspectLibrary(stage.path.toByteArray(Charsets.UTF_8)) != 0) return null
            return JSONObject(File(stage, "catalog.json").readText())
        } finally {
            stage.deleteRecursively()
        }
    }

    fun compile(input: BuildInputs): CanonicalOutput {
        val stage = Files.createTempDirectory(cacheDir.toPath(), "nopen-compile-").toFile()
        try {
            val entryDir = allocateDirectory(stage, "nopen-entry")
            val source = File(entryDir, input.manifest.entry.substringAfterLast('/'))
            source.writeText(input.source)
            val metadata = JSONObject(input.manifestText)
            val libsDir = allocateDirectory(stage, "nopen-input-libs")
            val output = allocateDirectory(stage, "nopen-output")
            val table = input.tableText?.let { text ->
                File.createTempFile("nopen-operators-", ".nst", stage).apply { writeText(text) }
            }
            metadata.put("entry", "${entryDir.name}/${source.name}")
            metadata.put("libsDir", libsDir.name).put("outDir", output.name).put("assetsDir", "nopen-assets")
            if (table == null) metadata.remove("table") else metadata.put("table", table.name)
            input.librarySources.forEach { (name, text) -> File(libsDir, name).writeText(text) }
            val stagedLibraries = input.libraryBinaries.entries.sortedBy { it.key }.mapIndexed { index, (path, bytes) ->
                path to File(libsDir, "dependency-$index.nbl").apply { writeBytes(bytes) }
            }.toMap()
            metadata.put("dependencies", JSONArray(input.manifest.dependencyPaths.map {
                "${libsDir.name}/${stagedLibraries.getValue(it).name}"
            }))
            File(stage, ProjectManifest.FILE_NAME).writeText(metadata.toString())
            val fixture = File(stage, "Runtime/fixtures/std_native.npm2")
            fixture.parentFile?.mkdirs()
            openAsset("std_native.npm2").use { from -> fixture.outputStream().use { from.copyTo(it) } }
            val sdk = File(stage, "nopen-sdk").apply { mkdir() }
            for (name in sdkAssets()) {
                if (name in setOf("api4.editor.json", "arayuz.ns", "nopen.ui.tree.npm2", "nopen.android.npm2") ||
                    name.matches(Regex("os\\.[a-z.]+\\.npm2"))) {
                    openAsset("nopen-sdk/$name").use { from ->
                        File(sdk, name).outputStream().use { from.copyTo(it) }
                    }
                }
            }
            val result = CanonicalCompilerCalls.compile(stage.path.toByteArray(Charsets.UTF_8))
            if (result != 0) throw diagnostic(input, stage, table?.name)
            val filename = File(stage, "result.txt").readText().removePrefix("\uFEFF")
            val app = output.listFiles().orEmpty().singleOrNull { it.name == filename && it.extension == "app" }
                ?: throw IOException("Kanonik derleyici .app üretmedi.")
            val libraryFiles = output.listFiles().orEmpty().filter { it.extension == "nbl" }.sortedBy { it.name }
            if (libraryFiles.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 .nbl paketi yüklenebilir.")
            var remaining = RuntimeLink.MAX_LIBRARY_BYTES.toLong()
            val libraries = libraryFiles.associate { library ->
                val bytes = library.readPackage(minOf(remaining, RuntimeLink.MAX_PACKAGE_BYTES.toLong()))
                remaining -= bytes.size
                library.name to bytes
            }
            return CanonicalOutput(app.readPackage(RuntimeLink.MAX_PACKAGE_BYTES.toLong()), libraries)
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun allocateDirectory(stage: File, prefix: String): File =
        Files.createTempDirectory(stage.toPath(), prefix).toFile()

    private fun diagnostic(input: BuildInputs, stage: File, stagedTable: String?): ProjectCompileError {
        val diagnostics = File(stage, "diagnostics.txt").takeIf(File::isFile)?.readLines().orEmpty()
        val message = diagnostics.firstOrNull { it.isNotBlank() && !it.contains(": warning ") }
        val location = message?.let { Regex("^([^:]+):(\\d+):\\d+: (.+)$").matchEntire(it) }
        val file = location?.groupValues?.get(1)
        val path = when {
            file == null -> input.manifest.entry
            file == input.manifest.entry.substringAfterLast('/') -> input.manifest.entry
            file == stagedTable -> input.manifest.table ?: input.manifest.entry
            file in input.librarySources -> if (input.manifest.libsDir == ".") file else "${input.manifest.libsDir}/$file"
            else -> input.manifest.entry
        }
        return ProjectCompileError(path, location?.groupValues?.get(2)?.toIntOrNull() ?: 1,
            location?.groupValues?.get(3) ?: message ?: "Kanonik derleyici başlatılamadı.")
    }

    private fun File.readPackage(limit: Long): ByteArray {
        if (length() > limit) throw IOException("Derlenen paket boyut sınırını aşıyor.")
        return readBytes()
    }
}
