package studio.nopen.editor.packages

import org.json.JSONArray
import org.json.JSONObject
import studio.nopen.editor.editor.CompletionItem
import studio.nopen.editor.editor.SdkCatalog
import studio.nopen.editor.project.ProjectDependency
import studio.nopen.editor.project.ProjectManifest
import studio.nopen.editor.project.Workspace
import studio.nopen.editor.project.WorkspaceNode
import studio.nopen.editor.project.readBinary
import studio.nopen.editor.runtime.RuntimeLink
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal data class CatalogFetchResult(
    val index: PackageCatalogIndex,
    val fromCache: Boolean,
    val warning: String? = null,
)

internal data class InstalledPackageResult(
    val id: String,
    val version: String,
    val sha256: String,
    val libRelativePath: String,
    val exportsCount: Int,
    val templatesCount: Int = 0,
)

internal class PackageManager(
    private val cacheDir: File,
    private val currentOsApi: String = SdkCatalog.CURRENT_OS_API,
    private val allowInsecureHttpForTest: Boolean = false,
) {
    private val indexCacheFile get() = File(cacheDir, "catalog-index.json")
    private val manifestsDir get() = File(cacheDir, "manifests")

    fun fetchCatalog(catalogUrl: String = DEFAULT_CATALOG_URL): CatalogFetchResult {
        val uri = PackageValidation.requireSafeUrl(catalogUrl, allowInsecureHttpForTest)
        return try {
            val bytes = downloadBounded(uri, MAX_JSON_BYTES)
            val text = bytes.toString(Charsets.UTF_8)
            val parsed = PackageValidation.parseCatalog(text)
            cacheDir.mkdirs()
            indexCacheFile.writeText(text, Charsets.UTF_8)
            CatalogFetchResult(parsed, fromCache = false)
        } catch (networkError: Exception) {
            if (networkError is PackageSecurityException) throw networkError
            if (indexCacheFile.isFile) {
                val cached = PackageValidation.parseCatalog(indexCacheFile.readText(Charsets.UTF_8))
                CatalogFetchResult(
                    index = cached,
                    fromCache = true,
                    warning = "Çevrimdışı önbellek kullanılıyor (${networkError.localizedMessage ?: "ağ erişilemedi"}).",
                )
            } else {
                throw networkError
            }
        }
    }

    fun readCachedCatalog(): PackageCatalogIndex? = runCatching {
        if (!indexCacheFile.isFile) return null
        PackageValidation.parseCatalog(indexCacheFile.readText(Charsets.UTF_8))
    }.getOrNull()

    fun checkCompatibility(pkg: CatalogPackage): String? {
        return if (OsApiVersion.isCompatible(pkg.minOsApi, currentOsApi)) {
            null
        } else {
            "Uyumsuz API sürümü: bu paket en az NopenOS API ${pkg.minOsApi} gerektirir (cihazdaki sürüm: $currentOsApi)."
        }
    }

    fun install(
        workspace: Workspace,
        pkg: CatalogPackage,
        catalogUrl: String = DEFAULT_CATALOG_URL,
    ): InstalledPackageResult {
        val id = PackageValidation.requireValidPackageId(pkg.id)
        val expectedSha = PackageValidation.requireValidSha256(pkg.sha256)
        checkCompatibility(pkg)?.let { throw PackageSecurityException(it) }
        val artifactUri = PackageValidation.requireSafeUrl(pkg.url, allowInsecureHttpForTest)

        // Download into memory and verify SHA-256 BEFORE touching disk.
        val nblBytes = downloadBounded(artifactUri, RuntimeLink.MAX_PACKAGE_BYTES)
        val actualSha = RuntimeLink.digest(nblBytes)
        if (actualSha != expectedSha) {
            throw PackageSecurityException(
                "SHA-256 özeti uyuşmadı ($id): beklenen $expectedSha, indirilen $actualSha. Dosya diske yazılmadı."
            )
        }

        // Fetch and cache manifest exports (if manifestPath is provided).
        val manifest = pkg.manifestPath?.let { relPath ->
            val safeRel = PackageValidation.requireSafeManifestPath(relPath)
            val catalogUri = PackageValidation.requireSafeUrl(catalogUrl, allowInsecureHttpForTest)
            val manifestUri = catalogUri.resolve(safeRel)
            PackageValidation.requireSafeUrl(manifestUri.toString(), allowInsecureHttpForTest)
            val rawManifest = downloadBounded(manifestUri, MAX_JSON_BYTES).toString(Charsets.UTF_8)
            val parsed = PackageValidation.parsePackageManifest(rawManifest)
            if (parsed.id != id || parsed.version != pkg.version || parsed.sha256 != expectedSha) {
                throw PackageSecurityException("Paket manifesti ($id) katalog kimliği, sürümü veya SHA-256 özetiyle uyuşmuyor.")
            }
            cacheManifest(id, pkg.version, rawManifest)
            parsed
        }

        // Write verified .nbl safely into <libsDir>/<id>.nbl (single validated segment, no traversal).
        val projectManifestNode = workspace.root.child(ProjectManifest.FILE_NAME)
            ?: throw IOException("${ProjectManifest.FILE_NAME} bulunamadı.")
        val rawProjectManifest = projectManifestNode.readText()
        val projectManifest = ProjectManifest.parse(rawProjectManifest)
        val libsDirNode = ensureSubdirectory(workspace.root, projectManifest.libsDir)
        val fileName = "$id.nbl"
        val existing = libsDirNode.child(fileName)
        if (existing != null && existing.isDirectory) {
            throw PackageSecurityException("Hedef kütüphane yolu bir klasör olamaz: $fileName")
        }
        val target = existing ?: libsDirNode.createFile(fileName)
        val baseline = existing?.readBinary() ?: ByteArray(0)
        target.writeBinary(nblBytes, baseline)

        // Update nopen.project.json dependencies + required policies.
        val combinedPolicies = (pkg.policies + manifest?.policies.orEmpty()).distinct()
        updateProjectManifest(
            manifestNode = projectManifestNode,
            previousRaw = rawProjectManifest,
            mutate = { json ->
                val path = ProjectManifest.dependencyPath(projectManifest.libsDir, id)
                val paths = json.optJSONArray("dependencies") ?: JSONArray()
                if ((0 until paths.length()).none { paths.getString(it) == path }) paths.put(path)
                json.put("dependencies", paths)
                val deps = json.optJSONObject(ProjectManifest.PACKAGE_METADATA)
                    ?: JSONObject().also { json.put(ProjectManifest.PACKAGE_METADATA, it) }
                deps.put(
                    id,
                    JSONObject()
                        .put("version", pkg.version)
                        .put("sha256", expectedSha)
                        .put("url", pkg.url)
                        .put("policies", JSONArray(combinedPolicies)),
                )
                val existingPolicies = mutableListOf<String>()
                json.optJSONArray("policies")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val p = arr.optString(i).trim()
                        if (p.isNotEmpty()) existingPolicies += p
                    }
                }
                val mergedPolicies = (existingPolicies + combinedPolicies).distinct()
                if (mergedPolicies.isNotEmpty()) {
                    json.put("policies", JSONArray(mergedPolicies))
                }
            },
        )
        if (ProjectManifest.FILE_NAME in workspace.tabPaths) {
            runCatching { workspace.open(ProjectManifest.FILE_NAME, refreshClean = true) }
        }
        workspace.markEdited()

        val relLibPath = if (projectManifest.libsDir == ".") fileName else "${projectManifest.libsDir}/$fileName"
        return InstalledPackageResult(
            id = id,
            version = pkg.version,
            sha256 = expectedSha,
            libRelativePath = relLibPath,
            exportsCount = manifest?.exports?.size ?: 0,
            templatesCount = manifest?.templates?.size ?: 0,
        )
    }

    fun uninstall(workspace: Workspace, packageId: String) {
        val id = PackageValidation.requireValidPackageId(packageId)
        val manifestNode = workspace.root.child(ProjectManifest.FILE_NAME)
            ?: throw IOException("${ProjectManifest.FILE_NAME} bulunamadı.")
        val raw = manifestNode.readText()
        val parsed = ProjectManifest.parse(raw)
        val removedDep = parsed.dependencies[id]

        val libsDirNode = findSubdirectory(workspace.root, parsed.libsDir)
        libsDirNode?.child("$id.nbl")?.takeUnless { it.isDirectory }?.delete()

        val remainingDepPolicies = parsed.dependencies
            .filterKeys { it != id }
            .values
            .flatMap { it.policies }
            .toSet()
        val policiesToDrop = removedDep?.policies.orEmpty().filter { it !in remainingDepPolicies }.toSet()

        updateProjectManifest(
            manifestNode = manifestNode,
            previousRaw = raw,
            mutate = { json ->
                val path = ProjectManifest.dependencyPath(parsed.libsDir, id)
                json.put("dependencies", JSONArray(parsed.dependencyPaths.filterNot { it == path }))
                json.optJSONObject(ProjectManifest.PACKAGE_METADATA)?.remove(id)
                if (policiesToDrop.isNotEmpty()) {
                    json.optJSONArray("policies")?.let { arr ->
                        val kept = mutableListOf<String>()
                        for (i in 0 until arr.length()) {
                            val p = arr.optString(i).trim()
                            if (p.isNotEmpty() && p !in policiesToDrop) kept += p
                        }
                        if (kept.isEmpty()) json.remove("policies") else json.put("policies", JSONArray(kept))
                    }
                }
            },
        )
        if (ProjectManifest.FILE_NAME in workspace.tabPaths) {
            runCatching { workspace.open(ProjectManifest.FILE_NAME, refreshClean = true) }
        }
        workspace.markEdited()
    }

    fun installedDependencies(workspace: Workspace): Map<String, ProjectDependency> =
        runCatching { workspace.manifest()?.dependencies.orEmpty() }.getOrDefault(emptyMap())

    fun cachedManifest(packageId: String, version: String): PackageManifest? = runCatching {
        val safeId = PackageValidation.requireValidPackageId(packageId)
        val file = manifestCacheFile(safeId, version)
        if (!file.isFile) return null
        PackageValidation.parsePackageManifest(file.readText(Charsets.UTF_8))
    }.getOrNull()

    fun cachedCompletionItems(workspace: Workspace): List<CompletionItem> =
        cachedCompletionItems(installedDependencies(workspace))

    fun cachedCompletionItems(deps: Map<String, studio.nopen.editor.project.ProjectDependency>): List<CompletionItem> =
        buildList {
            for ((id, dep) in deps) {
                val manifest = cachedManifest(id, dep.version) ?: continue
                val moduleName = manifest.module.ifBlank { id }
                val ns = manifest.namespace.ifBlank { moduleName }
                if (moduleName.isNotBlank()) {
                    val directive = SdkCatalog.toTurkishKat(moduleName)
                    add(
                        CompletionItem(
                            label = "$ns (kat)",
                            insertText = directive,
                            detail = "$moduleName kütüphanesini kapsam içine katar",
                            source = id,
                        )
                    )
                }
                manifest.templates.forEach { tpl ->
                    addAll(tpl.toCompletionItems(id))
                }
                manifest.exports.forEach { export ->
                    addAll(export.toCompletionItems(id, ns))
                }
            }
        }

    fun cachedExportNames(workspace: Workspace): Set<String> {
        val deps = installedDependencies(workspace)
        return buildSet {
            for ((id, dep) in deps) {
                val manifest = cachedManifest(id, dep.version) ?: continue
                if (manifest.namespace.isNotBlank()) add(manifest.namespace)
                if (manifest.module.isNotBlank()) add(manifest.module)
                manifest.templates.forEach { tpl ->
                    add(tpl.name)
                    tpl.verbs.forEach { add(it.name) }
                    tpl.hooks.forEach { add(it) }
                }
                manifest.exports.forEach { add(it.name) }
            }
        }
    }

    private fun cacheManifest(id: String, version: String, rawJson: String) {
        manifestsDir.mkdirs()
        manifestCacheFile(id, version).writeText(rawJson, Charsets.UTF_8)
    }

    private fun manifestCacheFile(id: String, version: String): File {
        val safeVersion = version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(manifestsDir, "$id-$safeVersion.json")
    }

    private fun updateProjectManifest(
        manifestNode: WorkspaceNode,
        previousRaw: String,
        mutate: (JSONObject) -> Unit,
    ) {
        val json = JSONObject(previousRaw)
        ProjectManifest.migrateDependencies(json)
        mutate(json)
        manifestNode.writeText(json.toString(2) + "\n", previousRaw)
    }

    private fun ensureSubdirectory(root: WorkspaceNode, path: String): WorkspaceNode =
        path.split('/').filter { it.isNotEmpty() && it != "." }.fold(root) { node, segment ->
            (node.child(segment) ?: node.createDirectory(segment)).also {
                if (!it.isDirectory) throw IOException("$segment bir klasör olmalı.")
            }
        }

    private fun findSubdirectory(root: WorkspaceNode, path: String): WorkspaceNode? =
        path.split('/').filter { it.isNotEmpty() && it != "." }.fold(root as WorkspaceNode?) { node, segment ->
            node?.child(segment)?.takeIf { it.isDirectory }
        }

    private fun downloadBounded(startUri: URI, maxBytes: Int): ByteArray {
        var current = startUri
        repeat(MAX_REDIRECTS + 1) { hop ->
            PackageValidation.requireSafeUrl(current.toString(), allowInsecureHttpForTest)
            val connection = (current.toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NopenEditor/0.5.0-alpha (NopenOS API 4.0)")
            }
            try {
                val code = connection.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    if (hop >= MAX_REDIRECTS) throw IOException("Çok fazla yönlendirme.")
                    val location = connection.getHeaderField("Location")
                        ?: throw IOException("Yönlendirme hedefi eksik.")
                    val next = current.resolve(location)
                    // F2: Never allow HTTPS -> HTTP downgrade on redirects.
                    if (current.scheme.equals("https", ignoreCase = true) &&
                        !next.scheme.equals("https", ignoreCase = true)
                    ) {
                        throw PackageSecurityException("HTTPS -> HTTP güvenlik düşürme yönlendirmesi reddedildi.")
                    }
                    PackageValidation.requireSafeUrl(next.toString(), allowInsecureHttpForTest)
                    current = next
                    return@repeat
                }
                if (code !in 200..299) {
                    throw IOException("Sunucu HTTP $code döndürdü: $current")
                }
                connection.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) return out.toByteArray()
                        if (read > maxBytes - out.size()) {
                            throw IOException("İndirilen dosya boyut sınırını aşıyor ($maxBytes bayt).")
                        }
                        out.write(buf, 0, read)
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("İndirme tamamlanamadı.")
    }

    companion object {
        const val DEFAULT_CATALOG_URL = "https://raw.githubusercontent.com/nopenstudio/ns-packages/main/index-v2.json"
        private const val MAX_JSON_BYTES = 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private const val TIMEOUT_MS = 15_000
    }
}
