package studio.nopen.editor.project

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import studio.nopen.editor.editor.NopenSyntax

internal object BuiltInLibraries {
    private val modules = setOf("arayüz", "bildirim")

    fun available(assets: AssetManager): List<String> {
        val entries = assets.list("nopen-sdk").orEmpty().toSet()
        return modules.filter { "$it.nbl" in entries }
    }

    fun install(root: WorkspaceNode, assets: AssetManager, source: String) {
        val requested = NopenSyntax.tokenize(source).filter { it.kind != NopenSyntax.Kind.COMMENT }
            .zipWithNext().mapNotNull { (word, name) ->
                if (word.kind == NopenSyntax.Kind.KEYWORD && source.substring(word.start, word.end) == "kat" &&
                    name.kind == NopenSyntax.Kind.STRING) {
                    source.substring(name.start, name.end).removeSurrounding("\"")
                } else null
            }.toSet().intersect(available(assets).toSet())
        if (requested.isEmpty() || !root.writable) return
        val manifestNode = root.child(ProjectManifest.FILE_NAME) ?: return
        val original = manifestNode.readText()
        val project = ProjectManifest.parse(original)
        val aliases = project.dependencyPaths.toMutableSet()
        for (module in requested) {
            val filename = "$module.nbl"
            if (aliases.any { it.substringAfterLast('/') == filename }) continue
            val directory = project.libsDir.split('/').filter { it != "." }.fold(root) { node, name ->
                node.child(name) ?: node.createDirectory(name)
            }
            if (directory.child(filename) == null) {
                val data = assets.open("nopen-sdk/$filename").use { it.readBytes() }
                val file = directory.createFile(filename)
                try {
                    file.writeBinary(data, byteArrayOf())
                } catch (failure: Exception) {
                    runCatching { file.delete() }
                    throw failure
                }
            }
            aliases.add(ProjectManifest.dependencyPath(project.libsDir, module))
        }
        if (aliases != project.dependencyPaths.toSet()) {
            val metadata = JSONObject(ProjectManifest.normalizedText(original))
            metadata.put("dependencies", JSONArray(aliases.toList()))
            manifestNode.writeText(metadata.toString(2) + "\n", original)
        }
    }
}
