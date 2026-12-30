package studio.nopen.editor.project

import org.json.JSONArray
import org.json.JSONObject

data class ProjectDependency(
    val version: String,
    val sha256: String,
    val policies: List<String> = emptyList(),
    val url: String? = null,
)

data class ProjectManifest(
    val name: String,
    val entry: String = "src/main.ns",
    val version: String = "0.1.0",
    val table: String? = "nopen.nst",
    val libsDir: String = "libs",
    val assetsDir: String = "assets",
    val outDir: String = "build",
    val policies: List<String> = emptyList(),
    val dependencies: Map<String, ProjectDependency> = emptyMap(),
    val strict: Boolean = true,
    val dependencyPaths: List<String> = emptyList(),
) {
    init {
        require(name.isNotBlank()) { "Proje adı boş olamaz." }
        require(entry.endsWith(".ns") && entry.split('/').all(::isWorkspaceName)) {
            "Giriş dosyası projeye göre bir .ns yolu olmalı."
        }
        require(table == null || table.endsWith(".nst") && table.split('/').all(::isWorkspaceName)) {
            "Tablo dosyası projeye göre bir .nst yolu olmalı."
        }
        require(listOf(libsDir, assetsDir, outDir).all { it == "." || it.split('/').all(::isWorkspaceName) }) {
            "Proje klasörleri köke göre güvenli yollar olmalı."
        }
        require(dependencyPaths.all { path ->
            path.endsWith(".nbl", ignoreCase = true) && path.split('/').all(::isWorkspaceName)
        }) { "Bağımlılık yolları projeye göre bir .nbl dosyasını göstermeli." }
        require(version.isNotBlank()) { "Proje sürümü boş olamaz." }
    }

    fun toJson(): String = JSONObject()
        .put("schemaVersion", 1)
        .put("name", name)
        .put("version", version)
        .put("strict", strict)
        .put("entry", entry)
        .put("libsDir", libsDir)
        .put("assetsDir", assetsDir)
        .put("outDir", outDir)
        .apply {
            if (table != null) put("table", table)
            if (policies.isNotEmpty()) put("policies", JSONArray(policies.distinct()))
            val paths = dependencyPaths + dependencies.keys.map { dependencyPath(libsDir, it) }
            if (paths.isNotEmpty()) put("dependencies", JSONArray(paths.distinct()))
            if (dependencies.isNotEmpty()) {
                val metadata = JSONObject()
                for ((id, dep) in dependencies.toSortedMap()) {
                    metadata.put(id, JSONObject()
                        .put("version", dep.version)
                        .put("sha256", dep.sha256)
                        .put("policies", JSONArray(dep.policies.distinct()))
                        .apply { dep.url?.let { put("url", it) } })
                }
                put(PACKAGE_METADATA, metadata)
            }
        }
        .toString(2) + "\n"

    companion object {
        const val FILE_NAME = "nopen.project.json"

        internal const val PACKAGE_METADATA = "packageMetadata"

        internal fun dependencyPath(libsDir: String, id: String): String {
            require(isWorkspaceName(id)) { "Geçersiz paket kimliği." }
            return if (libsDir == ".") "$id.nbl" else "$libsDir/$id.nbl"
        }

        internal fun migrateDependencies(json: JSONObject): Boolean {
            val legacy = json.optJSONObject("dependencies") ?: return false
            val metadata = json.optJSONObject(PACKAGE_METADATA) ?: JSONObject()
            require(!json.has(PACKAGE_METADATA) || json.optJSONObject(PACKAGE_METADATA) != null) {
                "Paket metaverisi bir JSON nesnesi olmalı."
            }
            val paths = JSONArray()
            for (id in legacy.keys()) {
                paths.put(dependencyPath(json.optString("libsDir", "libs"), id))
                // Preserve even unknown fields from the old record.
                val prior = legacy.get(id)
                val current = metadata.optJSONObject(id)
                if (prior is JSONObject && current != null) {
                    for (key in prior.keys()) {
                        if (!current.has(key)) current.put(key, prior.get(key))
                    }
                } else if (!metadata.has(id)) {
                    metadata.put(id, prior)
                }
            }
            json.put(PACKAGE_METADATA, metadata)
            json.put("dependencies", paths)
            return true
        }

        internal fun normalizedText(text: String): String {
            val json = JSONObject(text)
            return if (migrateDependencies(json)) json.toString(2) + "\n" else text
        }

        fun parse(text: String): ProjectManifest {
            val json = JSONObject(text)
            migrateDependencies(json)
            val dependencyPaths = when (val value = json.opt("dependencies")) {
                null, JSONObject.NULL -> emptyList()
                is JSONArray -> (0 until value.length()).map { index ->
                    value.get(index) as? String ?: error("Bağımlılık yolları metin olmalı.")
                }.distinct()
                else -> error("Bağımlılıklar .nbl yolları dizisi olmalı.")
            }
            val policies = mutableListOf<String>()
            json.optJSONArray("policies")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) policies += value
                }
            }
            val dependencies = linkedMapOf<String, ProjectDependency>()
            json.optJSONObject(PACKAGE_METADATA)?.let { obj ->
                for (key in obj.keys()) {
                    val item = obj.optJSONObject(key) ?: continue
                    val depPolicies = mutableListOf<String>()
                    item.optJSONArray("policies")?.let { pArr ->
                        for (i in 0 until pArr.length()) {
                            val p = pArr.optString(i).trim()
                            if (p.isNotEmpty()) depPolicies += p
                        }
                    }
                    dependencies[key] = ProjectDependency(
                        version = item.optString("version", ""),
                        sha256 = item.optString("sha256", ""),
                        policies = depPolicies.distinct(),
                        url = item.optString("url").ifEmpty { null },
                    )
                }
            }
            return ProjectManifest(
                name = json.getString("name"),
                entry = json.getString("entry"),
                version = json.optString("version", "0.1.0"),
                table = if (json.has("table") && !json.isNull("table")) json.getString("table") else null,
                libsDir = json.optString("libsDir", "libs"),
                assetsDir = json.optString("assetsDir", "assets"),
                outDir = json.optString("outDir", "build"),
                policies = policies.distinct(),
                dependencies = dependencies,
                strict = json.optBoolean("strict", false),
                dependencyPaths = dependencyPaths,
            )
        }
    }
}

internal fun isWorkspaceName(name: String): Boolean =
    name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= 255 && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }
