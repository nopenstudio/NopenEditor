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
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class PackageManagerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun parsesCatalogAndChecksMinOsApiCompatibility() {
        assertEquals("4.0", SdkCatalog.CURRENT_OS_API)
        assertTrue(OsApiVersion.isCompatible("3.5", "4.0"))
        assertTrue(OsApiVersion.isCompatible("4.0", "4.0"))
        assertTrue(OsApiVersion.isCompatible("2.0", "4.0"))
        assertFalse(OsApiVersion.isCompatible("5.0", "4.0"))
        assertFalse(OsApiVersion.isCompatible("4.1", "4.0"))

        val fakeNbl = "NAPP-FAKE".toByteArray()
        val sha = RuntimeLink.digest(fakeNbl)
        val raw = JSONObject()
            .put("schema", 1)
            .put("updatedAt", "2026-12-30T06:10:00Z")
            .put(
                "packages",
                JSONArray().put(
                    JSONObject()
                        .put("id", "future-kit")
                        .put("name", "Future Kit")
                        .put("version", "1.0.0")
                        .put("minOsApi", "5.0")
                        .put("policies", JSONArray().put("os:ag"))
                        .put("url", "https://example.com/future-kit.nbl")
                        .put("sha256", sha)
                        .put("summary", "Requires API 5.0"),
                ),
            )
            .toString()

        val index = PackageValidation.parseCatalog(raw)
        assertEquals(1, index.packages.size)
        val pkg = index.packages.single()
        assertEquals("future-kit", pkg.id)
        assertEquals("5.0", pkg.minOsApi)

        val cacheDir = Files.createTempDirectory("nopen-pkg-cache-").toFile()
        try {
            val manager = PackageManager(cacheDir, currentOsApi = "4.0", allowInsecureHttpForTest = true)
            val reason = manager.checkCompatibility(pkg)
            assertNotNull(reason)
            assertTrue(reason!!, reason.contains("5.0") && reason.contains("4.0"))

            val workspace = WorkspaceStore(context).createProject("CompatTest")
            val err = assertThrows(PackageSecurityException::class.java) {
                manager.install(workspace, pkg)
            }
            assertTrue(err.message.orEmpty(), err.message.orEmpty().contains("5.0"))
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
            "https://raw.githubusercontent.com/nopenstudio/ns-packages/main/index-v2.json",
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
            val manager = PackageManager(cacheDir, currentOsApi = "4.0", allowInsecureHttpForTest = true)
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

    @Test fun installsUpdatesUninstallsAndCachesRealNsPackagesTopluyoBotV2EndToEnd() {
        val nsPackagesRoot = listOf(File("../ns-packages"), File("../../ns-packages"))
            .firstOrNull { File(it, "index.json").isFile } ?: File("../ns-packages")
        val topluyoNblFile = listOf(
            File("../topluyo-ns/build/topluyo-bot.nbl"),
            File("../../topluyo-ns/build/topluyo-bot.nbl"),
        ).firstOrNull { it.isFile } ?: File("../topluyo-ns/build/topluyo-bot.nbl")
        val realIndexFile = File(nsPackagesRoot, "index.json")
        val realManifestFile = File(nsPackagesRoot, "packages/topluyo-bot/2.0.0/manifest.json")

        val useRealRepos = realIndexFile.isFile && realManifestFile.isFile && topluyoNblFile.isFile
        val nblBytes = if (useRealRepos) topluyoNblFile.readBytes() else "MOCK-TOPLUYO-V2-NBL".toByteArray()
        val expectedSha = RuntimeLink.digest(nblBytes)
        val manifestRaw = if (useRealRepos) {
            realManifestFile.readText(Charsets.UTF_8)
        } else {
            JSONObject()
                .put("schema", 1)
                .put("id", "topluyo-bot")
                .put("name", "Topluyo Bot SDK")
                .put("version", "2.0.0")
                .put("minOsApi", "3.5")
                .put("module", "topluyo")
                .put("namespace", "Topluyo")
                .put("sha256", expectedSha)
                .put("policies", JSONArray().put("os:ag"))
                .put("summary", "Mock Topluyo Bot v2")
                .put(
                    "templates",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("name", "Bot")
                                .put("kind", "şablon")
                                .put("summary", "Deklaratif Topluyo bot kökü")
                                .put("hooks", JSONArray().put("hazır").put("kopma"))
                                .put(
                                    "verbs",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("name", "anahtar")
                                            .put("params", JSONArray().put(JSONObject().put("name", "Girdi Anahtar").put("type", "Yazı")))
                                            .put("returns", "-")
                                            .put("summary", "Bot anahtarını ayarlar."),
                                    ),
                                ),
                        )
                        .put(
                            JSONObject()
                                .put("name", "Komut")
                                .put("kind", "şablon")
                                .put("summary", "Komut şablonu")
                                .put("hooks", JSONArray().put("çalış"))
                                .put("verbs", JSONArray()),
                        )
                        .put(
                            JSONObject()
                                .put("name", "Zamanlayıcı")
                                .put("kind", "şablon")
                                .put("summary", "Periyodik zamanlayıcı")
                                .put("hooks", JSONArray().put("tetikle"))
                                .put("verbs", JSONArray()),
                        )
                        .put(
                            JSONObject()
                                .put("name", "Duyuru")
                                .put("kind", "şablon")
                                .put("summary", "Biçimli duyuru şablonu")
                                .put("hooks", JSONArray())
                                .put("verbs", JSONArray()),
                        ),
                )
                .put(
                    "exports",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("name", "token adı")
                                .put("symbol", "token adı")
                                .put("kind", "fiil")
                                .put("params", JSONArray())
                                .put("returns", "Yazı")
                                .put("summary", "Bot anahtar ortam değişkeni adını döndürür."),
                        )
                        .put(
                            JSONObject()
                                .put("name", "oturum")
                                .put("symbol", "oturum")
                                .put("kind", "fiil")
                                .put("params", JSONArray().put(JSONObject().put("name", "Anahtar").put("type", "Yazı")))
                                .put("returns", "Tam Sayı")
                                .put("summary", "Bot oturumu oluşturur."),
                        ),
                )
                .toString()
        }
        val nblNextBytes = nblBytes + byteArrayOf(0x00)
        val shaNext = RuntimeLink.digest(nblNextBytes)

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
                .put("updatedAt", "2026-12-30T06:00:00Z")
                .put(
                    "packages",
                    JSONArray().put(
                        JSONObject()
                            .put("id", "topluyo-bot")
                            .put("name", "Topluyo Bot SDK")
                            .put("version", "2.0.0")
                            .put("minOsApi", "3.5")
                            .put("policies", JSONArray().put("os:ag"))
                            .put("repo", "https://github.com/nopenstudio/topluyo-ns")
                            .put("url", "http://127.0.0.1:$port/artifacts/topluyo-bot.nbl")
                            .put("sha256", expectedSha)
                            .put("protocolStatus", "LIVE_VERIFIED")
                            .put("summary", "Topluyo Bot SDK v2")
                            .put("manifestPath", "packages/topluyo-bot/2.0.0/manifest.json"),
                    ),
                )
                .toString()
        }

        server
            .route("/index.json") { MockHttpResponse(200, indexJson.toByteArray(Charsets.UTF_8)) }
            .route("/packages/topluyo-bot/2.0.0/manifest.json") { MockHttpResponse(200, manifestRaw.toByteArray(Charsets.UTF_8)) }
            .route("/artifacts/topluyo-bot.nbl") { MockHttpResponse(200, nblBytes) }
            .route("/artifacts/topluyo-bot-2.0.1.nbl") { MockHttpResponse(200, nblNextBytes) }
            .start()

        val cacheDir = Files.createTempDirectory("nopen-pkg-e2e-").toFile()
        try {
            val catalogUrl = "http://127.0.0.1:$port/index.json"
            val workspace = WorkspaceStore(context).createProject("TopluyoBotV2E2E")
            val manager = PackageManager(cacheDir, currentOsApi = "4.0", allowInsecureHttpForTest = true)

            // 1. Fetch catalog & verify real v2.0.0 entry
            val fetched = manager.fetchCatalog(catalogUrl)
            assertFalse(fetched.fromCache)
            val pkg = fetched.index.packages.single { it.id == "topluyo-bot" }
            assertEquals("2.0.0", pkg.version)
            assertEquals("3.5", pkg.minOsApi)
            assertEquals(listOf("os:ag"), pkg.policies)
            assertEquals(expectedSha, pkg.sha256)

            // 2. Install verified package with SHA-256 verification
            val installed = manager.install(workspace, pkg, catalogUrl)
            assertEquals("libs/topluyo-bot.nbl", installed.libRelativePath)
            assertEquals(expectedSha, installed.sha256)
            assertEquals(4, installed.templatesCount)
            if (useRealRepos) assertEquals(31, installed.exportsCount) else assertTrue(installed.exportsCount >= 2)

            val libNode = workspace.resolve("libs/topluyo-bot.nbl")
            assertNotNull(libNode)
            assertArrayEquals(nblBytes, libNode!!.readBinary())

            // 3. Verify nopen.project.json dependencies + os:ag policy + strict flag
            val manifest = ProjectManifest.parse(workspace.sourceSnapshot(ProjectManifest.FILE_NAME))
            assertTrue(manifest.strict)
            val dep = manifest.dependencies["topluyo-bot"]
            assertNotNull(dep)
            assertEquals("2.0.0", dep!!.version)
            assertEquals(expectedSha, dep.sha256)
            assertTrue("os:ag" in dep.policies)
            assertTrue("os:ag" in manifest.policies)

            // 4. Verify dynamic editor completion for v2 kat directive, templates (Bot/Komut/Zamanlayıcı/Duyuru + Pencere/Kart/Düğme), and short v2 verbs
            val exportItems = manager.cachedCompletionItems(workspace)
            val sdkItems = SdkCatalog.toCompletionItems(SdkCatalog.networkVerbs)
            val katSuggestions = CodeCompletion.suggest("Topluyo", 7, sdkItems, exportItems)
            assertTrue(katSuggestions.any { it.insertText == "kat \"topluyo\"." })

            val botTemplates = CodeCompletion.suggest("Bot", 3, sdkItems, exportItems)
            assertTrue(botTemplates.any { it.label == "Bot (Şablon)" && it.insertText == "Bot oluştur " })
            assertTrue(CodeCompletion.suggest("Komut", 5, sdkItems, exportItems).any { it.label == "Komut (Şablon)" })
            assertTrue(CodeCompletion.suggest("Zamanlayıcı", 11, sdkItems, exportItems).any { it.label == "Zamanlayıcı (Şablon)" })
            assertTrue(CodeCompletion.suggest("Duyuru", 6, sdkItems, exportItems).any { it.label == "Duyuru (Şablon)" })

            // Verify arayüz.nbl UI templates (zero "buton")
            assertTrue(CodeCompletion.suggest("Pencere", 7, sdkItems, exportItems).any { it.label == "Pencere (Şablon)" })
            assertTrue(CodeCompletion.suggest("Kart", 4, sdkItems, exportItems).any { it.label == "Kart (Şablon)" })
            assertTrue(CodeCompletion.suggest("Düğme", 5, sdkItems, exportItems).any { it.label == "Düğme (Şablon)" })
            assertFalse(sdkItems.any { it.label.contains("buton", ignoreCase = true) })

            val tokenSuggestions = CodeCompletion.suggest("Topluyo.token", 13, sdkItems, exportItems)
            assertTrue(tokenSuggestions.any { it.label == "Topluyo.token adı" && it.insertText == "Topluyo'daki token adı" })
            val botVerbSuggestions = CodeCompletion.suggest("Bot.anahtar", 11, sdkItems, exportItems)
            assertTrue(botVerbSuggestions.any { it.label == "Bot.anahtar" && it.insertText == "anahtar" })
            val shortSuggestions = CodeCompletion.suggest("oturum", 6, sdkItems, exportItems)
            assertTrue(shortSuggestions.any { it.label == "oturum" && it.insertText == "oturum" })
            val httpSuggestions = CodeCompletion.suggest("HTTP.istek", 10, sdkItems, exportItems)
            assertTrue(httpSuggestions.any { it.label == "HTTP.istek" && it.insertText == "HTTP'deki istek" })
            val wsSuggestions = CodeCompletion.suggest("WebSocket.gönder", 16, sdkItems, exportItems)
            assertTrue(wsSuggestions.any { it.label == "WebSocket.gönder" && it.insertText == "WebSocket'teki gönder" })

            // Verify NopenSyntax highlights kat as KEYWORD and lowercase verbs as CALL_TARGET
            val sample = "kat \"topluyo\". Bot oluştur B: { \"X\" >> anahtar. } HTTP'deki gönder."
            val tokens = NopenSyntax.tokenize(sample, extraSymbols = manager.cachedExportNames(workspace))
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.KEYWORD && sample.substring(it.start, it.end) == "kat" })
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.OBJECT && sample.substring(it.start, it.end) == "Bot" })
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.CALL_TARGET && sample.substring(it.start, it.end) == "anahtar" })
            assertTrue(tokens.any { it.kind == NopenSyntax.Kind.CALL_TARGET && sample.substring(it.start, it.end) == "gönder" })

            // 5. Update package to v2.0.1
            val v2Pkg = pkg.copy(
                version = "2.0.1",
                url = "http://127.0.0.1:$port/artifacts/topluyo-bot-2.0.1.nbl",
                sha256 = shaNext,
                manifestPath = null,
            )
            manager.install(workspace, v2Pkg, catalogUrl)
            assertEquals("2.0.1", workspace.manifest()!!.dependencies["topluyo-bot"]?.version)
            assertEquals(shaNext, workspace.manifest()!!.dependencies["topluyo-bot"]?.sha256)
            assertArrayEquals(nblNextBytes, workspace.resolve("libs/topluyo-bot.nbl")!!.readBinary())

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
