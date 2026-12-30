package studio.nopen.editor

import org.json.JSONObject
import org.junit.Assert.*
import studio.nopen.editor.compiler.CanonicalCompiler
import studio.nopen.editor.packages.CatalogPackage
import studio.nopen.editor.packages.PackageManager
import studio.nopen.editor.project.DraftStore
import studio.nopen.editor.project.LocalNode
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.buildInputs
import studio.nopen.editor.project.buildProject
import studio.nopen.editor.runtime.RuntimeLink
import org.junit.Test
import studio.nopen.editor.compiler.CanonicalCompilerCalls
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.lessons
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import studio.nopen.editor.project.api35Examples
import studio.nopen.editor.project.nsDemoSource
import studio.nopen.editor.project.bclExamples
import studio.nopen.editor.runtime.AppPolicyInspector
import studio.nopen.editor.runtime.ConsoleBuffer
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.NativeCallbacks
import studio.nopen.editor.runtime.NativeNopenRuntime
import studio.nopen.editor.runtime.NetAllowRule
import studio.nopen.editor.runtime.NopenRuntimeBridge
import studio.nopen.editor.runtime.NopenRuntimeBridge.Phase
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Invoked with the host-built JNI library by scripts/test-native-host.sh. */
class NativeHostRuntimeTest {
    @Test fun generatedApplicationRunsInPinnedC11WithUtf8StdInputAndOutput() {
        assertTrue(NativeCalls.available)
        val events = Events()
        val source = """
            Nesne oluştur |Hedef|: {
                Fiil oluştur |oku|: { 8 tut. }
            }
            Nesne oluştur |Kutu|: {
                Tam oluştur |Değer|: 3.
                Fiil oluştur |oku|: { bu'daki Değer'in değeri tut. }
                Fiil oluştur |aktar|: Hedef { 21 tut. }
            }
            Fiil oluştur |kare|: Tam Sayı Değer { (Değer * Değer) tut. }
            Sonuç: 4 >> kare.
            Sonuç >> sayıyazdır.
            >> Kutu'daki oku tut.
            Hedef >> Kutu'daki aktar tut.
            >> Hedef'teki oku tut.
            17 >> yazıyaçevir >> yaz.
            [[10, 20], [30, 40]]_2,1_ tut.
            Kutu'daki Değer'in değeri tut.
            "İstanbul" >> yaz.
            >> satıroku tut.
            0 ise tekrarla.
        """.trimIndent()
        val (app, libraries) = compileCanonical(source, "")
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("io", "main.ns", "",
            bytecode = app, libraries = libraries), events).use { session ->
            val waiting = events.waiting.poll(3, TimeUnit.SECONDS)
            assertTrue(events.lines.toString(), waiting == true)
            session.submitInput("Çığ")
            val phase = events.done.poll(3, TimeUnit.SECONDS)
            assertEquals(events.lines.toString(), Phase.COMPLETED, phase)
            val lines = events.lines.map { it.text }
            assertTrue(lines.toString(), lines.any { it.contains("16") })
            assertTrue(lines.toString(), lines.any { it.contains("İstanbul") })
            assertTrue(lines.toString(), lines.any { it.contains("21") })
            assertTrue(lines.toString(), "8" in lines)
            assertTrue(lines.toString(), lines.any { it.contains("17") })
            assertTrue(lines.toString(), lines.any { it.contains("30") })
            assertTrue(lines.toString(), lines.any { it.contains("Çığ") && !it.startsWith("›") })
        }
    }

    @Test fun canonicalCompilerRunsAllLessonsAndLinksSourceLibraries() {
        assertTrue(CanonicalCompilerCalls.available)
        for (lesson in lessons) {
            val (app, libraries) = compileCanonical(lesson.source, lesson.table)
            val events = Events()
            NativeNopenRuntime().start(NopenRuntimeBridge.Request("lesson", "main.ns", "",
                bytecode = app, libraries = libraries), events).use { session ->
                lesson.input?.let {
                    assertEquals(lesson.title, true, events.waiting.poll(3, TimeUnit.SECONDS))
                    session.submitInput(it)
                }
                assertEquals("${lesson.title}: ${events.lines}", Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
                val buffer = ConsoleBuffer()
                events.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.forEach(buffer::append)
                assertEquals(lesson.title, lesson.expected.lines(), buffer.snapshot().map { it.text.trim() })
            }
        }
        val (app, libraries) = compileCanonical("4 >> ikile tut.", "",
            "Fiil oluştur |ikile|: Tam Değer { (Değer * 2) tut. }")
        assertEquals(1, libraries.size)
        val events = Events()
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("library", "main.ns", "",
            bytecode = app, libraries = libraries), events).use {
            assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
            assertTrue(events.lines.any { line -> line.text.trim() == "8" })
        }
    }

    @Test fun demoRunsWithCanonicalCompiler() {
        val (app, _) = compileCanonical(nsDemoSource, "")
        assertOutput(app, listOf("5", "on", "42", "Merhaba, Nopen!", "Ekran hazır."))
    }

    @Test fun callContractMatchesPinnedCliAndRunsInC11() {
        val top = "Fiil oluştur |topla|: Tam İlk, Tam İkinci { (İlk + İkinci) tut. }\n"
        for (operator in listOf("ile", ">>")) {
            assertOutput(compareWithCli(top + "30, 12 $operator topla tut.")!!, listOf("42"))
        }
        compareWithCli(top + "topla(30, 12).", "E_CALL_SYNTAX")
        compareWithCli("Nesne oluştur |Ekran|: { Genişlik: 800. }\nEkran.", "E_NOT_CALLABLE")
        val greeting = "Fiil oluştur |selamla|: { \"Merhaba!\" >> yaz. }\nselamla."
        assertOutput(compareWithCli(greeting)!!, listOf("Merhaba!"))
    }

    private fun assertOutput(app: ByteArray, expected: List<String>) {
        val events = Events()
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("contract", "main.ns", "", bytecode = app), events).use {
            assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
            assertEquals(expected, events.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.map { it.text.trim() })
        }
    }

    private fun compareWithCli(source: String, diagnostic: String? = null): ByteArray? =
        withProject(source, "") { folder ->
            val stdout = File(folder, "cli-output.txt")
            val stderr = File(folder, "cli-error.txt")
            val cli = ProcessBuilder(
                checkNotNull(System.getProperty("nopen.host.dotnet")),
                checkNotNull(System.getProperty("nopen.host.cli")),
                "build", folder.path,
            ).directory(folder).redirectOutput(stdout).redirectError(stderr).start()
            if (!cli.waitFor(30, TimeUnit.SECONDS)) {
                cli.destroyForcibly()
                fail("CLI derlemesi zaman aşımına uğradı.")
            }
            val cliDiagnostics = stderr.readText().trim()
            val out = File(folder, "build/merhaba.app")
            val expectedStatus = if (diagnostic == null) 0 else 1
            assertEquals(cliDiagnostics, expectedStatus, cli.exitValue())
            val cliBytes = if (diagnostic == null) out.readBytes().also { assertTrue(out.delete()) } else {
                assertFalse(out.exists())
                null
            }
            val (status, editorDiagnostics) = compileInPlace(folder)
            assertEquals(editorDiagnostics, expectedStatus, status)
            if (diagnostic == null) {
                out.readBytes().also { assertArrayEquals(cliBytes, it) }
            } else {
                assertTrue(editorDiagnostics, editorDiagnostics.contains(diagnostic))
                assertEquals(cliDiagnostics, editorDiagnostics.trim())
                assertFalse(out.exists())
                null
            }
        }

    @Test fun canonicalCompilerHandlesUnicodeNormalizationAndTableDiagnostics() {
        compileCanonical("Puan: 3. I\u0307sim: Puan. İsim tut.", "")
        val failure = assertThrows(IllegalStateException::class.java) {
            compileCanonical("1 tut.", "tut bitir\nise bitir")
        }
        assertTrue(failure.message.orEmpty(), failure.message.orEmpty().contains("İki aynı operatör adı bulunamaz"))
    }

    @Test fun canonicalConsolePolicyRequiresAnExplicitGrant() {
        val (app, libraries) = compileCanonical("Konsol'a \"İzinli\" yazdır.", "", allowConsole = true, strict = false)
        val request = NopenRuntimeBridge.Request("console", "main.ns", "", bytecode = app, libraries = libraries)
        val denied = Events()
        NativeNopenRuntime().start(request, denied).use {
            assertEquals(Phase.EXECUTION_ERROR, denied.done.poll(3, TimeUnit.SECONDS))
        }
        val allowed = Events()
        NativeNopenRuntime().start(request.copy(allowConsole = true), allowed).use {
            assertEquals(allowed.lines.toString(), Phase.COMPLETED, allowed.done.poll(3, TimeUnit.SECONDS))
            assertTrue(allowed.lines.toString(), allowed.lines.any { it.text.contains("İzinli") })
        }
    }

    private fun compileCanonical(source: String, table: String, library: String? = null,
        allowConsole: Boolean = false, sdk: Boolean = false, strict: Boolean = true): Pair<ByteArray, List<ByteArray>> =
        withProject(source, table, library, allowConsole, sdk, strict) { folder ->
        val (status, diagnostics) = compileInPlace(folder)
        check(status == 0) { diagnostics.ifEmpty { "Compiler status $status" } }
        val output = File(folder, "build").listFiles().orEmpty()
        output.single { it.extension == "app" }.readBytes() to
            output.filter { it.extension == "nbl" }.map(File::readBytes)
    }

    private fun compileInPlace(folder: File): Pair<Int, String> {
        val status = CanonicalCompilerCalls.compile(folder.path.toByteArray(Charsets.UTF_8))
        return status to File(folder, "diagnostics.txt").takeIf(File::isFile)?.readText().orEmpty()
    }

    private fun <T> withProject(source: String, table: String, library: String? = null,
        allowConsole: Boolean = false, sdk: Boolean = false, strict: Boolean = true, test: (File) -> T): T {
        val folder = Files.createTempDirectory("nopen-canonical-host-").toFile()
        try {
            val policies = if (allowConsole) """["sys:konsol:7"]""" else "[]"
            File(folder, "nopen.project.json").writeText(
                """{"name":"merhaba","strict":$strict,"entry":"main.ns","table":"nopen.nst","policies":$policies}""")
            File(folder, "main.ns").writeText(source)
            File(folder, "nopen.nst").writeText(table)
            if (library != null) {
                File(folder, "libs").mkdir()
                File(folder, "libs/matematik.ns").writeText(library)
            }
            val fixture = File(folder, "Runtime/fixtures/std_native.npm2")
            checkNotNull(fixture.parentFile).mkdirs()
            File(checkNotNull(System.getProperty("nopen.host.fixture"))).copyTo(fixture)
            if (sdk) {
                val kit = File(checkNotNull(System.getProperty("nopen.host.sdk")))
                val destination = File(folder, "nopen-sdk").apply { mkdir() }
                kit.listFiles().orEmpty().filter { it.extension == "npm2" || it.name == "api4.editor.json" }
                    .forEach { it.copyTo(File(destination, it.name)) }
            }
            return test(folder)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun bootstrappedSdkCompilesTwoTemplatesAndAll273NativeDescriptors() {
        val kit = File(checkNotNull(System.getProperty("nopen.host.sdk")))
        val providers = org.json.JSONObject(File(kit, "api4.editor.json").readText()).getJSONObject("providers")
        assertEquals(20, providers.length())
        assertEquals(273, providers.keys().asSequence().sumOf { providers.getJSONArray(it).length() })
        assertEquals(34, providers.getJSONArray("os.ag").length())
        assertEquals(15, providers.getJSONArray("os.dosya.sistem").length())
        assertEquals(15, providers.getJSONArray("os.surec").length())
        assertEquals(7, providers.getJSONArray("os.ucbirim").length())
        assertEquals(12, providers.getJSONArray("os.us").length())

        val cCounts = NativeCalls.sdkCounts()
        assertEquals(2, cCounts.size)
        assertEquals("C11 registered providers", 20, cCounts[0])
        assertEquals("C11 registered verbs", 273, cCounts[1])
        assertTrue(
            "Unexpected TLS backend: ${NativeCalls.tlsBackendName()}",
            NativeCalls.tlsBackendName().contains("SSLEngine", ignoreCase = true),
        )

        for ((index, example) in bclExamples.withIndex()) {
            val (app, _) = compileCanonical(example.source, "", sdk = true)
            val events = Events()
            NativeNopenRuntime().start(NopenRuntimeBridge.Request("template", "main.ns", "", bytecode = app), events).use {
                assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
                val output = events.lines.map { it.text.trim() }
                assertEquals(if (index == 0) "IŞIK" else "sonuç=geçti", output.first())
                if (index == 1) assertTrue(output[1].toLong() >= 0)
            }
        }

        // Verify API 4 HTTP/WebSocket template compiles cleanly in --katı mode and requests POLICY_REQUEST os:ag
        val (api4App, _) = compileCanonical(api35Examples.first().source, "", sdk = true)
        assertTrue(AppPolicyInspector.requestsNetwork(api4App))
    }

    @Test fun fileAndStoreShareOnlyThisProjectsPrivateSaveRoot() {
        val filesDir = Files.createTempDirectory("nopen-files-dir-").toFile()
        try {
            val runtime = NativeNopenRuntime(filesDir)
            val prefix = "Alan: Kayıt Yetkisi >> Dosya'daki kayıt aç."
            val good = prefix + "\n" + """
                Alan, "örnek.txt", "içerik" >> Dosya'daki kaydet.
                Depo Alanı: Kayıt Yetkisi, "veri.nkv" >> Depo'daki aç.
                İçerik: "değer" ile Bayt'taki metinden.
                Depo Alanı, "anahtar", İçerik >> Depo'daki koy.
                Depo Alanı >> Depo'daki kaydet.
                Depo Alanı >> Depo'daki kapat.
                Alan, "örnek.txt" >> Dosya'daki oku tut.
            """.trimIndent()
            val (valid, _) = compileCanonical(good, "", sdk = true)
            val request = NopenRuntimeBridge.Request("../proje", "main.ns", "", bytecode = valid)
            val events = Events()
            runtime.start(request, events).use {
                assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
                assertEquals("içerik", events.lines.single().text)
            }
            val sandbox = File(filesDir, "nopen-sandbox").listFiles()!!.single()
            assertEquals(64, sandbox.name.length)
            val save = File(sandbox, "save")
            assertEquals("içerik", File(save, "örnek.txt").readText())
            assertEquals("NKV1", File(save, "veri.nkv").readBytes().copyOf(4).toString(Charsets.UTF_8))

            val assets = File(sandbox, "assets")
            File(assets, "örnek.txt").writeText("salt okunur")
            val (read, _) = compileCanonical("""
                Varlık: Varlık Yetkisi >> Dosya'daki varlık aç.
                Varlık, "örnek.txt" >> Dosya'daki varlık oku tut.
            """.trimIndent(), "", sdk = true)
            val found = Events()
            runtime.start(request.copy(bytecode = read), found).use {
                assertEquals(found.lines.toString(), Phase.COMPLETED, found.done.poll(3, TimeUnit.SECONDS))
                assertEquals("salt okunur", found.lines.single().text)
            }
            val isolated = Events()
            runtime.start(request.copy(projectId = "other project", bytecode = read), isolated).use {
                assertEquals(Phase.EXECUTION_ERROR, isolated.done.poll(3, TimeUnit.SECONDS))
            }

            val outside = File(filesDir, "outside").apply { writeText("sınır") }
            Files.createSymbolicLink(File(save, "bağ").toPath(), outside.toPath())
            Files.createSymbolicLink(File(assets, "bağ").toPath(), outside.toPath())
            val blocked = listOf(
                prefix + "\nAlan, \"../outside\", \"yaz\" >> Dosya'daki kaydet.",
                prefix + "\nAlan, \"bağ\", \"yaz\" >> Dosya'daki kaydet.",
                "Kayıt Yetkisi, \"../outside\" >> Depo'daki aç.",
                "Kayıt Yetkisi, \"bağ\" >> Depo'daki aç.",
                "Varlık: Varlık Yetkisi >> Dosya'daki varlık aç.\nVarlık, \"bağ\" >> Dosya'daki varlık oku tut.",
                "Varlık: Varlık Yetkisi >> Dosya'daki varlık aç.\nVarlık, \"örnek.txt\", \"yaz\" >> Dosya'daki kaydet.",
            )
            for (source in blocked) {
                val (app, _) = compileCanonical(source, "", sdk = true)
                val denied = Events()
                runtime.start(request.copy(bytecode = app), denied).use {
                    assertEquals(denied.lines.toString(), Phase.EXECUTION_ERROR, denied.done.poll(3, TimeUnit.SECONDS))
                }
            }
            assertEquals("sınır", outside.readText())
            assertEquals("salt okunur", File(assets, "örnek.txt").readText())
            assertFalse(File(sandbox, "outside").exists())
        } finally {
            filesDir.deleteRecursively()
        }
    }

    @Test fun stopInterruptsNativeWaitAndPbkdf2() {
        val calls = listOf(
            "120000 >> Saat'teki bekle.",
            """
                Parola: "uzun parola" >> Bayt'taki metinden.
                Tuz: "bir tuz" >> Bayt'taki metinden.
                Parola, Tuz, 9000000, 32 >> Kripto'daki pbkdf2.
            """.trimIndent()
        )
        for (call in calls) {
            val (app, _) = compileCanonical("\"başladı\" >> yaz.\n$call\n9 tut.", "", sdk = true)
            val events = Events()
            NativeNopenRuntime().start(NopenRuntimeBridge.Request("stop", "main.ns", "", bytecode = app), events).use {
                assertEquals("başladı", events.lines.poll(3, TimeUnit.SECONDS)?.text?.trim())
                assertNull(events.done.poll(50, TimeUnit.MILLISECONDS))
                it.close()
            }
            val next = Events()
            NativeNopenRuntime().start(request("2 tut."), next).use {
                assertEquals(Phase.COMPLETED, next.done.poll(1, TimeUnit.SECONDS))
            }
        }
    }

    @Test fun cancelReleasesGlobalRuntimeWorkerWhileInfiniteProgramIsRunning() {
        assertTrue(NativeCalls.available)
        val endless = Events()
        NativeNopenRuntime().start(request("tekrarla."), endless).use {
            assertEquals(Phase.RUNNING, endless.running.poll(3, TimeUnit.SECONDS))
            // Confirm the VM did not finish before the stop action.
            assertNull(endless.done.poll(150, TimeUnit.MILLISECONDS))
            it.close()
        }
        val next = Events()
        NativeNopenRuntime().start(request("2 tut."), next).use {
            assertEquals(Phase.COMPLETED, next.done.poll(2, TimeUnit.SECONDS))
        }
    }

    @Test fun cancelledInputUnblocksRuntimeAndExecutionErrorsCarryLocations() {
        val reading = Events()
        NativeNopenRuntime().start(request("satıroku."), reading).use {
            assertEquals(true, reading.waiting.poll(2, TimeUnit.SECONDS))
            it.close()
        }
        val failure = Events()
        NativeNopenRuntime().start(request("// satır\n1 / 0 tut."), failure).use {
            assertEquals(failure.lines.toString(), Phase.EXECUTION_ERROR, failure.done.poll(2, TimeUnit.SECONDS))
            val diagnostic = failure.lines.single()
            assertEquals(ConsoleLine.Kind.ERROR, diagnostic.kind)
            assertEquals("src/main.ns", diagnostic.sourcePath)
            assertEquals(2, diagnostic.sourceLine)
        }
    }

    @Test fun cancellationAtNativeRunBoundaryReturnsNpStop() {
        assertTrue(NativeCalls.available)
        var error = 0
        val handle = NativeCalls.create(object : NativeCallbacks {
            override fun output(bytes: ByteArray) = Unit
            override fun input(capacity: Int) = ByteArray(0)
            override fun error(status: Int, function: Int, pc: Int, message: ByteArray) { error = status }
        })
        assertNotEquals(0L, handle)
        try {
            assertTrue(NativeCalls.load(handle, request("tekrarla.").bytecode!!, emptyArray()))
            NativeCalls.cancel(handle)
            assertFalse(NativeCalls.execute(handle))
            assertEquals(17, error)
        } finally {
            NativeCalls.destroy(handle)
        }
    }

    @Test fun api35NetworkDefaultDenyAndAllowlistEnforced() {
        val server = LocalTestServer()
            .route("/ping") {
                MockHttpResponse(200, "MERHABA-35".toByteArray(Charsets.UTF_8), mapOf("X-Nopen" to "ok"))
            }
            .start()
        try {
            val port = server.port
            val source = """
                Oturum: Ağ Yetkisi >> Ağ'daki aç.
                İstek: Oturum, "GET", "http://127.0.0.1:$port/ping" >> HTTP'deki istek.
                Yanıt: İstek >> HTTP'deki gönder.
                (Yanıt >> HTTP'deki durum) tut.
                (Yanıt >> HTTP'deki gövde) tut.
                Yanıt >> HTTP'deki kapat.
                İstek >> HTTP'deki kapat.
                Oturum >> Ağ'daki kapat.
            """.trimIndent()
            val (app, _) = compileCanonical(source, "", sdk = true)
            assertTrue(AppPolicyInspector.requestsNetwork(app))

            // 1. Default deny when allowNetwork = false
            val denied = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request("net-deny", "main.ns", "", bytecode = app, allowNetwork = false),
                denied,
            ).use {
                assertEquals(denied.lines.toString(), Phase.EXECUTION_ERROR, denied.done.poll(5, TimeUnit.SECONDS))
                assertTrue(
                    denied.lines.toString(),
                    denied.lines.any { it.text.contains("NPA_DENIED") || it.text.contains("POLICY_REQUEST") },
                )
            }

            // 2. Denied when allowNetwork = true but allowlist points to different port
            val wrongPort = if (port == 65535) 65534 else port + 1
            val wrongAllow = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request(
                    "net-wrong-port", "main.ns", "", bytecode = app,
                    allowNetwork = true, netAllowRules = listOf(NetAllowRule("127.0.0.1", wrongPort)),
                ),
                wrongAllow,
            ).use {
                assertEquals(wrongAllow.lines.toString(), Phase.EXECUTION_ERROR, wrongAllow.done.poll(5, TimeUnit.SECONDS))
            }

            // 3. Explicit --net-allow 127.0.0.1:<port> succeeds
            val allowed = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request(
                    "net-ok", "main.ns", "", bytecode = app,
                    allowNetwork = true, netAllowRules = listOf(NetAllowRule("127.0.0.1", port)),
                ),
                allowed,
            ).use {
                assertEquals(allowed.lines.toString(), Phase.COMPLETED, allowed.done.poll(5, TimeUnit.SECONDS))
                val out = allowed.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.map { it.text.trim() }
                assertEquals(listOf("200", "MERHABA-35"), out)
            }
        } finally {
            server.close()
        }
    }

    @Test fun api35LoopbackWebSocketPass() {
        val serverSocket = ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        val serverThread = Thread {
            try {
                serverSocket.accept().use { client ->
                    val input = client.getInputStream()
                    val output = client.getOutputStream()
                    val reqBuf = StringBuilder()
                    val lineBytes = java.io.ByteArrayOutputStream()
                    while (!reqBuf.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) return@use
                        reqBuf.append(b.toChar())
                    }
                    val key = Regex("(?i)Sec-WebSocket-Key:\\s*([^\\r\\n]+)").find(reqBuf)?.groupValues?.get(1)?.trim()
                        ?: return@use
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
                    )
                    output.write(
                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    output.flush()
                    // Read masked client text frame
                    val b0 = input.read()
                    val b1 = input.read()
                    if (b0 < 0 || b1 < 0) return@use
                    val masked = (b1 and 0x80) != 0
                    val len = b1 and 0x7F
                    val mask = ByteArray(4)
                    if (masked) {
                        for (i in 0 until 4) mask[i] = input.read().toByte()
                    }
                    val payload = ByteArray(len)
                    for (i in 0 until len) {
                        val raw = input.read()
                        payload[i] = if (masked) (raw xor (mask[i % 4].toInt() and 0xFF)).toByte() else raw.toByte()
                    }
                    val echo = ("YANKI:" + payload.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                    // Send unmasked server text frame
                    output.write(0x81)
                    output.write(echo.size)
                    output.write(echo)
                    output.flush()
                    // Send clean close frame (1000) after client reads or closes
                    Thread.sleep(200)
                    output.write(byteArrayOf(0x88.toByte(), 0x02, 0x03, 0xE8.toByte()))
                    output.flush()
                    lineBytes.close()
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        try {
            val source = """
                Oturum: Ağ Yetkisi >> Ağ'daki aç.
                Soket: Oturum, "ws://127.0.0.1:$port/chat", "", 5000 >> WebSocket'teki bağlan.
                Soket, "selam" >> WebSocket'teki gönder.
                Olay: Soket, 5000 >> WebSocket'teki bekle.
                Olay tut.
                Mesaj: Soket, 5000 >> WebSocket'teki al.
                Mesaj tut.
                Soket, 1000, "bitti" >> WebSocket'teki kapat.
                Oturum >> Ağ'daki kapat.
            """.trimIndent()
            val (app, _) = compileCanonical(source, "", sdk = true)
            val events = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request(
                    "ws-ok", "main.ns", "", bytecode = app,
                    allowNetwork = true, netAllowRules = listOf(NetAllowRule("127.0.0.1", port)),
                ),
                events,
            ).use {
                assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(5, TimeUnit.SECONDS))
                val out = events.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.map { it.text.trim() }
                assertEquals(listOf("1", "YANKI:selam"), out)
            }
        } finally {
            serverSocket.close()
            serverThread.join(1000)
        }
    }

    @Test fun api35TlsAndroidJniVerifiesCertRejectsUntrustedAndEnforcesF1AndF2() {
        val work = Files.createTempDirectory("nopen-tls-test-").toFile()
        try {
            val keyFile = File(work, "server.key")
            val certFile = File(work, "server.crt")
            val p12File = File(work, "server.p12")
            val otherCertFile = File(work, "other.crt")
            val otherKeyFile = File(work, "other.key")

            fun exec(vararg cmd: String) {
                val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                assertTrue("Command failed: ${cmd.joinToString(" ")}\n$out", p.waitFor(15, TimeUnit.SECONDS) && p.exitValue() == 0)
            }
            exec(
                "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                "-keyout", keyFile.path, "-out", certFile.path, "-days", "1",
                "-subj", "/CN=localhost",
                "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1",
            )
            exec(
                "openssl", "pkcs12", "-export", "-in", certFile.path, "-inkey", keyFile.path,
                "-out", p12File.path, "-passout", "pass:testpass",
            )
            exec(
                "openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                "-keyout", otherKeyFile.path, "-out", otherCertFile.path, "-days", "1",
                "-subj", "/CN=other.invalid",
            )

            val ks = KeyStore.getInstance("PKCS12").apply {
                p12File.inputStream().use { load(it, "testpass".toCharArray()) }
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(ks, "testpass".toCharArray())
            }
            val sslCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }

            val plainServer = LocalTestServer()
                .route("/downgraded") { MockHttpResponse(200, "PLAIN".toByteArray()) }
                .start()

            val httpsServer = LocalTestServer(sslCtx)
                .route("/secure") { MockHttpResponse(200, "TLS-OK-35".toByteArray(Charsets.UTF_8)) }
                .route("/downgrade") {
                    MockHttpResponse(302, ByteArray(0), mapOf("Location" to "http://127.0.0.1:${plainServer.port}/downgraded"))
                }
                .start()

            // F1: Raw TCP server wrapped in server-mode SSLSocket (autoClose=false) that drops raw TCP FIN
            // WITHOUT calling sslSock.close(), ensuring NO TLS close_notify alert is ever sent!
            val f1Server = ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
            val f1Port = f1Server.localPort
            val f1Thread = Thread {
                try {
                    val raw = f1Server.accept()
                    val sslSock = sslCtx.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, false) as javax.net.ssl.SSLSocket
                    sslSock.useClientMode = false
                    sslSock.startHandshake()
                    val req = ByteArray(1024)
                    sslSock.inputStream.read(req)
                    val resp = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nPARTIAL-TRUNCATED".toByteArray(Charsets.US_ASCII)
                    sslSock.outputStream.write(resp)
                    sslSock.outputStream.flush()
                    // Close raw TCP stream directly without TLS close_notify -> genuine F1 truncation!
                    raw.shutdownOutput()
                    raw.close()
                } catch (_: Exception) {
                }
            }.apply { isDaemon = true; start() }

            try {
                val httpsPort = httpsServer.port
                val caPem = certFile.readBytes()
                val wrongCaPem = otherCertFile.readBytes()

                val okSource = """
                    Oturum: Ağ Yetkisi >> Ağ'daki aç.
                    İstek: Oturum, "GET", "https://127.0.0.1:$httpsPort/secure" >> HTTP'deki istek.
                    Yanıt: İstek >> HTTP'deki gönder.
                    (Yanıt >> HTTP'deki durum) tut.
                    (Yanıt >> HTTP'deki gövde) tut.
                    Yanıt >> HTTP'deki kapat.
                    İstek >> HTTP'deki kapat.
                    Oturum >> Ağ'daki kapat.
                """.trimIndent()
                val (okApp, _) = compileCanonical(okSource, "", sdk = true)

                // 1. Real TLS 1.2/1.3 HTTPS with trusted CA PEM -> PASS
                val okEvents = Events()
                NativeNopenRuntime().start(
                    NopenRuntimeBridge.Request(
                        "tls-ok", "main.ns", "", bytecode = okApp,
                        allowNetwork = true,
                        netAllowRules = listOf(NetAllowRule("127.0.0.1", httpsPort)),
                        netCaPem = caPem,
                    ),
                    okEvents,
                ).use {
                    assertEquals(okEvents.lines.toString(), Phase.COMPLETED, okEvents.done.poll(5, TimeUnit.SECONDS))
                    val out = okEvents.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.map { it.text.trim() }
                    assertEquals(listOf("200", "TLS-OK-35"), out)
                }

                // 2. Untrusted CA PEM -> REJECT
                val badCaEvents = Events()
                NativeNopenRuntime().start(
                    NopenRuntimeBridge.Request(
                        "tls-bad-ca", "main.ns", "", bytecode = okApp,
                        allowNetwork = true,
                        netAllowRules = listOf(NetAllowRule("127.0.0.1", httpsPort)),
                        netCaPem = wrongCaPem,
                    ),
                    badCaEvents,
                ).use {
                    assertEquals(badCaEvents.lines.toString(), Phase.EXECUTION_ERROR, badCaEvents.done.poll(5, TimeUnit.SECONDS))
                }

                // 3. F2: HTTPS -> HTTP redirect downgrade -> REJECT even if both ports are allowlisted
                val f2Source = """
                    Oturum: Ağ Yetkisi >> Ağ'daki aç.
                    İstek: Oturum, "GET", "https://127.0.0.1:$httpsPort/downgrade" >> HTTP'deki istek.
                    Yanıt: İstek >> HTTP'deki gönder.
                    (Yanıt >> HTTP'deki gövde) tut.
                """.trimIndent()
                val (f2App, _) = compileCanonical(f2Source, "", sdk = true)
                val f2Events = Events()
                NativeNopenRuntime().start(
                    NopenRuntimeBridge.Request(
                        "tls-f2", "main.ns", "", bytecode = f2App,
                        allowNetwork = true,
                        netAllowRules = listOf(
                            NetAllowRule("127.0.0.1", httpsPort),
                            NetAllowRule("127.0.0.1", plainServer.port),
                        ),
                        netCaPem = caPem,
                    ),
                    f2Events,
                ).use {
                    assertEquals(f2Events.lines.toString(), Phase.EXECUTION_ERROR, f2Events.done.poll(5, TimeUnit.SECONDS))
                }

                // 4. F1: Unclean TCP EOF without TLS close_notify -> REJECT
                val f1Source = """
                    Oturum: Ağ Yetkisi >> Ağ'daki aç.
                    İstek: Oturum, "GET", "https://127.0.0.1:$f1Port/" >> HTTP'deki istek.
                    Yanıt: İstek >> HTTP'deki gönder.
                    (Yanıt >> HTTP'deki gövde) tut.
                """.trimIndent()
                val (f1App, _) = compileCanonical(f1Source, "", sdk = true)
                val f1Events = Events()
                NativeNopenRuntime().start(
                    NopenRuntimeBridge.Request(
                        "tls-f1", "main.ns", "", bytecode = f1App,
                        allowNetwork = true,
                        netAllowRules = listOf(NetAllowRule("127.0.0.1", f1Port)),
                        netCaPem = caPem,
                    ),
                    f1Events,
                ).use {
                    assertEquals(f1Events.lines.toString(), Phase.EXECUTION_ERROR, f1Events.done.poll(5, TimeUnit.SECONDS))
                }
            } finally {
                httpsServer.close()
                plainServer.close()
                f1Server.close()
                f1Thread.join(1000)
            }
        } finally {
            work.deleteRecursively()
        }
    }

    @Test fun api35CancelFlagInterruptsActiveHttpAndWebSocket() {
        // 1. Hanging HTTP server (accepts socket, stalls forever until closed)
        val stallHttp = ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val httpPort = stallHttp.localPort
        val stallClients = mutableListOf<java.net.Socket>()
        val httpThread = Thread {
            try {
                val s = stallHttp.accept()
                synchronized(stallClients) { stallClients += s }
                Thread.sleep(30_000)
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        // 2. Idle WebSocket server (completes handshake, sends nothing so WebSocket.bekle blocks)
        val idleWs = ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val wsPort = idleWs.localPort
        val wsThread = Thread {
            try {
                idleWs.accept().use { client ->
                    val input = client.getInputStream()
                    val output = client.getOutputStream()
                    val req = StringBuilder()
                    while (!req.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) return@use
                        req.append(b.toChar())
                    }
                    val key = Regex("(?i)Sec-WebSocket-Key:\\s*([^\\r\\n]+)").find(req)?.groupValues?.get(1)?.trim() ?: return@use
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
                    )
                    output.write(
                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    output.flush()
                    Thread.sleep(30_000)
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        try {
            val httpSource = """
                "http-basladi" >> yaz.
                Oturum: Ağ Yetkisi >> Ağ'daki aç.
                İstek: Oturum, "GET", "http://127.0.0.1:$httpPort/stall" >> HTTP'deki istek.
                İstek, 30000 >> HTTP'deki süre.
                Yanıt: İstek >> HTTP'deki gönder.
                9 tut.
            """.trimIndent()
            val (httpApp, _) = compileCanonical(httpSource, "", sdk = true)
            val httpEvents = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request(
                    "cancel-http", "main.ns", "", bytecode = httpApp,
                    allowNetwork = true, netAllowRules = listOf(NetAllowRule("127.0.0.1", httpPort)),
                ),
                httpEvents,
            ).use { session ->
                assertEquals("http-basladi", httpEvents.lines.poll(3, TimeUnit.SECONDS)?.text?.trim())
                Thread.sleep(80)
                session.close()
            }
            // Runtime worker must be immediately free to execute the next program!
            val afterHttp = Events()
            NativeNopenRuntime().start(request("2 tut."), afterHttp).use {
                assertEquals(Phase.COMPLETED, afterHttp.done.poll(2, TimeUnit.SECONDS))
            }

            val wsSource = """
                Oturum: Ağ Yetkisi >> Ağ'daki aç.
                Soket: Oturum, "ws://127.0.0.1:$wsPort/idle", "", 5000 >> WebSocket'teki bağlan.
                "ws-basladi" >> yaz.
                Olay: Soket, 30000 >> WebSocket'teki bekle.
                9 tut.
            """.trimIndent()
            val (wsApp, _) = compileCanonical(wsSource, "", sdk = true)
            val wsEvents = Events()
            NativeNopenRuntime().start(
                NopenRuntimeBridge.Request(
                    "cancel-ws", "main.ns", "", bytecode = wsApp,
                    allowNetwork = true, netAllowRules = listOf(NetAllowRule("127.0.0.1", wsPort)),
                ),
                wsEvents,
            ).use { session ->
                assertEquals("ws-basladi", wsEvents.lines.poll(3, TimeUnit.SECONDS)?.text?.trim())
                Thread.sleep(80)
                session.close()
            }
            val afterWs = Events()
            NativeNopenRuntime().start(request("3 tut."), afterWs).use {
                assertEquals(Phase.COMPLETED, afterWs.done.poll(2, TimeUnit.SECONDS))
            }
        } finally {
            synchronized(stallClients) { stallClients.forEach { runCatching { it.close() } } }
            stallHttp.close()
            idleWs.close()
            httpThread.interrupt()
            wsThread.interrupt()
        }
    }

    @Test fun installsAndMigratesTopluyoDependenciesThenStrictlyBuildsAndRunsInC11() {
        val bytes = File(checkNotNull(System.getProperty("nopen.host.topluyo"))).readBytes()
        val sha = RuntimeLink.digest(bytes)
        val source = """
            kat "topluyo".
            İlk: >> Topluyo'daki token adı.
            İkinci: >> token adı.
            İlk tut.
            İkinci tut.
        """.trimIndent()
        withProject(source, "", sdk = true) { folder ->
            val workspace = Workspace("local:topluyo", DraftStore(File(folder, "drafts")), "Topluyo")
                .apply { availableRoot = LocalNode(folder) }
            val manager = PackageManager(File(folder, "catalog-cache"), allowInsecureHttpForTest = true)
            val projectFile = File(folder, ProjectManifest.FILE_NAME)
            LocalTestServer().route("/topluyo-bot.nbl") { MockHttpResponse(body = bytes) }.start().use { server ->
                val pkg = CatalogPackage("topluyo-bot", "Topluyo", "2.0.0", "3.5", listOf("os:ag"),
                    "https://github.com/nopenstudio/topluyo-ns",
                    "http://127.0.0.1:${server.port}/topluyo-bot.nbl", sha, null, "", null)
                manager.install(workspace, pkg)
                val installed = JSONObject(projectFile.readText())
                assertEquals("libs/topluyo-bot.nbl", installed.getJSONArray("dependencies").getString(0))
                val info = installed.getJSONObject("packageMetadata").getJSONObject("topluyo-bot")
                assertEquals(pkg.url, info.getString("url"))
                assertEquals(sha, info.getString("sha256"))

                val compiler = CanonicalCompiler(folder, { name ->
                    val file = if (name == "std_native.npm2") File(folder, "Runtime/fixtures/$name") else File(folder, name)
                    file.inputStream()
                }, { File(folder, "nopen-sdk").list().orEmpty().toList() })
                fun buildAndRun() {
                    val input = buildInputs(workspace)
                    assertTrue(input.manifest.strict)
                    val artifact = buildProject(input, compiler::compile)
                    val events = Events()
                    NativeNopenRuntime().start(
                        NopenRuntimeBridge.Request("topluyo-kat-v2", "main.ns", "", bytecode = artifact.bytes,
                            libraries = artifact.libraries, allowNetwork = true,
                            netAllowRules = listOf(NetAllowRule("topluyo.com", 443))),
                        events,
                    ).use {
                        assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(5, TimeUnit.SECONDS))
                        val out = events.lines.filter { it.kind == ConsoleLine.Kind.OUTPUT }.map { it.text.trim() }
                        assertEquals(listOf("TOPLUYO_BOT_TOKEN", "TOPLUYO_BOT_TOKEN"), out)
                    }
                }

                buildAndRun()
                val legacy = JSONObject(installed.toString()).apply {
                    remove("packageMetadata")
                    put("dependencies", JSONObject().put("topluyo-bot", info.put("not", "Korunacak kayıt")))
                }
                projectFile.writeText(legacy.toString())
                // Builds launched before the project is reopened also normalize their input.
                assertEquals("libs/topluyo-bot.nbl",
                    JSONObject(buildInputs(workspace).manifestText).getJSONArray("dependencies").getString(0))
                buildAndRun()
                workspace.migratePackageManifest()
                val migrated = JSONObject(projectFile.readText())
                assertEquals("libs/topluyo-bot.nbl", migrated.getJSONArray("dependencies").getString(0))
                assertEquals("Korunacak kayıt", migrated.getJSONObject("packageMetadata")
                    .getJSONObject("topluyo-bot").getString("not"))
                assertEquals(sha, manager.installedDependencies(workspace).getValue("topluyo-bot").sha256)
                buildAndRun()

                val template = api35Examples.single { it.name == "Topluyo Bot" }.source
                assertTrue(template.lineSequence().elementAt(12).contains("Olay: adım."))
                assertTrue(template.lineSequence().elementAt(12).contains("(aktif mi) = 1"))
                File(folder, "main.ns").writeText(template)
                val templateInput = buildInputs(workspace)
                assertTrue(templateInput.manifest.strict)
                buildProject(templateInput, compiler::compile)

                // A blank credential exercises adım and aktif mi without contacting Topluyo.
                File(folder, "main.ns").writeText(template.replace("TOPLUYO BOT ANAHTARI", ""))
                val offline = buildProject(buildInputs(workspace), compiler::compile)
                val events = Events()
                NativeNopenRuntime().start(
                    NopenRuntimeBridge.Request("topluyo-bare-template", "main.ns", "", bytecode = offline.bytes,
                        libraries = offline.libraries, allowNetwork = true,
                        netAllowRules = listOf(NetAllowRule("127.0.0.1", server.port))),
                    events,
                ).use {
                    assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(5, TimeUnit.SECONDS))
                }

                manager.uninstall(workspace, "topluyo-bot")
                assertEquals(0, JSONObject(projectFile.readText()).getJSONArray("dependencies").length())
            }
        }
    }

    @Test fun builtInLowercaseBasPrintsImmediatelyWithoutAutoNewline() {
        val source = """
            "Merhaba " >> bas.
            "Dünya" >> bas.
            "!" >> yaz.
            "İkinci satır" >> bas.
        """.trimIndent()
        val (app, _) = compileCanonical(source, "", sdk = false)
        val events = Events()
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("bas-inline", "main.ns", "", bytecode = app), events).use {
            assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(5, TimeUnit.SECONDS))
            val emitted = events.lines.toList()
            val buffer = ConsoleBuffer()
            emitted.forEach(buffer::append)
            val rendered = buffer.snapshot().map { it.text }
            assertEquals(listOf("Merhaba Dünya!", "İkinci satır"), rendered)
            assertTrue(emitted[0].inline)
            assertTrue(emitted[1].inline)
            assertFalse(emitted[2].inline)
            assertTrue(emitted[3].inline)
        }
    }

    private fun request(source: String) = NopenRuntimeBridge.Request("test", "src/main.ns", source,
        bytecode = MobileCompiler.compile("src/main.ns", source))

    private class Events : NopenRuntimeBridge.Listener {
        val waiting = LinkedBlockingQueue<Boolean>()
        val running = LinkedBlockingQueue<Phase>()
        val done = LinkedBlockingQueue<Phase>()
        val lines = LinkedBlockingQueue<ConsoleLine>()
        override fun onOutput(line: ConsoleLine) { lines.add(line) }
        override fun onInputRequested(waiting: Boolean) { this.waiting.add(waiting) }
        override fun onPhase(phase: Phase) {
            if (phase == Phase.RUNNING) running.add(phase)
            if (phase in setOf(Phase.COMPLETED, Phase.VALIDATION_ERROR, Phase.EXECUTION_ERROR, Phase.CANCELLED)) done.add(phase)
        }
    }
}
