package studio.nopen.editor.project

import org.json.JSONObject

data class ProjectManifest(
    val name: String,
    val entry: String = "src/main.ns",
    val version: String = "0.1.0",
) {
    init {
        require(name.isNotBlank()) { "Proje adı boş olamaz." }
        require(entry.endsWith(".ns") && entry.split('/').all(::isWorkspaceName)) {
            "Giriş dosyası projeye göre bir .ns yolu olmalı."
        }
        require(version.isNotBlank()) { "Proje sürümü boş olamaz." }
    }

    fun toJson(): String = JSONObject()
        .put("schemaVersion", 1)
        .put("name", name)
        .put("version", version)
        .put("entry", entry)
        .toString(2) + "\n"

    companion object {
        const val FILE_NAME = "nopen.project.json"

        fun parse(text: String): ProjectManifest {
            val json = JSONObject(text)
            return ProjectManifest(json.getString("name"), json.getString("entry"), json.getString("version"))
        }
    }
}

internal fun isWorkspaceName(name: String): Boolean =
    name.isNotBlank() && name.toByteArray(Charsets.UTF_8).size <= 255 && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }
