package studio.nopen.editor

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.net.Uri
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import org.json.JSONObject
import studio.nopen.editor.compiler.CanonicalCompiler
import studio.nopen.editor.compiler.CanonicalCompilerCalls
import studio.nopen.editor.compiler.OperatorTable
import studio.nopen.editor.project.artifactLibraries
import studio.nopen.editor.project.projectAppPath
import studio.nopen.editor.runtime.RuntimeLink
import studio.nopen.editor.ui.LessonGuide
import studio.nopen.editor.project.ArchiveDelivery
import studio.nopen.editor.project.ProjectArchive
import studio.nopen.editor.project.ProjectCompileError
import studio.nopen.editor.project.buildInputs
import studio.nopen.editor.project.buildProject
import studio.nopen.editor.project.compileProject
import studio.nopen.editor.project.copyBounded
import studio.nopen.editor.project.projectAppName
import studio.nopen.editor.project.portableProjectName
import studio.nopen.editor.project.readBinary
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.ui.OperatorTableView
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import studio.nopen.editor.editor.CodeEditor
import studio.nopen.editor.editor.CompletionIndex
import studio.nopen.editor.editor.NopenSyntax
import studio.nopen.editor.editor.ProjectIndexLoader
import studio.nopen.editor.editor.QuietDiagnostics
import studio.nopen.editor.editor.UnusedSymbols
import studio.nopen.editor.editor.SourceSymbols
import studio.nopen.editor.editor.TextEdit
import studio.nopen.editor.editor.SdkCatalog
import studio.nopen.editor.editor.Selection
import studio.nopen.editor.packages.CatalogPackage
import studio.nopen.editor.packages.PackageManager
import studio.nopen.editor.packages.PackageValidation
import studio.nopen.editor.project.OpenFile
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.WorkspaceStore
import studio.nopen.editor.project.isWorkspaceName
import studio.nopen.editor.project.nsDemoSource
import studio.nopen.editor.project.BclExample
import studio.nopen.editor.project.BuiltInLibraries
import studio.nopen.editor.runtime.AppPolicyInspector
import studio.nopen.editor.runtime.LocalNopenRuntime
import studio.nopen.editor.runtime.NetAllowRule
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.ui.LibraryCatalogState
import studio.nopen.editor.ui.NetworkPermissionDialog
import studio.nopen.editor.ui.NopenDocumentView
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
    private var document: NopenDocumentView? = null
    private var documentPanel: FrameLayout? = null
    private lateinit var editorScreen: LinearLayout
    private lateinit var center: ProjectCenter
    private lateinit var editor: CodeEditor
    private lateinit var editorTabs: LinearLayout
    private lateinit var addTab: TextView
    private lateinit var workspaceTitle: TextView
    private lateinit var runButton: TextView
    private lateinit var breadcrumb: TextView
    private lateinit var completionRow: LinearLayout
    private lateinit var completionBar: View
    private lateinit var quickKeys: View
    private lateinit var table: OperatorTableView
    private lateinit var tableToggle: TextView
    private val rawTables = mutableSetOf<Pair<String, String>>()
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var delivery: ArchiveDelivery
    private lateinit var packages: PackageManager
    private lateinit var statusLine: TextView
    private lateinit var indexLoader: ProjectIndexLoader
    private val indexWorker = Executors.newSingleThreadExecutor()
    private var projectIndex = CompletionIndex(emptyList(), emptyList())
    private var indexedWorkspace: Workspace? = null
    private var indexGeneration = 0L
    private var indexLoad: Future<*>? = null
    private var indexing = false
    private val sourceUpdates = linkedMapOf<String, String>()
    private val indexAfterTyping = Runnable { indexEditedSources() }
    private val quietDiagnostics = QuietDiagnostics()
    private val editorPreferences by lazy { getSharedPreferences("editor", MODE_PRIVATE) }
    private var displayedFile: OpenFile? = null
    private var fullDiagnostics = false
    private val diagnosticTick = Runnable { tickDiagnostics() }
    private var diagnosticGeneration = 0L
    private var diagnosticTask: Future<*>? = null
    private var scanning = false
    private var sourceError: ProjectCompileError? = null
    private var catalogState = LibraryCatalogState(catalogUrl = PackageManager.DEFAULT_CATALOG_URL)
    private var outbound: File? = null
    private var building = false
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

    private val importZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) performIo({ store.importZip(uri) }) { workspace ->
            workspaces[workspace.id] = workspace
            store.persist(workspaces.values, active)
            switchWorkspace(workspace)
        }
    }

    private val saveZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip"), ::saveArtifact)
    private val saveApp = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), ::saveArtifact)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quietDiagnostics.delaySeconds = editorPreferences.getInt("scan_delay_seconds", QuietDiagnostics.DEFAULT_DELAY_SECONDS)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        store = WorkspaceStore(this)
        delivery = ArchiveDelivery(this)
        packages = PackageManager(File(filesDir, "package-cache"))
        indexLoader = ProjectIndexLoader(applicationContext, packages)
        val savedCatalogUrl = getSharedPreferences("packages", MODE_PRIVATE)
            .getString("catalogUrl", PackageManager.DEFAULT_CATALOG_URL)
            ?.takeIf { it.isNotBlank() }
            ?: PackageManager.DEFAULT_CATALOG_URL
        val cached = packages.readCachedCatalog()
        catalogState = LibraryCatalogState(
            loading = false,
            fromCache = cached != null,
            catalogUrl = savedCatalogUrl,
            index = cached,
        )
        outbound = savedInstanceState?.getString("outbound")?.let(delivery::restore)
        buildScreen()
        savedInstanceState?.getString("copyWorkspace")?.let { id ->
            savedInstanceState.getString("copyPath")?.let { pendingCopy = id to it }
        }
        safely {
            for (workspace in store.restore()) workspaces[workspace.id] = workspace
            active = workspaces[store.activeId] ?: workspaces.values.firstOrNull()
        }
        if (runScreen.reattachIfRunning()) {
            center.visibility = View.GONE
            editorScreen.visibility = View.GONE
            runScreen.visibility = View.VISIBLE
        } else if (savedInstanceState?.getBoolean("editorOpen") == true && active != null) {
            safely { active?.let { switchWorkspace(it) } }
            if (!editorScreen.isVisible) showProjectCenter()
        } else showProjectCenter()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (runScreen.isVisible || documentPanel != null) returnToCode()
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
        outbound?.let { outState.putString("outbound", it.absolutePath) }
        outState.putBoolean("editorOpen", editorScreen.isVisible || runScreen.isVisible || documentPanel != null)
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
        document?.pauseRendering()
        super.onPause()
        main.removeCallbacks(saveAfterTyping)
        safely { leaveCurrent() }
        safely { store.persist(workspaces.values, active) }
    }

    override fun onResume() {
        super.onResume()
        document?.resumeRendering()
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
                reloadIndex(workspace)
            } else if (center.isVisible) refreshCenter()
        }
    }

    override fun onStop() {
        // Keep active Nopen programs running in the background via NopenBackgroundService.
        super.onStop()
    }

    override fun onDestroy() {
        closeDocument()
        main.removeCallbacks(saveAfterTyping)
        main.removeCallbacks(indexAfterTyping)
        main.removeCallbacks(diagnosticTick)
        indexLoad?.cancel(true)
        indexWorker.shutdownNow()
        diagnosticTask?.cancel(false)
        if (isFinishing) runScreen.stop() else runScreen.detachUi()
        io.shutdown()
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
        center = ProjectCenter(this, ::newProject, ::newDemoProject, { openTree.launch(null) }, ::showAppSettings,
            ::chooseZip, ::showLessons, ::openRuntime, ::newBclExample, ::showSdk, { archiveMenu(it) }) {
            safely { switchWorkspace(it) }
        }
        root.addView(center, FrameLayout.LayoutParams(-1, -1))
        editorScreen = column().apply {
            isFocusableInTouchMode = true
            visibility = View.GONE
        }
        root.addView(editorScreen, FrameLayout.LayoutParams(-1, -1))
        val runtime = if (NativeCalls.available) NativeNopenRuntime(filesDir) else LocalNopenRuntime()
        runScreen = RunScreen(this, runtime, ::returnToCode, onJump = { path, line ->
            val location = path ?: runPath
            returnToCode()
            if (location != null) safely {
                val workspace = active ?: return@safely
                val target = if ('/' !in location && workspace.resolve(location) == null) {
                    val manifest = workspace.manifest()
                    val entry = manifest?.entry?.takeIf { it.substringAfterLast('/') == location }
                    val library = manifest?.libsDir?.let { if (it == ".") location else "$it/$location" }
                        ?.takeIf { workspace.resolve(it) != null }
                    entry ?: library ?: location
                } else location
                if (target.endsWith(".nst", ignoreCase = true)) rawTables.add(workspace.id to target)
                openFile(target)
                editor.jumpToLine(line)
            }
        }).apply { visibility = View.GONE }
        root.addView(runScreen, FrameLayout.LayoutParams(-1, -1))

        workspaceTitle = label(size = 17f).apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.MIDDLE
            typeface = Typeface.DEFAULT_BOLD
        }
        tableToggle = action("Tablo", outline = Palette.border) { toggleTable() }
        runButton = action("▶ Run", background = Palette.accent, size = 15f, radius = 24) {
            safely { runCurrent() }
        }
        editorScreen.addView(row().apply {
            setPadding(dp(8), 0, dp(12), 0)
            val home = FrameLayout(this@MainActivity).apply {
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_editor_app)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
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
            addView(tableToggle, LinearLayout.LayoutParams(-2, dp(48)))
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

        editor = CodeEditor(this, ::onSourceEdit).apply {
            onCursorChanged = {
                updateCompletions()
                renderDiagnosticStatus()
            }
        }
        table = OperatorTableView(this, ::toggleTable) { value ->
            currentFile?.let { file ->
                val before = file.text
                onSourceEdit(value, studio.nopen.editor.editor.TextEdit(0, before, value, Selection(), Selection()))
            }
        }
        editorScreen.addView(FrameLayout(this).apply {
            addView(editor, FrameLayout.LayoutParams(-1, -1))
            addView(table, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        completionRow = row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        completionBar = horizontal(completionRow).apply { visibility = View.GONE }
        editorScreen.addView(completionBar, LinearLayout.LayoutParams(-1, dp(42)))
        quickKeys = horizontal(row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            saveAction = action("Kaydet", outline = Palette.border) { safely { explicitSave() } }
            undoAction = action("↶", outline = Palette.border) {
                currentFile?.history?.takeUndo()?.let { applyUndo(it, true) }
                updateEditorActions()
            }.apply { contentDescription = "Geri al" }
            redoAction = action("↷", outline = Palette.border) {
                currentFile?.history?.takeRedo()?.let { applyUndo(it, false) }
                updateEditorActions()
            }.apply { contentDescription = "Yinele" }
            for (button in listOf(saveAction, undoAction, redoAction)) {
                addView(button, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) })
            }
            val keys = listOf("kat", "oluştur", "Fiil", ">>", "ile", "ise", "değil", "tut", "sil", "tekrarla", "{ }", "[ ]", "'", ":", "|", ".")
            for (key in keys) {
                addView(action(key, Palette.text, Palette.raised, horizontalPadding = 11,
                    radius = 18, outline = Palette.border) {
                    when (key) {
                        "{ }" -> editor.insert("{}", 1)
                        "[ ]" -> editor.insert("[]", 1)
                        else -> if (key.length == 1) editor.insert(key) else editor.insertKeyword(key)
                    }
                }.apply { typeface = Typeface.MONOSPACE }, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) })
            }
        })
        editorScreen.addView(quickKeys, LinearLayout.LayoutParams(-1, dp(50)))
        statusLine = label(size = 12f, color = Palette.muted).apply {
            setPadding(dp(13), dp(4), dp(13), dp(4))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        editorScreen.addView(statusLine, LinearLayout.LayoutParams(-1, -2))
        drawer = ProjectDrawer(
            this, ::newProject, { openTree.launch(null) }, { safely { switchWorkspace(it) } },
            { safely { openFile(it) } }, { createItem(directory = false) }, { createItem(directory = true) },
            ::projectSettings, ::manageNode, { requestBuild(false) }, { requestBuild(false, true) }, { active?.let(::archiveMenu) },
            ::refreshCatalog, ::editCatalogUrl, ::installPackage, ::uninstallPackage,
        )
        drawer.updateCatalog(catalogState)
        editorScreen.addView(drawer, LinearLayout.LayoutParams(-1, dp(ProjectDrawer.COMPACT_DP)))
        editorScreen.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) drawer.containerHeightChanged(bottom - top)
        }
        setContentView(root)
    }

    private fun onSourceEdit(value: String, edit: TextEdit?) {
        val file = currentFile ?: return
        val previous = file.text
        if (previous == value) return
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
            saveError = "Taslak diske yazılamadı. Metni korumak için yer açın veya kopyalayın."
        }
        if (file.path.endsWith(".ns", ignoreCase = true)) {
            enqueueSourceIndex(file)
            queueDiagnostics(previous, value, edit)
        } else if (file.path == ProjectManifest.FILE_NAME) {
            active?.let(::reloadIndex)
        }
        updateEditorActions()
        updateCompletions()
        if (changed != file.dirty) renderTabs()
    }

    private fun reloadIndex(workspace: Workspace) = reloadIndex(workspace, scanAfterIndex = false)

    private fun reloadIndex(workspace: Workspace, scanAfterIndex: Boolean) {
        if (scanAfterIndex && editorScreen.isVisible && currentFile?.path?.endsWith(".ns", ignoreCase = true) == true) {
            cancelDiagnostics()
            quietDiagnostics.awaitIndex()
        }
        val switched = indexedWorkspace !== workspace
        if (switched) {
            indexedWorkspace = workspace
            projectIndex = CompletionIndex(emptyList(), emptyList())
            editor.setExtraSymbols(emptySet())
        }
        main.removeCallbacks(indexAfterTyping)
        sourceUpdates.clear()
        val root = workspace.availableRoot
        val read = root?.let(workspace::sourceReader) ?: { _: String -> throw IOException("Dizin okunamadı.") }
        val generation = ++indexGeneration
        indexing = true
        indexLoad?.cancel(true)
        renderDiagnosticStatus()
        indexLoad = indexWorker.submit {
            val result = runCatching { indexLoader.load(root, read) }
            main.post {
                if (isDestroyed || active !== workspace || generation != indexGeneration) return@post
                indexing = false
                result.getOrNull()?.let {
                    projectIndex = it.completions
                    editor.setExtraSymbols(it.semanticNames)
                }
                currentFile?.takeIf { it.path.endsWith(".ns", ignoreCase = true) }?.let {
                    enqueueSourceIndex(it, immediate = true)
                }
                renderDiagnosticStatus()
                updateCompletions()
            }
        }
    }

    private fun enqueueSourceIndex(file: OpenFile, immediate: Boolean = false) {
        sourceUpdates[file.path] = file.text
        main.removeCallbacks(indexAfterTyping)
        main.postDelayed(indexAfterTyping, if (immediate) 0L else 180L)
    }

    private fun indexEditedSources() {
        val workspace = active ?: return
        val updates = sourceUpdates.toMap()
        sourceUpdates.clear()
        val generation = indexGeneration
        indexWorker.execute {
            val models = updates.mapValues { (path, source) -> SourceSymbols(source, path) }
            main.post {
                if (isDestroyed || active !== workspace || generation != indexGeneration) return@post
                for ((path, model) in models) {
                    if (workspace.tabs[path]?.text?.let { it != updates[path] } != true) {
                        projectIndex.replaceSource(path, model)
                    }
                }
                currentFile?.takeIf { updates[it.path] == it.text }?.let { file ->
                    editor.setLocalVerbs(models.getValue(file.path).verbNames())
                    if (!indexing) {
                        quietDiagnostics.indexed(file.text, editor.cursor, SystemClock.uptimeMillis())
                        if ((quietDiagnostics.state as? QuietDiagnostics.State.Scheduled)?.full == true) tickDiagnostics()
                    }
                }
                updateCompletions()
            }
        }
    }

    private fun queueDiagnostics(previous: String, value: String, edit: TextEdit?) {
        cancelDiagnostics()
        if (edit != null) {
            quietDiagnostics.edited(value, edit.start, edit.start + edit.inserted.length, SystemClock.uptimeMillis())
        } else {
            val start = previous.commonPrefixWith(value).length
            val suffix = previous.substring(start).commonSuffixWith(value.substring(start)).length
            quietDiagnostics.edited(value, start, value.length - suffix, SystemClock.uptimeMillis())
        }
        tickDiagnostics()
    }

    private fun cancelDiagnostics() {
        main.removeCallbacks(diagnosticTick)
        quietDiagnostics.clear()
        diagnosticGeneration++
        diagnosticTask?.cancel(false)
        diagnosticTask = null
        sourceError = null
        fullDiagnostics = false
        scanning = false
    }

    private fun tickDiagnostics() {
        val now = SystemClock.uptimeMillis()
        val full = (quietDiagnostics.state as? QuietDiagnostics.State.Scheduled)?.full == true
        if (quietDiagnostics.takeDue(now)) {
            val workspace = active
            val file = currentFile
            val root = workspace?.availableRoot
            if (workspace != null && root != null && file != null && !building && editorScreen.isVisible &&
                (full || !QuietDiagnostics.lineAt(file.text, editor.cursor).incomplete)) {
                val read = workspace.sourceReader(root)
                val generation = diagnosticGeneration
                val path = file.path
                val source = file.text
                fullDiagnostics = full
                scanning = true
                diagnosticTask = io.submit {
                    val snapshot = runCatching { buildInputs(root, workspace.external, read, path) }
                    val failure = snapshot.mapCatching { input ->
                        val canonical = if (CanonicalCompilerCalls.available) CanonicalCompiler(applicationContext) else null
                        compileProject(input, canonical?.let { it::compile })
                    }.exceptionOrNull()
                    val unused = snapshot.getOrNull()?.let { input ->
                        val librarySource = path != input.manifest.entry &&
                            path.substringBeforeLast('/', "") == input.manifest.libsDir.takeUnless { it == "." }.orEmpty()
                        val aliases = runCatching { input.mobileTable().aliases.keys }.getOrDefault(emptySet())
                        UnusedSymbols.find(source, librarySource, aliases)
                    }
                    main.post {
                        if (isDestroyed || active !== workspace || currentFile !== file ||
                            diagnosticGeneration != generation) return@post
                        scanning = false
                        unused?.let(editor::showUnusedSymbols)
                        sourceError = failure?.let {
                            it as? ProjectCompileError ?: ProjectCompileError(path, 1, it.localizedMessage ?: "Tarama tamamlanamadı.")
                        }
                        renderDiagnosticStatus()
                    }
                }
            }
        }
        val scheduled = quietDiagnostics.state as? QuietDiagnostics.State.Scheduled
        if (scheduled != null) main.postDelayed(diagnosticTick, minOf(1_000L, (scheduled.dueAt - now).coerceAtLeast(1L)))
        renderDiagnosticStatus()
    }

    private fun renderDiagnosticStatus() {
        if (!::statusLine.isInitialized || !::editor.isInitialized) return
        val file = currentFile?.takeIf { it.path.endsWith(".ns", ignoreCase = true) }
        val activeLine = file?.let { QuietDiagnostics.lineAt(it.text, editor.cursor) }
        val scheduled = quietDiagnostics.state as? QuietDiagnostics.State.Scheduled
        val waiting = quietDiagnostics.state as? QuietDiagnostics.State.Waiting
        val displayedError = sourceError?.takeIf { file != null }?.takeUnless { (!fullDiagnostics && activeLine?.incomplete == true) || quietDiagnostics.pending || scanning }
        val fileError = displayedError?.takeIf { it.path == file?.path }
        editor.showDiagnostic(fileError?.line)
        statusLine.text = when {
            file == null && indexing -> "Ortam hazırlanıyor · kütüphaneler indeksleniyor…"
            file == null -> ""
            !fullDiagnostics && activeLine?.incomplete == true -> "Satır ${activeLine.number} · Nokta bekleniyor"
            waiting != null && activeLine?.number == waiting.line -> "Satır ${waiting.line} · Nokta bekleniyor"
            scheduled != null -> {
                val seconds = ((scheduled.dueAt - SystemClock.uptimeMillis() + 999) / 1000).coerceAtLeast(1)
                "Satır ${scheduled.line} · Düzenleniyor, $seconds sn sonra taranacak"
            }
            scanning -> "Kaynak taranıyor…"
            displayedError != null -> "${displayedError.path} · Satır ${displayedError.line} · ${displayedError.message}"
            indexing -> "Ortam hazırlanıyor · kütüphaneler indeksleniyor…"
            else -> ""
        }
        statusLine.setTextColor(if (displayedError != null && file != null) NopenSyntax.errorColor else Palette.muted)
        statusLine.visibility = if (statusLine.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun updateCompletions() {
        val workspace = active
        val file = currentFile
        if (workspace == null || file == null || !file.path.endsWith(".ns", ignoreCase = true) || table.isVisible || !editor.writable) {
            completionBar.visibility = View.GONE
            return
        }
        val suggestions = projectIndex.suggest(file.path, file.text, editor.cursor)
        completionRow.removeAllViews()
        if (suggestions.isEmpty()) {
            completionBar.visibility = View.GONE
            return
        }
        for (item in suggestions) {
            completionRow.addView(
                action(item.label, Palette.text, Palette.raised, size = 12f, horizontalPadding = 10, radius = 14, outline = Palette.border) {
                    editor.applyCompletion(item)
                    updateCompletions()
                }.apply { typeface = Typeface.MONOSPACE },
                LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(6) },
            )
        }
        completionBar.visibility = View.VISIBLE
    }

    private fun applyUndo(edit: studio.nopen.editor.editor.TextEdit, undo: Boolean) {
        if (!table.isVisible) {
            editor.applyEdit(edit, undo)
            return
        }
        val file = currentFile ?: return
        val removed = if (undo) edit.inserted else edit.removed
        val inserted = if (undo) edit.removed else edit.inserted
        onSourceEdit(file.text.replaceRange(edit.start, edit.start + removed.length, inserted), null)
        table.show(file.text, file.editable)
    }

    private fun toggleTable() {
        val workspace = active ?: return
        val file = currentFile ?: return
        val key = workspace.id to file.path
        if (table.isVisible) rawTables.add(key) else rawTables.remove(key)
        file.selection = editor.selection
        refreshEditor()
    }

    private fun refreshEditor() {
        val workspace = active
        val file = currentFile
        val switchedFile = displayedFile !== file
        if (switchedFile) {
            displayedFile = file
            cancelDiagnostics()
            editor.showUnusedSymbols(emptyList())
            editor.setLocalVerbs(emptySet())
            if (file?.path?.endsWith(".ns", ignoreCase = true) == true) quietDiagnostics.awaitIndex()
        }
        workspaceTitle.text = runCatching { workspace?.manifest()?.name }.getOrNull() ?: workspace?.displayName.orEmpty()
        editor.show(file?.text.orEmpty(), file?.selection ?: Selection(), file?.editable == true &&
            (workspace?.accessError == null || file.dirty))
        val isTable = file?.path?.endsWith(".nst", ignoreCase = true) == true
        val showTable = isTable && (workspace?.id to file?.path) !in rawTables
        table.visibility = if (showTable) View.VISIBLE else View.GONE
        editor.visibility = if (showTable) View.GONE else View.VISIBLE
        tableToggle.visibility = if (isTable && !showTable) View.VISIBLE else View.GONE
        if (showTable) table.show(file.text, file.editable)
        val aliases = if (file?.path?.endsWith(".ns", ignoreCase = true) == true) runCatching {
            val path = workspace?.manifest()?.table
            if (path == null) emptySet() else OperatorTable.parse(workspace.sourceSnapshot(path)).aliases.keys
        }.getOrDefault(emptySet()) else emptySet()
        editor.setAliases(aliases)
        if (indexedWorkspace !== workspace && workspace != null) reloadIndex(workspace)
        if (file?.path?.endsWith(".ns", ignoreCase = true) == true) enqueueSourceIndex(file, immediate = switchedFile)
        renderDiagnosticStatus()
        quickKeys.visibility = if (file != null) View.VISIBLE else View.GONE
        updateCompletions()
        runButton.isEnabled = workspace != null && !building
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
            if (file.path == ProjectManifest.FILE_NAME && !file.dirty) {
                runCatching { ProjectManifest.parse(file.text).name }.getOrNull()?.let {
                    active?.displayName = it
                    workspaceTitle.text = it
                }
            }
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
        if (path.endsWith(".app", ignoreCase = true)) {
            launchApp(workspace, path)
            return
        }
        val opened = workspace.open(path, refreshClean = true)
        if (path.endsWith(".ns")) BuiltInLibraries.install(workspace.root, assets, opened.text)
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
                runCatching { workspace.migratePackageManifest() }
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
        if (entry != null && workspace.resolve(entry)?.isDirectory == false) {
            runCatching { BuiltInLibraries.install(workspace.root, assets, workspace.sourceSnapshot(entry)) }
                .onFailure(::reportFailure)
        }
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

    private fun newDemoProject() = nameDialog("NSDemo Örneği", "Proje adı", initial = "NSDemo") { name ->
        leaveCurrent()
        switchWorkspace(store.createProject(name, nsDemoSource))
    }

    private fun newBclExample(example: BclExample) = nameDialog(example.title, "Proje adı", initial = example.name) { name ->
        leaveCurrent()
        switchWorkspace(store.createProject(name, example.source))
    }

    private fun showSdk() = safely {
        val catalog = assets.open("nopen-sdk/api4.editor.json").bufferedReader().use { org.json.JSONObject(it.readText()) }
        val providers = catalog.getJSONObject("providers")
        val types = catalog.getJSONObject("types")
        val names = providers.keys().asSequence().sorted().toList()
        val totalVerbs = names.sumOf { providers.getJSONArray(it).length() }
        AlertDialog.Builder(this).setTitle("NopenOS API 4.0 (${names.size} sağlayıcı · $totalVerbs fiil)")
            .setItems(names.map { "$it · ${providers.getJSONArray(it).length()}" }.toTypedArray()) { _, index ->
                val name = names[index]
                val verbs = providers.getJSONArray(name)
                val signatures = (0 until verbs.length()).joinToString("\n\n") { position ->
                    val verb = verbs.getJSONObject(position)
                    val args = verb.getString("arguments").map { types.getString(it.toString()) }
                    val call = verb.getString("alias").split('.').joinToString(" › ")
                    if (args.isEmpty()) call else args.joinToString(", ") + " >> " + call
                }
                AlertDialog.Builder(this).setTitle(name).setMessage(signatures).setPositiveButton("Kapat", null).show()
            }.setNegativeButton("Kapat", null).show()
    }

    private fun createItem(directory: Boolean) = safely {
        val workspace = active ?: return@safely
        val location = workspace.selectedDirectory
        val parent = workspace.resolve(location) ?: error("Hedef dizin bulunamadı.")
        check(parent.writable) { "Bu dizin salt okunur." }
        val title = if (directory) "Yeni alt klasör" else "Yeni dosya"
        nameDialog(title, if (directory) "Klasör adı" else "Dosya adı", "Hedef: /$location") { input ->
            leaveCurrent()
            store.refreshAccess(workspace)
            val currentParent = workspace.resolve(location) ?: error("Hedef dizin bulunamadı.")
            val name = if (directory || input.contains('.')) input else "$input.ns"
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
        val canEditManifest = !workspace.external && node?.writable == true && manifest != null &&
            ProjectManifest.FILE_NAME !in workspace.draftPaths
        val fields = column().apply { setPadding(dp(20), dp(6), dp(20), 0) }
        val name = dialogField("Proje adı", manifest?.name.orEmpty())
        val version = dialogField("Sürüm", manifest?.version.orEmpty())
        val entry = dialogField("Giriş dosyası", manifest?.entry.orEmpty())
        val tablePath = dialogField("Operatör tablosu", manifest?.table.orEmpty())
        if (manifest == null) {
            fields.addView(label(if (node == null) "nopen.project.json bulunamadı." else "Manifest okunamadı.",
                13f, Palette.muted))
        } else {
            listOf("Proje adı" to name, "Sürüm" to version, "Giriş dosyası" to entry, "Operatör tablosu" to tablePath).forEach { (caption, field) ->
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
        val consolePermission = CheckBox(this).apply {
            setText(R.string.project_console_permission)
            isChecked = workspace.allowConsole
        }
        fields.addView(consolePermission)
        val dialog = AlertDialog.Builder(this).setTitle("Proje ayarları").setView(fields)
            .setNegativeButton("Kapat", null).setPositiveButton("Kaydet", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            safely {
                if (canEditManifest) {
                    val updated = ProjectManifest(name.text.toString().trim(), entry.text.toString().trim(),
                        version.text.toString().trim(), tablePath.text.toString().trim().ifEmpty { null })
                    if (updated != manifest) {
                        check(workspace.resolve(updated.entry)?.isDirectory == false) { "Giriş dosyası bulunamadı." }
                        val json = JSONObject(manifestData.first)
                        json.put("name", updated.name).put("version", updated.version).put("entry", updated.entry)
                        if (updated.table == null) json.remove("table") else json.put("table", updated.table)
                        node.writeText(json.toString(2) + "\n", manifestData.first)
                        if (ProjectManifest.FILE_NAME in workspace.tabPaths) workspace.open(ProjectManifest.FILE_NAME, refreshClean = true)
                        workspace.markEdited()
                    }
                }
                workspace.showGameControls = controls.isChecked
                workspace.allowConsole = consolePermission.isChecked
                store.persist(workspaces.values, active)
                if (center.isVisible) showProjectCenter() else refreshEditor()
                dialog.dismiss()
            }
        }
    }

    private fun showAppSettings() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        val compiler = if (CanonicalCompilerCalls.available) "Kanonik NopenScript v2 derleyicisi · NopenOS API 4.0" else "Mobil Kotlin derleyicisi · Sınırlı kapsam"
        val catalogInfo = "Paket kataloğu: ${catalogState.catalogUrl}"
        val text = listOfNotNull(getString(R.string.app_version, version), compiler, catalogInfo, lastWarning, projectWarning).distinct().joinToString("\n\n")
        val scanSettings = column().apply {
            setPadding(dp(20), dp(12), dp(20), 0)
            val delayLabel = label("", 14f, Palette.muted)
            fun describeDelay(seconds: Int) = if (seconds == 0) {
                "Tarama gecikmesi · Her yeni değişiklikte"
            } else {
                "Tarama gecikmesi · $seconds saniye"
            }
            delayLabel.text = describeDelay(quietDiagnostics.delaySeconds)
            addView(delayLabel)
            addView(SeekBar(this@MainActivity).apply {
                max = QuietDiagnostics.MAX_DELAY_SECONDS
                progress = quietDiagnostics.delaySeconds
                contentDescription = "Tarama gecikmesi, 0 ile 10 saniye arası"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, seconds: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        quietDiagnostics.delaySeconds = seconds
                        editorPreferences.edit { putInt("scan_delay_seconds", seconds) }
                        delayLabel.text = describeDelay(seconds)
                    }

                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = Unit
                })
            })
        }
        AlertDialog.Builder(this).setTitle("Ayarlar").setMessage(text).setView(scanSettings)
            .setPositiveButton("Kapat", null)
            .setNegativeButton("Katalog Adresi") { _, _ -> editCatalogUrl() }
            .apply {
                if (active != null) setNeutralButton("Proje ayarları") { _, _ -> projectSettings() }
            }.show().setOnDismissListener {
                lastWarning = null
                center.setWarning(projectWarning != null)
            }
    }

    private fun editCatalogUrl() {
        val field = dialogField(PackageManager.DEFAULT_CATALOG_URL, catalogState.catalogUrl)
        val content = column().apply {
            setPadding(dp(20), dp(4), dp(20), 0)
            addView(label("Yalnızca HTTPS katalog adresleri kabul edilir.", 12f, Palette.muted))
            addView(field)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Kütüphane Katalog Adresi")
            .setView(content)
            .setNeutralButton("Varsayılan") { _, _ ->
                saveCatalogUrl(PackageManager.DEFAULT_CATALOG_URL)
                refreshCatalog()
            }
            .setNegativeButton("İptal", null)
            .setPositiveButton("Kaydet", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val candidate = field.text.toString().trim()
                val check = runCatching { PackageValidation.requireSafeUrl(candidate, allowInsecureHttpForTest = false) }
                if (check.isFailure) {
                    field.error = check.exceptionOrNull()?.localizedMessage ?: "Geçersiz HTTPS adresi."
                } else {
                    saveCatalogUrl(candidate)
                    dialog.dismiss()
                    refreshCatalog()
                }
            }
        }
        dialog.show()
    }

    private fun saveCatalogUrl(url: String) {
        getSharedPreferences("packages", MODE_PRIVATE).edit { putString("catalogUrl", url) }
        catalogState = catalogState.copy(catalogUrl = url, statusMessage = null)
        drawer.updateCatalog(catalogState)
    }

    private fun refreshCatalog() {
        if (catalogState.loading) return
        val url = catalogState.catalogUrl
        catalogState = catalogState.copy(loading = true, statusMessage = null)
        drawer.updateCatalog(catalogState)
        io.execute {
            val result = runCatching { packages.fetchCatalog(url) }
            main.post {
                if (isDestroyed) return@post
                result.fold(
                    onSuccess = { fetched ->
                        catalogState = catalogState.copy(
                            loading = false,
                            fromCache = fetched.fromCache,
                            index = fetched.index,
                            statusMessage = fetched.warning,
                        )
                    },
                    onFailure = { err ->
                        catalogState = catalogState.copy(
                            loading = false,
                            statusMessage = err.localizedMessage ?: "Katalog yüklenemedi.",
                        )
                    },
                )
                drawer.updateCatalog(catalogState)
            }
        }
    }

    private fun installPackage(pkg: CatalogPackage) {
        val workspace = active ?: return
        if (catalogState.busyPackageId != null) return
        leaveCurrent()
        val url = catalogState.catalogUrl
        catalogState = catalogState.copy(busyPackageId = pkg.id, statusMessage = null)
        drawer.updateCatalog(catalogState)
        io.execute {
            val result = runCatching { packages.install(workspace, pkg, url) }
            main.post {
                if (isDestroyed) return@post
                catalogState = catalogState.copy(busyPackageId = null)
                result.fold(
                    onSuccess = { installed ->
                        safely { store.persist(workspaces.values, active) }
                        if (active === workspace) {
                            reloadIndex(workspace, scanAfterIndex = true)
                            updateCompletions()
                        }
                        drawer.updateCatalog(catalogState.copy(statusMessage = null))
                        val details = buildList {
                            add(installed.libRelativePath)
                            if (installed.templatesCount > 0) add("${installed.templatesCount} şablon")
                            add("${installed.exportsCount} fiil")
                        }.joinToString(" · ")
                        Toast.makeText(
                            this,
                            "${pkg.name} v${installed.version} kuruldu ($details).",
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                    onFailure = { err ->
                        val msg = err.localizedMessage ?: "Paket kurulamadı."
                        catalogState = catalogState.copy(statusMessage = msg)
                        drawer.updateCatalog(catalogState)
                        reportFailure(err)
                    },
                )
            }
        }
    }

    private fun uninstallPackage(packageId: String) {
        val workspace = active ?: return
        if (catalogState.busyPackageId != null) return
        leaveCurrent()
        catalogState = catalogState.copy(busyPackageId = packageId, statusMessage = null)
        drawer.updateCatalog(catalogState)
        io.execute {
            val result = runCatching { packages.uninstall(workspace, packageId) }
            main.post {
                if (isDestroyed) return@post
                catalogState = catalogState.copy(busyPackageId = null)
                result.fold(
                    onSuccess = {
                        safely { store.persist(workspaces.values, active) }
                        if (active === workspace) {
                            reloadIndex(workspace, scanAfterIndex = true)
                            updateCompletions()
                        }
                        drawer.updateCatalog(catalogState)
                        Toast.makeText(this, "$packageId kaldırıldı.", Toast.LENGTH_SHORT).show()
                    },
                    onFailure = { err ->
                        val msg = err.localizedMessage ?: "Paket kaldırılamadı."
                        catalogState = catalogState.copy(statusMessage = msg)
                        drawer.updateCatalog(catalogState)
                        reportFailure(err)
                    },
                )
            }
        }
    }

    private fun showProjectCenter() {
        displayedFile = null
        cancelDiagnostics()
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

    private fun nameDialog(title: String, hint: String, message: String? = null, initial: String = "", commit: (String) -> Unit) {
        val field = dialogField(hint, initial)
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
        cancelDiagnostics()
        renderDiagnosticStatus()
        if (NativeCalls.available) {
            requestBuild(true)
            return
        }
        val workspace = active ?: return
        val file = currentFile?.takeIf { it.path.endsWith(".ns", ignoreCase = true) }
        val path = file?.path ?: workspace.manifest()?.entry ?: error("Önce bir .ns dosyası açın.")
        val source = file?.text ?: workspace.sourceSnapshot(path)
        file?.checkpoint()
        displayRun(path)
        runScreen.start(NopenRuntimeBridge.Request(workspace.id, path, source, file?.dirty == true), workspace.showGameControls)
    }

    private fun requestBuild(run: Boolean, handoff: Boolean = false) = safely {
        val workspace = active ?: return@safely
        if (building) return@safely
        cancelDiagnostics()
        renderDiagnosticStatus()
        leaveCurrent()
        val input = try {
            buildInputs(workspace)
        } catch (failure: ProjectCompileError) {
            showBuildError(failure)
            return@safely
        }
        building = true
        runButton.isEnabled = false
        val canonical = if (CanonicalCompilerCalls.available) CanonicalCompiler(this) else null
        val backend = if (canonical == null) "Mobil derleyici · sınırlı kapsam" else "NopenScript derleyicisi"
        Toast.makeText(this, "$backend · Derleniyor…", Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { buildProject(input, canonical?.let { it::compile }) }
            main.post {
                if (isDestroyed) return@post
                building = false
                runButton.isEnabled = active != null
                result.fold(onSuccess = { artifact ->
                    workspace.markEdited()
                    safely { store.persist(workspaces.values, active) }
                    if (active === workspace && editorScreen.isVisible) drawer.update(workspace, workspaces.values)
                    if (handoff && active === workspace && editorScreen.isVisible &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        sendToRuntime(artifact.path.substringAfterLast('/'), artifact.bytes, artifact.libraries)
                    } else if (run && active === workspace && editorScreen.isVisible &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        startCompiledApp(workspace, artifact.entry, artifact.bytes, artifact.libraries)
                    } else Toast.makeText(this, artifact.path, Toast.LENGTH_LONG).show()
                }, onFailure = {
                    if (it is ProjectCompileError && active === workspace && editorScreen.isVisible) showBuildError(it)
                    else reportFailure(it)
                })
            }
        }
    }

    private fun launchApp(workspace: Workspace, path: String) {
        check(NativeCalls.available) { "Bu pakette C11 NDK çalışma zamanı bulunmuyor." }
        val node = workspace.resolve(path)?.takeUnless { it.isDirectory } ?: error("Derlenmiş dosya bulunamadı.")
        performIo({ node.readBinary().let { bytes -> bytes to workspace.artifactLibraries(path, bytes) } }) { (bytes, libraries) ->
            if (active === workspace && editorScreen.isVisible) {
                startCompiledApp(workspace, path, bytes, libraries)
            }
        }
    }

    private fun startCompiledApp(workspace: Workspace, path: String, bytes: ByteArray, libraries: List<ByteArray>) {
        val policies = AppPolicyInspector.inspectAll(bytes, libraries).map { it.nominal }.toSet()
        if ("ne:ekran" in policies && "os:ag" !in policies) {
            if ("android:bildirim" in policies) {
                AlertDialog.Builder(this).setTitle("Sistem bildirimleri")
                    .setMessage("Bu paket Android bildirimleri göndermek istiyor.")
                    .setPositiveButton("İzin ver") { _, _ ->
                        ensureNotificationPermission()
                        displayDocument(workspace, bytes, libraries, true)
                    }
                    .setNegativeButton("Reddet") { _, _ -> displayDocument(workspace, bytes, libraries, false) }
                    .show()
            } else displayDocument(workspace, bytes, libraries, false)
            return
        }
        if (AppPolicyInspector.requestsNetwork(bytes, libraries)) {
            val suggested = buildList {
                val deps = packages.installedDependencies(workspace)
                if ("topluyo-bot" in deps) add(NetAllowRule("topluyo.com", 443))
            }
            NetworkPermissionDialog.confirm(
                context = this,
                packageName = workspace.displayName.ifEmpty { path },
                suggestedRules = suggested,
                onAllow = { rules ->
                    displayRun(path)
                    runScreen.start(
                        NopenRuntimeBridge.Request(
                            projectId = workspace.id,
                            relativePath = path,
                            source = "",
                            bytecode = bytes,
                            libraries = libraries,
                            allowConsole = workspace.allowConsole,
                            allowNetwork = true,
                            netAllowRules = rules,
                        ),
                        workspace.showGameControls,
                    )
                },
                onDeny = {
                    displayRun(path)
                    runScreen.showPolicyDenied(path, "Ağ erişimi (POLICY_REQUEST os:ag) reddedildi.")
                },
            )
        } else {
            displayRun(path)
            runScreen.start(
                NopenRuntimeBridge.Request(
                    projectId = workspace.id,
                    relativePath = path,
                    source = "",
                    bytecode = bytes,
                    libraries = libraries,
                    allowConsole = workspace.allowConsole,
                ),
                workspace.showGameControls,
            )
        }
    }

    private fun displayDocument(workspace: Workspace, bytes: ByteArray, libraries: List<ByteArray>, notifications: Boolean) {
        closeDocument()
        hideKeyboard()
        val status = label("NopenUI · Ekran", color = Palette.muted).apply {
            visibility = View.GONE
            setBackgroundColor(Palette.panel)
        }
        val view = NopenDocumentView(this, bytes, libraries, workspace.id, notifications) { message ->
            status.text = message
            status.visibility = View.VISIBLE
        }
        if (!view.opened) {
            status.text = "NopenUI paketi veya cihaz yazı tipi açılamadı."
            status.visibility = View.VISIBLE
        }
        val panel = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            addView(action("■ Durdur") { returnToCode() }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        }
        document = view
        documentPanel = panel
        editorScreen.visibility = View.GONE
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        view.resumeRendering()
    }

    private fun closeDocument() {
        document?.close()
        document = null
        documentPanel?.let(root::removeView)
        documentPanel = null
    }

    private fun showLessons() {
        LessonGuide(this) { index, lesson ->
            val title = "NopenScript Ders ${index + 1}"
            safely {
                val progress = getSharedPreferences("lessons", MODE_PRIVATE)
                val key = "project-$index"
                val existing = workspaces[progress.getString(key, null)]
                val practice = existing ?: run {
                    val names = sequenceOf(title) + generateSequence(2) { it + 1 }.map { "$title ($it)" }
                    val name = names.first { "local:$it" !in workspaces }
                    store.createProject(name, lesson.source + "\n", lesson.table).also {
                        progress.edit { putString(key, it.id) }
                    }
                }
                switchWorkspace(practice)
            }
        }.show()
    }

    private fun openRuntime() {
        try {
            startActivity(RuntimeLink.runtime())
        } catch (_: ActivityNotFoundException) {
            reportFailure(IOException("Nopen Runtime bu cihazda kurulu değil."))
        }
    }

    private fun openArtifactInRuntime(workspace: Workspace, path: String) = safely {
        val node = workspace.resolve(path)?.takeUnless { it.isDirectory } ?: error("Derlenmiş dosya bulunamadı.")
        performIo({ node.readBinary().let { it to workspace.artifactLibraries(path, it) } }) { (bytes, libraries) ->
            sendToRuntime(node.name, bytes, libraries)
        }
    }

    private fun sendToRuntime(name: String, bytes: ByteArray, libraries: List<ByteArray>) {
        performIo({ delivery.forRuntime(name, bytes, libraries) }) { intent ->
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                reportFailure(IOException("Nopen Runtime bu cihazda kurulu değil."))
            }
        }
    }

    private fun showBuildError(failure: ProjectCompileError) {
        displayRun(failure.path)
        runScreen.showBuildError(failure.path, failure.line, failure.message.orEmpty())
    }

    private fun displayRun(path: String) {
        ensureNotificationPermission()
        hideKeyboard()
        runPath = path
        editorScreen.visibility = View.GONE
        runScreen.visibility = View.VISIBLE
    }

    private fun ensureNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        val prefs = getSharedPreferences("runtime_bg", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        prefs.edit { putBoolean("asked_notifications", true) }
        runCatching { requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun manageNode(path: String) = safely {
        val workspace = active ?: return@safely
        val node = workspace.resolve(path) ?: error("Öğe bulunamadı.")
        val menu = mutableListOf<Pair<String, () -> Unit>>()
        if (!node.isDirectory) {
            val app = node.name.endsWith(".app", ignoreCase = true)
            menu.add((if (app) "Çalıştır" else "Aç") to { safely { openFile(path) } })
            if (app) menu.add("Runtime’da aç" to { openArtifactInRuntime(workspace, path) })
        }
        if (node.canRename) menu.add("Yeniden adlandır" to {
            nameDialog("Yeniden adlandır", "Ad", initial = node.name) { name ->
                changeNode(workspace, path, name)
            }
        })
        if (node.canDelete) menu.add("Sil" to {
            AlertDialog.Builder(this).setTitle("Sil").setMessage("${node.name} ve içeriği silinsin mi?")
                .setNegativeButton("İptal", null).setPositiveButton("Sil") { _, _ ->
                    safely { changeNode(workspace, path, null) }
                }.show()
        })
        if (menu.isEmpty()) {
            Toast.makeText(this, "Bu öğe salt okunur.", Toast.LENGTH_SHORT).show()
        } else AlertDialog.Builder(this).setTitle(node.name).setItems(menu.map { it.first }.toTypedArray()) { _, index ->
            menu[index].second()
        }.show()
    }

    private fun changeNode(workspace: Workspace, path: String, newName: String?) {
        check(workspace === active && path.isNotEmpty()) { "Aktif proje değişti." }
        leaveCurrent()
        val node = workspace.resolve(path) ?: error("Öğe bulunamadı.")
        val parentPath = path.substringBeforeLast('/', "")
        val result = if (newName == null) {
            node.delete()
            null
        } else {
            require(isWorkspaceName(newName)) { "Geçersiz dosya veya klasör adı." }
            if (newName == node.name) return
            val parent = workspace.resolve(parentPath) ?: error("Üst klasör bulunamadı.")
            check(parent.child(newName) == null) { "Bu ad zaten kullanılıyor." }
            val renamed = node.rename(newName)
            if (parentPath.isEmpty()) renamed.name else "$parentPath/${renamed.name}"
        }
        workspace.pathsChanged(path, result)
        selectFirstFile(workspace, listOfNotNull(workspace.activeFile) + workspace.tabPaths)
        workspace.markEdited()
        reloadIndex(workspace)
        refreshEditor()
        store.persist(workspaces.values, active)
    }

    private fun chooseZip() = importZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))

    private fun archiveMenu(workspace: Workspace) {
        val captions = arrayOf("Projeyi Dışa Aktar (.zip)", "Derlenmiş .app Dışa Aktar", "ZIP'ten Proje İçe Aktar", "Derlenmiş .app’i Runtime’da aç")
        AlertDialog.Builder(this).setTitle(workspace.displayName).setItems(captions) { _, selected ->
            safely {
                when (selected) {
                    2 -> chooseZip()
                    3 -> openArtifactInRuntime(workspace, projectAppPath(workspace.manifest() ?: error("Proje manifesti bulunamadı.")))
                    else -> prepareExport(workspace, zip = selected == 0)
                }
            }
        }.show()
    }

    private fun prepareExport(workspace: Workspace, zip: Boolean) {
        if (workspace === active) leaveCurrent()
        val root = workspace.root
        val manifest = workspace.manifest()
        val name = if (zip) portableProjectName(manifest?.name ?: workspace.displayName) + ".zip"
        else projectAppName(manifest ?: error("Proje manifesti bulunamadı."))
        val asset = if (zip) null else {
            workspace.resolve(projectAppPath(requireNotNull(manifest))) ?: error("Derlenmiş .app dosyası bulunamadı.")
        }
        val drafts = if (zip) workspace.archiveDrafts() else emptyMap()
        performIo({
            delivery.prepare(name) { target ->
                if (zip) ProjectArchive.write(root, target.outputStream(), drafts)
                else target.outputStream().use { output -> requireNotNull(asset).openRead().use {
                    it.copyBounded(output, 32L * 1024 * 1024)
                } }
            }
        }) { file ->
            AlertDialog.Builder(this).setTitle(file.name).setItems(arrayOf("Kaydet", "Paylaş")) { _, selected ->
                if (selected == 1) startActivity(delivery.share(file))
                else {
                    outbound = file
                    if (zip) saveZip.launch(file.name) else saveApp.launch(file.name)
                }
            }.show()
        }
    }

    private fun saveArtifact(uri: Uri?) {
        val file = outbound
        outbound = null
        if (uri != null && file != null) performIo({ delivery.save(contentResolver, uri, file) }) {
            Toast.makeText(this, "Dışa aktarma doğrulandı.", Toast.LENGTH_LONG).show()
        }
    }

    private fun <T> performIo(operation: () -> T, success: (T) -> Unit) {
        io.execute {
            val result = runCatching(operation)
            main.post {
                if (!isDestroyed) safely { success(result.getOrThrow()) }
            }
        }
    }

    private fun returnToCode() {
        hideKeyboard()
        closeDocument()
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
