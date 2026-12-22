package studio.nopen.editor

import org.junit.Assert.*
import org.junit.Test
import studio.nopen.editor.compiler.CanonicalCompilerCalls
import studio.nopen.editor.compiler.MobileCompiler
import studio.nopen.editor.compiler.lessons
import java.io.File
import java.nio.file.Files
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
            oluştur |Hedef|.
            oluştur |Kutu|: {
                oluştur |Değer|: 3.
                fiil oluştur |Oku|: () { bu'daki Değer'in değeri tut. }
                fiil oluştur |Aktar|: Hedef { 21 tut. }
            }
            oluştur |Kare|: Tam Sayı n { (n * n) tut. }
            Sonuc: Kare(4).
            Konsol'a Sonuc sayıyazdır.
            Kutu'dan Oku() tut.
            Kutu'dan Aktar(Hedef'e) tut.
            yazdır(yazıyaçevir(17)).
            [[10, 20], [30, 40]]_2,1_ tut.
            Kutu'daki Değer'in değeri tut.
            yazdır("İstanbul").
            satıroku() tut.
            0 ise tekrarla.
        """.trimIndent()
        NativeNopenRuntime().start(request(source), events).use { session ->
            val waiting = events.waiting.poll(3, TimeUnit.SECONDS)
            assertTrue(events.lines.toString(), waiting == true)
            session.submitInput("Çığ")
            val phase = events.done.poll(3, TimeUnit.SECONDS)
            assertEquals(events.lines.toString(), Phase.COMPLETED, phase)
            val lines = events.lines.map { it.text }
            assertTrue(lines.toString(), lines.any { it.contains("16") })
            assertTrue(lines.toString(), lines.any { it.contains("İstanbul") })
            assertTrue(lines.toString(), lines.any { it.contains("21") })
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
                assertTrue("${lesson.title}: ${events.lines}", events.lines.any {
                    it.text.trim() == lesson.expected && it.kind == ConsoleLine.Kind.OUTPUT
                })
            }
        }
        val (app, libraries) = compileCanonical("İki Kat(4) tut.", "",
            "oluştur |İki Kat|: Tam Sayı n { (n * 2) tut. }")
        assertEquals(1, libraries.size)
        val events = Events()
        NativeNopenRuntime().start(NopenRuntimeBridge.Request("library", "main.ns", "",
            bytecode = app, libraries = libraries), events).use {
            assertEquals(events.lines.toString(), Phase.COMPLETED, events.done.poll(3, TimeUnit.SECONDS))
            assertTrue(events.lines.any { line -> line.text.trim() == "8" })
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
        allowConsole: Boolean = false): Pair<ByteArray, List<ByteArray>> {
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
            val status = CanonicalCompilerCalls.compile(folder.path.toByteArray(Charsets.UTF_8))
            check(status == 0) { File(folder, "diagnostics.txt").takeIf { it.isFile }?.readText() ?: "Compiler status $status" }
            val output = File(folder, "build").listFiles().orEmpty()
            return output.single { it.extension == "app" }.readBytes() to
                output.filter { it.extension == "nbl" }.map(File::readBytes)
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
