package studio.nopen.editor.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import studio.nopen.editor.R
import studio.nopen.editor.runtime.ConsoleBuffer
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.NopenRuntimeBridge

@SuppressLint("ViewConstructor") // This view is constructed in code with event callbacks.
internal class RunScreen(
    context: Context,
    private val bridge: NopenRuntimeBridge,
    onBack: () -> Unit,
    private val onJump: (Int) -> Unit,
) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val buffer = ConsoleBuffer()
    private val sourceLabel = context.label(color = Palette.muted, size = 12f)
    private val consoleTab = context.action("Konsol") { selectGame(false) }
    private val gameTab = context.action("Oyun") { selectGame(true) }
    private val content = FrameLayout(context)
    private val console = context.column()
    private val consoleText = context.label(size = 13f).apply {
        typeface = Typeface.MONOSPACE
        gravity = Gravity.TOP or Gravity.START
        setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
        setLineSpacing(context.dp(5).toFloat(), 1f)
        movementMethod = LinkMovementMethod.getInstance()
    }
    private val consoleScroll = ScrollView(context).apply { addView(consoleText) }
    private val input = EditText(context).apply {
        hint = "satir_oku"
        setTextColor(Palette.text)
        setHintTextColor(Palette.muted)
        textSize = 14f
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = context.rounded(Palette.raised, 7, Palette.border)
    }
    private val send = context.action("Gönder", Palette.darkMint, Palette.mint) { submit() }
    private val game = context.column()
    private val fps = context.label(context.getString(R.string.runtime_fps_idle), 12f, Palette.mint)
    private val status = context.label("Hazır", 12f, Palette.muted)
    private val drawConsole = Runnable { renderConsole() }
    private var renderQueued = false
    private var session: NopenRuntimeBridge.Session? = null
    private var generation = 0

    init {
        orientation = VERTICAL
        isFocusableInTouchMode = true
        setBackgroundColor(Palette.background)
        val heading = context.row().apply {
            setPadding(context.dp(6), 0, context.dp(12), 0)
            addView(context.action("‹ Koda dön", Palette.mint, onClick = onBack))
            sourceLabel.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            sourceLabel.setSingleLine()
            addView(sourceLabel, LayoutParams(0, context.dp(48), 1f))
        }
        addView(heading)
        addView(context.row().apply {
            setPadding(context.dp(10), 0, context.dp(10), 0)
            addView(consoleTab, LayoutParams(0, context.dp(48), 1f))
            addView(gameTab, LayoutParams(0, context.dp(48), 1f))
        })
        addView(context.rule(), LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        console.setBackgroundColor(Palette.editor)
        console.addView(consoleScroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        console.addView(context.rule(), LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)))
        console.addView(context.row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
            addView(input, LayoutParams(0, context.dp(48), 1f))
            addView(send, LayoutParams(LayoutParams.WRAP_CONTENT, context.dp(48)).apply {
                marginStart = context.dp(8)
            })
        })
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEND) return@setOnEditorActionListener false
            submit()
            true
        }

        val surface = SurfaceView(context).apply {
            contentDescription = "Nopen Engine çizim yüzeyi"
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) = Unit
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    session?.setSurface(holder.surface, width, height)
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    session?.setSurface(null, 0, 0)
                }
            })
        }
        game.addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        game.addView(context.rule(), LayoutParams(LayoutParams.MATCH_PARENT, context.dp(1)))
        game.addView(context.row().apply {
            setBackgroundColor(Palette.panel)
            setPadding(context.dp(14), 0, context.dp(14), 0)
            addView(status, LayoutParams(0, context.dp(42), 1f))
            addView(fps)
        })
        content.addView(console, FrameLayout.LayoutParams(-1, -1))
        content.addView(game, FrameLayout.LayoutParams(-1, -1))
        selectGame(false)
        setInputEnabled(false)
    }

    fun start(request: NopenRuntimeBridge.Request) {
        stop()
        selectGame(false)
        requestFocus()
        sourceLabel.text = request.relativePath
        buffer.clear()
        consoleText.text = ""
        consoleScroll.scrollTo(0, 0)
        input.text.clear()
        status.setText(R.string.runtime_starting)
        fps.setText(R.string.runtime_fps_idle)
        val ticket = generation
        session = bridge.start(request, object : NopenRuntimeBridge.Listener {
            override fun onOutput(line: ConsoleLine) = postCurrent(ticket) {
                buffer.append(line)
                if (!renderQueued) {
                    renderQueued = true
                    main.postDelayed(drawConsole, 16L)
                }
            }

            override fun onInputRequested(waiting: Boolean) = postCurrent(ticket) { setInputEnabled(waiting) }

            override fun onStatus(status: String, framesPerSecond: Int?) = postCurrent(ticket) {
                this@RunScreen.status.text = status
                fps.text = framesPerSecond?.let { context.getString(R.string.runtime_fps, it) }
                    ?: context.getString(R.string.runtime_fps_idle)
            }
        })
    }

    fun stop() {
        generation++
        session?.setSurface(null, 0, 0)
        session?.close()
        session = null
        main.removeCallbacks(drawConsole)
        renderQueued = false
        setInputEnabled(false)
    }

    private fun postCurrent(ticket: Int, action: () -> Unit) {
        main.post { if (generation == ticket) action() }
    }

    private fun selectGame(showGame: Boolean) {
        if (showGame) hideKeyboard()
        console.visibility = if (showGame) GONE else VISIBLE
        game.visibility = if (showGame) VISIBLE else GONE
        consoleTab.isSelected = !showGame
        gameTab.isSelected = showGame
        consoleTab.setTextColor(if (showGame) Palette.muted else Palette.mint)
        gameTab.setTextColor(if (showGame) Palette.mint else Palette.muted)
        consoleTab.setBackgroundColor(if (showGame) Color.TRANSPARENT else Palette.raised)
        gameTab.setBackgroundColor(if (showGame) Palette.raised else Color.TRANSPARENT)
    }

    private fun setInputEnabled(enabled: Boolean) {
        input.isEnabled = enabled
        send.isEnabled = enabled
        send.alpha = if (enabled) 1f else .45f
        input.hint = if (enabled) "satir_oku · Girdi yazın" else "Girdi beklenmiyor"
    }

    private fun submit() {
        if (!input.isEnabled) return
        val value = input.text.toString()
        input.text.clear()
        setInputEnabled(false)
        hideKeyboard()
        session?.submitInput(value)
    }

    private fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        requestFocus()
    }

    private fun renderConsole() {
        renderQueued = false
        val wasAtBottom = !consoleScroll.canScrollVertically(1)
        val display = SpannableStringBuilder()
        buffer.snapshot().forEachIndexed { index, line ->
            if (index > 0) display.append('\n')
            val start = display.length
            val target = line.sourceLine
            if (target != null) display.append("Satır $target: ")
            display.append(line.text)
            if (start == display.length) return@forEachIndexed
            val color = when (line.kind) {
                ConsoleLine.Kind.OUTPUT -> Palette.text
                ConsoleLine.Kind.INPUT -> Palette.mint
                ConsoleLine.Kind.STATUS -> Palette.blue
                ConsoleLine.Kind.ERROR -> Palette.coral
            }
            display.setSpan(ForegroundColorSpan(color), start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (target != null) {
                display.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) = onJump(target)

                    override fun updateDrawState(ds: TextPaint) {
                        ds.color = color
                        ds.isUnderlineText = true
                    }
                }, start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        consoleText.text = display
        if (wasAtBottom) {
            consoleScroll.post {
                consoleScroll.scrollTo(0, (consoleText.height - consoleScroll.height).coerceAtLeast(0))
            }
        }
    }
}
