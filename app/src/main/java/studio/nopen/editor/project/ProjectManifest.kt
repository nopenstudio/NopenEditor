package studio.nopen.editor.project

import org.json.JSONObject

data class ProjectManifest(
    val name: String,
    val entry: String = "src/main.ns",
    val version: String = "0.1.0",
    val table: String? = "nopen.nst",
    val libsDir: String = "libs",
    val assetsDir: String = "assets",
    val outDir: String = "build",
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
        .put("entry", entry)
        .put("libsDir", libsDir)
        .put("assetsDir", assetsDir)
        .put("outDir", outDir)
        .apply { if (table != null) put("table", table) }
        .toString(2) + "\n"

    companion object {
        const val FILE_NAME = "nopen.project.json"

        fun parse(text: String): ProjectManifest {
            val json = JSONObject(text)
            return ProjectManifest(json.getString("name"), json.getString("entry"), json.optString("version", "0.1.0"),
                if (json.has("table") && !json.isNull("table")) json.getString("table") else null,
                json.optString("libsDir", "libs"), json.optString("assetsDir", "assets"), json.optString("outDir", "build"))
        }
    }
}

internal fun isWorkspaceName(name: String): Boolean =
    name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= 255 && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }
