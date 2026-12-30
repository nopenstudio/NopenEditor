package studio.nopen.editor.editor

import android.content.Context
import org.json.JSONArray
import studio.nopen.editor.compiler.CanonicalCompiler
import studio.nopen.editor.packages.PackageManager
import studio.nopen.editor.project.ProjectArchive
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.WorkspaceNode
import studio.nopen.editor.project.readBinary
import studio.nopen.editor.runtime.RuntimeLink

internal data class IndexedProject(val completions: CompletionIndex, val semanticNames: Set<String>)

internal class ProjectIndexLoader(context: Context, private val packages: PackageManager) {
    private val sdk by lazy { SdkCatalog.toCompletionItems(SdkCatalog.loadFromAssets(context)) }
    private val compiler = CanonicalCompiler(context)

    fun load(root: WorkspaceNode?, read: (String) -> String): IndexedProject {
        val manifest = runCatching { ProjectManifest.parse(read(ProjectManifest.FILE_NAME)) }.getOrNull()
        val libsPath = manifest?.libsDir ?: "libs"
        val libs = libsPath.split('/').filter { it != "." }.fold(root) { node, name ->
            node?.takeIf { it.isDirectory }?.child(name)
        }
        val binaries = libs?.takeIf { it.isDirectory }?.children().orEmpty()
            .filter { !it.isDirectory && it.name.endsWith(".nbl", ignoreCase = true) }
            .sortedBy { it.name }.take(RuntimeLink.MAX_LIBRARIES)
        val installed = manifest?.dependencies.orEmpty().filterKeys { id -> binaries.any { it.name == "$id.nbl" } }
        val libraryItems = packages.cachedCompletionItems(installed).toMutableList()
        val parents = mutableMapOf<String, String>()
        var remaining = RuntimeLink.MAX_LIBRARY_BYTES
        for (library in binaries) {
            if (Thread.currentThread().isInterrupted || remaining <= 0) break
            val catalog = runCatching {
                val bytes = library.readBinary(minOf(remaining, RuntimeLink.MAX_PACKAGE_BYTES))
                remaining -= bytes.size
                compiler.inspectLibrary(bytes)
            }.getOrNull() ?: continue
            val module = catalog.getString("module")
            libraryItems.add(CompletionItem("$module (kat)", SdkCatalog.toTurkishKat(module), "Kitaplık", library.name))
            for (name in catalog.getJSONArray("exports").strings()) {
                libraryItems.add(CompletionItem(name, name, module, library.name))
                libraryItems.add(CompletionItem("$module.$name", SdkCatalog.toTurkishCallForm("$module.$name"), module, library.name))
            }
            val templates = catalog.getJSONArray("templates")
            for (i in 0 until templates.length()) {
                val template = templates.getJSONObject(i)
                val owner = template.getString("name")
                template.optString("base").takeIf { it.isNotEmpty() }?.let { parents[owner] = it }
                libraryItems.add(CompletionItem("$owner (Şablon)", "$owner oluştur ", module, library.name))
                for (verb in template.getJSONArray("verbs").strings()) {
                    libraryItems.add(CompletionItem("$owner.$verb", verb, module, library.name, owner))
                }
            }
        }

        val index = CompletionIndex(sdk, libraryItems, parents)
        val out = manifest?.outDir?.takeUnless { it == "." }
        val assets = manifest?.assetsDir?.takeUnless { it == "." }
        var entries = 0
        fun walk(node: WorkspaceNode, prefix: String, depth: Int) {
            if (depth >= ProjectArchive.MAX_DEPTH || Thread.currentThread().isInterrupted) return
            for (child in runCatching { node.children() }.getOrDefault(emptyList())) {
                if (entries >= ProjectArchive.MAX_ENTRIES || Thread.currentThread().isInterrupted) break
                entries++
                val path = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                if (child.name.startsWith('.') || path == out || path == assets) continue
                if (child.isDirectory) walk(child, path, depth + 1)
                else if (child.name.endsWith(".ns", ignoreCase = true)) {
                    runCatching { SourceSymbols(read(path), path) }.getOrNull()?.let { index.replaceSource(path, it) }
                }
            }
        }
        root?.let { walk(it, "", 0) }
        val names = (sdk + libraryItems).mapTo(mutableSetOf()) { it.label.substringAfterLast('.').substringBefore(" (") }
        return IndexedProject(index, names)
    }

    private fun JSONArray.strings() = (0 until length()).map(::getString)
}
