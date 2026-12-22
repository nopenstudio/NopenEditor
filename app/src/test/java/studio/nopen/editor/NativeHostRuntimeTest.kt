package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.compiler.CanonicalCompilerCalls
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.lessons
import java.io.File
import java.nio.file.Files
import studio.nopen.editor.project.nsDemoSource
import studio.nopen.editor.project.bclExamples
import studio.nopen.editor.runtime.ConsoleLine
import studio.nopen.editor.runtime.NativeCalls
import studio.nopen.editor.runtime.NativeCallbacks
import studio.nopen.editor.runtime.NativeNopenRuntime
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
            oluştur |Hedef|: {
                Fiil oluştur |Oku|: { 8 tut. }
            }
            oluştur |Kutu|: {
                oluştur |Değer|: 3.
                Fiil oluştur |Oku|: { bu'daki Değer'in değeri tut. }
                fiil oluştur |Aktar|: Hedef { 21 tut. }
            }
            oluştur |Kare|: Tam Sayı n { (n * n) tut. }
            Sonuc: 4 >> Kare.
            Sonuc >> sayıyazdır.
            >> Kutu'daki Oku tut.
            Hedef >> Kutu'daki Aktar tut.
            >> Hedef'teki Oku tut.
            17 >> yazıyaçevir >> yazdır.
            [[10, 20], [30, 40]]_2,1_ tut.
            Kutu'daki Değer'in değeri tut.
            "İstanbul" >> yazdır.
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
                assertEquals(lesson.title, lesson.expected.lines(), events.lines.filter {
                    it.kind == ConsoleLine.Kind.OUTPUT
                }.map { it.text.trim() })
            }
        }
        val (app, libraries) = compileCanonical("4 >> İki Kat tut.", "",
            "oluştur |İki Kat|: Tam Sayı n { (n * 2) tut. }")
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
        val top = "oluştur |Topla|: Tam Sayı a, Tam Sayı b { (a + b) tut. }\n"
        for (operator in listOf("ile", ">>")) {
            assertOutput(compareWithCli(top + "30, 12 $operator Topla tut.")!!, listOf("42"))
        }
        compareWithCli(top + "Topla(30, 12).", "E_PARSE")
        compareWithCli("oluştur |Ekran|: { Genişlik: 800. }\nEkran.", "E_NOT_CALLABLE")
        val greeting = "Fiil oluştur |Selamla|: { \"Merhaba!\" >> yazdır. }\nSelamla."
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
        val (app, libraries) = compileCanonical("Konsol'a \"İzinli\" yazdır.", "", allowConsole = true)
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
        allowConsole: Boolean = false, sdk: Boolean = false): Pair<ByteArray, List<ByteArray>> =
        withProject(source, table, library, allowConsole, sdk) { folder ->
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
        allowConsole: Boolean = false, sdk: Boolean = false, test: (File) -> T): T {
        val folder = Files.createTempDirectory("nopen-canonical-host-").toFile()
        try {
            val policies = if (allowConsole) """["sys:konsol:7"]""" else "[]"
            File(folder, "nopen.project.json").writeText(
                """{"name":"merhaba","entry":"main.ns","table":"nopen.nst","policies":$policies}""")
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
                kit.listFiles().orEmpty().filter { it.extension == "npm2" || it.name == "api2.editor.json" }
                    .forEach { it.copyTo(File(destination, it.name)) }
            }
            return test(folder)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun bootstrappedSdkCompilesTwoTemplatesAndAll190NativeDescriptors() {
        val kit = File(checkNotNull(System.getProperty("nopen.host.sdk")))
        val providers = org.json.JSONObject(File(kit, "api2.editor.json").readText()).getJSONObject("providers")
        assertEquals(15, providers.length())
        assertEquals(190, providers.keys().asSequence().sumOf { providers.getJSONArray(it).length() })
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
    }

    @Test fun fileAndStoreShareOnlyThisProjectsPrivateSaveRoot() {
        val filesDir = Files.createTempDirectory("nopen-files-dir-").toFile()
        try {
            val runtime = NativeNopenRuntime(filesDir)
            val prefix = "Alan: Kayıt Yetkisi >> Dosya'daki KayıtlarıAç."
            val good = prefix + "\n" + """
                Alan, "örnek.txt", "içerik" >> Dosya'daki Kaydet.
                Depo Alanı: Kayıt Yetkisi, "veri.nkv" >> Depo'daki Aç.
                İçerik: "değer" ile Bayt'taki Metinden.
                Depo Alanı, "anahtar", İçerik >> Depo'daki Koy.
                Depo Alanı >> Depo'daki TopluKaydet.
                Depo Alanı >> Depo'daki Kapat.
                Alan, "örnek.txt" >> Dosya'daki Oku tut.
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
                Varlık: Varlık Yetkisi >> Dosya'daki VarlıklarıAç.
                Varlık, "örnek.txt" >> Dosya'daki VarlıkOku tut.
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
                prefix + "\nAlan, \"../outside\", \"yaz\" >> Dosya'daki Kaydet.",
                prefix + "\nAlan, \"bağ\", \"yaz\" >> Dosya'daki Kaydet.",
                "Kayıt Yetkisi, \"../outside\" >> Depo'daki Aç.",
                "Kayıt Yetkisi, \"bağ\" >> Depo'daki Aç.",
                "Varlık: Varlık Yetkisi >> Dosya'daki VarlıklarıAç.\nVarlık, \"bağ\" >> Dosya'daki VarlıkOku tut.",
                "Varlık: Varlık Yetkisi >> Dosya'daki VarlıklarıAç.\nVarlık, \"örnek.txt\", \"yaz\" >> Dosya'daki Kaydet.",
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
            "120000 >> Zaman'daki Bekle.",
            """
                Parola: "uzun parola" >> Bayt'taki Metinden.
                Tuz: "bir tuz" >> Bayt'taki Metinden.
                Parola, Tuz, 9000000, 32 >> Kripto'daki PBKDF2HMACSHA256.
            """.trimIndent()
        )
        for (call in calls) {
            val (app, _) = compileCanonical("\"başladı\" >> yazdır.\n$call\n9 tut.", "", sdk = true)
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
