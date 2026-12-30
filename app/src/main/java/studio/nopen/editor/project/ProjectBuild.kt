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
    val libraryBinaries: Map<String, ByteArray> = emptyMap(),
) {
    fun mobileTable() = OperatorTable.parse(tableText.orEmpty()).also { model ->
        model.rows.firstOrNull { it.error != null }?.let {
            throw ProjectCompileError(manifest.table ?: ProjectManifest.FILE_NAME, it.line, it.error.orEmpty())
        }
    }
}

internal fun buildInputs(workspace: Workspace): BuildInputs =
    buildInputs(workspace.root, workspace.external, workspace::sourceSnapshot)

internal fun buildInputs(
    root: WorkspaceNode,
    external: Boolean,
    sourceSnapshot: (String) -> String,
    validationPath: String? = null,
): BuildInputs {
    val (manifestText, manifest) = try {
        ProjectManifest.normalizedText(sourceSnapshot(ProjectManifest.FILE_NAME)).let { it to ProjectManifest.parse(it) }
    } catch (failure: Exception) {
        throw ProjectCompileError(ProjectManifest.FILE_NAME, 1, failure.message ?: "Manifest geçersiz.")
    }
    fun snapshot(path: String) = try {
        sourceSnapshot(path)
    } catch (failure: Exception) {
        throw ProjectCompileError(path, 1, failure.message ?: "Kaynak dosyası okunamadı.")
    }
    val tableText = manifest.table?.let { path ->
        runCatching { snapshot(path) }.getOrElse { failure ->
            if (root.nodeAt(path) != null) throw failure else null
        }
    }
    val libsPath = manifest.libsDir.takeUnless { it == "." }.orEmpty()
    val directory = root.nodeAt(libsPath)
    if (directory != null && !directory.isDirectory) throw IOException("Kitaplık yolu bir klasör olmalı.")
    val children = directory?.children().orEmpty().filter { !it.isDirectory }
    val files = children.filter { it.name.endsWith(".ns") }
    if (files.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 kitaplık kaynağı derlenebilir.")
    val libraries = files.associate { file -> file.name to snapshot(listOf(libsPath, file.name).filter(String::isNotEmpty).joinToString("/")) }
    val binaries = root.libraryBinaries(manifest)
    val validationLibrary = validationPath != null && validationPath != manifest.entry &&
        validationPath.substringBeforeLast('/', "") == libsPath &&
        validationPath.substringAfterLast('/') in libraries
    val entry = if (validationLibrary) manifest.entry else validationPath ?: manifest.entry
    return BuildInputs(root, external, manifest.copy(entry = entry), snapshot(entry), manifestText, tableText,
        libraries, binaries)
}

private fun WorkspaceNode.nodeAt(path: String): WorkspaceNode? =
    path.split('/').filter { it.isNotEmpty() && it != "." }.fold(this as WorkspaceNode?) { node, name ->
        node?.takeIf { it.isDirectory }?.child(name)
    }

internal fun compileProject(input: BuildInputs, canonical: ((BuildInputs) -> CanonicalOutput)?): CanonicalOutput = try {
        canonical?.invoke(input) ?: run {
            if (input.librarySources.isNotEmpty() || input.libraryBinaries.isNotEmpty()) {
                throw IOException("Kitaplık kaynakları veya .nbl paketleri için kanonik derleyici gerekir.")
            }
            CanonicalOutput(MobileCompiler.compile(input.manifest.entry, input.source, input.mobileTable()), emptyMap())
        }
} catch (failure: CompileProblem) {
    throw ProjectCompileError(input.manifest.entry, failure.line, failure.message.orEmpty())
}

internal fun buildProject(input: BuildInputs, canonical: ((BuildInputs) -> CanonicalOutput)? = null): BuiltProject {
    val manifest = input.manifest
    val compiled = compileProject(input, canonical)
    val libs = combineLibraries(compiled.libraries.values.toList(), input.libraryBinaries.values.toList())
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
    val manifest = manifest()
    return combineLibraries(generated, manifest?.let { root.libraryBinaries(it).values.toList() }
        ?: root.libraryBytes())
}

private fun WorkspaceNode.libraryBinaries(manifest: ProjectManifest): Map<String, ByteArray> {
    val files = manifest.dependencyPaths.associateWithTo(linkedMapOf()) { path ->
        nodeAt(path)?.takeUnless { it.isDirectory }
            ?: throw ProjectCompileError(ProjectManifest.FILE_NAME, 1, "Bağımlılık bulunamadı: $path")
    }
    val directory = nodeAt(manifest.libsDir)
    directory?.takeIf { it.isDirectory }?.children().orEmpty()
        .filter { !it.isDirectory && it.name.endsWith(".nbl", ignoreCase = true) }
        .sortedBy { it.name }
        .forEach { file ->
            val path = if (manifest.libsDir == ".") file.name else "${manifest.libsDir}/${file.name}"
            files.putIfAbsent(path, file)
        }
    if (files.size > RuntimeLink.MAX_LIBRARIES) throw IOException("En fazla 16 .nbl paketi yüklenebilir.")
    var remaining = RuntimeLink.MAX_LIBRARY_BYTES
    return files.mapValues { (_, file) ->
        val bytes = file.readBinary(minOf(RuntimeLink.MAX_PACKAGE_BYTES, remaining))
        remaining -= bytes.size
        bytes
    }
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
