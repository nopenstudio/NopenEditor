package studio.nopen.editor.runtime

import android.view.Surface
import androidx.annotation.Keep
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Keep
object NativeCalls {
    val available = try {
        System.loadLibrary("nopen_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun create(callbacks: NativeCallbacks): Long
    external fun load(handle: Long, app: ByteArray, libraries: Array<ByteArray>): Boolean
    external fun execute(handle: Long): Boolean
    external fun configure(handle: Long, assets: ByteArray?, save: ByteArray?, allowConsole: Boolean): Boolean
    external fun cancel(handle: Long)
    external fun destroy(handle: Long)
}

@Keep
interface NativeCallbacks {
    fun output(bytes: ByteArray)
    fun input(capacity: Int): ByteArray
    fun error(status: Int, function: Int, pc: Int, message: ByteArray)
    fun clear() = Unit
}

class NativeNopenRuntime(private val filesDir: File? = null) : NopenRuntimeBridge {
    override val backendName = "NopenOS API 2A (API 1 uyumlu)"

    override fun start(request: NopenRuntimeBridge.Request, listener: NopenRuntimeBridge.Listener): NopenRuntimeBridge.Session =
        Execution(request, listener, filesDir).also { worker.execute(it::run) }

    private class Execution(
        private val request: NopenRuntimeBridge.Request,
        private val listener: NopenRuntimeBridge.Listener,
        private val filesDir: File?,
    ) : NopenRuntimeBridge.Session, NativeCallbacks {
        private val lock = ReentrantLock()
        private val inputChanged = lock.newCondition()
        private var handle = 0L
        private var stopped = false
        private var waiting = false
        private var line: String? = null
        private var nativeStopped = false

        fun run() {
            lock.withLock { if (stopped) return }
            val bytes = request.bytecode
            if (bytes == null || !NativeCalls.available) {
                listener.onOutput(ConsoleLine("C11 çalışma zamanı veya derlenmiş .app paketi yok.", ConsoleLine.Kind.ERROR))
                listener.onPhase(Phase.VALIDATION_ERROR)
                return
            }
            listener.onPhase(Phase.CHECKING_SOURCE)
            val runtime = NativeCalls.create(this)
            if (runtime == 0L) {
                listener.onOutput(ConsoleLine("C11 çalışma zamanı başlatılamadı.", ConsoleLine.Kind.ERROR))
                listener.onPhase(Phase.EXECUTION_ERROR)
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
                val allowed = NativeCalls.configure(runtime, roots?.assets, roots?.save, request.allowConsole)
                val ready = allowed && NativeCalls.load(runtime, bytes, request.libraries.toTypedArray())
                if (!ready) {
                    phase(Phase.VALIDATION_ERROR)
                } else {
                    phase(Phase.RUNNING)
                    val result = NativeCalls.execute(runtime)
                    phase(when {
                        nativeStopped -> Phase.CANCELLED
                        result -> Phase.COMPLETED
                        else -> Phase.EXECUTION_ERROR
                    })
                }
            } finally {
                lock.withLock {
                    handle = 0
                    NativeCalls.destroy(runtime)
                }
            }
        }

        override fun output(bytes: ByteArray) = lock.withLock {
            if (!stopped) listener.onOutput(ConsoleLine(bytes.toString(Charsets.UTF_8)))
        }

        override fun clear() = lock.withLock {
            if (!stopped) listener.onClear()
        }

        override fun input(capacity: Int): ByteArray = lock.withLock {
            if (stopped) return ByteArray(0)
            waiting = true
            listener.onPhase(Phase.WAITING_FOR_INPUT)
            listener.onInputRequested(true)
            while (!stopped && line == null) inputChanged.awaitUninterruptibly()
            val value = line.orEmpty()
            line = null
            waiting = false
            if (stopped) return ByteArray(0)
            listener.onInputRequested(false)
            listener.onPhase(Phase.RUNNING)
            val encoded = value.toByteArray(Charsets.UTF_8)
            var size = minOf(encoded.size, capacity)
            while (size < encoded.size && size > 0 && encoded[size].toInt() and 0xc0 == 0x80) size--
            encoded.copyOf(size)
        }

        override fun error(status: Int, function: Int, pc: Int, message: ByteArray) = lock.withLock {
            if (status == 17) nativeStopped = stopped
            if (!stopped) {
                val location = request.bytecode?.let { AppSourceMap.lookup(it, pc) }
                listener.onOutput(ConsoleLine(message.toString(Charsets.UTF_8), ConsoleLine.Kind.ERROR,
                    location?.line, location?.path ?: request.relativePath))
            }
        }

        override fun submitInput(text: String) = lock.withLock {
            if (waiting && !stopped && line == null) {
                line = text
                listener.onOutput(ConsoleLine("› $text", ConsoleLine.Kind.INPUT))
                inputChanged.signal()
            }
        }

        private fun phase(phase: Phase) = lock.withLock { if (!stopped) listener.onPhase(phase) }

        override fun setSurface(surface: Surface?, width: Int, height: Int) = Unit

        override fun close() = lock.withLock {
            if (stopped) return
            stopped = true
            if (handle != 0L) NativeCalls.cancel(handle)
            inputChanged.signalAll()
        }
    }

    companion object {
        fun verify(bytecode: ByteArray, libraries: List<ByteArray>) {
            if (!NativeCalls.available) return
            var diagnostic: String? = null
            val callbacks = object : NativeCallbacks {
                override fun output(bytes: ByteArray) = Unit
                override fun input(capacity: Int) = ByteArray(0)
                override fun error(status: Int, function: Int, pc: Int, message: ByteArray) {
                    diagnostic = message.toString(Charsets.UTF_8)
                }
            }
            val handle = NativeCalls.create(callbacks)
            check(handle != 0L) { "ABI doğrulayıcı başlatılamadı." }
            try {
                check(NativeCalls.load(handle, bytecode, libraries.toTypedArray())) { diagnostic ?: "ABI doğrulaması başarısız." }
            } finally {
                NativeCalls.destroy(handle)
            }
        }


        // Upstream std_native hooks are process global.
        private val worker = Executors.newSingleThreadExecutor()
    }
}
