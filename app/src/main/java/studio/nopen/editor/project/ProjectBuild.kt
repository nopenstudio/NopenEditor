package studio.nopen.editor.project

import studio.nopen.editor.compiler.CanonicalOutput
import studio.nopen.editor.compiler.CompileProblem
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.OperatorTable
import java.io.IOException
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.runtime.RuntimeLink

internal class ProjectCompileError(val path: String, val line: Int, message: String) : IOException(message)
internal data class BuiltProject(val path: String, val entry: String, val bytes: ByteArray, val libraries: List<ByteArray>)

internal fun portableProjectName(name: String): String = name.map {
    if (it == '/' || it == '\\' || it == ':' || it.isISOControl()) '_' else it
}.joinToString("").trim().take(60).takeIf(::isWorkspaceName) ?: "nopen"

internal fun projectAppName(manifest: ProjectManifest): String = portableProjectName(manifest.name) + ".app"

internal data class BuildInputs(
    val root: WorkspaceNode, val external: Boolean, val manifest: ProjectManifest, val source: String,
    val manifestText: String, val tableText: String?,
    val librarySources: Map<String, String>,
) {
    fun mobileTable() = OperatorTable.parse(tableText.orEmpty()).also { model ->
        model.rows.firstOrNull { it.error != null }?.let {
            throw ProjectCompileError(manifest.table ?: ProjectManifest.FILE_NAME, it.line, it.error.orEmpty())
        }
    }
}

internal fun buildInputs(workspace: Workspace): BuildInputs {
    val (manifestText, manifest) = try {
        workspace.sourceSnapshot(ProjectManifest.FILE_NAME).let { it to ProjectManifest.parse(it) }
    } catch (failure: Exception) {
        throw ProjectCompileError(ProjectManifest.FILE_NAME, 1, failure.message ?: "Manifest geçersiz.")
    }
    fun snapshot(path: String) = try {
        workspace.sourceSnapshot(path)
    } catch (failure: Exception) {
        throw ProjectCompileError(path, 1, failure.message ?: "Kaynak dosyası okunamadı.")
    }
    val source = snapshot(manifest.entry)
    val tableText = manifest.table?.takeIf { workspace.resolve(it) != null || it in workspace.draftPaths }?.let(::snapshot)
    val libsPath = manifest.libsDir.takeUnless { it == "." }.orEmpty()
    val directory = workspace.resolve(libsPath)
    if (directory != null && !directory.isDirectory) throw IOException("Kitaplık yolu bir klasör olmalı.")
    val files = directory?.children().orEmpty().filter { !it.isDirectory && it.name.endsWith(".ns") }
    if (files.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 kitaplık kaynağı derlenebilir.")
    val libraries = files.associate { file -> file.name to snapshot(listOf(libsPath, file.name).filter(String::isNotEmpty).joinToString("/")) }
    return BuildInputs(workspace.root, workspace.external, manifest, source, manifestText, tableText, libraries)
}

internal fun buildProject(input: BuildInputs, canonical: ((BuildInputs) -> CanonicalOutput)? = null): BuiltProject {
    val manifest = input.manifest
    val compiled = try {
        canonical?.invoke(input) ?: run {
            if (input.librarySources.isNotEmpty()) throw IOException("Kitaplık kaynakları için kanonik derleyici gerekir.")
            CanonicalOutput(MobileCompiler.compile(manifest.entry, input.source, input.mobileTable()), emptyMap())
        }
    } catch (failure: CompileProblem) {
        throw ProjectCompileError(manifest.entry, failure.line, failure.message.orEmpty())
    }
    val libs = combineLibraries(compiled.libraries.values.toList(), input.root.libraryBytes(manifest.libsDir))
    try {
        NativeNopenRuntime.verify(compiled.app, libs)
    } catch (failure: IllegalStateException) {
        throw ProjectCompileError(manifest.entry, 1, failure.message.orEmpty())
    }
    val directory = input.root.ensureDirectory(manifest.outDir)

    val name = projectAppName(manifest)
    val existing = directory.child(name)
    if (existing != null && input.external) throw IOException(
        "SAF sağlayıcısı mevcut .app dosyasını atomik değiştiremiyor. Yerel bir proje kopyasında yeniden derleyin."
    )
    if (compiled.libraries.isNotEmpty()) {
        val group = directory.ensureDirectory("$name.libraries/" + RuntimeLink.digest(compiled.app))
        val generation = RuntimeLink.digest(compiled.libraries.toSortedMap().entries.joinToString("\n") {
            "${it.key}:${RuntimeLink.digest(it.value)}"
        }.toByteArray())
        val version = group.ensureDirectory(generation)
        compiled.libraries.forEach { (filename, bytes) ->
            val prior = version.child(filename)
            if (prior == null) version.createFile(filename).writeBinary(bytes, ByteArray(0))
            else if (!prior.readBinary().contentEquals(bytes)) throw IOException("Derlenen kitaplık çakıştı: $filename")
        }
        val prior = group.child("current.txt")
        if (prior == null) group.createFile("current.txt").writeText(generation, "")
        else {
            val current = prior.readText()
            if (current != generation) prior.writeText(generation, current)
        }
    }
    val target = existing ?: directory.createFile(name)
    val baseline = existing?.readBinary() ?: ByteArray(0)
    if (!baseline.contentEquals(compiled.app)) target.writeBinary(compiled.app, baseline)
    return BuiltProject(projectAppPath(manifest), manifest.entry, compiled.app, libs)
}

internal fun projectAppPath(manifest: ProjectManifest): String =
    if (manifest.outDir == ".") projectAppName(manifest) else "${manifest.outDir}/${projectAppName(manifest)}"

private fun WorkspaceNode.ensureDirectory(path: String): WorkspaceNode =
    path.split('/').filter { it != "." }.fold(this) { node, name ->
        (node.child(name) ?: node.createDirectory(name)).also {
            if (!it.isDirectory) throw IOException("$name bir klasör olmalı.")
        }
    }

private fun WorkspaceNode.directoryAt(path: String): WorkspaceNode? =
    path.split('/').filter { it != "." }.fold(this as WorkspaceNode?) { node, name ->
        node?.child(name)?.takeIf { it.isDirectory }
    }

internal fun WorkspaceNode.libraryBytes(path: String = "libs"): List<ByteArray> =
    directoryAt(path)?.readLibraries().orEmpty()

internal fun Workspace.artifactLibraries(path: String, bytes: ByteArray): List<ByteArray> {
    val parent = path.substringBeforeLast('/', "").takeIf(String::isNotEmpty)
    val group = listOfNotNull(parent, "${path.substringAfterLast('/')}.libraries", RuntimeLink.digest(bytes)).joinToString("/")
    val generation = resolve("$group/current.txt")?.readText()
    val generated = if (generation == null) emptyList() else {
        if (!generation.matches(Regex("[0-9a-f]{64}"))) throw IOException("Derleme kitaplığı kaydı geçersiz.")
        root.libraryBytes("$group/$generation")
    }
    return combineLibraries(generated, root.libraryBytes(manifest()?.libsDir ?: "libs"))
}

private fun combineLibraries(first: List<ByteArray>, second: List<ByteArray>): List<ByteArray> =
    (first + second).distinctBy(RuntimeLink::digest).also { libs ->
        if (libs.size > RuntimeLink.MAX_LIBRARIES || libs.sumOf { it.size.toLong() } > RuntimeLink.MAX_LIBRARY_BYTES) {
            throw IOException("Kitaplık paketleri boyut veya adet sınırını aşıyor.")
        }
    }

private fun WorkspaceNode.readLibraries(): List<ByteArray> {
    val files = children().filter { !it.isDirectory && it.name.endsWith(".nbl", ignoreCase = true) }
    if (files.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 .nbl paketi yüklenebilir.")
    var remaining = RuntimeLink.MAX_LIBRARY_BYTES
    return files.sortedBy { it.name }.map { it.readBinary(minOf(RuntimeLink.MAX_PACKAGE_BYTES, remaining)).also { bytes ->
        remaining -= bytes.size
    } }
}

/** Only precompiled siblings explicitly inside the selected workspace are workers. */
internal fun Workspace.artifactWorkers(path: String): Map<String, ByteArray> {
    val parent = path.substringBeforeLast('/', "")
    val directory = if (parent.isEmpty()) root else resolve(parent) ?: throw IOException("Paket klasörü yok.")
    val files = directory.children().filter { !it.isDirectory && it.name != path.substringAfterLast('/') && RuntimeLink.validWorkerName(it.name) }
    if (files.size > 16 || files.map { it.name }.distinct().size != files.size) throw IOException("İşçi paketi sayısı veya adları geçersiz.")
    var remaining = RuntimeLink.MAX_LIBRARY_BYTES
    return files.associate { node ->
        val bytes = node.readBinary(minOf(remaining, RuntimeLink.MAX_PACKAGE_BYTES))
        remaining -= bytes.size
        node.name to bytes
    }
}
