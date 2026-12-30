package studio.nopen.editor.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase

/**
 * Process-scoped host for an active Nopen runtime session.
 * Keeps execution, console output buffering, and foreground-service lifecycle alive
 * when the user switches to another app or turns off the screen while unplugged.
 */
object BackgroundRuntimeHost {
    interface Observer {
        fun onSnapshot(
            request: NopenRuntimeBridge.Request,
            backendName: String,
            lines: List<ConsoleLine>,
            phase: Phase,
            waitingForInput: Boolean,
            fps: Int?,
            session: NopenRuntimeBridge.Session?,
        )
        fun onOutputBatch(lines: List<ConsoleLine>)
        fun onClear()
        fun onInputRequested(waiting: Boolean)
        fun onPhase(phase: Phase)
        fun onMeasuredFps(framesPerSecond: Int?)
    }

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val buffer = ConsoleBuffer()
    private var session: NopenRuntimeBridge.Session? = null
    private var request: NopenRuntimeBridge.Request? = null
    private var backendName: String = ""
    private var phase: Phase? = null
    private var waitingForInput = false
    private var fps: Int? = null
    private var generation = 0
    private var observer: Observer? = null
    private var appContext: Context? = null

    val isActive: Boolean
        get() = synchronized(lock) { session != null && isActivePhase(phase) }

    val currentRequest: NopenRuntimeBridge.Request?
        get() = synchronized(lock) { request }

    val currentPhase: Phase?
        get() = synchronized(lock) { phase }

    fun isActivePhase(value: Phase?): Boolean = value == Phase.CHECKING_SOURCE ||
        value == Phase.COMPILING ||
        value == Phase.RUNNING ||
        value == Phase.WAITING_FOR_INPUT ||
        value == Phase.PAUSED

    fun start(
        context: Context,
        bridge: NopenRuntimeBridge,
        newRequest: NopenRuntimeBridge.Request,
        uiObserver: Observer?,
    ): NopenRuntimeBridge.Session {
        val ctx = context.applicationContext
        stop(ctx, notifyObserver = false)

        val ticket: Int
        synchronized(lock) {
            appContext = ctx
            request = newRequest
            backendName = bridge.backendName
            phase = Phase.CHECKING_SOURCE
            waitingForInput = false
            fps = null
            buffer.clear()
            observer = uiObserver
            ticket = generation
        }

        if (permitsBackground(newRequest)) {
            NopenBackgroundService.start(ctx, newRequest.relativePath, statusTextFor(Phase.CHECKING_SOURCE))
        }

        val listener = object : NopenRuntimeBridge.Listener {
            private val pending = ConsoleBuffer()
            private val pendingLock = Any()
            private var drainScheduled = false
            private var outputEpoch = 0

            override fun onOutput(line: ConsoleLine) {
                val epoch = synchronized(pendingLock) {
                    if (synchronized(lock) { generation != ticket }) return
                    pending.append(line)
                    if (drainScheduled) return
                    drainScheduled = true
                    outputEpoch
                }
                main.post {
                    val batch = synchronized(pendingLock) {
                        if (epoch != outputEpoch) return@post
                        drainScheduled = false
                        pending.snapshot().also { pending.clear() }
                    }
                    val target: Observer?
                    synchronized(lock) {
                        if (generation != ticket) return@post
                        batch.forEach(buffer::append)
                        target = observer
                    }
                    target?.onOutputBatch(batch)
                }
            }

            override fun onInputRequested(waiting: Boolean) {
                main.post {
                    val target: Observer?
                    synchronized(lock) {
                        if (generation != ticket) return@post
                        waitingForInput = waiting
                        target = observer
                    }
                    target?.onInputRequested(waiting)
                }
            }

            override fun onClear() {
                synchronized(pendingLock) {
                    outputEpoch++
                    pending.clear()
                    drainScheduled = false
                }
                main.post {
                    val target: Observer?
                    synchronized(lock) {
                        if (generation != ticket) return@post
                        buffer.clear()
                        target = observer
                    }
                    target?.onClear()
                }
            }

            override fun onPhase(next: Phase) {
                main.post {
                    val target: Observer?
                    val activeCtx: Context?
                    val path: String
                    val shouldStopService: Boolean
                    val backgroundAllowed: Boolean
                    synchronized(lock) {
                        if (generation != ticket) return@post
                        if (phase == next) return@post
                        phase = next
                        if (next == Phase.COMPLETED) {
                            buffer.append(ConsoleLine("Tamamlandı", ConsoleLine.Kind.STATUS))
                        }
                        if (!isActivePhase(next)) {
                            waitingForInput = false
                            session = null
                        }
                        target = observer
                        activeCtx = appContext
                        path = request?.relativePath.orEmpty()
                        backgroundAllowed = request?.let(::permitsBackground) == true
                        shouldStopService = !isActivePhase(next)
                    }
                    if (activeCtx != null && backgroundAllowed) {
                        if (shouldStopService) {
                            NopenBackgroundService.stop(activeCtx)
                        } else {
                            NopenBackgroundService.start(activeCtx, path, statusTextFor(next))
                        }
                    }
                    target?.onPhase(next)
                }
            }

            override fun onMeasuredFps(framesPerSecond: Int?) {
                main.post {
                    val target: Observer?
                    synchronized(lock) {
                        if (generation != ticket) return@post
                        fps = framesPerSecond
                        target = observer
                    }
                    target?.onMeasuredFps(framesPerSecond)
                }
            }
        }

        val created = bridge.start(newRequest, listener)
        synchronized(lock) {
            if (generation == ticket) {
                session = created
            } else {
                created.close()
            }
        }
        return created
    }

    fun attach(uiObserver: Observer): Boolean {
        val snapRequest: NopenRuntimeBridge.Request
        val snapBackend: String
        val snapLines: List<ConsoleLine>
        val snapPhase: Phase
        val snapWaiting: Boolean
        val snapFps: Int?
        val snapSession: NopenRuntimeBridge.Session?
        synchronized(lock) {
            observer = uiObserver
            val req = request ?: return false
            val curPhase = phase ?: return false
            if (!isActivePhase(curPhase) && buffer.snapshot().isEmpty()) return false
            snapRequest = req
            snapBackend = backendName
            snapLines = buffer.snapshot()
            snapPhase = curPhase
            snapWaiting = waitingForInput
            snapFps = fps
            snapSession = session
        }
        uiObserver.onSnapshot(snapRequest, snapBackend, snapLines, snapPhase, snapWaiting, snapFps, snapSession)
        return true
    }

    fun detach(uiObserver: Observer) {
        synchronized(lock) {
            if (observer === uiObserver) observer = null
        }
    }

    fun submitInput(text: String) {
        val current = synchronized(lock) { session }
        current?.submitInput(text)
    }

    fun stop(context: Context? = null, notifyObserver: Boolean = true) {
        val toClose: NopenRuntimeBridge.Session?
        val target: Observer?
        val wasActive: Boolean
        val ctx: Context?
        synchronized(lock) {
            generation++
            toClose = session
            session = null
            wasActive = toClose != null && isActivePhase(phase)
            if (wasActive) {
                phase = Phase.CANCELLED
                fps = null
            }
            waitingForInput = false
            target = if (notifyObserver) observer else null
            ctx = context?.applicationContext ?: appContext
        }
        toClose?.close()
        ctx?.let(NopenBackgroundService::stop)
        if (wasActive && target != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                target.onInputRequested(false)
                target.onPhase(Phase.CANCELLED)
            } else {
                main.post {
                    target.onInputRequested(false)
                    target.onPhase(Phase.CANCELLED)
                }
            }
        }
    }

    fun resetForTest() {
        stop(notifyObserver = false)
        synchronized(lock) {
            request = null
            backendName = ""
            phase = null
            waitingForInput = false
            fps = null
            buffer.clear()
            observer = null
            appContext = null
        }
    }

    private fun permitsBackground(request: NopenRuntimeBridge.Request): Boolean =
        request.allowBackground && request.bytecode?.let { app ->
            AppPolicyInspector.inspectAll(app, request.libraries).any { it.nominal == "android:arkaplan" }
        } == true

    private fun statusTextFor(phase: Phase): String = when (phase) {
        Phase.CHECKING_SOURCE -> "Kaynak denetleniyor"
        Phase.COMPILING -> "Derleniyor"
        Phase.RUNNING -> "Arka planda çalışıyor"
        Phase.WAITING_FOR_INPUT -> "Girdi bekleniyor"
        Phase.PAUSED -> "Duraklatıldı"
        Phase.COMPLETED -> "Tamamlandı"
        Phase.VALIDATION_ERROR -> "Kaynak hatası"
        Phase.EXECUTION_ERROR -> "Yürütme hatası"
        Phase.CANCELLED -> "Durduruldu"
    }
}

/**
 * Foreground service keeping NopenScript / NopenOS API 3.5 programs alive when the user
 * switches to other apps or turns off the screen while not charging.
 */
class NopenBackgroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                BackgroundRuntimeHost.stop(applicationContext)
                releaseWakeLock()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val programName = intent?.getStringExtra(EXTRA_PROGRAM).orEmpty().ifBlank { "Nopen" }
                val statusText = intent?.getStringExtra(EXTRA_STATUS).orEmpty().ifBlank { "Arka planda çalışıyor" }
                ensureChannel()
                val notification = buildNotification(programName, statusText)
                startForegroundCompat(notification)
                acquireWakeLock()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Nopen Arka Plan Çalıştırıcı",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Arka planda çalışan NopenScript programlarını ve botları canlı tutar."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(programName: String, statusText: String): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val contentPending = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                1,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val stopIntent = Intent(this, NopenBackgroundService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Nopen Runtime · Bağlı")
            .setContentText("$programName · $statusText")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .apply {
                if (contentPending != null) setContentIntent(contentPending)
                addAction(
                    Notification.Action.Builder(
                        null,
                        "■ Durdur",
                        stopPending,
                    ).build()
                )
            }
            .build()
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val wl = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }

    companion object {
        const val CHANNEL_ID = "nopen_runtime_bg"
        const val NOTIFICATION_ID = 3501
        const val ACTION_START = "studio.nopen.action.BACKGROUND_START"
        const val ACTION_STOP = "studio.nopen.action.BACKGROUND_STOP"
        const val EXTRA_PROGRAM = "program"
        const val EXTRA_STATUS = "status"
        private const val WAKE_LOCK_TAG = "nopen:runtime-background"
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L

        fun start(context: Context, programName: String, statusText: String) {
            val app = context.applicationContext
            val intent = Intent(app, NopenBackgroundService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_PROGRAM, programName)
                .putExtra(EXTRA_STATUS, statusText)
            runCatching {
                ContextCompat.startForegroundService(app, intent)
            }
        }

        @Suppress("ImplicitSamInstance")
        fun stop(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, NopenBackgroundService::class.java)
            runCatching {
                app.stopService(intent)
            }
        }
    }
}
