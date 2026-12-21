package studio.nopen.editor.project

import studio.nopen.editor.compiler.CompileProblem
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.OperatorTable
import java.io.IOException
import studio.nopen.editor.runtime.NativeNopenRuntime

internal class ProjectCompileError(val path: String, val line: Int, message: String) : IOException(message)
internal data class BuiltProject(val path: String, val entry: String, val bytes: ByteArray, val libraries: List<ByteArray>)

internal fun portableProjectName(name: String): String = name.map {
    if (it == '/' || it == '\\' || it == ':' || it.isISOControl()) '_' else it
}.joinToString("").trim().take(60).takeIf(::isWorkspaceName) ?: "nopen"

internal fun projectAppName(manifest: ProjectManifest): String = portableProjectName(manifest.name) + ".app"

internal data class BuildInputs(
    val root: WorkspaceNode, val external: Boolean, val manifest: ProjectManifest, val source: String,
    val table: OperatorTable.Model,
)

internal fun buildInputs(workspace: Workspace): BuildInputs {
    val manifest = try {
        workspace.manifest() ?: throw IOException("Proje manifesti bulunamadı.")
    } catch (failure: Exception) {
        throw ProjectCompileError(ProjectManifest.FILE_NAME, 1, failure.message ?: "Manifest geçersiz.")
    }
    val source = try {
        workspace.sourceSnapshot(manifest.entry)
    } catch (failure: Exception) {
        throw ProjectCompileError(manifest.entry, 1, failure.message ?: "Giriş dosyası okunamadı.")
    }
    val table = if (manifest.table == null) OperatorTable.parse("") else {
        val text = try {
            workspace.sourceSnapshot(manifest.table)
        } catch (failure: Exception) {
            throw ProjectCompileError(manifest.table, 1, failure.message ?: "Operatör tablosu okunamadı.")
        }
        OperatorTable.parse(text).also { model ->
            model.rows.firstOrNull { it.error != null }?.let {
                throw ProjectCompileError(manifest.table, it.line, it.error.orEmpty())
            }
        }
    }
    return BuildInputs(workspace.root, workspace.external, manifest, source, table)
}

internal fun buildProject(input: BuildInputs): BuiltProject {
    val manifest = input.manifest
    val compiled = try {
        MobileCompiler.compile(manifest.entry, input.source, input.table)
    } catch (failure: CompileProblem) {
        throw ProjectCompileError(manifest.entry, failure.line, failure.message.orEmpty())
    }
    val libs = input.root.libraryBytes()
    try {
        NativeNopenRuntime.verify(compiled, libs)
    } catch (failure: IllegalStateException) {
        throw ProjectCompileError(manifest.entry, 1, failure.message.orEmpty())
    }
    val directory = input.root.child("build") ?: input.root.createDirectory("build")
    if (!directory.isDirectory) throw IOException("build bir klasör olmalı.")
    val name = projectAppName(manifest)
    val existing = directory.child(name)
    if (existing != null && input.external) throw IOException(
        "SAF sağlayıcısı mevcut .app dosyasını atomik değiştiremiyor. Yerel bir proje kopyasında yeniden derleyin."
    )
    val target = existing ?: directory.createFile(name)
    target.writeBinary(compiled, existing?.readBinary() ?: ByteArray(0))
    return BuiltProject("build/$name", manifest.entry, compiled, libs)
}

internal fun WorkspaceNode.libraryBytes(): List<ByteArray> {
    val directory = child("libs")?.takeIf { it.isDirectory } ?: return emptyList()
    val files = directory.children().filter { !it.isDirectory && it.name.endsWith(".nbl", ignoreCase = true) }
    if (files.size > 16) throw IOException("En fazla 16 .nbl paketi yüklenebilir.")
    var remaining = 32 * 1024 * 1024
    return files.sortedBy { it.name }.map { it.readBinary(minOf(8 * 1024 * 1024, remaining)).also { bytes ->
        remaining -= bytes.size
    } }
}
