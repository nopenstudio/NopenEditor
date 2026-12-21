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
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import studio.nopen.editor.editor.CodeEditor
import studio.nopen.editor.editor.Selection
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
    private lateinit var undoAction: TextView
    private lateinit var redoAction: TextView
    private lateinit var saveAction: TextView
    private var pendingCopy: Pair<String, String>? = null
    private var saveError: String? = null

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
            val workspace = store.openTree(uri, workspaces[uri.toString()])
            switchWorkspace(workspace)
        }
    }

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pending = pendingCopy
        pendingCopy = null
        if (uri != null && pending != null) safely {
            val file = workspaces[pending.first]?.open(pending.second) ?: error("Taslak bulunamadı.")
            store.export(uri, file)
            Toast.makeText(this, "Kopya doğrulandı. Özgün dosya korundu.", Toast.LENGTH_LONG).show()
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
        savedInstanceState?.getString("copyWorkspace")?.let { id ->
            savedInstanceState.getString("copyPath")?.let { pendingCopy = id to it }
        }
        safely {
            for (workspace in store.restore()) workspaces[workspace.id] = workspace
            active = workspaces[store.activeId] ?: workspaces.values.firstOrNull()
        }
        if (savedInstanceState?.getBoolean("editorOpen") == true && active != null) {
            safely { active?.let { switchWorkspace(it) } }
            if (!editorScreen.isVisible) showProjectCenter()
        } else showProjectCenter()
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
        pendingCopy?.let {
            outState.putString("copyWorkspace", it.first)
            outState.putString("copyPath", it.second)
        }
        safely {
            currentFile?.selection = editor.selection
            store.persist(workspaces.values, active)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(saveAfterTyping)
        safely { leaveCurrent() }
        safely { store.persist(workspaces.values, active) }
    }

    override fun onResume() {
        super.onResume()
        val workspace = active ?: return
        val file = currentFile
        safely {
            store.refreshAccess(workspace)
            if (editorScreen.isVisible) {
                file?.selection = editor.selection
                if (file != null && !file.dirty) {
                    runCatching { workspace.open(file.path, refreshClean = true) }.onFailure {
                        workspace.tabs.remove(file.path)
                        workspace.positions[file.path] = file.selection
                        reportFailure(it)
                    }
                }
                refreshEditor()
            } else if (center.isVisible) refreshCenter()
        }
    }

    override fun onStop() {
        if (runScreen.isVisible) runScreen.stop()
        super.onStop()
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
        runScreen = RunScreen(this, LocalNopenRuntime(), ::returnToCode) { path, line ->
            val location = path ?: runPath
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
            setPadding(dp(13), dp(5), dp(13), dp(5))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        editorScreen.addView(breadcrumb, LinearLayout.LayoutParams(-1, -2))

        editor = CodeEditor(this) { value, edit ->
            currentFile?.let { file ->
                val changed = file.dirty
                file.text = value
                edit?.let(file.history::add)
                main.removeCallbacks(saveAfterTyping)
                try {
                    file.checkpoint()
                    saveError = null
                    if (active?.external == false && file.dirty) main.postDelayed(saveAfterTyping, 650L)
                } catch (failure: Exception) {
                    if (saveError == null) reportFailure(failure)
                    saveError = "Taslak diske yazılamadı. Uygulamadan ayrılmadan alan açın veya metni kopyalayın."
                }
                updateEditorActions()
                if (changed != file.dirty) renderTabs()
            }
        }
        editorScreen.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        quickKeys = horizontal(row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            saveAction = action("Kaydet", outline = Palette.border) { safely { explicitSave() } }
            undoAction = action("↶", outline = Palette.border) {
                currentFile?.history?.takeUndo()?.let { editor.applyEdit(it, undo = true) }
                updateEditorActions()
            }.apply { contentDescription = "Geri al" }
            redoAction = action("↷", outline = Palette.border) {
                currentFile?.history?.takeRedo()?.let { editor.applyEdit(it, undo = false) }
                updateEditorActions()
            }.apply { contentDescription = "Yinele" }
            for (button in listOf(saveAction, undoAction, redoAction)) {
                addView(button, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) })
            }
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
        workspaceTitle.text = runCatching { workspace?.manifest()?.name }.getOrNull() ?: workspace?.displayName.orEmpty()
        editor.show(file?.text.orEmpty(), file?.selection ?: Selection(), file?.editable == true &&
            (workspace?.accessError == null || file.dirty))
        quickKeys.visibility = if (file != null) View.VISIBLE else View.GONE
        runButton.isEnabled = workspace != null
        runButton.alpha = if (workspace == null) .45f else 1f
        updateEditorActions()
        renderTabs()
        drawer.update(workspace, workspaces.values)
    }

    private fun updateEditorActions() {
        val workspace = active
        val file = currentFile
        undoAction.isEnabled = editor.writable && file?.history?.canUndo == true
        redoAction.isEnabled = editor.writable && file?.history?.canRedo == true
        undoAction.alpha = if (undoAction.isEnabled) 1f else .45f
        redoAction.alpha = if (redoAction.isEnabled) 1f else .45f
        saveAction.setText(if (workspace?.external == true || saveError != null || file?.node == null) {
            R.string.save_copy
        } else R.string.save_source)
        breadcrumb.text = saveError ?: workspace?.accessError ?: when {
            file == null -> "Projem’den bir .ns dosyası açın veya + ile oluşturun."
            file.dirty && workspace?.external == true -> "Taslak korundu • Özgün dosya için kopya kaydedin"
            file.dirty -> "Yerel taslak korundu"
            !file.editable -> "${file.path} • Salt okunur"
            workspace?.external == true -> "Harici klasör • Kopya olarak kaydet"
            else -> ""
        }
        breadcrumb.visibility = if (workspace != null && breadcrumb.text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun renderTabs() {
        editorTabs.removeAllViews()
        val workspace = active
        for (path in workspace?.tabPaths.orEmpty()) {
            val selected = path == workspace?.activeFile
            val tab = column().apply {
                background = rounded(if (selected) Palette.raised else Palette.panel, 8, Palette.border)
            }
            val tabContent = row()
            tab.addView(tabContent, LinearLayout.LayoutParams(-1, 0, 1f))
            tab.addView(indicator(selected), LinearLayout.LayoutParams(-1, dp(2)))
            val filename = path.substringAfterLast('/')
            val dirty = workspace?.tabs?.get(path)?.dirty == true || path in workspace?.draftPaths.orEmpty()
            tabContent.addView(action(if (dirty) "• $filename" else filename, if (selected) Palette.text else Palette.muted, horizontalPadding = 9) {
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
            menu.menu.add("Kopya kaydet").setOnMenuItemClickListener { safely { copyCurrent() }; true }
            menu.menu.add("Proje ağacından aç").setOnMenuItemClickListener { drawer.showProject(); true }
        }
        menu.show()
    }

    private fun saveCurrent() {
        val file = currentFile ?: return
        file.selection = editor.selection
        try {
            file.saveLocal()
            saveError = null
        } catch (failure: Exception) {
            saveError = failure.localizedMessage ?: "Kaydedilemedi."
            throw failure
        } finally {
            updateEditorActions()
            renderTabs()
        }
    }

    private fun leaveCurrent() {
        val file = currentFile ?: return
        file.selection = editor.selection
        file.checkpoint()
        if (file.dirty && active?.external == false) safely { saveCurrent() }
    }

    private fun explicitSave() {
        if (active?.external == true || saveError != null || currentFile?.node == null) copyCurrent()
        else saveCurrent()
    }

    private fun copyCurrent() {
        val workspace = active ?: return
        val file = currentFile ?: return
        file.checkpoint()
        pendingCopy = workspace.id to file.path
        store.persist(workspaces.values, active)
        exportFile.launch(file.path.substringAfterLast('/').removeSuffix(".ns") + "-kopya.ns")
    }

    private fun openFile(path: String) {
        val workspace = active ?: return
        leaveCurrent()
        workspace.open(path, refreshClean = true)
        workspace.activeFile = path
        saveError = null
        refreshEditor()
        store.persist(workspaces.values, active)
        val index = workspace.tabPaths.indexOf(path)
        editorTabs.post {
            val tab = editorTabs.getChildAt(index) ?: return@post
            tab.requestRectangleOnScreen(android.graphics.Rect(0, 0, tab.width, tab.height))
        }
    }

    private fun closeFile(path: String) {
        val workspace = active ?: return
        leaveCurrent()
        workspace.tabs[path]?.checkpoint()
        val wasDraft = path in workspace.draftPaths
        workspace.tabs.remove(path)
        workspace.positions.remove(path)
        if (workspace.activeFile == path) selectFirstFile(workspace, workspace.tabPaths.asReversed())
        saveError = null
        refreshEditor()
        store.persist(workspaces.values, active)
        if (wasDraft) Toast.makeText(this, "Taslak Araçlar altında korundu.", Toast.LENGTH_LONG).show()
    }

    private fun selectFirstFile(workspace: Workspace, paths: List<String>) {
        workspace.activeFile = null
        for (path in paths.distinct()) {
            val result = runCatching { workspace.open(path, refreshClean = true) }
            if (result.isSuccess) {
                workspace.activeFile = path
                return
            }
            result.exceptionOrNull()?.let(::reportFailure)
        }
    }

    private fun switchWorkspace(workspace: Workspace) {
        leaveCurrent()
        store.refreshAccess(workspace)
        if (workspace.accessError != null && workspace.draftPaths.isEmpty()) {
            AlertDialog.Builder(this).setTitle(workspace.displayName).setMessage(workspace.accessError)
                .setNegativeButton("Kapat", null).apply {
                    if (workspace.external) setPositiveButton("Klasörü yeniden seç") { _, _ ->
                        openTree.launch(workspace.id.toUri())
                    }
                }.show()
            return
        }
        val entry = if (workspace.availableRoot != null) {
            try {
                val manifest = workspace.manifest()
                if (manifest != null) workspace.displayName = manifest.name
                manifest?.entry ?: "src/main.ns"
            } catch (_: Exception) {
                reportFailure(java.io.IOException("Manifest okunamadı. Dosyaları proje ağacından açabilirsiniz."))
                null
            }
        } else null
        val candidates = listOfNotNull(workspace.activeFile) + workspace.tabPaths + workspace.draftPaths
        val fallback = if (entry != null && runCatching { workspace.resolve(entry)?.isDirectory == false }.getOrDefault(false)) {
            listOf(entry)
        } else emptyList()
        selectFirstFile(workspace, candidates + fallback)
        hideKeyboard()
        workspaces[workspace.id] = workspace
        active = workspace
        workspace.lastOpenedAt = System.currentTimeMillis()
        saveError = null
        refreshEditor()
        showEditor()
        store.persist(workspaces.values, active)
    }

    private fun newProject() = nameDialog("Yeni Proje", "Proje adı") { name ->
        leaveCurrent()
        switchWorkspace(store.createProject(name))
    }

    private fun createItem(directory: Boolean) = safely {
        val workspace = active ?: return@safely
        val location = workspace.selectedDirectory
        val parent = workspace.resolve(location) ?: error("Hedef dizin bulunamadı.")
        check(parent.writable) { "Bu dizin salt okunur." }
        val title = if (directory) "Yeni alt klasör" else "Yeni .ns dosyası"
        nameDialog(title, if (directory) "Klasör adı" else "Dosya adı", "Hedef: /$location") { input ->
            leaveCurrent()
            store.refreshAccess(workspace)
            val currentParent = workspace.resolve(location) ?: error("Hedef dizin bulunamadı.")
            val name = if (directory || input.endsWith(".ns")) input else "$input.ns"
            require(isWorkspaceName(input) && isWorkspaceName(name) && name != ".ns") { "Geçerli bir ad girin." }
            check(currentParent.writable && currentParent.child(name) == null) { "Dizin salt okunur veya ad kullanılıyor." }
            val created = if (directory) currentParent.createDirectory(name) else currentParent.createFile(name)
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
        leaveCurrent()
        val node = workspace.availableRoot?.child(ProjectManifest.FILE_NAME)
        val manifestData = runCatching {
            node?.let {
                val raw = it.readText()
                raw to ProjectManifest.parse(raw)
            }
        }.getOrNull()
        val manifest = manifestData?.second
        val canEditManifest = !workspace.external && node?.writable == true && manifest != null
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
                        val json = JSONObject(manifestData.first)
                        json.put("name", updated.name).put("version", updated.version).put("entry", updated.entry)
                        node.writeText(json.toString(2) + "\n", manifestData.first)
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
        leaveCurrent()
        safely { store.persist(workspaces.values, active) }
        hideKeyboard()
        drawer.collapse()
        editorScreen.visibility = View.GONE
        center.visibility = View.VISIBLE
        refreshCenter()
        center.requestFocus()
    }

    private fun refreshCenter() {
        projectWarning = center.show(workspaces.values)
        center.setWarning(lastWarning != null || projectWarning != null)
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
        val file = currentFile
        file?.checkpoint()
        val path = file?.path ?: workspace.manifest()?.entry ?: error("Önce bir .ns dosyası açın.")
        val source = file?.text ?: workspace.resolve(path)?.takeUnless { it.isDirectory }?.readText()
            ?: error("Çalıştırılacak dosya bulunamadı.")
        hideKeyboard()
        runPath = path
        editorScreen.visibility = View.GONE
        runScreen.visibility = View.VISIBLE
        runScreen.start(NopenRuntimeBridge.Request(workspace.id, path, source, file?.dirty == true), workspace.showGameControls)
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
            reportFailure(failure)
        }
    }

    private fun reportFailure(failure: Throwable) {
        val message = failure.localizedMessage ?: "İşlem tamamlanamadı."
        lastWarning = message
        center.setWarning(true)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
