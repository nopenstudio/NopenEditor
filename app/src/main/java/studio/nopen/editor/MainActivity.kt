package studio.nopen.editor

import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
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
import studio.nopen.editor.ui.ProjectCenter
import studio.nopen.editor.ui.ProjectDrawer
import studio.nopen.editor.ui.RunScreen
import studio.nopen.editor.ui.action
import studio.nopen.editor.ui.column
import studio.nopen.editor.ui.dp
import studio.nopen.editor.ui.horizontal
import studio.nopen.editor.ui.indicator
import studio.nopen.editor.ui.label
import studio.nopen.editor.ui.row
import studio.nopen.editor.ui.rounded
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
    private lateinit var center: ProjectCenter
    private lateinit var editor: CodeEditor
    private lateinit var editorTabs: LinearLayout
    private lateinit var addTab: TextView
    private lateinit var workspaceTitle: TextView
    private lateinit var runButton: TextView
    private lateinit var breadcrumb: TextView
    private lateinit var quickKeys: View
    private lateinit var drawer: ProjectDrawer
    private lateinit var runScreen: RunScreen
    private var runPath: String? = null
    private var lastWarning: String? = null
    private var projectWarning: String? = null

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
        if (savedInstanceState?.getBoolean("editorOpen") == true && active != null) showEditor()
        else showProjectCenter()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (runScreen.isVisible) returnToCode()
                else if (editorScreen.isVisible) {
                    if (!drawer.collapse()) safely { showProjectCenter() }
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("editorOpen", editorScreen.isVisible || runScreen.isVisible)
        super.onSaveInstanceState(outState)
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
        center = ProjectCenter(this, ::newProject, { openTree.launch(null) }, ::showAppSettings) {
            safely { switchWorkspace(it) }
        }
        root.addView(center, FrameLayout.LayoutParams(-1, -1))
        editorScreen = column().apply {
            isFocusableInTouchMode = true
            visibility = View.GONE
        }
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

        workspaceTitle = label(size = 17f).apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.MIDDLE
            typeface = Typeface.DEFAULT_BOLD
        }
        runButton = action("▶ Run", background = Palette.accent, size = 15f, radius = 24) {
            safely { runCurrent() }
        }
        editorScreen.addView(row().apply {
            setPadding(dp(8), 0, dp(12), 0)
            val home = FrameLayout(this@MainActivity).apply {
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_launcher_foreground)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
                addView(action("") { safely { showProjectCenter() } }.apply {
                    contentDescription = "Proje Merkezi"
                }, FrameLayout.LayoutParams(-1, -1))
            }
            addView(home, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(workspaceTitle, LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            })
            addView(runButton, LinearLayout.LayoutParams(-2, dp(48)))
        })
        editorTabs = row()
        addTab = action("+", Palette.muted, Palette.panel, size = 19f, outline = Palette.border) { showNewTab() }
            .apply { contentDescription = "Yeni sekme" }
        editorScreen.addView(row().apply {
            setPadding(dp(10), 0, dp(10), 0)
            addView(horizontal(editorTabs), LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(addTab, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(5) })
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
        editorScreen.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        quickKeys = horizontal(row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            val keys = listOf("oluştur", "ise", "tut", "{ }", "[ ]", "'", ":", "tekrarla", "|", ".")
            for (key in keys) {
                addView(action(key, Palette.text, Palette.raised, horizontalPadding = 11,
                    radius = 18, outline = Palette.border) {
                    when (key) {
                        "{ }" -> editor.insert("{}", 1)
                        "[ ]" -> editor.insert("[]", 1)
                        else -> editor.insert(if (key.length == 1) key else "$key ")
                    }
                }.apply { typeface = Typeface.MONOSPACE }, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) })
            }
        })
        editorScreen.addView(quickKeys, LinearLayout.LayoutParams(-1, dp(50)))
        drawer = ProjectDrawer(
            this, ::newProject, { openTree.launch(null) }, { safely { switchWorkspace(it) } },
            { safely { openFile(it) } }, { createItem(directory = false) }, { createItem(directory = true) },
            ::projectSettings,
        )
        editorScreen.addView(drawer, LinearLayout.LayoutParams(-1, dp(73)))
        editorScreen.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) drawer.containerHeightChanged(bottom - top)
        }
        setContentView(root)
    }

    private fun refreshEditor() {
        val workspace = active
        val file = currentFile
        workspaceTitle.text = runCatching { workspace?.manifest()?.name }.getOrNull() ?: workspace?.root?.name.orEmpty()
        breadcrumb.text = file?.let { if (it.node.writable) it.path else "${it.path}  ·  Salt okunur" }
            ?: if (workspace != null) "Projem’den bir .ns dosyası açın veya + ile oluşturun." else ""
        breadcrumb.visibility = if (workspace != null && file?.node?.writable != true) View.VISIBLE else View.GONE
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
            val tab = column().apply {
                background = rounded(if (selected) Palette.raised else Palette.panel, 8, Palette.border)
            }
            val tabContent = row()
            tab.addView(tabContent, LinearLayout.LayoutParams(-1, 0, 1f))
            tab.addView(indicator(selected), LinearLayout.LayoutParams(-1, dp(2)))
            val filename = file.path.substringAfterLast('/')
            tabContent.addView(action(filename, if (selected) Palette.text else Palette.muted, horizontalPadding = 9) {
                safely { if (currentFile?.path != path) openFile(path) }
            }.apply {
                contentDescription = path
                maxWidth = dp(174)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                isSelected = selected
            })
            tabContent.addView(action("×", Palette.muted, horizontalPadding = 12) {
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
            if (dirty) {
                save()
                active?.markEdited()
            }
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
        showEditor()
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
            workspace.markEdited()
            store.persist(workspaces.values, active)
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
        saveCurrent()
        val node = workspace.root.child(ProjectManifest.FILE_NAME)
        val manifestData = runCatching {
            node?.let {
                val json = JSONObject(it.readText())
                json to ProjectManifest.parse(json.toString())
            }
        }.getOrNull()
        val manifest = manifestData?.second
        val canEditManifest = node?.writable == true && manifest != null
        val fields = column().apply { setPadding(dp(20), dp(6), dp(20), 0) }
        val name = dialogField("Proje adı", manifest?.name.orEmpty())
        val version = dialogField("Sürüm", manifest?.version.orEmpty())
        val entry = dialogField("Giriş dosyası", manifest?.entry.orEmpty())
        if (manifest == null) {
            fields.addView(label(if (node == null) "nopen.project.json bulunamadı." else "Manifest okunamadı.",
                13f, Palette.muted))
        } else {
            listOf("Proje adı" to name, "Sürüm" to version, "Giriş dosyası" to entry).forEach { (caption, field) ->
                fields.addView(label(caption, 12f, Palette.muted))
                fields.addView(field)
                field.isEnabled = canEditManifest
            }
        }
        val controls = CheckBox(this).apply {
            setText(R.string.project_virtual_controls)
            isChecked = workspace.showGameControls
        }
        fields.addView(controls)
        val dialog = AlertDialog.Builder(this).setTitle("Proje ayarları").setView(fields)
            .setNegativeButton("Kapat", null).setPositiveButton("Kaydet", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            safely {
                if (canEditManifest) {
                    val updated = ProjectManifest(name.text.toString().trim(), entry.text.toString().trim(),
                        version.text.toString().trim())
                    if (updated != manifest) {
                        check(workspace.resolve(updated.entry)?.isDirectory == false) { "Giriş dosyası bulunamadı." }
                        val json = manifestData.first
                        json.put("name", updated.name).put("version", updated.version).put("entry", updated.entry)
                        node.writeText(json.toString(2) + "\n")
                        workspace.markEdited()
                    }
                }
                workspace.showGameControls = controls.isChecked
                store.persist(workspaces.values, active)
                if (center.isVisible) showProjectCenter() else refreshEditor()
                dialog.dismiss()
            }
        }
    }

    private fun showAppSettings() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val text = listOfNotNull(getString(R.string.app_version, version), lastWarning, projectWarning).distinct().joinToString("\n\n")
        AlertDialog.Builder(this).setTitle("Ayarlar").setMessage(text).setPositiveButton("Kapat", null).apply {
            if (active != null) setNeutralButton("Proje ayarları") { _, _ -> projectSettings() }
        }.show().setOnDismissListener {
            lastWarning = null
            center.setWarning(projectWarning != null)
        }
    }

    private fun showProjectCenter() {
        saveCurrent()
        hideKeyboard()
        drawer.collapse()
        editorScreen.visibility = View.GONE
        center.visibility = View.VISIBLE
        projectWarning = center.show(workspaces.values)
        center.setWarning(lastWarning != null || projectWarning != null)
        center.requestFocus()
    }

    private fun showEditor() {
        center.visibility = View.GONE
        editorScreen.visibility = View.VISIBLE
        editorScreen.requestFocus()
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
        runScreen.start(NopenRuntimeBridge.Request(workspace.id, path, source), workspace.showGameControls)
    }

    private fun returnToCode() {
        hideKeyboard()
        runScreen.stop()
        runScreen.visibility = View.GONE
        showEditor()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun safely(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            val message = failure.localizedMessage ?: "İşlem tamamlanamadı."
            lastWarning = message
            center.setWarning(true)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }
}
