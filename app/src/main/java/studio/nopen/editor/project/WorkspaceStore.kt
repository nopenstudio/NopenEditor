package studio.nopen.editor.project

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal class Workspace(val id: String, val root: WorkspaceNode) {
    val tabs = linkedMapOf<String, OpenFile>()
    var activeFile: String? = null
    var selectedDirectory = ""
    var lastEditedAt = 0L
    var showGameControls = false
    val expandedDirectories = mutableSetOf("", "src")

    fun resolve(path: String): WorkspaceNode? {
        var current = root
        if (path.isEmpty()) return current
        for (name in path.split('/')) {
            if (!isWorkspaceName(name) || !current.isDirectory) return null
            current = current.child(name) ?: return null
        }
        return current
    }

    fun open(path: String): OpenFile = tabs.getOrPut(path) {
        val node = resolve(path)?.takeUnless { it.isDirectory } ?: throw IOException("Dosya bulunamadı.")
        OpenFile(path, node, node.readText().replace("\r\n", "\n").replace('\r', '\n'))
    }

    fun manifest(): ProjectManifest? = root.child(ProjectManifest.FILE_NAME)?.let { ProjectManifest.parse(it.readText()) }

    fun markEdited() {
        lastEditedAt = System.currentTimeMillis()
    }
}

internal class OpenFile(val path: String, val node: WorkspaceNode, var text: String) {
    var dirty = false
    var selection = 0

    fun save() {
        if (dirty) {
            node.writeText(text)
            dirty = false
        }
    }
}

internal class WorkspaceStore(private val context: Context) {
    private val settings = context.getSharedPreferences("workspaces", Context.MODE_PRIVATE)
    private val projects = File(context.filesDir, "projects")

    val activeId: String? get() = settings.getString("active", null)

    fun createProject(name: String): Workspace {
        require(isWorkspaceName(name)) { "Geçerli bir proje adı girin." }
        val manifest = ProjectManifest(name)
        if (!projects.isDirectory && !projects.mkdirs()) throw IOException("Çalışma alanı açılamadı.")
        val folder = File(projects, name)
        if (!folder.mkdir()) throw IOException("Bu adla bir proje var veya dizin oluşturulamadı.")
        val root = LocalNode(folder)
        try {
            root.createFile(ProjectManifest.FILE_NAME).writeText(manifest.toJson())
            val src = root.createDirectory("src")
            src.createFile("main.ns").writeText(
                "// ${manifest.name}\n\"Merhaba, Nopen!\"yı tut.\n// Girdi denemesi için: satir_oku."
            )
            listOf("libs", "assets", "build").forEach { root.createDirectory(it) }
        } catch (failure: Exception) {
            folder.deleteRecursively()
            throw failure
        }
        return Workspace("local:$name", root).apply { markEdited() }
    }

    fun openTree(uri: Uri): Workspace {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = context.contentResolver
        val writeGranted = try {
            resolver.takePersistableUriPermission(uri, read or write)
            true
        } catch (_: SecurityException) {
            resolver.takePersistableUriPermission(uri, read)
            false
        }
        return Workspace(uri.toString(), DocumentNode.open(resolver, uri, writeGranted))
    }

    fun restore(): List<Workspace> {
        val state = JSONArray(settings.getString("state", "[]"))
        return (0 until state.length()).mapNotNull { index ->
            val entry = state.getJSONObject(index)
            val id = entry.getString("id")
            val root = if (id.startsWith("local:")) {
                val name = id.removePrefix("local:")
                if (!isWorkspaceName(name)) return@mapNotNull null
                File(projects, name).takeIf(File::isDirectory)?.let(::LocalNode)
            } else {
                val uri = id.toUri()
                val permission = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
                permission?.let {
                    runCatching { DocumentNode.open(context.contentResolver, uri, it.isWritePermission) }.getOrNull()
                }
            } ?: return@mapNotNull null
            Workspace(id, root).apply {
                lastEditedAt = entry.optLong("lastEditedAt")
                showGameControls = entry.optBoolean("showGameControls")
                val files = entry.getJSONArray("tabs")
                for (tab in 0 until files.length()) {
                    val saved = files.getJSONObject(tab)
                    runCatching {
                        val file = open(saved.getString("path"))
                        file.selection = saved.optInt("selection").coerceIn(0, file.text.length)
                    }
                }
                activeFile = entry.optString("file").takeIf(tabs::containsKey) ?: tabs.keys.firstOrNull()
            }
        }
    }

    fun persist(workspaces: Collection<Workspace>, active: Workspace?) {
        val state = JSONArray()
        for (workspace in workspaces) {
            val files = JSONArray()
            for (file in workspace.tabs.values) {
                files.put(JSONObject().put("path", file.path).put("selection", file.selection))
            }
            state.put(
                JSONObject()
                    .put("id", workspace.id)
                    .put("file", workspace.activeFile.orEmpty())
                    .put("tabs", files)
                    .put("lastEditedAt", workspace.lastEditedAt)
                    .put("showGameControls", workspace.showGameControls)
            )
        }
        settings.edit {
            putString("active", active?.id)
            putString("state", state.toString())
        }
    }
}
