package studio.nopen.editor.ui

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.isVisible
import studio.nopen.editor.R
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Control

internal class GameViewport(context: Context) : LinearLayout(context) {
    private val surface = SurfaceView(context).apply { contentDescription = "Nopen Engine çizim yüzeyi" }
    private val viewportStatus = context.label(size = 11f, color = Palette.muted)
    private val executionStatus = context.label(size = 12f)
    private val pauseButton = context.action("Ⅱ", size = 17f) { togglePause() }
    private val refreshButton = context.action("↻", size = 19f) { attachSurface() }.apply {
        contentDescription = "Görüntüyü yenile"
    }
    private val wireframeButton = context.action("▧", size = 17f) {
        wireframe = !wireframe
        session?.setWireframe(wireframe)
        updateControls()
    }
    private val buttons = mutableListOf<ActionTextView>()
    private val held = mutableSetOf<Control>()
    private val controller = buildController()
    private val engineBadge = context.label(size = 11f)
    private var engineConnected = false
    private var session: NopenRuntimeBridge.Session? = null
    private var widthPx = 0
    private var heightPx = 0
    private var framesPerSecond: Int? = null
    private var paused = false
    private var wireframe = false

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.background)
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (widthPx != width || heightPx != height) releaseControls()
                widthPx = width
                heightPx = height
                attachSurface()
                updateStatus()
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                releaseControls()
                session?.setSurface(null, 0, 0)
                widthPx = 0
                heightPx = 0
                updateStatus()
            }
        })
        val viewport = FrameLayout(context).apply {
            addView(surface, FrameLayout.LayoutParams(-1, -1))
            addView(engineBadge.apply {
                gravity = Gravity.CENTER
                setPadding(context.dp(10), context.dp(6), context.dp(10), context.dp(6))
                background = context.rounded(0xD915151A.toInt(), 10, Palette.border)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = context.dp(12)
                marginEnd = context.dp(12)
            })
            addView(controller, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                bottomMargin = context.dp(66)
            })
            addOnLayoutChangeListener { _, left, viewTop, right, bottom, _, _, _, _ ->
                val wide = right - left >= context.dp(440)
                val short = bottom - viewTop < context.dp(225)
                val margin = context.dp(if (wide && short) 8 else 66)
                val params = controller.layoutParams as FrameLayout.LayoutParams
                if (params.bottomMargin != margin) {
                    params.bottomMargin = margin
                    controller.layoutParams = params
                }
            }
            addView(context.row().apply {
                background = context.rounded(0xD915151A.toInt(), 14, Palette.border)
                for (button in listOf(pauseButton, refreshButton, wireframeButton)) {
                    addView(button, LayoutParams(context.dp(48), context.dp(48)))
                }
            }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = context.dp(12)
            })
        }
        addView(viewport, LayoutParams(-1, 0, 1f))
        addView(context.rule(), LayoutParams(-1, context.dp(1)))
        addView(context.column().apply {
            setBackgroundColor(Palette.panel)
            setPadding(context.dp(12), context.dp(7), context.dp(12), context.dp(7))
            addView(viewportStatus)
            addView(executionStatus)
        })
        reset(false)
    }

    fun reset(showController: Boolean, engineConnected: Boolean = false) {
        this.engineConnected = engineConnected
        releaseControls()
        paused = false
        wireframe = false
        controller.visibility = if (showController) VISIBLE else GONE
        setStatus(context.getString(R.string.runtime_starting), null)
        updateControls()
    }

    fun setSceneVisible(visible: Boolean) {
        if (!visible) {
            releaseControls()
            session?.setSurface(null, 0, 0)
        }
        visibility = if (visible) VISIBLE else GONE
        if (visible) attachSurface()
    }

    fun attach(newSession: NopenRuntimeBridge.Session?) {
        releaseControls()
        session?.setSurface(null, 0, 0)
        session = newSession
        attachSurface()
        updateControls()
    }

    fun setStatus(status: String, framesPerSecond: Int?) {
        executionStatus.text = status
        this.framesPerSecond = framesPerSecond
        updateStatus()
    }

    private fun togglePause() {
        paused = !paused
        session?.setPaused(paused)
        if (paused) {
            releaseControls()
            session?.setSurface(null, 0, 0)
        } else {
            attachSurface()
        }
        updateControls()
        updateStatus()
    }

    private fun attachSurface() {
        val holder = surface.holder
        if (isVisible && !paused && widthPx > 0 && heightPx > 0 && holder.surface.isValid) {
            session?.setSurface(holder.surface, widthPx, heightPx)
        }
    }

    private fun updateStatus() {
        val runtime = Runtime.getRuntime()
        val heapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
        val size = if (widthPx > 0) context.getString(R.string.viewport_dimensions, widthPx, heightPx) else "—"
        val fps = if (paused) "—" else framesPerSecond?.toString() ?: "—"
        val mode = context.getString(if (engineConnected) R.string.viewport_engine else R.string.viewport_preview)
        engineBadge.text = mode
        viewportStatus.text = context.getString(R.string.viewport_status, size, fps, heapMb)
    }

    private fun updateControls() {
        pauseButton.setText(if (paused) R.string.viewport_play_symbol else R.string.viewport_pause_symbol)
        pauseButton.contentDescription = context.getString(if (paused) R.string.viewport_resume else R.string.viewport_pause)
        wireframeButton.contentDescription = context.getString(
            if (wireframe) R.string.viewport_wireframe_off else R.string.viewport_wireframe_on)
        wireframeButton.isSelected = wireframe
        wireframeButton.setTextColor(if (wireframe) Palette.errorText else Palette.text)
        for (button in listOf(pauseButton, refreshButton, wireframeButton) + buttons) {
            button.isEnabled = session != null && (!paused || button === pauseButton || button === wireframeButton)
            button.alpha = if (button.isEnabled) 1f else .48f
        }
    }

    private fun buildController() = context.row().apply {
        setPadding(context.dp(10), 0, context.dp(10), 0)
        gravity = Gravity.BOTTOM
        addView(context.column().apply {
            listOf(listOf(null, Control.UP, null), listOf(Control.LEFT, null, Control.RIGHT),
                listOf(null, Control.DOWN, null)).forEach { keys ->
                addView(context.row().apply {
                    keys.forEach { control ->
                        val key = control?.let(::controlButton) ?: android.view.View(context)
                        addView(key, LayoutParams(context.dp(48), context.dp(48)))
                    }
                })
            }
        })
        addView(android.view.View(context), LayoutParams(0, 1, 1f))
        addView(controlButton(Control.B), LayoutParams(context.dp(48), context.dp(48)).apply {
            marginEnd = context.dp(6)
        })
        addView(controlButton(Control.A), LayoutParams(context.dp(48), context.dp(48)).apply {
            bottomMargin = context.dp(15)
        })
    }

    private fun controlButton(control: Control): ActionTextView {
        val (symbol, description) = when (control) {
            Control.UP -> "↑" to "Yukarı"
            Control.DOWN -> "↓" to "Aşağı"
            Control.LEFT -> "←" to "Sol"
            Control.RIGHT -> "→" to "Sağ"
            Control.A -> "A" to "A"
            Control.B -> "B" to "B"
        }
        return context.action(symbol, background = 0xD915151A.toInt(), size = 16f,
            horizontalPadding = 0, radius = 22, outline = Palette.border) {
            if (!paused && isShown && control !in held) {
                session?.setControl(control, true)
                session?.setControl(control, false)
            }
        }.apply {
            contentDescription = description
            buttons += this
            var pointer = -1
            setOnTouchListener { view, event ->
                if (!view.isEnabled || session == null) return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        pointer = event.getPointerId(0)
                        if (held.add(control)) session?.setControl(control, true)
                        view.isPressed = true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val index = event.findPointerIndex(pointer)
                        if (index < 0 || event.getX(index) !in 0f..view.width.toFloat() ||
                            event.getY(index) !in 0f..view.height.toFloat()) {
                            release(control, view)
                            pointer = -1
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        if (event.getPointerId(event.actionIndex) == pointer && control in held) {
                            view.performClick()
                            release(control, view)
                            pointer = -1
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        release(control, view)
                        pointer = -1
                    }
                }
                true
            }
        }
    }

    private fun release(control: Control, view: android.view.View) {
        if (held.remove(control)) session?.setControl(control, false)
        view.isPressed = false
    }

    private fun releaseControls() {
        held.forEach { session?.setControl(it, false) }
        held.clear()
        buttons.forEach { it.isPressed = false }
    }
}
