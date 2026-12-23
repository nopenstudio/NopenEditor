package studio.nopen.runner

import android.content.ActivityNotFoundException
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
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.RuntimeLink
import studio.nopen.editor.ui.Palette
import studio.nopen.editor.ui.RunScreen
import studio.nopen.editor.ui.action
import studio.nopen.editor.ui.column
import studio.nopen.editor.ui.dp
import studio.nopen.editor.ui.label
import studio.nopen.editor.ui.rounded
import studio.nopen.editor.ui.row
import java.util.concurrent.Executors

class RuntimeActivity : ComponentActivity() {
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
                if (session.isVisible) showBrowser() else finish()
            }
        })
        tree = preferences.getString("last", null)?.toUri()
        if (!receive(intent)) tree?.let(::scan)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (receive(intent)) setIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        request++
        session.stop()
        if (browser.isVisible) render()
    }

    override fun onDestroy() {
        session.stop()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun buildScreen() {
        val root = FrameLayout(this).apply { setBackgroundColor(Palette.background) }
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
                    setImageResource(R.drawable.ic_runtime_foreground)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(label(getString(R.string.app_name), 22f).apply {
                    typeface = Typeface.DEFAULT_BOLD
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
        session = RunScreen(this, NativeNopenRuntime(), ::showBrowser, { _, _ -> }, backLabel = "← Dosyalar",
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
        val workerUris = IntentCompat.getParcelableArrayListExtra(intent, RuntimeLink.WORKERS, Uri::class.java).orEmpty()
        val names = intent.getStringArrayListExtra(RuntimeLink.WORKER_NAMES).orEmpty()
        if (names.size != workerUris.size || names.distinct().size != names.size || names.size > 16 ||
            names.any { !RuntimeLink.validWorkerName(it) }) return false
        accept(uri, libraries, names.zip(workerUris).toMap())
        return true
    }

    private fun accept(uri: Uri, libraries: List<Uri>, workers: Map<String, Uri> = emptyMap()) {
        showBrowser()
        report("Paket okunuyor…")
        load({ packages.fromUri(uri, libraries, workers) }) { app ->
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
        load({ packages.read(app) }) {
            browser.visibility = View.GONE
            session.visibility = View.VISIBLE
            session.start(NopenRuntimeBridge.Request(app.uri.toString(), app.name, "",
                bytecode = it.app, libraries = it.libraries, workers = it.workers, allowConsole = allowConsole), false)
        }
    }

    private fun showBrowser() {
        request++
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
