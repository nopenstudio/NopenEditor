package studio.nopen.editor.packages

import org.json.JSONObject
import studio.nopen.editor.editor.CompletionItem
import java.io.IOException
import java.net.URI

internal class PackageSecurityException(message: String) : IOException(message)

internal data class OsApiVersion(val major: Int, val minor: Int, val patch: Int = 0) : Comparable<OsApiVersion> {
    override fun compareTo(other: OsApiVersion): Int =
        compareValuesBy(this, other, OsApiVersion::major, OsApiVersion::minor, OsApiVersion::patch)

    override fun toString(): String = if (patch == 0) "$major.$minor" else "$major.$minor.$patch"

    companion object {
        private val VERSION_REGEX = Regex("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?$")

        fun parse(raw: String): OsApiVersion {
            val match = VERSION_REGEX.matchEntire(raw.trim())
                ?: throw PackageSecurityException("Geçersiz NopenOS API sürümü: $raw")
            val major = match.groupValues[1].toInt()
            val minor = match.groupValues[2].ifEmpty { "0" }.toInt()
            val patch = match.groupValues[3].ifEmpty { "0" }.toInt()
            return OsApiVersion(major, minor, patch)
        }

        fun isCompatible(minOsApi: String, currentOsApi: String): Boolean =
            parse(minOsApi) <= parse(currentOsApi)
    }
}

internal data class CatalogPackage(
    val id: String,
    val name: String,
    val version: String,
    val minOsApi: String,
    val policies: List<String>,
    val repo: String,
    val url: String,
    val sha256: String,
    val protocolStatus: String?,
    val summary: String,
    val manifestPath: String?,
)

internal data class PackageCatalogIndex(
    val schema: Int,
    val updatedAt: String,
    val packages: List<CatalogPackage>,
)

internal data class ExportParam(val name: String, val type: String)

internal data class PackageExport(
    val name: String,
    val symbol: String,
    val kind: String,
    val params: List<ExportParam>,
    val returns: String,
    val summary: String,
) {
    fun toCompletionItems(packageId: String, namespace: String?): List<CompletionItem> {
        val signature = params.joinToString(", ") { "${it.name}: ${it.type}" }
        val detail = if (signature.isEmpty()) "-> $returns" else "($signature) -> $returns"
        val fullDetail = "$detail · $summary".trim()
        val ns = namespace?.trim().orEmpty()
        return buildList {
            if (ns.isNotEmpty()) {
                val qualifiedAlias = "$ns.$name"
                add(
                    CompletionItem(
                        label = qualifiedAlias,
                        insertText = studio.nopen.editor.editor.SdkCatalog.toTurkishCallForm(qualifiedAlias),
                        detail = fullDetail,
                        source = packageId,
                    )
                )
            }
            add(
                CompletionItem(
                    label = name,
                    insertText = name,
                    detail = if (ns.isNotEmpty()) "$ns ($fullDetail)" else fullDetail,
                    source = packageId,
                )
            )
        }
    }
}

internal data class PackageTemplate(
    val name: String,
    val kind: String,
    val verbs: List<PackageExport>,
    val hooks: List<String>,
    val summary: String,
) {
    fun toCompletionItems(packageId: String): List<CompletionItem> = buildList {
        add(
            CompletionItem(
                label = "$name (Şablon)",
                insertText = "$name oluştur ",
                detail = "şablon · $summary".trim(),
                source = packageId,
            )
        )
        for (verb in verbs) {
            val signature = verb.params.joinToString(", ") { "${it.name}: ${it.type}" }
            val sigPart = if (signature.isEmpty()) "-> ${verb.returns}" else "($signature) -> ${verb.returns}"
            add(
                CompletionItem(
                    label = "$name.${verb.name}",
                    insertText = verb.name,
                    detail = "$name ($sigPart) · ${verb.summary}".trim(),
                    source = packageId,
                    owner = name,
                )
            )
        }
        for (hook in hooks) {
            add(
                CompletionItem(
                    label = "$name.$hook (Kanca)",
                    insertText = "Fiil oluştur $hook: { }",
                    detail = "$name olay kancası",
                    source = packageId,
                    owner = name,
                )
            )
        }
    }
}

internal data class PackageManifest(
    val id: String,
    val name: String,
    val version: String,
    val minOsApi: String,
    val module: String,
    val namespace: String,
    val sha256: String,
    val policies: List<String>,
    val summary: String,
    val exports: List<PackageExport>,
    val templates: List<PackageTemplate> = emptyList(),
)

internal object PackageValidation {
    private val SLUG_REGEX = Regex("^[a-z0-9][a-z0-9-]{0,63}$")
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun requireValidPackageId(id: String): String {
        if (!SLUG_REGEX.matches(id) || id.contains("..") || '/' in id || '\\' in id || '\u0000' in id) {
            throw PackageSecurityException("Geçersiz paket kimliği (yol dışına çıkma engellendi): $id")
        }
        return id
    }

    fun requireValidSha256(hex: String): String {
        val normalized = hex.trim()
        if (!SHA256_REGEX.matches(normalized)) {
            throw PackageSecurityException("Geçersiz SHA-256 özeti (64 küçük hex karakter gerekir).")
        }
        return normalized
    }

    fun requireSafeUrl(rawUrl: String, allowInsecureHttpForTest: Boolean = false): URI {
        val uri = try {
            URI(rawUrl.trim())
        } catch (_: Exception) {
            throw PackageSecurityException("Geçersiz adres: $rawUrl")
        }
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (host.isNullOrEmpty()) {
            throw PackageSecurityException("Adres bir ana bilgisayar adı içermeli: $rawUrl")
        }
        if (scheme == "https") return uri
        if (allowInsecureHttpForTest && scheme == "http" && (host == "127.0.0.1" || host == "localhost" || host == "::1")) {
            return uri
        }
        throw PackageSecurityException("Yalnızca HTTPS adreslerine izin verilir: $rawUrl")
    }

    fun requireSafeManifestPath(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("/") || '\\' in trimmed || '\u0000' in trimmed) {
            throw PackageSecurityException("Geçersiz manifest yolu: $path")
        }
        val segments = trimmed.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            throw PackageSecurityException("Manifest yolu üst dizine çıkamaz: $path")
        }
        return trimmed
    }

    fun parseCatalog(rawJson: String): PackageCatalogIndex {
        val root = JSONObject(rawJson)
        val schema = root.getInt("schema")
        if (schema != 1) throw PackageSecurityException("Desteklenmeyen katalog şeması: $schema")
        val updatedAt = root.optString("updatedAt", "")
        val arr = root.getJSONArray("packages")
        val packages = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = requireValidPackageId(obj.getString("id"))
                val sha256 = requireValidSha256(obj.getString("sha256"))
                val minOsApi = obj.getString("minOsApi").trim()
                OsApiVersion.parse(minOsApi)
                val policies = buildList {
                    obj.optJSONArray("policies")?.let { pArr ->
                        for (j in 0 until pArr.length()) {
                            val p = pArr.optString(j).trim()
                            if (p.isNotEmpty()) add(p)
                        }
                    }
                }
                val manifestPath = if (obj.has("manifestPath") && !obj.isNull("manifestPath")) {
                    requireSafeManifestPath(obj.getString("manifestPath"))
                } else null
                add(
                    CatalogPackage(
                        id = id,
                        name = obj.getString("name").trim(),
                        version = obj.getString("version").trim(),
                        minOsApi = minOsApi,
                        policies = policies,
                        repo = obj.optString("repo", ""),
                        url = obj.getString("url").trim(),
                        sha256 = sha256,
                        protocolStatus = obj.optString("protocolStatus").takeIf { it.isNotBlank() },
                        summary = obj.optString("summary", "").trim(),
                        manifestPath = manifestPath,
                    )
                )
            }
        }
        return PackageCatalogIndex(schema, updatedAt, packages)
    }

    fun parsePackageManifest(rawJson: String): PackageManifest {
        val root = JSONObject(rawJson)
        val id = requireValidPackageId(root.getString("id"))
        val sha256 = requireValidSha256(root.getString("sha256"))
        val policies = buildList {
            root.optJSONArray("policies")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i).trim()
                    if (p.isNotEmpty()) add(p)
                }
            }
        }
        val exports = buildList {
            root.optJSONArray("exports")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val params = buildList {
                        item.optJSONArray("params")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.getJSONObject(j)
                                add(ExportParam(pObj.getString("name"), pObj.optString("type", "")))
                            }
                        }
                    }
                    add(
                        PackageExport(
                            name = item.getString("name"),
                            symbol = item.optString("symbol", item.getString("name").lowercase()),
                            kind = item.optString("kind", "fiil"),
                            params = params,
                            returns = item.optString("returns", "-"),
                            summary = item.optString("summary", ""),
                        )
                    )
                }
            }
        }
        val templates = buildList {
            root.optJSONArray("templates")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tpl = arr.getJSONObject(i)
                    val verbs = buildList {
                        tpl.optJSONArray("verbs")?.let { vArr ->
                            for (j in 0 until vArr.length()) {
                                val vObj = vArr.getJSONObject(j)
                                val params = buildList {
                                    vObj.optJSONArray("params")?.let { pArr ->
                                        for (k in 0 until pArr.length()) {
                                            val pObj = pArr.getJSONObject(k)
                                            add(ExportParam(pObj.getString("name"), pObj.optString("type", "")))
                                        }
                                    }
                                }
                                add(
                                    PackageExport(
                                        name = vObj.getString("name"),
                                        symbol = vObj.optString("symbol", vObj.getString("name").lowercase()),
                                        kind = vObj.optString("kind", "fiil"),
                                        params = params,
                                        returns = vObj.optString("returns", "-"),
                                        summary = vObj.optString("summary", ""),
                                    )
                                )
                            }
                        }
                    }
                    val hooks = buildList {
                        tpl.optJSONArray("hooks")?.let { hArr ->
                            for (j in 0 until hArr.length()) {
                                val h = hArr.optString(j).trim()
                                if (h.isNotEmpty()) add(h)
                            }
                        }
                    }
                    add(
                        PackageTemplate(
                            name = tpl.getString("name"),
                            kind = tpl.optString("kind", "şablon"),
                            verbs = verbs,
                            hooks = hooks,
                            summary = tpl.optString("summary", ""),
                        )
                    )
                }
            }
        }
        val module = root.optString("module", id).trim()
        val namespace = root.optString("namespace", "").trim().ifEmpty {
            module.replaceFirstChar { ch -> ch.titlecase(java.util.Locale.forLanguageTag("tr")) }
        }
        return PackageManifest(
            id = id,
            name = root.optString("name", id),
            version = root.getString("version"),
            minOsApi = root.optString("minOsApi", "3.5"),
            module = module,
            namespace = namespace,
            sha256 = sha256,
            policies = policies,
            summary = root.optString("summary", ""),
            exports = exports,
            templates = templates,
        )
    }
}
