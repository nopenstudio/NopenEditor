package studio.nopen.editor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.nopen.editor.editor.CodeCompletion
import studio.nopen.editor.editor.NopenSyntax
import studio.nopen.editor.editor.SdkCatalog
import studio.nopen.editor.packages.CatalogPackage
import studio.nopen.editor.packages.OsApiVersion
import studio.nopen.editor.packages.PackageManager
import studio.nopen.editor.packages.PackageSecurityException
import studio.nopen.editor.packages.PackageValidation
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.WorkspaceStore
import studio.nopen.editor.project.readBinary
import studio.nopen.editor.runtime.RuntimeLink
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class PackageManagerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun parsesCatalogAndChecksMinOsApiCompatibility() {
        assertTrue(OsApiVersion.isCompatible("3.5", "3.5"))
        assertTrue(OsApiVersion.isCompatible("2.0", "3.5"))
        assertFalse(OsApiVersion.isCompatible("4.0", "3.5"))
        assertFalse(OsApiVersion.isCompatible("3.6", "3.5"))

        val fakeNbl = "NAPP-FAKE".toByteArray()
        val sha = RuntimeLink.digest(fakeNbl)
        val raw = JSONObject()
            .put("schema", 1)
            .put("updatedAt", "2026-12-26T06:10:00Z")
            .put(
                "packages",
                JSONArray().put(
                    JSONObject()
                        .put("id", "future-kit")
                        .put("name", "Future Kit")
                        .put("version", "1.0.0")
                        .put("minOsApi", "4.0")
                        .put("policies", JSONArray().put("os:ag"))
                        .put("url", "https://example.com/future-kit.nbl")
                        .put("sha256", sha)
                        .put("summary", "Requires API 4.0"),
                ),
            )
            .toString()

        val index = PackageValidation.parseCatalog(raw)
        assertEquals(1, index.packages.size)
        val pkg = index.packages.single()
        assertEquals("future-kit", pkg.id)
        assertEquals("4.0", pkg.minOsApi)

        val cacheDir = Files.createTempDirectory("nopen-pkg-cache-").toFile()
        try {
            val manager = PackageManager(cacheDir, currentOsApi = "3.5", allowInsecureHttpForTest = true)
            val reason = manager.checkCompatibility(pkg)
            assertNotNull(reason)
            assertTrue(reason!!, reason.contains("4.0") && reason.contains("3.5"))

            val workspace = WorkspaceStore(context).createProject("CompatTest")
            val err = assertThrows(PackageSecurityException::class.java) {
                manager.install(workspace, pkg)
            }
            assertTrue(err.message.orEmpty(), err.message.orEmpty().contains("4.0"))
            assertNull(workspace.resolve("libs/future-kit.nbl"))
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test fun rejectsInsecureHttpUrlsAndPathTraversalIds() {
        assertThrows(PackageSecurityException::class.java) {
            PackageValidation.requireSafeUrl("http://example.com/index.json", allowInsecureHttpForTest = false)
        }
        assertThrows(PackageSecurityException::class.java) {
            PackageValidation.requireSafeUrl("http://127.0.0.1:8080/index.json", allowInsecureHttpForTest = false)
        }
        assertEquals(
            "https://raw.githubusercontent.com/nopenstudio/ns-packages/main/index.json",
            PackageValidation.requireSafeUrl(PackageManager.DEFAULT_CATALOG_URL).toString(),
        )

        val badIds = listOf("../evil", "..", "a/b", "a\\b", "bad_id", "Upper", "id\u0000x", "")
        for (bad in badIds) {
            assertThrows("Expected path traversal rejection for '$bad'", PackageSecurityException::class.java) {
                PackageValidation.requireValidPackageId(bad)
            }
        }
        val badManifestPaths = listOf("../secret.json", "/etc/passwd", "packages/../evil.json", "a\\b.json")
        for (bad in badManifestPaths) {
            assertThrows("Expected manifest traversal rejection for '$bad'", PackageSecurityException::class.java) {
                PackageValidation.requireSafeManifestPath(bad)
            }
        }
    }

    @Test fun rejectsCorruptSha256WithoutWritingToDisk() {
        val nblBytes = "corrupted-nbl-payload".toByteArray()
        val wrongSha = "0".repeat(64)
        val server = LocalTestServer()
            .route("/pkg.nbl") { MockHttpResponse(200, nblBytes) }
            .start()
        val cacheDir = Files.createTempDirectory("nopen-pkg-corrupt-").toFile()
        try {
            val port = server.port
            val workspace = WorkspaceStore(context).createProject("CorruptShaTest")
            val manager = PackageManager(cacheDir, currentOsApi = "3.5", allowInsecureHttpForTest = true)
            val pkg = CatalogPackage(
                id = "bad-pkg",
                name = "Bad Pkg",
                version = "0.1.0",
                minOsApi = "3.5",
                policies = listOf("os:ag"),
                repo = "https://github.com/nopenstudio/example",
                url = "http://127.0.0.1:$port/pkg.nbl",
                sha256 = wrongSha,
                protocolStatus = null,
                summary = "Corrupt digest test",
                manifestPath = null,
            )
            val err = assertThrows(PackageSecurityException::class.java) {
                manager.install(workspace, pkg, "http://127.0.0.1:$port/index.json")
            }
            assertTrue(err.message.orEmpty(), err.message.orEmpty().contains("SHA-256"))
            assertNull("Corrupt package must never be written to libs/", workspace.resolve("libs/bad-pkg.nbl"))
            assertTrue(workspace.manifest()!!.dependencies.isEmpty())
        } finally {
            server.close()
            cacheDir.deleteRecursively()
        }
    }

    @Test fun installsUpdatesUninstallsAndCachesRealNsPackagesTopluyoBotEndToEnd() {
        val nsPackagesRoot = listOf(File("../ns-packages"), File("../../ns-packages"))
            .firstOrNull { File(it, "index.json").isFile } ?: File("../ns-packages")
        val topluyoNblFile = listOf(
            File("../topluyo-ns/build/topluyo-bot.nbl"),
            File("../../topluyo-ns/build/topluyo-bot.nbl"),
        ).firstOrNull { it.isFile } ?: File("../topluyo-ns/build/topluyo-bot.nbl")
        val realIndexFile = File(nsPackagesRoot, "index.json")
        val realManifestFile = File(nsPackagesRoot, "packages/topluyo-bot/0.3.0/manifest.json")

        val useRealRepos = realIndexFile.isFile && realManifestFile.isFile && topluyoNblFile.isFile
        val nblBytes = if (useRealRepos) topluyoNblFile.readBytes() else "MOCK-TOPLUYO-NBL".toByteArray()
        val expectedSha = RuntimeLink.digest(nblBytes)
        val manifestRaw = if (useRealRepos) {
            realManifestFile.readText(Charsets.UTF_8)
        } else {
            JSONObject()
                .put("schema", 1)
                .put("id", "topluyo-bot")
                .put("name", "Topluyo Bot SDK")
                .put("version", "0.3.0")
                .put("minOsApi", "3.5")
                .put("module", "topluyo")
                .put("namespace", "Topluyo")
                .put("sha256", expectedSha)
                .put("policies", JSONArray().put("os:ag"))
                .put("summary", "Mock Topluyo Bot")
                .put(
                    "exports",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("name", "Token Adı")
                                .put("symbol", "token adı")
                                .put("kind", "fiil")
                                .put("params", JSONArray())
                                .put("returns", "Yazı")
                                .put("summary", "Bot token anahtar adını döndürür."),
                        )
                        .put(
                            JSONObject()
                                .put("name", "Başlat")
                                .put("symbol", "başlat")
                                .put("kind", "fiil")
                                .put("params", JSONArray().put(JSONObject().put("name", "Token").put("type", "Yazı")))
                                .put("returns", "Tam Sayı")
                                .put("summary", "Bot oturumu başlatır."),
                        ),
                )
                .toString()
        }
        val nblV2Bytes = nblBytes + byteArrayOf(0x00)
        val shaV2 = RuntimeLink.digest(nblV2Bytes)

        val server = LocalTestServer()
        val port = server.port
        val indexJson = if (useRealRepos) {
            val root = JSONObject(realIndexFile.readText(Charsets.UTF_8))
            val pkg = root.getJSONArray("packages").getJSONObject(0)
            // Verify real index.json sha256 matches real topluyo-bot.nbl artifact on disk!
            assertEquals("Real index.json SHA-256 must match real topluyo-bot.nbl", pkg.getString("sha256"), expectedSha)
            pkg.put("url", "http://127.0.0.1:$port/artifacts/topluyo-bot.nbl")
            root.toString()
        } else {
            JSONObject()
                .put("schema", 1)
                .put("updatedAt", "2026-12-27T06:05:00Z")
                .put(
                    "packages",
                    JSONArray().put(
                        JSONObject()
                            .put("id", "topluyo-bot")
                            .put("name", "Topluyo Bot SDK")
                            .put("version", "0.3.0")
                            .put("minOsApi", "3.5")
                            .put("policies", JSONArray().put("os:ag"))
                            .put("repo", "https://github.com/nopenstudio/topluyo-ns")
                            .put("url", "http://127.0.0.1:$port/artifacts/topluyo-bot.nbl")
                            .put("sha256", expectedSha)
                            .put("protocolStatus", "LIVE_VERIFIED")
                            .put("summary", "Topluyo Bot SDK")
                            .put("manifestPath", "packages/topluyo-bot/0.3.0/manifest.json"),
                    ),
                )
                .toString()
        }

        server
            .route("/index.json") { MockHttpResponse(200, indexJson.toByteArray(Charsets.UTF_8)) }
            .route("/packages/topluyo-bot/0.3.0/manifest.json") { MockHttpResponse(200, manifestRaw.toByteArray(Charsets.UTF_8)) }
            .route("/artifacts/topluyo-bot.nbl") { MockHttpResponse(200, nblBytes) }
            .route("/artifacts/topluyo-bot-0.3.1.nbl") { MockHttpResponse(200, nblV2Bytes) }
            .start()

        val cacheDir = Files.createTempDirectory("nopen-pkg-e2e-").toFile()
        try {
            val catalogUrl = "http://127.0.0.1:$port/index.json"
            val workspace = WorkspaceStore(context).createProject("TopluyoBotE2E")
            val manager = PackageManager(cacheDir, currentOsApi = "3.5", allowInsecureHttpForTest = true)

            // 1. Fetch catalog & verify real entry
            val fetched = manager.fetchCatalog(catalogUrl)
            assertFalse(fetched.fromCache)
            val pkg = fetched.index.packages.single { it.id == "topluyo-bot" }
            assertEquals("0.3.0", pkg.version)
            assertEquals("3.5", pkg.minOsApi)
            assertEquals(listOf("os:ag"), pkg.policies)
            assertEquals(expectedSha, pkg.sha256)

            // 2. Install verified package
            val installed = manager.install(workspace, pkg, catalogUrl)
            assertEquals("libs/topluyo-bot.nbl", installed.libRelativePath)
            assertEquals(expectedSha, installed.sha256)
            if (useRealRepos) assertEquals(22, installed.exportsCount) else assertTrue(installed.exportsCount >= 2)

            val libNode = workspace.resolve("libs/topluyo-bot.nbl")
            assertNotNull(libNode)
            assertArrayEquals(nblBytes, libNode!!.readBinary())

            // 3. Verify nopen.project.json dependencies + os:ag policy
            val manifest = ProjectManifest.parse(workspace.sourceSnapshot(ProjectManifest.FILE_NAME))
            val dep = manifest.dependencies["topluyo-bot"]
            assertNotNull(dep)
            assertEquals("0.3.0", dep!!.version)
            assertEquals(expectedSha, dep.sha256)
            assertTrue("os:ag" in dep.policies)
            assertTrue("os:ag" in manifest.policies)

            // 4. Verify dynamic editor completion for cached .nbl exports (qualified + short + Temel Al) AND spaced API 3.5 verbs
            val exportItems = manager.cachedCompletionItems(workspace)
            val sdkItems = SdkCatalog.toCompletionItems(SdkCatalog.networkVerbs)
            val temelSuggestions = CodeCompletion.suggest("Topluyo", 7, sdkItems, exportItems)
            assertTrue(temelSuggestions.any { it.insertText == "Topluyo'yu Temel Al." })
            val tokenSuggestions = CodeCompletion.suggest("Topluyo.Token", 13, sdkItems, exportItems)
            assertTrue(tokenSuggestions.any { it.label == "Topluyo.Token Adı" && it.insertText == "Topluyo'daki Token Adı" })
            val shortSuggestions = CodeCompletion.suggest("Başlat", 6, sdkItems, exportItems)
            assertTrue(shortSuggestions.any { it.label == "Başlat" && it.insertText == "Başlat" })
            val httpSuggestions = CodeCompletion.suggest("HTTP.İstek", 10, sdkItems, exportItems)
            assertTrue(httpSuggestions.any { it.label == "HTTP.İstek Oluştur" && it.insertText == "HTTP'deki İstek Oluştur" })
            val wsSuggestions = CodeCompletion.suggest("WebSocket.Metin", 15, sdkItems, exportItems)
            assertTrue(wsSuggestions.any { it.label == "WebSocket.Metin Gönder" && it.insertText == "WebSocket'teki Metin Gönder" })

            // Verify NopenSyntax highlights Temel Al as KEYWORD and call targets as CALL_TARGET
            val sample = "Topluyo'yu Temel Al. Topluyo'daki Token Adı. HTTP'deki Gönder."
            val tokens = NopenSyntax.tokenize(sample, extraSymbols = manager.cachedExportNames(workspace))
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.KEYWORD && sample.substring(it.start, it.end) == "Temel Al" })
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.CALL_TARGET && sample.substring(it.start, it.end) == "Gönder" })

            // 5. Update package to v0.3.1
            val v2Pkg = pkg.copy(
                version = "0.3.1",
                url = "http://127.0.0.1:$port/artifacts/topluyo-bot-0.3.1.nbl",
                sha256 = shaV2,
                manifestPath = null,
            )
            manager.install(workspace, v2Pkg, catalogUrl)
            assertEquals("0.3.1", workspace.manifest()!!.dependencies["topluyo-bot"]?.version)
            assertEquals(shaV2, workspace.manifest()!!.dependencies["topluyo-bot"]?.sha256)
            assertArrayEquals(nblV2Bytes, workspace.resolve("libs/topluyo-bot.nbl")!!.readBinary())

            // 6. Offline cache fallback after stopping server
            server.close()
            val offline = manager.fetchCatalog(catalogUrl)
            assertTrue(offline.fromCache)
            assertEquals(1, offline.index.packages.size)

            // 7. Uninstall removes libs/topluyo-bot.nbl, dependency entry, and package policy
            manager.uninstall(workspace, "topluyo-bot")
            assertNull(workspace.resolve("libs/topluyo-bot.nbl"))
            val afterUninstall = workspace.manifest()!!
            assertFalse("topluyo-bot" in afterUninstall.dependencies)
            assertFalse("os:ag" in afterUninstall.policies)
        } finally {
            runCatching { server.close() }
            cacheDir.deleteRecursively()
        }
    }
}
