package studio.nopen.editor.runtime

import java.nio.ByteBuffer
import java.nio.ByteOrder

object AppSourceMap {
    data class Location(val path: String, val line: Int)

    fun lookup(bytes: ByteArray, pc: Int): Location? = runCatching {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buffer.getInt(0) == 0x5050414e && buffer.getShort(4).toInt() == 1 && buffer.getShort(6).toInt() == 1)
        fun section(id: Int): Pair<Int, Int> {
            val dir = 48 + (id - 1) * 32
            val count = buffer.getInt(dir + 4)
            val offset = buffer.getLong(dir + 8)
            val length = buffer.getLong(dir + 16)
            require(count >= 0 && offset in 0..bytes.size.toLong() && length in 0..bytes.size - offset)
            return offset.toInt() to count
        }
        val (map, recordCount) = section(9)
        if (pc !in 0 until recordCount) return null
        val entry = Math.addExact(map, Math.multiplyExact(pc, 32))
        require(buffer.getInt(entry) == pc)
        val (sources, sourceCount) = section(8)
        val source = buffer.getInt(entry + 4)
        require(source in 0 until sourceCount)
        val stringId = buffer.getInt(Math.addExact(sources, Math.multiplyExact(source, 8)))
        val (strings, strCount) = section(1)
        require(stringId in 0 until strCount)
        var offset = strings
        repeat(stringId) {
            val count = buffer.getInt(offset)
            require(count in 0..bytes.size - offset - 4)
            offset += 4 + count
        }
        val count = buffer.getInt(offset)
        require(count in 0..minOf(bytes.size - offset - 4, 4096))
        Location(bytes.copyOfRange(offset + 4, offset + 4 + count).toString(Charsets.UTF_8), buffer.getInt(entry + 16))
    }.getOrNull()
}
