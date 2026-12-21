package studio.nopen.editor

import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import studio.nopen.editor.editor.CodeEditor
import studio.nopen.editor.project.OpenFile
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.WorkspaceStore
import studio.nopen.editor.project.isWorkspaceName
import studio.nopen.editor.runtime.LocalNopenRuntime
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.ui.Palette
import studio.nopen.editor.ui.ProjectDrawer
import studio.nopen.editor.ui.RunScreen
import studio.nopen.editor.ui.action
import studio.nopen.editor.ui.column
import studio.nopen.editor.ui.dp
import studio.nopen.editor.ui.horizontal
import studio.nopen.editor.ui.label
import studio.nopen.editor.ui.row
import studio.nopen.editor.ui.rule

class MainActivity : ComponentActivity() {
    private lateinit var store: WorkspaceStore
    private val workspaces = linkedMapOf<String, Workspace>()
    private var active: Workspace? = null
    private val currentFile: OpenFile? get() = active?.let { it.tabs[it.activeFile] }
    private val main = Handler(Looper.getMainLooper())
    private val saveAfterTyping = Runnable { safely { saveCurrent() } }

    private lateinit var root: FrameLayout
    private lateinit var editorScreen: LinearLayout
    private lateinit var editor: CodeEditor
    private lateinit var editorTabs: LinearLayout
    private lateinit var addTab: TextView
    private lateinit var workspaceTitle: TextView
    private lateinit var runButton: TextView
    private lateinit var breadcrumb: TextView
    private lateinit var emptyState: View
    private lateinit var quickKeys: View
    private lateinit var drawer: ProjectDrawer
    private lateinit var runScreen: RunScreen
    private var runPath: String? = null

    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) safely {
            val workspace = workspaces[uri.toString()] ?: store.openTree(uri)
            switchWorkspace(workspace)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        store = WorkspaceStore(this)
        buildScreen()
        safely {
            for (workspace in store.restore()) workspaces[workspace.id] = workspace
            active = workspaces[store.activeId] ?: workspaces.values.firstOrNull()
        }
        refreshEditor()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (runScreen.isVisible) returnToCode()
                else if (!drawer.collapse()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(saveAfterTyping)
        safely { saveCurrent() }
        store.persist(workspaces.values, active)
    }

    override fun onDestroy() {
        main.removeCallbacks(saveAfterTyping)
        runScreen.stop()
        super.onDestroy()
    }

    private fun buildScreen() {
        root = FrameLayout(this).apply { setBackgroundColor(Palette.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, maxOf(safe.bottom, ime.bottom))
            drawer.visibility = if (insets.isVisible(WindowInsetsCompat.Type.ime())) View.GONE else View.VISIBLE
            insets
        }
        editorScreen = column().apply { isFocusableInTouchMode = true }
        root.addView(editorScreen, FrameLayout.LayoutParams(-1, -1))
        runScreen = RunScreen(this, LocalNopenRuntime(), ::returnToCode) { line ->
            val location = runPath
            returnToCode()
            if (location != null) safely {
                openFile(location)
                editor.jumpToLine(line)
            }
        }.apply { visibility = View.GONE }
        root.addView(runScreen, FrameLayout.LayoutParams(-1, -1))

        workspaceTitle = label(color = Palette.muted, size = 12f).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        editorScreen.addView(row().apply {
            setPadding(dp(12), 0, dp(13), 0)
            addView(label("Nopen Editor", 17f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
            addView(workspaceTitle, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(12) })
        })
        editorTabs = row()
        addTab = action("+", Palette.mint, size = 19f) { showNewTab() }.apply {
            contentDescription = "Yeni sekme"
        }
        runButton = action("▶ Run", Palette.darkMint, Palette.mint) { safely { runCurrent() } }
        editorScreen.addView(row().apply {
            setPadding(dp(7), 0, dp(8), 0)
            addView(horizontal(editorTabs), LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(addTab, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(runButton, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(6) })
        })
        editorScreen.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
        breadcrumb = label(size = 12f, color = Palette.muted).apply {
            setPadding(dp(13), 0, dp(13), 0)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        editorScreen.addView(breadcrumb, LinearLayout.LayoutParams(-1, dp(34)))

        editor = CodeEditor(this) { value ->
            currentFile?.let { file ->
                file.text = value
                file.dirty = true
                main.removeCallbacks(saveAfterTyping)
                main.postDelayed(saveAfterTyping, 450L)
            }
        }
        emptyState = column().apply {
            gravity = Gravity.CENTER
            setBackgroundColor(Palette.editor)
            addView(label("Bir çalışma alanı açın", 19f))
            addView(row().apply {
                setPadding(0, dp(15), 0, 0)
                addView(action("Yeni Proje", Palette.darkMint, Palette.mint, onClick = ::newProject))
                addView(action("Klasör aç", Palette.mint, Palette.raised) { openTree.launch(null) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            })
        }
        editorScreen.addView(FrameLayout(this).apply {
            addView(editor, FrameLayout.LayoutParams(-1, -1))
            addView(emptyState, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        quickKeys = horizontal(row().apply {
            setPadding(dp(6), 0, dp(6), 0)
            for (key in listOf("oluştur", "ise", "tekrarla", "tut", "{", "}", "[", "]", "|", "'", ":", ".")) {
                val insertion = if (key.length == 1) key else "$key "
                addView(action(key, Palette.mint, Palette.raised, horizontalPadding = 11) { editor.insert(insertion) },
                    LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(4) })
            }
        })
        editorScreen.addView(quickKeys, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4) })
        drawer = ProjectDrawer(
            this, ::newProject, { openTree.launch(null) }, { safely { switchWorkspace(it) } },
            { safely { openFile(it) } }, { createItem(directory = false) }, { createItem(directory = true) },
            ::projectSettings,
        )
        editorScreen.addView(drawer, LinearLayout.LayoutParams(-1, dp(76)))
        editorScreen.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) drawer.containerHeightChanged(bottom - top)
        }
        setContentView(root)
    }

    private fun refreshEditor() {
        val workspace = active
        val file = currentFile
        workspaceTitle.text = workspace?.root?.name.orEmpty()
        emptyState.visibility = if (workspace == null) View.VISIBLE else View.GONE
        breadcrumb.text = file?.let { if (it.node.writable) it.path else "${it.path}  ·  Salt okunur" }
            ?: if (workspace != null) "Projem’den bir .ns dosyası açın veya + ile oluşturun." else ""
        breadcrumb.visibility = if (workspace == null) View.GONE else View.VISIBLE
        val writable = file?.node?.writable == true
        editor.show(file?.text.orEmpty(), file?.selection ?: 0, writable)
        quickKeys.visibility = if (writable) View.VISIBLE else View.GONE
        runButton.isEnabled = workspace != null
        runButton.alpha = if (workspace == null) .45f else 1f
        renderTabs()
        drawer.update(workspace, workspaces.values)
    }

    private fun renderTabs() {
        editorTabs.removeAllViews()
        val workspace = active
        for ((path, file) in workspace?.tabs.orEmpty()) {
            val selected = path == workspace?.activeFile
            val tab = row().apply { setBackgroundColor(if (selected) Palette.raised else Palette.background) }
            val filename = file.path.substringAfterLast('/')
            tab.addView(action(filename, if (selected) Palette.mint else Palette.text, horizontalPadding = 9) {
                safely { if (currentFile?.path != path) openFile(path) }
            }.apply {
                contentDescription = path
                maxWidth = dp(174)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                isSelected = selected
            })
            tab.addView(action("×", Palette.muted, horizontalPadding = 12) {
                safely { closeFile(path) }
            }.apply { contentDescription = "$filename sekmesini kapat" })
            editorTabs.addView(tab, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(4) })
        }
    }

    private fun showNewTab() {
        val menu = PopupMenu(this, addTab)
        if (active == null) {
            menu.menu.add("Yeni Proje").setOnMenuItemClickListener { newProject(); true }
            menu.menu.add("Klasör aç").setOnMenuItemClickListener { openTree.launch(null); true }
        } else {
            menu.menu.add("Yeni .ns dosyası").setOnMenuItemClickListener { createItem(directory = false); true }
            menu.menu.add("Proje ağacından aç").setOnMenuItemClickListener { drawer.showProject(); true }
        }
        menu.show()
    }

    private fun saveCurrent() {
        currentFile?.apply {
            selection = editor.cursor.coerceAtMost(text.length)
            save()
        }
    }

    private fun openFile(path: String) {
        val workspace = active ?: return
        saveCurrent()
        workspace.open(path)
        workspace.activeFile = path
        refreshEditor()
        store.persist(workspaces.values, active)
        val index = workspace.tabs.keys.indexOf(path)
        editorTabs.post {
            val tab = editorTabs.getChildAt(index) ?: return@post
            tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height))
        }
    }

    private fun closeFile(path: String) {
        val workspace = active ?: return
        saveCurrent()
        workspace.tabs[path]?.save()
        workspace.tabs.remove(path)
        if (workspace.activeFile == path) workspace.activeFile = workspace.tabs.keys.lastOrNull()
        refreshEditor()
        store.persist(workspaces.values, active)
    }

    private fun switchWorkspace(workspace: Workspace) {
        saveCurrent()
        if (workspace.tabs.isEmpty()) {
            val entry = runCatching { workspace.manifest()?.entry }.getOrNull() ?: "src/main.ns"
            if (workspace.resolve(entry)?.isDirectory == false) {
                workspace.open(entry)
                workspace.activeFile = entry
            }
        }
        hideKeyboard()
        workspaces[workspace.id] = workspace
        active = workspace
        refreshEditor()
        store.persist(workspaces.values, active)
    }

    private fun newProject() = nameDialog("Yeni Proje", "Proje adı") { name ->
        saveCurrent()
        switchWorkspace(store.createProject(name))
    }

    private fun createItem(directory: Boolean) = safely {
        val workspace = active ?: return@safely
        val location = workspace.selectedDirectory
        val parent = workspace.resolve(location) ?: error("Hedef dizin bulunamadı.")
        check(parent.writable) { "Bu dizin salt okunur." }
        val title = if (directory) "Yeni alt klasör" else "Yeni .ns dosyası"
        nameDialog(title, if (directory) "Klasör adı" else "Dosya adı", "Hedef: /$location") { input ->
            saveCurrent()
            val name = if (directory || input.endsWith(".ns")) input else "$input.ns"
            require(isWorkspaceName(input) && isWorkspaceName(name) && name != ".ns") { "Geçerli bir ad girin." }
            check(parent.child(name) == null) { "Bu ad zaten kullanılıyor." }
            val created = if (directory) parent.createDirectory(name) else parent.createFile(name)
            val path = if (location.isEmpty()) created.name else "$location/${created.name}"
            workspace.expandedDirectories.add(location)
            if (directory) {
                workspace.selectedDirectory = path
                workspace.expandedDirectories.add(path)
                drawer.update(workspace, workspaces.values)
            } else {
                openFile(path)
            }
        }
    }

    private fun projectSettings() = safely {
        val workspace = active ?: return@safely
        val node = workspace.root.child(ProjectManifest.FILE_NAME)
        if (node == null) {
            Toast.makeText(this, "Bu dizinde nopen.project.json bulunamadı.", Toast.LENGTH_SHORT).show()
            return@safely
        }
        val json = JSONObject(node.readText())
        val manifest = ProjectManifest.parse(json.toString())
        val fields = column().apply { setPadding(dp(20), dp(6), dp(20), 0) }
        val name = dialogField("Proje adı", manifest.name)
        val version = dialogField("Sürüm", manifest.version)
        val entry = dialogField("Giriş dosyası", manifest.entry)
        listOf("Proje adı" to name, "Sürüm" to version, "Giriş dosyası" to entry).forEach { (label, field) ->
            fields.addView(label(label, 12f, Palette.muted))
            fields.addView(field)
            field.isEnabled = node.writable
        }
        val dialog = AlertDialog.Builder(this).setTitle("Proje ayarları").setView(fields)
            .setNegativeButton("Kapat", null).apply {
                if (node.writable) setPositiveButton("Kaydet", null)
            }.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            safely {
                val updated = ProjectManifest(name.text.toString().trim(), entry.text.toString().trim(),
                    version.text.toString().trim())
                check(workspace.resolve(updated.entry)?.isDirectory == false) { "Giriş dosyası bulunamadı." }
                json.put("name", updated.name).put("version", updated.version).put("entry", updated.entry)
                node.writeText(json.toString(2) + "\n")
                drawer.update(workspace, workspaces.values)
                dialog.dismiss()
            }
        }
    }

    private fun nameDialog(title: String, hint: String, message: String? = null, commit: (String) -> Unit) {
        val field = dialogField(hint)
        val content = column().apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(field)
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setMessage(message).setView(content)
            .setNegativeButton("İptal", null).setPositiveButton("Oluştur", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    commit(field.text.toString().trim())
                    dialog.dismiss()
                } catch (failure: Exception) {
                    field.error = failure.localizedMessage ?: "Oluşturulamadı."
                }
            }
        }
        field.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun dialogField(hint: String, value: String = "") = EditText(this).apply {
        this.hint = hint
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setText(value)
    }

    private fun runCurrent() {
        val workspace = active ?: return
        saveCurrent()
        val path = currentFile?.path ?: workspace.manifest()?.entry ?: error("Önce bir .ns dosyası açın.")
        val source = workspace.resolve(path)?.takeUnless { it.isDirectory }?.readText()
            ?: error("Çalıştırılacak dosya bulunamadı.")
        hideKeyboard()
        runPath = path
        editorScreen.visibility = View.GONE
        runScreen.visibility = View.VISIBLE
        runScreen.start(NopenRuntimeBridge.Request(workspace.id, path, source))
    }

    private fun returnToCode() {
        hideKeyboard()
        runScreen.stop()
        runScreen.visibility = View.GONE
        editorScreen.visibility = View.VISIBLE
        editorScreen.requestFocus()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun safely(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            Toast.makeText(this, failure.localizedMessage ?: "İşlem tamamlanamadı.", Toast.LENGTH_LONG).show()
        }
    }
}
