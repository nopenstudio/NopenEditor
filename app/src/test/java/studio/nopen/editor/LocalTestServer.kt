package studio.nopen.editor

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext

internal data class MockHttpResponse(
    val status: Int = 200,
    val body: ByteArray = ByteArray(0),
    val headers: Map<String, String> = emptyMap(),
)

/** Minimal pure-Java HTTP/1.1 & HTTPS mock server with zero `com.sun.*` dependencies. */
internal class LocalTestServer(sslContext: SSLContext? = null) : Closeable {
    private val serverSocket: ServerSocket = if (sslContext != null) {
        sslContext.serverSocketFactory.createServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    } else {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    }
    private val routes = ConcurrentHashMap<String, (String) -> MockHttpResponse>()
    private val running = AtomicBoolean(true)
    val port: Int get() = serverSocket.localPort

    private val thread = Thread {
        while (running.get()) {
            val client = try {
                serverSocket.accept()
            } catch (_: Exception) {
                break
            }
            Thread { handle(client) }.apply { isDaemon = true; start() }
        }
    }.apply { isDaemon = true }

    fun route(path: String, handler: (String) -> MockHttpResponse): LocalTestServer {
        routes[path] = handler
        return this
    }

    fun start(): LocalTestServer {
        thread.start()
        return this
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 5000
            val inp = sock.getInputStream()
            val headerBytes = ByteArrayOutputStream()
            var match = 0
            while (match < 4) {
                val b = inp.read()
                if (b < 0) return
                headerBytes.write(b)
                match = when (match) {
                    0 -> if (b == '\r'.code) 1 else 0
                    1 -> if (b == '\n'.code) 2 else 0
                    2 -> if (b == '\r'.code) 3 else 0
                    3 -> if (b == '\n'.code) 4 else 0
                    else -> 0
                }
            }
            val firstLine = headerBytes.toString(Charsets.US_ASCII.name()).lineSequence().firstOrNull().orEmpty()
            val path = firstLine.split(' ').getOrNull(1)?.substringBefore('?') ?: "/"
            val resp = routes[path]?.invoke(path) ?: MockHttpResponse(404, "Not Found".toByteArray())
            val statusText = when (resp.status) {
                200 -> "OK"
                302 -> "Found"
                404 -> "Not Found"
                else -> "Status"
            }
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ").append(resp.status).append(' ').append(statusText).append("\r\n")
            sb.append("Content-Length: ").append(resp.body.size).append("\r\n")
            sb.append("Connection: close\r\n")
            for ((k, v) in resp.headers) {
                sb.append(k).append(": ").append(v).append("\r\n")
            }
            sb.append("\r\n")
            val out = sock.getOutputStream()
            out.write(sb.toString().toByteArray(Charsets.US_ASCII))
            if (resp.body.isNotEmpty()) out.write(resp.body)
            out.flush()
        }
    }

    override fun close() {
        if (running.compareAndSet(true, false)) {
            runCatching { serverSocket.close() }
            thread.join(500)
        }
    }
}
