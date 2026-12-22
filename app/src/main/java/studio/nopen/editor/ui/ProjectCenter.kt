package studio.nopen.editor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import studio.nopen.editor.R
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.BclExample
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.bclExamples

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
internal class ProjectCenter(
    context: Context,
    onNewProject: () -> Unit,
    onDemo: () -> Unit,
    onOpenFolder: () -> Unit,
    onSettings: () -> Unit,
    onImport: () -> Unit,
    onLessons: () -> Unit,
    onRuntime: () -> Unit,
    onBclExample: (BclExample) -> Unit,
    onSdk: () -> Unit,
    private val onProjectMenu: (Workspace) -> Unit,
    private val onOpenProject: (Workspace) -> Unit,
) : LinearLayout(context) {
    private val projects = context.column()
    private val settingsButton = context.action("", onClick = onSettings)
    private val warning = View(context).apply {
        background = context.rounded(Palette.accent, 8)
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        setBackgroundColor(Palette.background)
        addView(context.row().apply {
            setPadding(context.dp(16), 0, context.dp(12), 0)
            setBackgroundColor(Palette.panel)
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_launcher_foreground)
                background = context.rounded(Palette.background, 10, Palette.border)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(context.dp(44), context.dp(44)))
            addView(context.label(context.getString(R.string.app_name), 24f).apply {
                typeface = Typeface.DEFAULT_BOLD
            }, LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = context.dp(11) })
            val settings = FrameLayout(context).apply {
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_settings)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(context.dp(26), context.dp(26), Gravity.CENTER))
                addView(warning, FrameLayout.LayoutParams(context.dp(8), context.dp(8), Gravity.TOP or Gravity.END).apply {
                    topMargin = context.dp(9)
                    marginEnd = context.dp(8)
                })
                addView(settingsButton, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            addView(settings, LayoutParams(context.dp(48), context.dp(48)))
        }, LayoutParams(MATCH_PARENT, context.dp(68)))
        addView(context.rule(), LayoutParams(MATCH_PARENT, context.dp(1)))

        addView(ScrollView(context).apply {
            isFillViewport = true
            addView(context.column().apply {
                setPadding(context.dp(16), context.dp(24), context.dp(16), context.dp(20))
                addView(context.action("+ Yeni Proje", background = Palette.accent, size = 17f,
                    radius = 14, onClick = onNewProject), LayoutParams(MATCH_PARENT, context.dp(56)))
                addView(context.action("Klasör Aç", Palette.text, Palette.panel, size = 16f, radius = 14,
                    outline = Palette.border, onClick = onOpenFolder), LayoutParams(MATCH_PARENT, context.dp(54)).apply {
                    topMargin = context.dp(12)
                })
                addView(context.action("ZIP'ten Proje İçe Aktar", outline = Palette.border, onClick = onImport),
                    LayoutParams(MATCH_PARENT, context.dp(48)).apply { topMargin = context.dp(10) })
                addView(context.action("Adım Adım NopenScript", background = Palette.panel,
                    outline = Palette.border, onClick = onLessons),
                    LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
                addView(context.action("NSDemo Örneği", outline = Palette.border, onClick = onDemo),
                    LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
                for (example in bclExamples) {
                    addView(context.action(example.title, outline = Palette.border) { onBclExample(example) },
                        LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
                }
                addView(context.action("NopenOS standart kitaplığı", color = Palette.muted, onClick = onSdk))
                addView(context.action("Nopen Runtime’ı aç", color = Palette.muted, onClick = onRuntime))
                addView(context.label("Son Projeler", 22f).apply {
                    typeface = Typeface.DEFAULT_BOLD
                    ViewCompat.setAccessibilityHeading(this, true)
                }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = context.dp(26)
                    bottomMargin = context.dp(12)
                })
                addView(projects)
            })
        }, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun setWarning(hasWarning: Boolean) {
        settingsButton.contentDescription = if (hasWarning) "Ayarlar, uyarı var" else "Ayarlar"
        warning.visibility = if (hasWarning) VISIBLE else GONE
    }

    fun show(workspaces: Collection<Workspace>): String? {
        projects.removeAllViews()
        if (workspaces.isEmpty()) {
            projects.addView(context.label("Henüz proje açılmadı.", color = Palette.muted))
            return null
        }
        val recent = workspaces.map { workspace ->
            val details = runCatching {
                val node = workspace.root.child(ProjectManifest.FILE_NAME)
                val manifest = node?.let { ProjectManifest.parse(it.readText()) }
                val edited = maxOf(workspace.lastEditedAt, workspace.root.lastModified, node?.lastModified ?: 0,
                    manifest?.let { workspace.resolve(it.entry)?.lastModified } ?: 0)
                Recent(workspace, manifest?.name ?: workspace.displayName, manifest != null, edited,
                    if (!workspace.root.writable) "Salt okunur" else if (workspace.external) "Harici • Kopya kaydı" else "Yerel")
            }
            details.getOrElse {
                Recent(workspace, workspace.displayName, false, workspace.lastEditedAt,
                    if (workspace.accessError != null) "Erişim yok" else "Manifest okunamadı",
                    workspace.accessError ?: "${workspace.displayName} proje bilgileri okunamadı.")
            }
        }
        for (project in recent.sortedByDescending { maxOf(it.edited, it.workspace.lastOpenedAt) }) {
            addCard(project)
        }
        return recent.firstNotNullOfOrNull { it.warning }
    }

    private fun addCard(project: Recent) {
        val name = context.label(project.name, 16f).apply {
            typeface = Typeface.DEFAULT_BOLD
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
        }
        val whenEdited = if (project.edited > 0) {
            turkishRelativeTime(project.edited, System.currentTimeMillis())
        } else "Son düzenleme bilinmiyor"
        val fileLabel = if (project.isProject) ProjectManifest.FILE_NAME else "Klasör"
        val description = context.label("$fileLabel • $whenEdited\n${project.access}", 12f, Palette.muted).apply {
            setPadding(0, context.dp(4), 0, 0)
        }
        val card = context.row().apply {
            minimumHeight = context.dp(86)
            setPadding(context.dp(14), context.dp(10), context.dp(12), context.dp(10))
            background = context.ripple(Palette.panel, 14, Palette.border)
            isFocusable = true
            setOnClickListener { onOpenProject(project.workspace) }
            addView(context.column().apply {
                addView(name)
                addView(description)
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            if (project.isProject) {
                addView(context.label("NopenScript", 12f, Palette.errorText).apply {
                    gravity = Gravity.CENTER
                    setPadding(context.dp(9), 0, context.dp(9), 0)
                    background = context.rounded(Palette.errorSurface, 18, Palette.errorBorder)
                }, LayoutParams(WRAP_CONTENT, context.dp(28)).apply { marginStart = context.dp(8) })
            }
        }
        card.addView(context.action("⋮", size = 19f, horizontalPadding = 0) { onProjectMenu(project.workspace) }.apply {
            contentDescription = "${project.name} proje menüsü"
        }, LayoutParams(context.dp(48), context.dp(48)))
        projects.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(10) })
    }

    private data class Recent(
        val workspace: Workspace,
        val name: String,
        val isProject: Boolean,
        val edited: Long,
        val access: String,
        val warning: String? = null,
    )

    private companion object {
        const val MATCH_PARENT = LayoutParams.MATCH_PARENT
        const val WRAP_CONTENT = LayoutParams.WRAP_CONTENT
    }
}
