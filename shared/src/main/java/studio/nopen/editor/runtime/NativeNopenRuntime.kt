package studio.nopen.editor.runtime

import android.content.Context
import android.view.Surface
import androidx.annotation.Keep
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Keep
object NativeCalls {
    val available: Boolean = try {
        System.loadLibrary("nopen_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun create(callbacks: NativeCallbacks): Long
    external fun load(handle: Long, app: ByteArray, libraries: Array<ByteArray>): Boolean
    external fun execute(handle: Long): Boolean
    external fun configure(
        handle: Long,
        assets: ByteArray?,
        save: ByteArray?,
        allowConsole: Boolean,
        allowNetwork: Boolean,
        netAllowHosts: Array<ByteArray>,
        netAllowPorts: IntArray,
        caPem: ByteArray?,
        allowBackground: Boolean,
        allowNotifications: Boolean,
    ): Boolean
    external fun cancel(handle: Long)
    external fun destroy(handle: Long)
    external fun tlsBackendName(): String
    external fun sdkCounts(): IntArray
}

@Keep
interface NativeCallbacks {
    fun output(bytes: ByteArray)
    fun outputRaw(bytes: ByteArray) = output(bytes)
    fun input(capacity: Int): ByteArray
    fun error(status: Int, function: Int, pc: Int, message: ByteArray)
    fun clear() = Unit
    fun androidCall(operation: Int, arguments: Array<ByteArray>, options: Int): ByteArray = byteArrayOf()
}

class NativeNopenRuntime(
    private val filesDir: File? = null,
    private val appContext: Context? = null,
) : NopenRuntimeBridge {
    override val backendName = "NopenOS API 4.0 (API 1/2A/3.5 uyumlu)"

    override fun start(request: NopenRuntimeBridge.Request, listener: NopenRuntimeBridge.Listener): NopenRuntimeBridge.Session =
        Execution(request, listener, filesDir, appContext?.let {
            val requested = request.bytecode?.let { bytes ->
                AppPolicyInspector.inspectAll(bytes, request.libraries).any { it.nominal == "android:bildirim" }
            } ?: false
            AndroidScriptHost(it.applicationContext, request.projectId, requested && request.allowNotifications)
        }).also { worker.execute(it::run) }

    private class Execution(
        private val request: NopenRuntimeBridge.Request,
        private val listener: NopenRuntimeBridge.Listener,
        private val filesDir: File?,
        private val androidHost: AndroidScriptHost?,
    ) : NopenRuntimeBridge.Session, NativeCallbacks {
        private val lock = ReentrantLock()
        private val inputChanged = lock.newCondition()
        private val inputs = ArrayDeque<String>()
        private var handle = 0L
        private var stopped = false
        private var waiting = false
        private var failed = false

        fun run() {
            val bytes = request.bytecode
            if (bytes == null) {
                listener.onOutput(ConsoleLine("Derlenmiş .app paketi bulunamadı.", ConsoleLine.Kind.ERROR))
                phase(Phase.VALIDATION_ERROR)
                return
            }
            if (!NativeCalls.available) {
                listener.onOutput(ConsoleLine("C11 NDK çalışma zamanı bu pakette yok.", ConsoleLine.Kind.ERROR))
                phase(Phase.VALIDATION_ERROR)
                return
            }
            phase(Phase.CHECKING_SOURCE)
            val runtime = NativeCalls.create(this)
            if (runtime == 0L) {
                listener.onOutput(ConsoleLine("Nopen çalışma zamanı başlatılamadı.", ConsoleLine.Kind.ERROR))
                phase(Phase.VALIDATION_ERROR)
                return
            }
            try {
                lock.withLock {
                    if (stopped) return
                    handle = runtime
                }
                val roots = try {
                    filesDir?.let { RuntimeSandbox.forProject(it, request.projectId) }
                } catch (_: java.io.IOException) {
                    lock.withLock {
                        if (!stopped) listener.onOutput(ConsoleLine("Özel çalışma alanı açılamadı.", ConsoleLine.Kind.ERROR))
                    }
                    phase(Phase.VALIDATION_ERROR)
                    return
                }
                val rules = if (request.allowNetwork) request.netAllowRules else emptyList()
                val hosts = Array(rules.size) { rules[it].hostPattern.toByteArray(Charsets.UTF_8) }
                val ports = IntArray(rules.size * 2).apply {
                    for (i in rules.indices) {
                        this[i * 2] = rules[i].portMin
                        this[i * 2 + 1] = rules[i].portMax
                    }
                }
                val allowed = NativeCalls.configure(
                    runtime,
                    roots?.assets,
                    roots?.save,
                    request.allowConsole,
                    request.allowNetwork,
                    hosts,
                    ports,
                    request.netCaPem,
                    request.allowBackground,
                    request.allowNotifications,
                )
                val ready = allowed && NativeCalls.load(runtime, bytes, request.libraries.toTypedArray())
                if (!ready) {
                    phase(Phase.VALIDATION_ERROR)
                    return
                }
                phase(Phase.RUNNING)
                val ok = NativeCalls.execute(runtime)
                lock.withLock {
                    if (stopped) return
                    listener.onPhase(if (ok && !failed) Phase.COMPLETED else Phase.EXECUTION_ERROR)
                }
            } finally {
                lock.withLock { handle = 0L }
                NativeCalls.destroy(runtime)
            }
        }

        override fun androidCall(operation: Int, arguments: Array<ByteArray>, options: Int): ByteArray {
            val host = androidHost ?: return byteArrayOf()
            val values = arguments.map { it.toString(Charsets.UTF_8) }
            return runCatching {
                when (operation) {
                    0 -> result(host.post(values[0], values[1], values[2], values[3], options and 1 != 0, options and 2 != 0))
                    1 -> result(host.clear(values[0]))
                    2 -> host.read(values[0]).toByteArray(Charsets.UTF_8)
                    3 -> result(host.store(values[0], values[1]))
                    else -> byteArrayOf()
                }
            }.getOrDefault(byteArrayOf())
        }

        private fun result(ok: Boolean): ByteArray = byteArrayOf(if (ok) 1 else 0)

        override fun output(bytes: ByteArray) = lock.withLock {
            if (!stopped) listener.onOutput(ConsoleLine(bytes.toString(Charsets.UTF_8)))
        }

        override fun outputRaw(bytes: ByteArray) = lock.withLock {
            if (!stopped) listener.onOutput(ConsoleLine(bytes.toString(Charsets.UTF_8), inline = true))
        }

        override fun clear() = lock.withLock {
            if (!stopped) listener.onClear()
        }

        override fun input(capacity: Int): ByteArray = lock.withLock {
            if (stopped) return ByteArray(0)
            waiting = true
            listener.onInputRequested(true)
            listener.onPhase(Phase.WAITING_FOR_INPUT)
            while (!stopped && inputs.isEmpty()) inputChanged.awaitUninterruptibly()
            waiting = false
            listener.onInputRequested(false)
            if (stopped) return ByteArray(0)
            listener.onPhase(Phase.RUNNING)
            val line = inputs.removeFirst()
            listener.onOutput(ConsoleLine("› $line", ConsoleLine.Kind.INPUT))
            val encoded = line.toByteArray(Charsets.UTF_8)
            if (encoded.size <= capacity) encoded else encoded.copyOf(capacity)
        }

        override fun error(status: Int, function: Int, pc: Int, message: ByteArray) = lock.withLock {
            failed = true
            if (stopped) return
            val location = request.bytecode?.let { AppSourceMap.lookup(it, pc) }
            val text = message.toString(Charsets.UTF_8)
            val formatted = if (text.contains("POLICY_REQUEST", ignoreCase = true) && text.contains("os:ag", ignoreCase = true)) {
                "NPA_DENIED · Ağ erişimi (os:ag) izin verilmedi: $text"
            } else text
            listener.onOutput(ConsoleLine(formatted, ConsoleLine.Kind.ERROR, location?.line, location?.path))
        }

        override fun submitInput(text: String) = lock.withLock {
            if (stopped || !waiting) return
            inputs.addLast(text)
            inputChanged.signalAll()
        }

        override fun setSurface(surface: Surface?, width: Int, height: Int) = Unit

        override fun close() = lock.withLock {
            if (stopped) return
            stopped = true
            if (handle != 0L) NativeCalls.cancel(handle)
            inputChanged.signalAll()
        }

        private fun phase(next: Phase) = lock.withLock { if (!stopped) listener.onPhase(next) }
    }

    companion object {
        private val worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "nopen-c11-runtime").apply { isDaemon = true }
        }

        fun verify(app: ByteArray, libraries: List<ByteArray> = emptyList()) {
            if (!NativeCalls.available) return
            var diagnostic: String? = null
            val handle = NativeCalls.create(object : NativeCallbacks {
                override fun output(bytes: ByteArray) = Unit
                override fun input(capacity: Int) = ByteArray(0)
                override fun error(status: Int, function: Int, pc: Int, message: ByteArray) {
                    diagnostic = message.toString(Charsets.UTF_8)
                }
            })
            check(handle != 0L) { "C11 çalışma zamanı başlatılamadı." }
            try {
                check(NativeCalls.load(handle, app, libraries.toTypedArray())) {
                    diagnostic ?: "C11 çalışma zamanı paketi doğrulayamadı."
                }
            } finally {
                NativeCalls.destroy(handle)
            }
        }
    }
}
