package studio.nopen.editor.runtime

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Inspects NAPP Section 13 (`POLICY_REQUEST`) records in compiled `.app` and `.nbl`
 * packages without executing any bytecode, so the Runtime UI can prompt explicitly
 * for sensitive capabilities such as `os:ag` before launching.
 */
object AppPolicyInspector {
    data class PolicyRequest(val hostRoot: String, val path: String, val requestedMask: Int) {
        val nominal: String get() = "$hostRoot:$path"
    }

    fun inspect(bytes: ByteArray): List<PolicyRequest> = runCatching {
        if (bytes.size < 48 + 13 * 32) return emptyList()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.getInt(0)
        if ((magic != 0x5050414e && magic != 0x4c424e4e) || buffer.getShort(4).toInt() != 1 || buffer.getShort(6).toInt() !in 1..2) {
            return emptyList()
        }
        fun section(id: Int): Pair<Int, Int>? {
            val dir = 48 + (id - 1) * 32
            val count = buffer.getInt(dir + 4)
            val offset = buffer.getLong(dir + 8)
            val length = buffer.getLong(dir + 16)
            if (count < 0 || offset !in 0..bytes.size.toLong() || length !in 0..(bytes.size - offset)) return null
            return offset.toInt() to count
        }

        val (strOffset, strCount) = section(1) ?: return emptyList()
        val (polOffset, polCount) = section(13) ?: return emptyList()
        if (polCount == 0) return emptyList()

        val strings = ArrayList<String>(strCount)
        var pos = strOffset
        repeat(strCount) {
            if (pos + 4 > bytes.size) return emptyList()
            val len = buffer.getInt(pos)
            if (len < 0 || pos + 4 + len > bytes.size) return emptyList()
            strings += bytes.copyOfRange(pos + 4, pos + 4 + len).toString(Charsets.UTF_8)
            pos += 4 + len
        }

        buildList(polCount) {
            for (i in 0 until polCount) {
                val entry = polOffset + i * 16
                if (entry + 16 > bytes.size) break
                val rootIdx = buffer.getInt(entry)
                val pathIdx = buffer.getInt(entry + 4)
                val mask = buffer.getInt(entry + 8)
                if (rootIdx in strings.indices && pathIdx in strings.indices) {
                    add(PolicyRequest(strings[rootIdx], strings[pathIdx], mask))
                }
            }
        }
    }.getOrDefault(emptyList())

    fun inspectAll(app: ByteArray, libraries: List<ByteArray>): List<PolicyRequest> =
        (listOf(app) + libraries).flatMap(::inspect).distinctBy { it.nominal }

    fun requestsNetwork(app: ByteArray, libraries: List<ByteArray> = emptyList()): Boolean =
        inspectAll(app, libraries).any { it.hostRoot == "os" && it.path == "ag" }
}
