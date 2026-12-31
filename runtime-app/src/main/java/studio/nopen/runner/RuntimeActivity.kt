package studio.nopen.runner

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import studio.nopen.editor.runtime.AppPolicyInspector
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.runtime.NetAllowRule
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.RuntimeLink
import studio.nopen.editor.ui.NetworkPermissionDialog
import studio.nopen.editor.ui.Palette
import studio.nopen.editor.ui.NopenDocumentView
import studio.nopen.editor.ui.RunScreen
import studio.nopen.editor.ui.action
import studio.nopen.editor.ui.column
import studio.nopen.editor.ui.dp
import studio.nopen.editor.ui.label
import studio.nopen.editor.ui.rounded
import studio.nopen.editor.ui.row
import java.util.concurrent.Executors

class RuntimeActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private var document: NopenDocumentView? = null
    private var documentPanel: FrameLayout? = null
    private lateinit var browser: LinearLayout
    private lateinit var rows: LinearLayout
    private lateinit var status: TextView
    private lateinit var session: RunScreen
    private val io = Executors.newSingleThreadExecutor()
    private val packages by lazy { Packages(contentResolver) }
    private val preferences by lazy { getSharedPreferences("folders", MODE_PRIVATE) }
    private var tree: Uri? = null
    private var selected: AppDocument? = null
    private var found = emptyList<AppDocument>()
    private var request = 0

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) accept(uri, emptyList())
    }
    private val openFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    preferences.edit { putString("last", uri.toString()) }
                    tree = uri
                    scan(uri)
                }
                .onFailure { report("Klasör izni kaydedilemedi. ${it.localizedMessage.orEmpty()}") }
        }
    }

    private var afterNotificationPermission: ((Boolean) -> Unit)? = null
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val callback = afterNotificationPermission
        afterNotificationPermission = null
        callback?.invoke(allowed)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        buildScreen()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (session.isVisible || documentPanel != null) showBrowser() else finish()
            }
        })
        tree = preferences.getString("last", null)?.toUri()
        if (session.reattachIfRunning()) {
            browser.visibility = View.GONE
            session.visibility = View.VISIBLE
        } else if (!receive(intent)) {
            tree?.let(::scan)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (receive(intent)) setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        document?.resumeRendering()
    }

    override fun onPause() {
        document?.pauseRendering()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Keep active Nopen Runtime sessions alive when switching to other apps.
        if (browser.isVisible) {
            request++
            render()
        }
    }

    override fun onDestroy() {
        closeDocument()
        if (isFinishing) session.stop() else session.detachUi()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen() {
        root = FrameLayout(this).apply { setBackgroundColor(Palette.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right,
                maxOf(safe.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom))
            insets
        }
        rows = column()
        status = label(size = 14f, color = Palette.muted).apply {
            setPadding(0, dp(12), 0, dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        browser = column().apply {
            addView(row().apply {
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setBackgroundColor(Palette.panel)
                addView(ImageView(this@RuntimeActivity).apply {
                    setImageResource(R.drawable.ic_runtime_app)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
                addView(column().apply {
                    addView(label(getString(R.string.app_name), 22f).apply {
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(label("NopenOS API 4.0 (API 1/2A/3.5 uyumlu)", 12f, Palette.muted))
                }, LinearLayout.LayoutParams(-1, -2))
            })
            addView(ScrollView(this@RuntimeActivity).apply {
                isFillViewport = true
                addView(column().apply {
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                    addView(action(".app dosyası aç", background = Palette.accent) {
                        openFile.launch(arrayOf("*/*"))
                    }.apply { setSingleLine(false) })
                    addView(action("Klasörde .app ara", background = Palette.panel, outline = Palette.border) {
                        openFolder.launch(tree)
                    }.apply { setSingleLine(false) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    addView(action("Nopen Editor’ü aç", color = Palette.muted) {
                        try {
                            startActivity(RuntimeLink.editor())
                        } catch (_: ActivityNotFoundException) {
                            report("Nopen Editor bu cihazda kurulu değil.")
                        }
                    })
                    addView(status)
                    addView(rows)
                })
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        session = RunScreen(this, NativeNopenRuntime(filesDir, applicationContext), ::showBrowser, { _, _ -> }, backLabel = "← Dosyalar",
            showGameTab = false, canJumpToSource = false).apply { visibility = View.GONE }
        root.addView(browser, FrameLayout.LayoutParams(-1, -1))
        root.addView(session, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        render()
    }

    private fun receive(intent: Intent): Boolean {
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return false
        if (intent.type != RuntimeLink.MIME_TYPE) return false
        val libraries = IntentCompat.getParcelableArrayListExtra(intent, RuntimeLink.LIBRARIES, Uri::class.java).orEmpty()
        accept(uri, libraries)
        return true
    }

    private fun accept(uri: Uri, libraries: List<Uri>) {
        showBrowser()
        report("Paket okunuyor…")
        load({ packages.fromUri(uri, libraries) }) { app ->
            selected = app
            render()
        }
    }

    private fun scan(uri: Uri) {
        found = emptyList()
        render("Klasör taranıyor…")
        load({ packages.scan(uri) }) {
            found = it
            render(if (it.isEmpty()) "Seçilen klasörde .app dosyası yok." else "Bulunan paketler")
        }
    }

    private fun render(message: String? = null) {
        status.text = message ?: when {
            !NativeCalls.available -> "C11 çalışma zamanı bu APK’da bulunmuyor."
            selected != null -> "Açılan paket"
            found.isNotEmpty() -> "Bulunan paketler"
            else -> "Bir .app dosyası açın veya proje klasörünü seçin."
        }
        rows.removeAllViews()
        (listOfNotNull(selected) + found).distinctBy { it.uri }.forEach { app ->
            rows.addView(column().apply {
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rounded(Palette.panel, 12, Palette.border)
                addView(label(app.name, 16f).apply { typeface = Typeface.DEFAULT_BOLD })
                if (app.libraries.isNotEmpty() || app.generated.isNotEmpty()) {
                    addView(label("Kitaplıklar · .nbl", color = Palette.muted))
                }
                val consolePermission = CheckBox(this@RuntimeActivity).apply {
                    setText(R.string.runtime_console_permission)
                    minHeight = dp(48)
                }
                addView(consolePermission)
                addView(action("▶ Çalıştır", background = Palette.accent) { run(app, consolePermission.isChecked) }.apply {
                    isEnabled = NativeCalls.available
                    alpha = if (isEnabled) 1f else .45f
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun run(app: AppDocument, allowConsole: Boolean) {
        report("${app.name} yükleniyor…")
        load({ packages.read(app) }) { loaded ->
            if (AppPolicyInspector.requestsNetwork(loaded.app, loaded.libraries)) {
                NetworkPermissionDialog.confirm(
                    context = this,
                    packageName = app.name,
                    suggestedRules = emptyList(),
                    onAllow = { rules -> launchSession(app, loaded, allowConsole, allowNetwork = true, rules = rules) },
                    onDeny = {
                        browser.visibility = View.GONE
                        session.visibility = View.VISIBLE
                        session.showPolicyDenied(app.name, "Ağ erişimi (POLICY_REQUEST os:ag) reddedildi.")
                    },
                )
            } else {
                launchSession(app, loaded, allowConsole, allowNetwork = false, rules = emptyList())
            }
        }
    }

    private fun launchSession(
        app: AppDocument,
        loaded: PackageFiles,
        allowConsole: Boolean,
        allowNetwork: Boolean,
        rules: List<NetAllowRule>,
    ) {
        val policies = AppPolicyInspector.inspectAll(loaded.app, loaded.libraries).map { it.nominal }.toSet()
        if ("ne:ekran" in policies) {
            confirmOptionalPolicy("android:bildirim" in policies, "Sistem bildirimleri",
                "Bu paket Android bildirimleri göndermek istiyor.") { notifications ->
                withNotificationPermission(notifications) { allowed -> showDocument(loaded, app.uri.toString(), allowed) }
            }
            return
        }
        confirmOptionalPolicy("android:arkaplan" in policies, "Arka planda çalıştır",
            "Bu paket ekran kapalıyken de çalışmayı istiyor.") { background ->
            confirmOptionalPolicy("android:bildirim" in policies, "Sistem bildirimleri",
                "Bu paket Android bildirimleri göndermek istiyor.") { notifications ->
                withNotificationPermission(notifications) { allowed ->
                    startConsole(app, loaded, allowConsole, allowNetwork, rules, background, allowed)
                }
            }
        }
    }

    private fun confirmOptionalPolicy(requested: Boolean, title: String, detail: String, done: (Boolean) -> Unit) {
        if (!requested) {
            done(false)
            return
        }
        AlertDialog.Builder(this).setTitle(title).setMessage(detail)
            .setPositiveButton("İzin ver") { _, _ -> done(true) }
            .setNegativeButton("Reddet") { _, _ -> done(false) }
            .setOnCancelListener { done(false) }
            .show()
    }

    private fun withNotificationPermission(requested: Boolean, done: (Boolean) -> Unit) {
        if (!requested || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) {
            done(requested)
            return
        }
        afterNotificationPermission = done
        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun startConsole(
        app: AppDocument, loaded: PackageFiles, allowConsole: Boolean, allowNetwork: Boolean,
        rules: List<NetAllowRule>, background: Boolean, notifications: Boolean,
    ) {
        closeDocument()
        browser.visibility = View.GONE
        session.visibility = View.VISIBLE
        session.start(
            NopenRuntimeBridge.Request(
                projectId = app.uri.toString(),
                relativePath = app.name,
                source = "",
                bytecode = loaded.app,
                libraries = loaded.libraries,
                allowConsole = allowConsole,
                allowNetwork = allowNetwork,
                netAllowRules = rules,
                allowBackground = background,
                allowNotifications = notifications,
            ),
            false,
        )
    }

    private fun showDocument(files: PackageFiles, projectId: String, notifications: Boolean) {
        closeDocument()
        session.stop()
        val fallback = label("Ekran hazırlanıyor…", size = 14f, color = Palette.muted)
        val view = NopenDocumentView(this, files.app, files.libraries, projectId, notifications) {
            fallback.text = it
            fallback.visibility = View.VISIBLE
        }
        val panel = FrameLayout(this)
        panel.addView(view, FrameLayout.LayoutParams(-1, -1))
        val tools = row().apply {
            addView(action("Konsol") {
                fallback.visibility = if (fallback.isVisible) View.GONE else View.VISIBLE
            })
            addView(action("■ Durdur") { showBrowser() })
        }
        panel.addView(tools, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.END or android.view.Gravity.TOP))
        fallback.setBackgroundColor(Palette.panel)
        fallback.text = if (view.opened) "NopenUI · Ekran" else "NopenUI paketi veya cihaz yazı tipi açılamadı."
        fallback.visibility = if (view.opened) View.GONE else View.VISIBLE
        panel.addView(fallback, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        document = view
        documentPanel = panel
        browser.visibility = View.GONE
        session.visibility = View.GONE
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        view.resumeRendering()
    }

    private fun closeDocument() {
        document?.close()
        document = null
        documentPanel?.let(root::removeView)
        documentPanel = null
    }

    private fun showBrowser() {
        request++
        closeDocument()
        session.stop()
        session.visibility = View.GONE
        browser.visibility = View.VISIBLE
        render()
    }

    private fun report(message: String) { status.text = message }

    private fun <T> load(operation: () -> T, done: (T) -> Unit) {
        val ticket = ++request
        io.execute {
            val result = runCatching(operation)
            runOnUiThread {
                if (ticket != request || isDestroyed || isFinishing) return@runOnUiThread
                result.onSuccess(done).onFailure {
                    report(if (it is SecurityException) "Dosya erişim izni yok. Dosyayı veya klasörü yeniden seçin."
                        else it.localizedMessage ?: "Dosya okunamadı.")
                }
            }
        }
    }
}
