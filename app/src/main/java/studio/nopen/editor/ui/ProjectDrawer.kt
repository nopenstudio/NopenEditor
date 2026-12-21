package studio.nopen.editor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.ScrollView
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.WorkspaceNode
import studio.nopen.editor.project.isWorkspaceName
import kotlin.math.abs

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
internal class ProjectDrawer(
    context: Context,
    private val onNewProject: () -> Unit,
    private val onOpenDirectory: () -> Unit,
    private val onSwitchDirectory: (Workspace) -> Unit,
    private val onOpenFile: (String) -> Unit,
    private val onNewFile: () -> Unit,
    private val onNewFolder: () -> Unit,
    private val onSettings: () -> Unit,
) : LinearLayout(context) {
    private enum class Page(val title: String) { PROJECT("Projem"), DIRECTORIES("Dizinler"), TOOLS("Araçlar") }

    private val handle = context.action("⌃", Palette.muted) { setExpanded(!expanded) }
    private val tabs = context.row()
    private val body = context.column()
    private val scroll = ScrollView(context).apply { addView(body) }
    private var page = Page.PROJECT
    private var workspace: Workspace? = null
    private var allWorkspaces: Collection<Workspace> = emptyList()
    private var expanded = false
    private var startY = 0f
    private var startHeight = 0
    private var dragging = false
    private var availableHeight = 0
    private val compactHeight get() = context.dp(76)

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.panel)
        addView(context.rule(), LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)))
        addView(handle, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(27)))
        addView(tabs, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(48)))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        handle.contentDescription = "Alt paneli aç veya kapat"
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startHeight = height
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = startY - event.rawY
                    if (!dragging && abs(delta) > ViewConfiguration.get(context).scaledTouchSlop) {
                        dragging = true
                        if (!expanded) renderBody()
                    }
                    if (dragging) resize((startHeight + delta).toInt().coerceIn(compactHeight, maxHeight()))
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) setExpanded(height > (compactHeight + maxHeight()) / 2)
                    else view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    setExpanded(expanded)
                    true
                }
                else -> false
            }
        }
        renderTabs()
    }

    fun containerHeightChanged(height: Int) {
        availableHeight = height
        resize(if (expanded) maxHeight() else compactHeight)
    }

    fun update(active: Workspace?, workspaces: Collection<Workspace>) {
        workspace = active
        allWorkspaces = workspaces.toList()
        if (expanded) renderBody()
    }

    fun showProject() {
        page = Page.PROJECT
        setExpanded(true)
    }

    fun collapse(): Boolean {
        if (!expanded) return false
        setExpanded(false)
        return true
    }

    private fun maxHeight() = maxOf(compactHeight, (availableHeight * .57f).toInt())

    private fun resize(height: Int) {
        val params = layoutParams ?: return
        if (params.height != height) {
            params.height = height
            layoutParams = params
        }
    }

    private fun setExpanded(value: Boolean) {
        expanded = value
        handle.text = if (expanded) "⌄" else "⌃"
        resize(if (expanded) maxHeight() else compactHeight)
        renderTabs()
        if (expanded) renderBody()
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        for (item in Page.entries) {
            val selected = page == item && expanded
            val action = context.action(
                item.title, if (selected) Palette.mint else Palette.text,
                if (selected) Palette.raised else Palette.panel,
            ) {
                val next = page != item || !expanded
                page = item
                scroll.scrollTo(0, 0)
                setExpanded(next)
            }.apply { isSelected = selected }
            tabs.addView(action, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun renderBody() {
        body.removeAllViews()
        body.setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(12))
        val active = workspace
        try {
            when (page) {
                Page.DIRECTORIES -> showDirectories()
                Page.PROJECT -> if (active != null) showTree(active) else showDirectories()
                Page.TOOLS -> if (active != null) showTools(active) else note("Önce bir proje veya dizin açın.")
            }
        } catch (failure: Exception) {
            note(failure.localizedMessage ?: "Dizin bilgisi okunamadı.", Palette.coral)
        }
    }

    private fun showDirectories() {
        buttons("Yeni Proje", onNewProject, "Klasör aç", onOpenDirectory)
        for (directory in allWorkspaces) {
            val active = directory.id == workspace?.id
            body.addView(context.action(
                directory.root.name.ifEmpty { directory.id }, if (active) Palette.mint else Palette.text,
                if (active) Palette.raised else Palette.panel,
            ) { onSwitchDirectory(directory) }.apply {
                gravity = Gravity.CENTER_VERTICAL
                ellipsize = TextUtils.TruncateAt.END
                isSelected = active
            })
        }
    }

    private fun showTree(active: Workspace) {
        val manifest = runCatching { active.manifest() }
        val summary = manifest.getOrNull()
        if (summary != null) note("${summary.name}  ·  v${summary.version}\nGiriş: ${summary.entry}")
        else note(if (manifest.isFailure) "Manifest okunamadı." else "nopen.project.json bulunamadı.")
        val parent = active.resolve(active.selectedDirectory)
        note("Hedef: /${active.selectedDirectory}")
        if (parent?.writable == true) buttons("Yeni .ns", onNewFile, "Yeni alt klasör", onNewFolder)
        treeRow(active, active.root, "", 0)
    }

    private fun treeRow(active: Workspace, node: WorkspaceNode, path: String, depth: Int) {
        val folder = node.isDirectory
        val open = path in active.expandedDirectories
        val selected = path == if (folder) active.selectedDirectory else active.activeFile
        val code = node.name.endsWith(".ns")
        val marker = if (!folder) "·" else if (open) "⌄" else "›"
        val caption = "$marker  ${node.name}"
        val item = if (folder || code) {
            context.action(caption, if (selected) Palette.mint else Palette.text, size = 13f) {
                if (folder) {
                    active.selectedDirectory = path
                    if (!active.expandedDirectories.add(path)) active.expandedDirectories.remove(path)
                    renderBody()
                } else onOpenFile(path)
            }.apply { isSelected = selected }
        } else {
            context.label(caption, 13f, Palette.muted).apply { minimumHeight = context.dp(33) }
        }
        item.setPadding(context.dp(8 + depth.coerceAtMost(9) * 15), 0, context.dp(5), 0)
        item.gravity = Gravity.CENTER_VERTICAL
        item.typeface = Typeface.MONOSPACE
        item.setSingleLine()
        item.ellipsize = TextUtils.TruncateAt.MIDDLE
        body.addView(item)
        if (folder && open) {
            val children = node.children().filter { isWorkspaceName(it.name) }
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            for (child in children) {
                val relative = if (path.isEmpty()) child.name else "$path/${child.name}"
                treeRow(active, child, relative, depth + 1)
            }
        }
    }

    private fun showTools(active: Workspace) {
        body.addView(context.action("Proje ayarları", Palette.mint, Palette.raised, onClick = onSettings))
        note(".nbl kütüphaneleri", Palette.text)
        val libraries = active.resolve("libs")?.takeIf { it.isDirectory }?.let { directory ->
            collectLibraries(directory, "libs").sorted()
        }.orEmpty()
        if (libraries.isEmpty()) note("libs/ içinde kütüphane yok.")
        else libraries.forEach { note(it) }
        note("POLICY_REQUEST", Palette.text)
        note("İzin istekleri, çalışma zamanı bağlandığında burada gösterilecek.")
    }

    private fun collectLibraries(directory: WorkspaceNode, path: String): List<String> = buildList {
        for (child in directory.children()) {
            val relative = "$path/${child.name}"
            if (child.isDirectory) addAll(collectLibraries(child, relative))
            else if (child.name.endsWith(".nbl", ignoreCase = true)) add(relative)
        }
    }

    private fun note(message: String, color: Int = Palette.muted) {
        body.addView(context.label(message, 13f, color).apply {
            setPadding(context.dp(4), context.dp(6), context.dp(4), context.dp(6))
        })
    }

    private fun buttons(first: String, firstAction: () -> Unit, second: String, secondAction: () -> Unit) {
        body.addView(context.row().apply {
            addView(context.action(first, Palette.darkMint, Palette.mint, onClick = firstAction),
                LayoutParams(0, context.dp(48), 1f).apply { marginEnd = context.dp(8) })
            addView(context.action(second, Palette.mint, Palette.raised, onClick = secondAction),
                LayoutParams(0, context.dp(48), 1f))
        })
    }
}
