package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.compiler.CanonicalCompilerCalls
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.lessons
import java.io.File
import java.nio.file.Files
import studio.nopen.editor.project.nsDemoSource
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

    @Test fun api3WorkerUsesCopiedBytesAndReturnsResultThroughJni() {
        fun api3(source: String): ByteArray = withProject(source, "") { folder ->
            val sdk = File(checkNotNull(System.getProperty("nopen.host.sdk")))
            sdk.copyRecursively(File(folder, "sdk"))
            val manifest = File(folder, "nopen.project.json")
            manifest.writeText(manifest.readText().dropLast(1) + ",\"nativeSdk\":\"sdk\"}")
            val (status, diagnostic) = compileInPlace(folder)
            assertEquals(diagnostic, 0, status)
            File(folder, "build/merhaba.app").readBytes()
        }
        val child = api3("""
            Veri: 0 >> Görev'deki Mesaj Al.
            Veri, 0 >> Görev'deki Mesaj Gönder.
            Veri tut.
        """.trimIndent())
        val app = api3("""
            İşçi: "hesapla.ns" >> Görev'deki İşçi Başlat.
            Veri: "Çığ" >> Bayt'taki Metinden.
            Veri, İşçi >> Görev'deki Mesaj Gönder.
            Mesaj: İşçi >> Görev'deki Mesaj Al.
            Mesaj >> Bayt'taki Metne tut.
            Sonuç: İşçi >> Görev'deki Sonuç Bekle.
            Sonuç >> Bayt'taki Metne tut.
            İşçi >> Görev'deki İşçi Durdur.
            1 >> Döngü'deki Nazik Uyu.
        """.trimIndent())
        val events = Events()
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("api3", "main.ns", "",
            bytecode = app, workers = mapOf("hesapla.app" to child)), events).use {
            assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(5, TimeUnit.SECONDS))
            assertEquals(listOf("Çığ", "Çığ"), events.lines.map { line -> line.text })
        }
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
        allowConsole: Boolean = false): Pair<ByteArray, List<ByteArray>> = withProject(source, table, library, allowConsole) { folder ->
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
        allowConsole: Boolean = false, test: (File) -> T): T {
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
            return test(folder)
        } finally {
            folder.deleteRecursively()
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
