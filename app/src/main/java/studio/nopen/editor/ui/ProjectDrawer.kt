package studio.nopen.editor.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import studio.nopen.editor.editor.SdkCatalog
import studio.nopen.editor.packages.CatalogPackage
import studio.nopen.editor.packages.OsApiVersion
import studio.nopen.editor.packages.PackageCatalogIndex
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.WorkspaceNode
import studio.nopen.editor.project.isWorkspaceName
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

internal data class LibraryCatalogState(
    val loading: Boolean = false,
    val fromCache: Boolean = false,
    val catalogUrl: String = "",
    val index: PackageCatalogIndex? = null,
    val statusMessage: String? = null,
    val busyPackageId: String? = null,
)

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
    private val onManage: (String) -> Unit,
    private val onBuild: () -> Unit,
    private val onRuntime: () -> Unit,
    private val onArchive: () -> Unit,
    private val onRefreshCatalog: () -> Unit = {},
    private val onEditCatalogUrl: () -> Unit = {},
    private val onInstallPackage: (CatalogPackage) -> Unit = {},
    private val onUninstallPackage: (String) -> Unit = {},
) : LinearLayout(context) {
    private enum class Page(val title: String) {
        PROJECT("Projem"),
        LIBRARIES("Kütüphaneler"),
        DIRECTORIES("Dizinler"),
        TOOLS("Araçlar"),
    }

    private val handle = context.action("") { setExpanded(!expanded) }
    private val tabs = context.row()
    private val projectActions = context.column()
    private val body = context.column()
    private val scroll = ScrollView(context).apply { addView(body) }
    private var page = Page.PROJECT
    private var workspace: Workspace? = null
    private var allWorkspaces: Collection<Workspace> = emptyList()
    private var catalogState = LibraryCatalogState()
    private var expanded = false
    private var startY = 0f
    private var startHeight = 0
    private var dragging = false
    private var availableHeight = 0
    private var velocityTracker: VelocityTracker? = null
    private var spring: ValueAnimator? = null
    private val compactHeight get() = context.dp(COMPACT_DP)

    init {
        orientation = VERTICAL
        background = context.rounded(Palette.panel, 0, Palette.border).apply {
            val radius = context.dp(20).toFloat()
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        addView(FrameLayout(context).apply {
            addView(android.view.View(context).apply {
                background = context.rounded(Palette.muted, 3)
                alpha = .55f
            }, FrameLayout.LayoutParams(context.dp(36), context.dp(4), Gravity.CENTER))
            addView(handle, FrameLayout.LayoutParams(-1, -1))
        }, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(48)))
        addView(tabs, LayoutParams(LayoutParams.MATCH_PARENT, context.dp(48)))
        addView(projectActions, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        projectActions.setPadding(context.dp(12), context.dp(5), context.dp(12), 0)
        projectActions.visibility = GONE
        handle.contentDescription = "Alt paneli aç veya kapat"
        // The handle owns the drag. The scroll view keeps its own touch and fling stream.
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    spring?.cancel()
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()
                    trackVelocity(event)
                    startY = event.rawY
                    startHeight = layoutParams.height
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (velocityTracker == null) return@setOnTouchListener false
                    trackVelocity(event)
                    val delta = startY - event.rawY
                    if (!dragging && abs(delta) > ViewConfiguration.get(context).scaledTouchSlop) {
                        dragging = true
                        view.parent.requestDisallowInterceptTouchEvent(true)
                        if (!expanded) renderBody()
                    }
                    if (dragging) resize((startHeight + delta).roundToInt().coerceIn(compactHeight, maxHeight()))
                }
                MotionEvent.ACTION_UP -> {
                    if (velocityTracker == null) return@setOnTouchListener false
                    trackVelocity(event)
                    val upwardVelocity = velocityTracker?.let {
                        it.computeCurrentVelocity(1000)
                        -it.yVelocity
                    } ?: 0f
                    if (dragging) {
                        val span = maxHeight() - compactHeight
                        val fraction = if (span > 0) (layoutParams.height - compactHeight).toFloat() / span
                            else if (expanded) 1f else 0f
                        setExpanded(DrawerMotion.targetExpanded(
                            expanded, fraction, upwardVelocity / resources.displayMetrics.density,
                        ), upwardVelocity)
                    } else view.performClick()
                    endDrag()
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (velocityTracker != null) setExpanded(expanded)
                    endDrag()
                    return@setOnTouchListener false
                }
            }
            true
        }
        renderTabs()
    }

    fun containerHeightChanged(height: Int) {
        availableHeight = height
        if (velocityTracker != null) {
            resize(layoutParams.height.coerceIn(compactHeight, maxHeight()))
        } else {
            spring?.cancel()
            resize(if (expanded) maxHeight() else compactHeight)
        }
    }

    fun update(active: Workspace?, workspaces: Collection<Workspace>) {
        workspace = active
        allWorkspaces = workspaces.toList()
        if (expanded) renderBody()
    }

    fun updateCatalog(state: LibraryCatalogState) {
        catalogState = state
        if (expanded && page == Page.LIBRARIES) renderBody()
    }

    fun showProject() {
        page = Page.PROJECT
        setExpanded(true)
    }

    fun showLibraries() {
        page = Page.LIBRARIES
        setExpanded(true)
        if (catalogState.index == null && !catalogState.loading) {
            onRefreshCatalog()
        }
    }

    fun collapse(): Boolean {
        if (!expanded) return false
        setExpanded(false)
        return true
    }

    private fun maxHeight() = maxOf(compactHeight, (availableHeight * .56f).toInt())

    private fun resize(height: Int) {
        val params = layoutParams ?: return
        if (params.height != height) {
            params.height = height
            layoutParams = params
        }
    }

    private fun trackVelocity(event: MotionEvent) {
        // Local coordinates shift as the drawer resizes. Measure in screen coordinates.
        val screenEvent = MotionEvent.obtain(event)
        screenEvent.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        velocityTracker?.addMovement(screenEvent)
        screenEvent.recycle()
    }

    private fun endDrag() {
        velocityTracker?.recycle()
        velocityTracker = null
        dragging = false
        handle.parent.requestDisallowInterceptTouchEvent(false)
    }

    override fun onDetachedFromWindow() {
        spring?.cancel()
        endDrag()
        super.onDetachedFromWindow()
    }

    private fun setExpanded(value: Boolean, upwardVelocity: Float = 0f) {
        expanded = value
        renderTabs()
        if (expanded) renderBody()
        spring?.cancel()
        val target = if (expanded) maxHeight() else compactHeight
        val offset = (layoutParams.height - target).toFloat()
        if (offset == 0f) {
            if (!expanded) projectActions.visibility = GONE
            return
        }
        val frequency = 16f
        val velocity = (upwardVelocity + frequency * offset).coerceIn(
            -frequency * abs(offset), frequency * abs(offset),
        )
        spring = ValueAnimator.ofFloat(0f, .5f).apply {
            duration = 500L
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                val time = animation.animatedValue as Float
                // Critically damped spring. Preserve the release motion without overshooting either stop.
                val next = target + (offset + velocity * time) * exp(-frequency * time)
                val done = animation.animatedFraction >= 1f
                resize(if (done) target else next.roundToInt().coerceIn(compactHeight, maxHeight()))
                if (done && !expanded) projectActions.visibility = GONE
            }
            start()
        }
    }

    companion object {
        const val COMPACT_DP = 96
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        for (item in Page.entries) {
            val selected = page == item
            val action = context.action(item.title, if (selected) Palette.text else Palette.muted, size = 12f, horizontalPadding = 6) {
                val next = page != item || !expanded
                page = item
                scroll.scrollTo(0, 0)
                setExpanded(next)
                if (next && item == Page.LIBRARIES && catalogState.index == null && !catalogState.loading) {
                    onRefreshCatalog()
                }
            }.apply { isSelected = selected }
            tabs.addView(context.column().apply {
                addView(action, LayoutParams(-1, 0, 1f))
                addView(context.indicator(selected && expanded), LayoutParams(-1, context.dp(2)).apply {
                    marginStart = context.dp(6)
                    marginEnd = context.dp(6)
                })
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun renderBody() {
        body.removeAllViews()
        projectActions.removeAllViews()
        projectActions.visibility = GONE
        body.setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(12))
        val active = workspace
        try {
            when (page) {
                Page.DIRECTORIES -> showDirectories()
                Page.LIBRARIES -> showLibrariesBody(active)
                Page.PROJECT -> if (active != null) showTree(active) else showDirectories()
                Page.TOOLS -> if (active != null) showTools(active) else note("Önce bir proje veya dizin açın.")
            }
        } catch (failure: Exception) {
            note(failure.localizedMessage ?: "Dizin bilgisi okunamadı.", Palette.errorText)
        }
    }

    private fun showLibrariesBody(active: Workspace?) {
        buttons(
            if (catalogState.loading) "Yükleniyor…" else "Kataloğu Yenile",
            onRefreshCatalog,
            "Katalog Adresi",
            onEditCatalogUrl,
            primary = false,
            container = projectActions,
        )
        projectActions.visibility = VISIBLE

        val sourceBadge = when {
            catalogState.loading -> "Katalog indiriliyor…"
            catalogState.fromCache -> "Çevrimdışı önbellek · NopenOS API ${SdkCatalog.CURRENT_OS_API}"
            catalogState.index != null -> "Çevrimiçi katalog · NopenOS API ${SdkCatalog.CURRENT_OS_API}"
            else -> "Katalog henüz yüklenmedi · NopenOS API ${SdkCatalog.CURRENT_OS_API}"
        }
        note(sourceBadge, Palette.muted)
        studio.nopen.editor.project.BuiltInLibraries.available(context.assets).forEach { name ->
            note("$name.nbl · Yerleşik", Palette.text)
        }
        catalogState.statusMessage?.let { note(it, Palette.errorText) }
        if (active == null) {
            note("Paket kurmak için önce bir proje açın.")
            return
        }

        val installedDeps = runCatching { active.manifest()?.dependencies.orEmpty() }.getOrDefault(emptyMap())
        val packages = catalogState.index?.packages.orEmpty()
        if (packages.isEmpty()) {
            if (!catalogState.loading) {
                note("Katalogda paket bulunamadı. Yenile ile tekrar deneyin.")
            }
            return
        }

        for (pkg in packages) {
            val installed = installedDeps[pkg.id]
            val compatible = runCatching { OsApiVersion.isCompatible(pkg.minOsApi, SdkCatalog.CURRENT_OS_API) }.getOrDefault(false)
            val busy = catalogState.busyPackageId == pkg.id
            val card = context.column().apply {
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                background = context.rounded(Palette.raised, 12, Palette.border)
                addView(context.label("${pkg.name}  ·  v${pkg.version}", 15f).apply {
                    typeface = Typeface.DEFAULT_BOLD
                })
                val metaParts = buildList {
                    add("minOsApi: ${pkg.minOsApi}")
                    if (pkg.policies.isNotEmpty()) add("İzinler: ${pkg.policies.joinToString(", ")}")
                    pkg.protocolStatus?.let { add(it) }
                }
                addView(context.label(metaParts.joinToString("  •  "), 12f, Palette.muted).apply {
                    setPadding(0, context.dp(3), 0, context.dp(3))
                })
                if (pkg.summary.isNotEmpty()) {
                    addView(context.label(pkg.summary, 13f, Palette.text).apply {
                        setPadding(0, context.dp(2), 0, context.dp(6))
                    })
                }
                if (!compatible) {
                    addView(
                        context.label(
                            "İndirilemez: paket en az NopenOS API ${pkg.minOsApi} gerektirir (mevcut: ${SdkCatalog.CURRENT_OS_API}).",
                            12f,
                            Palette.errorText,
                        ).apply { setPadding(0, 0, 0, context.dp(6)) }
                    )
                }
                val actionRow = context.row()
                when {
                    installed != null && installed.version == pkg.version -> {
                        actionRow.addView(
                            context.label("Kurulu (v${installed.version})", 12f, Palette.success).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                            LayoutParams(0, context.dp(48), 1f),
                        )
                        actionRow.addView(
                            context.action(if (busy) "…" else "Kaldır", Palette.errorText, Palette.panel, outline = Palette.border) {
                                if (!busy) onUninstallPackage(pkg.id)
                            }.apply { isEnabled = !busy },
                            LayoutParams(-2, context.dp(48)),
                        )
                    }
                    installed != null -> {
                        actionRow.addView(
                            context.action(
                                if (busy) "Güncelleniyor…" else "Güncelle (v${installed.version} → v${pkg.version})",
                                background = Palette.accent,
                            ) { if (!busy && compatible) onInstallPackage(pkg) }.apply {
                                isEnabled = compatible && !busy
                                alpha = if (isEnabled) 1f else .45f
                            },
                            LayoutParams(0, context.dp(48), 1f).apply { marginEnd = context.dp(8) },
                        )
                        actionRow.addView(
                            context.action("Kaldır", Palette.errorText, Palette.panel, outline = Palette.border) {
                                if (!busy) onUninstallPackage(pkg.id)
                            }.apply { isEnabled = !busy },
                            LayoutParams(-2, context.dp(48)),
                        )
                    }
                    else -> {
                        actionRow.addView(
                            context.action(
                                when {
                                    busy -> "Kuruluyor…"
                                    !compatible -> "Uyumsuz (API ${pkg.minOsApi})"
                                    else -> "Kur (.nbl)"
                                },
                                background = Palette.accent,
                            ) { if (!busy && compatible) onInstallPackage(pkg) }.apply {
                                isEnabled = compatible && !busy
                                alpha = if (isEnabled) 1f else .45f
                            },
                            LayoutParams(-1, context.dp(48)),
                        )
                    }
                }
                addView(actionRow)
            }
            body.addView(card, LayoutParams(-1, -2).apply { bottomMargin = context.dp(10) })
        }
    }

    private fun showDirectories() {
        buttons("+ Yeni Proje", onNewProject, "Klasör Aç", onOpenDirectory, primary = true)
        for (directory in allWorkspaces) {
            val active = directory.id == workspace?.id
            body.addView(context.action(
                directory.displayName.ifEmpty { directory.id }, if (active) Palette.errorText else Palette.text,
                if (active) Palette.raised else Palette.panel,
            ) { onSwitchDirectory(directory) }.apply {
                gravity = Gravity.CENTER_VERTICAL
                ellipsize = TextUtils.TruncateAt.END
                isSelected = active
            })
        }
    }

    private fun showTree(active: Workspace) {
        active.accessError?.let {
            note(it, Palette.errorText)
            showDrafts(active)
            return
        }
        if (!active.root.writable) note("Salt okunur klasör", Palette.muted)
        val parent = active.resolve(active.selectedDirectory)
        if (parent?.writable == true) {
            buttons("Dosya", onNewFile, "+ Klasör", onNewFolder, container = projectActions)
            projectActions.visibility = VISIBLE
        }
        val manifest = runCatching { active.manifest() }
        val summary = manifest.getOrNull()
        if (summary != null) note("${summary.name}  ·  v${summary.version}\nGiriş: ${summary.entry}")
        else note(if (manifest.isFailure) "Manifest okunamadı." else "nopen.project.json bulunamadı.")
        if (active.selectedDirectory.isNotEmpty()) note("Hedef: /${active.selectedDirectory}")
        treeRow(active, active.root, "", 0)
    }

    private fun treeRow(active: Workspace, node: WorkspaceNode, path: String, depth: Int) {
        val folder = node.isDirectory
        val open = path in active.expandedDirectories
        val selected = path == if (folder) active.selectedDirectory else active.activeFile
        val marker = if (!folder) "·" else if (open) "⌄" else "›"
        val suffix = if (folder && path.isNotEmpty()) "/" else ""
        val access = if (!node.writable) " · Salt okunur" else ""
        val caption = "$marker  ${node.name}$suffix$access"
        val item = context.action(caption, if (selected) Palette.errorText else Palette.text, size = 13f) {
            if (folder) {
                active.selectedDirectory = path
                if (!active.expandedDirectories.add(path)) active.expandedDirectories.remove(path)
                renderBody()
            } else onOpenFile(path)
        }.apply { isSelected = selected }
        item.setPadding(context.dp(8 + depth.coerceAtMost(9) * 15), 0, context.dp(5), 0)
        item.gravity = Gravity.CENTER_VERTICAL
        item.typeface = Typeface.MONOSPACE
        item.setSingleLine()
        item.ellipsize = TextUtils.TruncateAt.MIDDLE
        body.addView(context.row().apply {
            addView(item, LayoutParams(0, context.dp(48), 1f))
            if (path.isNotEmpty()) {
                addView(context.action("⋮", horizontalPadding = 0, size = 19f) { onManage(path) }.apply {
                    contentDescription = "${node.name} dosya işlemleri"
                }, LayoutParams(context.dp(48), context.dp(48)))
            }
        })
        if (folder && open) {
            val order = if (path.isEmpty()) rootOrder else emptyList()
            val children = node.children().filter { isWorkspaceName(it.name) }
                .sortedWith(compareBy<WorkspaceNode>(
                    { order.indexOf(it.name).takeIf { index -> index >= 0 } ?: order.size },
                    { !it.isDirectory },
                    { it.name.lowercase() },
                ))
            for (child in children) {
                val relative = if (path.isEmpty()) child.name else "$path/${child.name}"
                treeRow(active, child, relative, depth + 1)
            }
        }
    }

    private fun showTools(active: Workspace) {
        body.addView(context.action("Proje ayarları", Palette.text, Palette.raised, outline = Palette.border, onClick = onSettings))
        body.addView(context.action("Derle", Palette.text, Palette.raised, outline = Palette.border, onClick = onBuild))
        body.addView(context.action("Derle ve Runtime’da Aç", Palette.text, Palette.raised, outline = Palette.border, onClick = onRuntime))
        body.addView(context.action("Kütüphaneler (.nbl)", Palette.text, Palette.raised, outline = Palette.border, onClick = ::showLibraries))
        body.addView(context.action("Dışa Aktar / İçe Aktar", outline = Palette.border, onClick = onArchive))
        showDrafts(active)
        if (active.availableRoot == null) return
        note(".nbl kütüphaneleri", Palette.text)
        val libraries = active.resolve("libs")?.takeIf { it.isDirectory }?.let { directory ->
            collectLibraries(directory, "libs").sorted()
        }.orEmpty()
        if (libraries.isEmpty()) note("libs/ içinde kütüphane yok.")
        else libraries.forEach { note(it) }
        val policies = runCatching { active.manifest()?.policies.orEmpty() }.getOrDefault(emptyList())
        note("POLICY_REQUEST", Palette.text)
        if (policies.isEmpty()) note("Bu projede tanımlı ek yetki yok (os:ag varsayılan reddedilir).")
        else note("Tanımlı yetkiler: ${policies.joinToString(", ")} (çalıştırırken onay istenir).")
    }

    private fun showDrafts(active: Workspace) {
        if (active.draftPaths.isEmpty()) return
        note("Korunan taslaklar", Palette.text)
        active.draftPaths.forEach { path ->
            body.addView(context.action(path, Palette.errorText) { onOpenFile(path) })
        }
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

    private val rootOrder = listOf(ProjectManifest.FILE_NAME, "nopen.nst", "src", "libs", "assets", "build")

    private fun buttons(
        first: String,
        firstAction: () -> Unit,
        second: String,
        secondAction: () -> Unit,
        primary: Boolean = false,
        container: LinearLayout = body,
    ) {
        container.addView(context.row().apply {
            addView(context.action(first, background = if (primary) Palette.accent else Palette.panel,
                outline = if (primary) null else Palette.border, onClick = firstAction),
                LayoutParams(0, context.dp(48), 1f).apply { marginEnd = context.dp(8) })
            addView(context.action(second, background = Palette.panel, outline = Palette.border, onClick = secondAction),
                LayoutParams(0, context.dp(48), 1f))
        })
    }
}
