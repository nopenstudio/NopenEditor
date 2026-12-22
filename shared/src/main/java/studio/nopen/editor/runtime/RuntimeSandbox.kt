package studio.nopen.editor.runtime

import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.security.MessageDigest

internal data class RuntimeSandbox(val assets: ByteArray, val save: ByteArray) {
    companion object {
        fun forProject(filesDir: File, projectId: String): RuntimeSandbox {
            val id = MessageDigest.getInstance("SHA-256").digest(projectId.toByteArray()).joinToString("") { "%02x".format(it) }
            val privateRoot = directory(filesDir.canonicalFile.toPath(), "nopen-sandbox")
            val project = directory(privateRoot, id)
            return RuntimeSandbox(directory(project, "assets").toString().toByteArray(),
                directory(project, "save").toString().toByteArray())
        }

        private fun directory(parent: Path, segment: String): Path {
            val child = parent.resolve(segment)
            try {
                Files.createDirectory(child)
            } catch (_: FileAlreadyExistsException) {
                if (!Files.isDirectory(child, NOFOLLOW_LINKS)) throw IOException("Invalid sandbox directory")
            }
            return child
        }
    }
}
