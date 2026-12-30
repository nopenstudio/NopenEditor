package studio.nopen.editor.project

import org.json.JSONArray
import org.json.JSONObject

data class ProjectDependency(
    val version: String,
    val sha256: String,
    val policies: List<String> = emptyList(),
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
            if (dependencies.isNotEmpty()) {
                val deps = JSONObject()
                for ((id, dep) in dependencies.toSortedMap()) {
                    deps.put(
                        id,
                        JSONObject()
                            .put("version", dep.version)
                            .put("sha256", dep.sha256)
                            .put("policies", JSONArray(dep.policies.distinct())),
                    )
                }
                put("dependencies", deps)
            }
        }
        .toString(2) + "\n"

    companion object {
        const val FILE_NAME = "nopen.project.json"

        fun parse(text: String): ProjectManifest {
            val json = JSONObject(text)
            val policies = mutableListOf<String>()
            json.optJSONArray("policies")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i).trim()
                    if (value.isNotEmpty()) policies += value
                }
            }
            val dependencies = linkedMapOf<String, ProjectDependency>()
            json.optJSONObject("dependencies")?.let { obj ->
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
            )
        }
    }
}

internal fun isWorkspaceName(name: String): Boolean =
    name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= 255 && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }
