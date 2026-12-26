package studio.nopen.editor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import studio.nopen.shared.R
import studio.nopen.editor.runtime.ConsoleBuffer
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
class RunScreen(
    context: Context,
    private val bridge: NopenRuntimeBridge,
    onBack: () -> Unit,
    onJump: (String?, Int) -> Unit,
    backLabel: String = "← Kod",
    showGameTab: Boolean = true,
    canJumpToSource: Boolean = true,
) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val buffer = ConsoleBuffer()
    private val source = context.label(size = 12f, color = Palette.muted)
    private val console = context.column()
    private val game = GameViewport(context)
    private val consoleTab = RuntimeTab(context, "Konsol") { selectGame(false) }
    private val gameTab = RuntimeTab(context, "Oyun") { selectGame(true) }
    private val adapter = ConsoleAdapter(context, canJumpToSource)
    private val terminal = ListView(context).apply {
        adapter = this@RunScreen.adapter
        contentDescription = "Konsol çıktısı"
        divider = null
        selector = Color.TRANSPARENT.toDrawable()
        setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
        setOnItemClickListener { _, _, position, _ ->
            val line = this@RunScreen.adapter.getItem(position)
            line.sourceLine?.let { onJump(line.sourcePath, it) }
        }
    }
    private val input = EditText(context).apply {
        setHint(R.string.console_input)
        setTextColor(Palette.text)
        setHintTextColor(Palette.muted)
        textSize = 14f
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = null
    }
    private val send = context.action("➤", background = Palette.accent, size = 20f, radius = 12) { submit() }
        .apply { contentDescription = "Gönder" }
    private val stopButton = context.action("■ Durdur", background = Palette.accent, size = 14f, horizontalPadding = 12, radius = 12) { stop() }
        .apply { contentDescription = "Durdur" }
    private val restartButton = context.action("↻", size = 18f) {
        val request = lastRequest
        if (request != null) start(request, lastController, showingGame)
    }.apply { contentDescription = "Oturumu yeniden başlat" }
    private val runStatus = context.label(size = 12f, color = Palette.muted).apply {
        setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(6))
    }
    private var lastRequest: NopenRuntimeBridge.Request? = null
    private var lastController = false
    private var phase: Phase? = null
    private var fps: Int? = null
    private val drawConsole = Runnable { renderConsole() }
    private var renderQueued = false
    private var session: NopenRuntimeBridge.Session? = null
    private var showingGame = false
    private var unreadError = false

    private val hostObserver = object : studio.nopen.editor.runtime.BackgroundRuntimeHost.Observer {
        override fun onSnapshot(
            request: NopenRuntimeBridge.Request,
            backendName: String,
            lines: List<ConsoleLine>,
            phase: Phase,
            waitingForInput: Boolean,
            fps: Int?,
            session: NopenRuntimeBridge.Session?,
        ) {
            this@RunScreen.lastRequest = request
            this@RunScreen.session = session
            this@RunScreen.fps = fps
            this@RunScreen.phase = null
            restartButton.isEnabled = true
            source.text = if (request.isDraft) {
                context.getString(R.string.runtime_draft_path, request.relativePath)
            } else {
                request.relativePath
            }
            buffer.clear()
            lines.forEach(buffer::append)
            renderConsole()
            game.attach(session)
            updatePhase(phase, appendCompletedStatus = false)
            setInputEnabled(waitingForInput)
            val active = studio.nopen.editor.runtime.BackgroundRuntimeHost.isActivePhase(phase)
            stopButton.isEnabled = active
            stopButton.alpha = if (active) 1f else .35f
        }

        override fun onOutputBatch(lines: List<ConsoleLine>) {
            lines.forEach(::append)
        }

        override fun onClear() {
            buffer.clear()
            renderConsole()
        }

        override fun onInputRequested(waiting: Boolean) {
            setInputEnabled(waiting)
        }

        override fun onPhase(phase: Phase) {
            if (!studio.nopen.editor.runtime.BackgroundRuntimeHost.isActivePhase(phase)) {
                session = null
                game.attach(null)
            }
            updatePhase(phase, appendCompletedStatus = true)
        }

        override fun onMeasuredFps(framesPerSecond: Int?) {
            fps = framesPerSecond
            phase?.let { game.setStatus(context.getString(phaseLabel(it)), fps) }
        }
    }

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        setBackgroundColor(Palette.background)
        addView(context.row().apply {
            setPadding(context.dp(7), 0, context.dp(12), 0)
            addView(context.action(backLabel, size = 16f, onClick = onBack))
            source.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            source.setSingleLine()
            source.ellipsize = TextUtils.TruncateAt.MIDDLE
            addView(source, LayoutParams(0, -1, 1f).apply { marginEnd = context.dp(10) })
            addView(restartButton, LayoutParams(context.dp(48), context.dp(48)))
            addView(stopButton, LayoutParams(-2, context.dp(48)))
        }, LayoutParams(-1, context.dp(63)))
        if (showGameTab) addView(context.row().apply {
            setBackgroundColor(Palette.panel)
            addView(consoleTab, LayoutParams(0, -1, 1f))
            addView(gameTab, LayoutParams(0, -1, 1f))
        }, LayoutParams(-1, context.dp(48)))
        addView(context.rule(), LayoutParams(-1, context.dp(1)))

        console.addView(runStatus)
        console.addView(FrameLayout(context).apply {
            background = context.rounded(Palette.panel, 12, Palette.border)
            addView(terminal, FrameLayout.LayoutParams(-1, -1))
        }, LayoutParams(-1, 0, 1f).apply {
            setMargins(context.dp(14), context.dp(16), context.dp(14), context.dp(12))
        })
        console.addView(context.rule(), LayoutParams(-1, context.dp(1)))
        console.addView(context.row().apply {
            background = context.rounded(Palette.panel, 12, Palette.border)
            setPadding(0, context.dp(3), context.dp(4), context.dp(3))
            addView(input, LayoutParams(0, -1, 1f))
            addView(send, LayoutParams(context.dp(48), context.dp(48)))
        }, LayoutParams(-1, context.dp(56)).apply {
            setMargins(context.dp(14), context.dp(10), context.dp(14), context.dp(12))
        })
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEND) return@setOnEditorActionListener false
            submit()
            true
        }

        addView(FrameLayout(context).apply {
            addView(console, FrameLayout.LayoutParams(-1, -1))
            addView(game, FrameLayout.LayoutParams(-1, -1))
        }, LayoutParams(-1, 0, 1f))
        selectGame(false)
        setInputEnabled(false)
    }

    fun start(request: NopenRuntimeBridge.Request, showController: Boolean, keepGame: Boolean = false) {
        lastRequest = request
        restartButton.isEnabled = true
        lastController = showController
        selectGame(keepGame)
        fps = null
        phase = null
        requestFocus()
        source.text = if (request.isDraft) context.getString(R.string.runtime_draft_path, request.relativePath) else request.relativePath
        buffer.clear()
        renderConsole()
        terminal.setSelection(0)
        input.text.clear()
        game.reset(showController, bridge.engineConnected)
        updatePhase(Phase.CHECKING_SOURCE, appendCompletedStatus = false)
        session = studio.nopen.editor.runtime.BackgroundRuntimeHost.start(context, bridge, request, hostObserver)
        game.attach(session)
        stopButton.isEnabled = true
        stopButton.alpha = 1f
    }

    fun reattachIfRunning(): Boolean {
        if (!studio.nopen.editor.runtime.BackgroundRuntimeHost.isActive) return false
        return studio.nopen.editor.runtime.BackgroundRuntimeHost.attach(hostObserver)
    }

    fun detachUi() {
        studio.nopen.editor.runtime.BackgroundRuntimeHost.detach(hostObserver)
        game.attach(null)
        session = null
        main.removeCallbacks(drawConsole)
    }

    fun consoleSnapshot(): List<ConsoleLine> = buffer.snapshot()

    fun showBuildError(path: String, line: Int, message: String) {
        stop()
        lastRequest = null
        restartButton.isEnabled = false
        selectGame(false)
        source.setText(path)
        buffer.clear()
        append(ConsoleLine(message, ConsoleLine.Kind.ERROR, line, path))
        updatePhase(Phase.VALIDATION_ERROR, appendCompletedStatus = false)
    }

    fun showPolicyDenied(path: String, message: String) {
        stop()
        lastRequest = null
        restartButton.isEnabled = false
        selectGame(false)
        source.setText(path)
        buffer.clear()
        append(ConsoleLine("NPA_DENIED · $message", ConsoleLine.Kind.ERROR))
        updatePhase(Phase.EXECUTION_ERROR, appendCompletedStatus = false)
    }

    fun stop() {
        game.attach(null)
        val wasRunning = session != null && studio.nopen.editor.runtime.BackgroundRuntimeHost.isActivePhase(phase)
        studio.nopen.editor.runtime.BackgroundRuntimeHost.stop(context, notifyObserver = false)
        session = null
        if (wasRunning) {
            fps = null
            updatePhase(Phase.CANCELLED, appendCompletedStatus = false)
        }
        stopButton.isEnabled = false
        stopButton.alpha = .48f
        main.removeCallbacks(drawConsole)
        if (renderQueued) renderConsole()
        if (input.hasFocus()) hideKeyboard()
        setInputEnabled(false)
    }

    private fun updatePhase(next: Phase, appendCompletedStatus: Boolean) {
        if (phase == next) return
        phase = next
        val status = context.getString(phaseLabel(next))
        runStatus.text = context.getString(R.string.runtime_backend_status, bridge.backendName, status)
        game.setStatus(status, fps)
        if (appendCompletedStatus && next == Phase.COMPLETED) append(ConsoleLine(status, ConsoleLine.Kind.STATUS))
        if (next == Phase.COMPLETED || next == Phase.VALIDATION_ERROR ||
            next == Phase.EXECUTION_ERROR || next == Phase.CANCELLED) {
            setInputEnabled(false)
            stopButton.isEnabled = false
            stopButton.alpha = .35f
        }
    }

    private fun phaseLabel(phase: Phase): Int = when (phase) {
        Phase.CHECKING_SOURCE -> R.string.runtime_checking
        Phase.COMPILING -> R.string.runtime_compiling
        Phase.RUNNING -> R.string.runtime_running
        Phase.WAITING_FOR_INPUT -> R.string.runtime_waiting
        Phase.PAUSED -> R.string.runtime_paused
        Phase.COMPLETED -> R.string.runtime_completed
        Phase.VALIDATION_ERROR -> R.string.runtime_validation_error
        Phase.EXECUTION_ERROR -> R.string.runtime_execution_error
        Phase.CANCELLED -> R.string.runtime_stopped
    }

    private fun selectGame(showGame: Boolean) {
        if (showGame) hideKeyboard()
        showingGame = showGame
        console.visibility = if (showGame) GONE else VISIBLE
        game.setSceneVisible(showGame)
        if (!showGame) unreadError = false
        consoleTab.update(!showGame, unreadError)
        gameTab.update(showGame, false)
    }

    private fun append(line: ConsoleLine) {
        buffer.append(line)
        if (showingGame && !unreadError && line.kind == ConsoleLine.Kind.ERROR) {
            unreadError = true
            consoleTab.update(false, true)
        }
        if (!renderQueued) {
            renderQueued = true
            main.postDelayed(drawConsole, 16L)
        }
    }

    private fun setInputEnabled(enabled: Boolean) {
        input.isEnabled = enabled
        send.isEnabled = enabled
        send.alpha = if (enabled) 1f else .50f
    }

    private fun submit() {
        if (!input.isEnabled) return
        val value = input.text.toString()
        input.text.clear()
        setInputEnabled(false)
        hideKeyboard()
        studio.nopen.editor.runtime.BackgroundRuntimeHost.submitInput(value)
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        requestFocus()
    }

    private fun renderConsole() {
        renderQueued = false
        val atBottom = !terminal.canScrollVertically(1)
        adapter.replace(buffer.snapshot())
        if (atBottom && adapter.count > 0) terminal.setSelection(adapter.count - 1)
    }

    @SuppressLint("ViewConstructor") // Created with the tab's click handler.
    private class RuntimeTab(context: Context, title: String, onClick: () -> Unit) : LinearLayout(context) {
        private val button = context.action(title, size = 14f, onClick = onClick)
        private val dot = View(context).apply { background = context.rounded(Palette.accent, 8) }
        private val underline = context.indicator(false)

        init {
            orientation = VERTICAL
            addView(FrameLayout(context).apply {
                addView(button, FrameLayout.LayoutParams(-1, -1))
                addView(dot, FrameLayout.LayoutParams(context.dp(7), context.dp(7),
                    Gravity.CENTER))
                button.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    dot.translationX = button.paint.measureText(title) / 2 + context.dp(10)
                }
            }, LayoutParams(-1, 0, 1f))
            addView(underline, LayoutParams(-1, context.dp(2)))
        }

        fun update(selected: Boolean, unread: Boolean) {
            button.isSelected = selected
            button.setTextColor(if (selected) Palette.text else Palette.muted)
            button.contentDescription = if (unread) context.getString(R.string.console_unread_error) else null
            dot.visibility = if (unread) VISIBLE else GONE
            underline.setBackgroundColor(if (selected) Palette.accent else Color.TRANSPARENT)
        }
    }

    private class ConsoleAdapter(private val context: Context, private val canJump: Boolean) : BaseAdapter() {
        private var rows = emptyList<ConsoleLine>()

        fun replace(rows: List<ConsoleLine>) {
            this.rows = rows
            notifyDataSetChanged()
        }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = canJump && getItem(position).sourceLine != null

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = (convertView as? FrameLayout) ?: FrameLayout(context).apply {
                setPadding(context.dp(3), context.dp(3), context.dp(3), context.dp(3))
                addView(context.label(size = 13f).apply {
                    typeface = Typeface.MONOSPACE
                    setPadding(context.dp(9), context.dp(8), context.dp(9), context.dp(8))
                    setTextIsSelectable(false)
                }, FrameLayout.LayoutParams(-1, -2))
            }
            val line = getItem(position)
            val text = cell.getChildAt(0) as TextView
            text.text = line.sourceLine?.let {
                if (line.sourcePath != null) context.getString(R.string.console_file_source_line, line.sourcePath, it, line.text)
                else context.getString(R.string.console_source_line, it, line.text)
            } ?: line.text
            text.background = if (line.kind == ConsoleLine.Kind.ERROR) {
                context.ripple(Palette.errorSurface, 8, Palette.errorBorder)
            } else null
            text.setTextColor(when (line.kind) {
                ConsoleLine.Kind.OUTPUT -> Palette.text
                ConsoleLine.Kind.INPUT -> Palette.muted
                ConsoleLine.Kind.STATUS -> Palette.success
                ConsoleLine.Kind.ERROR -> Palette.errorText
            })
            return cell
        }
    }
}
