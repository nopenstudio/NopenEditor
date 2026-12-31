package studio.nopen.editor.project

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import studio.nopen.editor.editor.EditHistory
import studio.nopen.editor.editor.Selection
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal class Workspace(
    val id: String,
    private val drafts: DraftStore,
    var displayName: String,
) {
    var availableRoot: WorkspaceNode? = null
    var accessError: String? = null
    val external get() = !id.startsWith("local:")
    val root get() = availableRoot ?: throw IOException(accessError ?: "Klasöre erişilemiyor.")
    val tabs = linkedMapOf<String, OpenFile>()
    val positions = linkedMapOf<String, Selection>()
    val draftPaths = mutableSetOf<String>()
    val tabPaths get() = (positions.keys + tabs.keys).toList()
    var activeFile: String? = null
    var selectedDirectory = ""
    var lastEditedAt = 0L
    var lastOpenedAt = 0L
    var showGameControls = false
    var allowConsole = false
    val expandedDirectories = mutableSetOf("", "src")

    fun resolve(path: String): WorkspaceNode? {
        val parts = if (path.isEmpty()) emptyList() else path.split('/')
        require(parts.all(::isWorkspaceName)) { "Geçersiz proje yolu." }
        var current = root
        for (name in parts) {
            if (!current.isDirectory) return null
            current = current.child(name) ?: return null
        }
        return current
    }

    fun open(path: String, refreshClean: Boolean = false): OpenFile {
        val current = tabs[path]
        if (current != null && refreshClean && !current.dirty) {
            val latest = resolve(path)?.takeUnless { it.isDirectory } ?: throw IOException("Dosya artık bulunamıyor.")
            val raw = latest.readText()
            if (raw != current.recoveryText || latest.writable != current.node?.writable) {
                positions[path] = current.selection
                tabs[path] = OpenFile(this, path, latest, raw, editorText(raw), drafts).apply { selection = current.selection }
            }
        }
        return tabs.getOrPut(path) { load(path) }
    }

    private fun load(path: String): OpenFile {
        require(path.isNotEmpty() && path.split('/').all(::isWorkspaceName)) { "Geçersiz dosya yolu." }
        val draft = drafts.read(id, path)
        val source = runCatching {
            val node = resolve(path)?.takeUnless { it.isDirectory } ?: throw IOException("Dosya bulunamadı.")
            node to node.readText()
        }
        return if (draft == null) {
            val (node, raw) = source.getOrThrow()
            OpenFile(this, path, node, raw, editorText(raw), drafts)
        } else {
            val current = source.getOrNull()
            val alreadySaved = current != null && current.second == sourceText(draft.baseline, draft.text)
            if (alreadySaved) {
                discardDraft(path)
                OpenFile(this, path, current.first, current.second, draft.text, drafts)
            } else {
                draftPaths.add(path)
                OpenFile(this, path, current?.first, draft.baseline, draft.text, drafts, fromDraft = true)
            }
        }.apply { selection = positions[path] ?: Selection() }
    }

    fun discardDraft(path: String) {
        drafts.remove(id, path)
        draftPaths.remove(path)
    }

    fun sourceSnapshot(path: String): String {
        val open = tabs[path]
        if (open?.dirty == true) {
            open.checkpoint()
            return open.text
        }
        return drafts.read(id, path)?.text ?: resolve(path)?.takeUnless { it.isDirectory }?.readText()?.let(::editorText)
            ?: throw IOException("Dosya bulunamadı: $path")
    }

    // Capture open edits on the UI thread. The worker reads only immutable copies or backed files.
    fun sourceReader(root: WorkspaceNode): (String) -> String {
        val buffers = tabs.mapValues { (_, file) -> file.text }
        val savedDrafts = draftPaths.toSet()
        return { path ->
            buffers[path] ?: (if (path in savedDrafts) drafts.read(id, path)?.text else null)
            ?: path.split('/').fold(root as WorkspaceNode?) { node, name ->
                node?.takeIf { it.isDirectory }?.child(name)
            }?.takeUnless { it.isDirectory }?.readText()?.let(::editorText)
            ?: throw IOException("Dosya bulunamadı: $path")
        }
    }

    fun migratePackageManifest() {
        if (ProjectManifest.FILE_NAME in draftPaths || tabs[ProjectManifest.FILE_NAME]?.dirty == true) return
        val node = availableRoot?.child(ProjectManifest.FILE_NAME) ?: return
        if (!node.writable || node.isDirectory) return
        val raw = node.readText()
        val normalized = ProjectManifest.normalizedText(raw)
        if (normalized != raw) {
            ProjectManifest.parse(normalized)
            node.writeText(normalized, raw)
            if (ProjectManifest.FILE_NAME in tabs) open(ProjectManifest.FILE_NAME, refreshClean = true)
        }
    }

    fun manifest(): ProjectManifest? = if (root.child(ProjectManifest.FILE_NAME) == null) null
        else ProjectManifest.parse(sourceSnapshot(ProjectManifest.FILE_NAME))

    fun archiveDrafts(): Map<String, String> = draftPaths.mapNotNull {
        drafts.read(id, it)?.let { draft -> draft.path to sourceText(draft.baseline, draft.text) }
    }.toMap()

    fun pathsChanged(old: String, replacement: String?) {
        fun changed(path: String) = path == old || path.startsWith("$old/")
        fun moved(path: String) = if (replacement == null) null else replacement + path.removePrefix(old)
        for (path in tabPaths.filter(::changed)) {
            val position = tabs.remove(path)?.selection ?: positions[path] ?: Selection()
            positions.remove(path)
            moved(path)?.let { positions[it] = position }
        }
        if (activeFile?.let(::changed) == true) activeFile = activeFile?.let(::moved)
        if (changed(selectedDirectory)) selectedDirectory = moved(selectedDirectory) ?: ""
        val affected = expandedDirectories.filter(::changed)
        expandedDirectories.removeAll(affected.toSet())
        expandedDirectories.addAll(affected.mapNotNull(::moved))
    }

    fun markEdited() {
        lastEditedAt = System.currentTimeMillis()
    }
}

internal class OpenFile(
    private val workspace: Workspace,
    val path: String,
    val node: WorkspaceNode?,
    private var baseline: String,
    var text: String,
    private val drafts: DraftStore,
    fromDraft: Boolean = false,
) {
    val history = EditHistory()
    val dirty get() = text != savedText
    val editable get() = node?.writable == true || dirty
    val recoveryText get() = sourceText(baseline, text)
    var selection = Selection()
    private var savedText = editorText(baseline)
    private var draftText = if (fromDraft) text else null

    fun checkpoint() {
        if (!dirty) {
            if (draftText != null) workspace.discardDraft(path)
            draftText = null
            return
        }
        if (draftText == text) return
        drafts.write(Draft(workspace.id, path, baseline, text))
        workspace.draftPaths.add(path)
        draftText = text
        workspace.markEdited()
    }

    fun saveLocal() {
        checkpoint()
        if (!dirty || workspace.external) return
        val destination = workspace.resolve(path)?.takeUnless { it.isDirectory } ?: throw SourceConflict()
        val raw = recoveryText
        destination.writeText(raw, baseline)
        baseline = raw
        savedText = text
        checkpoint()
    }
}

internal class WorkspaceStore(private val context: Context) {
    private val settings = context.getSharedPreferences("workspaces", Context.MODE_PRIVATE)
    private val projects = File(context.filesDir, "projects")
    private val drafts = DraftStore(File(context.filesDir, "drafts"))

    val activeId: String? get() = settings.getString("active", null)

    fun createProject(name: String, initialSource: String? = null, initialTable: String = ""): Workspace {
        require(isWorkspaceName(name)) { "Geçerli bir proje adı girin." }
        val manifest = ProjectManifest(name)
        if (!projects.isDirectory && !projects.mkdirs()) throw IOException("Çalışma alanı açılamadı.")
        val parent = LocalNode(projects)
        if (parent.child(name) != null) throw IOException("Bu adla bir proje zaten var.")
        val staging = Files.createTempDirectory(projects.toPath(), ".nopen-new-").toFile()
        try {
            val root = LocalNode(staging, projects)
            root.createFile(ProjectManifest.FILE_NAME).writeText(manifest.toJson(), "")
            root.createFile("nopen.nst").writeText(initialTable, "")
            val src = root.createDirectory("src")
            src.createFile("main.ns").writeText(
                initialSource ?: "// ${manifest.name}\n\"Merhaba, Nopen!\" tut.\n// Girdi denemesi için: satıroku.", "",
            )
            listOf("libs", "assets", "build").forEach { root.createDirectory(it) }
            if (initialSource != null) BuiltInLibraries.install(root, context.assets, initialSource)
            Files.move(staging.toPath(), File(projects, name).toPath())
        } finally {
            // This directory belongs to this create operation and has never been published.
            staging.deleteRecursively()
        }
        return Workspace("local:$name", drafts, name).apply {
            availableRoot = parent.child(name)
            markEdited()
        }
    }

    fun importZip(uri: Uri): Workspace {
        if (!projects.isDirectory && !projects.mkdirs()) throw IOException("Çalışma alanı açılamadı.")
        val parent = LocalNode(projects)
        // Verify the app-owned directory before allocating a staging child.
        if (!parent.isDirectory) throw IOException("Çalışma alanı dizini geçersiz.")
        val staging = Files.createTempDirectory(projects.toPath(), ".nopen-import-").toFile()
        try {
            val source = context.contentResolver.openInputStream(uri) ?: throw IOException("ZIP açılamadı.")
            val extracted = source.use { ProjectArchive.extract(it, staging) }
            val manifest = ProjectManifest.parse(LocalNode(extracted).child(ProjectManifest.FILE_NAME)!!.readText())
            val base = manifest.name.takeIf(::isWorkspaceName) ?: "İçe aktarılan proje"
            var name = base
            var suffix = 2
            while (parent.child(name) != null) {
                val tail = " (${suffix++})"
                name = base.take(48) + tail
            }
            Files.move(extracted.toPath(), File(projects, name).toPath())
            return Workspace("local:$name", drafts, manifest.name).apply {
                availableRoot = parent.child(name)
                markEdited()
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    fun openTree(uri: Uri, existing: Workspace? = null): Workspace {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = context.contentResolver
        try {
            resolver.takePersistableUriPermission(uri, read or write)
        } catch (_: SecurityException) {
            resolver.takePersistableUriPermission(uri, read)
        }
        return (existing ?: Workspace(uri.toString(), drafts, "Harici klasör")).also {
            refreshAccess(it)
            if (it.availableRoot == null) throw IOException(it.accessError)
        }
    }

    fun refreshAccess(workspace: Workspace) {
        val previousAccess = workspace.availableRoot != null
        val result = runCatching {
            if (!workspace.external) {
                val name = workspace.id.removePrefix("local:")
                LocalNode(projects).child(name)?.takeIf { it.isDirectory } ?: throw IOException("Proje klasörü bulunamadı.")
            } else {
                val uri = workspace.id.toUri()
                val permission = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
                if (permission?.isReadPermission != true) throw IOException("Klasör izni kayboldu. Aynı klasörü yeniden seçin.")
                DocumentNode.open(context.contentResolver, uri, permission.isWritePermission)
            }
        }
        workspace.availableRoot = result.getOrNull()
        if (workspace.availableRoot == null) {
            workspace.accessError = if (workspace.external) {
                val granted = context.contentResolver.persistedUriPermissions.any { it.uri.toString() == workspace.id && it.isReadPermission }
                if (granted) "Harici klasör okunamadı. Sağlayıcıyı kontrol edin veya klasörü yeniden seçin."
                else "Klasör izni kayboldu. Aynı klasörü yeniden seçin."
            } else "Proje klasörü bulunamadı. Varsa taslaklarınız korunuyor."
        } else {
            workspace.accessError = null
            if (workspace.displayName == "Harici klasör") workspace.displayName = workspace.root.name
            if (!previousAccess) workspace.tabs.entries.removeAll { !it.value.dirty }
        }
    }

    fun restore(): List<Workspace> {
        val state = runCatching { JSONArray(settings.getString("state", "[]")) }.getOrElse { JSONArray() }
        val workspaces = linkedMapOf<String, Workspace>()
        for (index in 0 until state.length()) {
            val entry = state.optJSONObject(index) ?: continue
            val id = entry.optString("id")
            if (!validId(id)) continue
            val workspace = Workspace(id, drafts, entry.optString("name").ifBlank { id.removePrefix("local:") })
            workspace.lastEditedAt = entry.optLong("lastEditedAt")
            workspace.lastOpenedAt = entry.optLong("lastOpenedAt")
            workspace.showGameControls = entry.optBoolean("showGameControls")
            workspace.allowConsole = entry.optBoolean("allowConsole")
            val files = entry.optJSONArray("tabs") ?: JSONArray()
            for (tab in 0 until files.length()) {
                val saved = files.optJSONObject(tab) ?: continue
                val path = saved.optString("path")
                if (path.isNotEmpty() && path.split('/').all(::isWorkspaceName)) {
                    val start = saved.optInt("selection")
                    workspace.positions[path] = Selection(start, saved.optInt("selectionEnd", start))
                }
            }
            workspace.activeFile = entry.optString("file").takeIf(workspace.positions::containsKey)
            workspaces[id] = workspace
        }
        for ((id, path) in drafts.paths()) {
            if (!validId(id) || path.isEmpty() || !path.split('/').all(::isWorkspaceName)) continue
            workspaces.getOrPut(id) { Workspace(id, drafts, id.removePrefix("local:")) }.draftPaths.add(path)
        }
        workspaces.values.forEach(::refreshAccess)
        return workspaces.values.toList()
    }

    private fun validId(id: String): Boolean = if (id.startsWith("local:")) {
        isWorkspaceName(id.removePrefix("local:"))
    } else {
        val uri = id.toUri()
        uri.scheme == "content" && DocumentsContract.isTreeUri(uri)
    }

    fun export(uri: Uri, file: OpenFile) {
        if ((file.node as? DocumentNode)?.isSameDocument(uri) == true) {
            throw IOException("Kopya hedefi özgün dosya olamaz.")
        }
        writeNewDocument(context.contentResolver, uri, file.recoveryText)
    }

    @SuppressLint("UseKtx") // commit() must report whether the metadata actually reached disk.
    fun persist(workspaces: Collection<Workspace>, active: Workspace?) {
        val state = JSONArray()
        for (workspace in workspaces) {
            val files = JSONArray()
            for (path in workspace.tabPaths) {
                val position = workspace.tabs[path]?.selection ?: workspace.positions[path] ?: Selection()
                files.put(JSONObject().put("path", path).put("selection", position.start).put("selectionEnd", position.end))
            }
            state.put(
                JSONObject().put("id", workspace.id).put("name", workspace.displayName)
                    .put("file", workspace.activeFile.orEmpty()).put("tabs", files)
                    .put("lastEditedAt", workspace.lastEditedAt).put("lastOpenedAt", workspace.lastOpenedAt).put("showGameControls", workspace.showGameControls)
                    .put("allowConsole", workspace.allowConsole),
            )
        }
        if (!settings.edit().putString("active", active?.id).putString("state", state.toString()).commit()) {
            throw IOException("Sekme durumu kaydedilemedi. Kaynak ve taslak dosyaları korunuyor.")
        }
    }
}
