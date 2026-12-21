package studio.nopen.editor.compiler

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object AppWire {
    private const val NONE = -1
    private const val DIRECTORY = 48
    private const val SECTION_COUNT = 13
    private val resultType = AbiType(8)

    fun write(path: String, source: String, functions: List<CodeFunction>, imports: Map<String, Signature>): ByteArray {
        val instructions = functions.flatMap { it.code }
        val constants = instructions.mapNotNull { it.literal }.distinct()
        val constantIds = constants.withIndex().associate { it.value to it.index }
        val signatures = (functions.map { it.signature } + imports.toSortedMap().values).distinct()
        val signatureIds = signatures.withIndex().associate { it.value to it.index }
        val slots = signatures.flatMap { it.params + listOfNotNull(it.receiver, it.destination) }
        val typeSet = (listOf(resultType) + slots.map { it.type } + instructions.mapNotNull { it.type }).distinct()
        val strings = (listOf(path, "main") + functions.map { it.name } + imports.keys +
            listOfNotNull("demo".takeIf { imports.isNotEmpty() }) +
            instructions.mapNotNull { it.name } + typeSet.mapNotNull { it.nominal } +
            constants.filter { it.tag == 5 }.map { it.value as String })
            .distinct().map { it to it.toByteArray(Charsets.UTF_8) }.sortedWith { a, b -> compareBytes(a.second, b.second) }
        val strIds = strings.withIndex().associate { it.value.first to it.index }
        fun str(name: String?) = if (name == null) NONE else strIds.getValue(name)
        val types = typeSet.sortedWith(compareBy({ it.kind }, { str(it.nominal) }))
        val typeIds = types.withIndex().associate { it.value to it.index }
        val imported = imports.entries.sortedBy { str(it.key) }
        val importIds = imported.withIndex().associate { it.value.key to it.index }
        val starts = IntArray(functions.size)
        for (i in 1 until starts.size) starts[i] = starts[i - 1] + functions[i - 1].code.size
        val stringsSection = Section(strings.size, 0) {
            strings.forEach { (_, bytes) -> int(bytes.size); write(bytes) }
        }
        val typeSection = Section(types.size, 16) {
            types.forEach { fields(it.kind, str(it.nominal), if (it.nominal == null) NONE else str("main"), 0) }
        }
        val constantSection = Section(constants.size, 0) {
            for (constant in constants) {
                write(constant.tag)
                write(0)
                short(0)
                when (constant.tag) {
                    1, 2 -> { int(8); long(constant.value as Long) }
                    3 -> { int(1); write(constant.value as Int) }
                    4 -> { int(4); int(constant.value as Int) }
                    5 -> { int(4); int(str(constant.value as String)) }
                    else -> error("Unsupported scalar tag")
                }
            }
        }
        val parameters = Section(slots.size, 16) {
            slots.forEach { fields(typeIds.getValue(it.type), it.role, it.mode, 0) }
        }
        val signatureSection = Section(signatures.size, 24) {
            var next = 0
            for (signature in signatures) {
                val start = if (signature.params.isEmpty()) 0 else next
                next += signature.params.size
                val receiver = if (signature.receiver != null) next++ else NONE
                val destination = if (signature.destination != null) next++ else NONE
                fields(start, signature.params.size, destination, receiver, typeIds.getValue(resultType),
                    if (signature.receiver == null) 0 else 2)
            }
        }
        val functionSection = Section(functions.size, 40) {
            functions.forEachIndexed { index, fn ->
                fields(str(fn.name), signatureIds.getValue(fn.signature), starts[index], fn.code.size, fn.locals,
                    fn.maxStack, fn.flags, fn.parent, if (fn.parent == NONE) NONE else starts[fn.parent] + fn.capture, 0)
            }
        }
        val code = Section(instructions.size, 16) {
            functions.forEachIndexed { index, fn ->
                for (op in fn.code) {
                    write(op.code)
                    write(0)
                    short(0)
                    val x = when (op.code) {
                        1 -> constantIds.getValue(op.literal!!)
                        7 -> typeIds.getValue(op.type!!)
                        9, 0x0a, 0x1c, 0x2b, 0x43 -> str(op.name)
                        0x30, 0x31 -> op.x + starts[index]
                        0x41 -> importIds.getValue(op.name!!)
                        0x42 -> signatureIds.getValue(op.signature!!)
                        else -> op.x
                    }
                    val y = when (op.code) {
                        0x0a -> typeIds.getValue(op.type!!)
                        0x2b, 0x41, 0x43 -> signatureIds.getValue(op.signature!!)
                        else -> op.y
                    }
                    fields(x, y, op.z)
                }
            }
        }
        val sourceSection = Section(1, 8) { fields(str(path), source.toByteArray(Charsets.UTF_8).size) }
        val sourceMap = Section(instructions.size, 32) {
            instructions.forEachIndexed { index, op ->
                val span = op.mark
                fields(index, 0, span.start, span.end, span.line, span.column, span.endLine, span.endColumn)
            }
        }
        val importSection = Section(imported.size, 24) {
            imported.forEach { fields(2, str("demo"), str(it.key), signatureIds.getValue(it.value), 0, 0) }
        }
        val sections = listOf(stringsSection, typeSection, constantSection, parameters, signatureSection,
            functionSection, code, sourceSection, sourceMap, importSection, Section(0, 8), Section(0, 12), Section(0, 16))
        var next = DIRECTORY + SECTION_COUNT * 32
        val offsets = sections.map { section ->
            next = (next + 7) and -8
            next.also { next += section.bytes.size }
        }
        return Bytes().apply {
            write(byteArrayOf(0x4e, 0x41, 0x50, 0x50))
            short(1); short(1)
            fields(DIRECTORY, SECTION_COUNT)
            long(next.toLong())
            fields(0, str("main"))
            long(DIRECTORY.toLong())
            fields(0, 0)
            sections.forEachIndexed { i, section ->
                short(i + 1); short(0); int(section.count)
                long(offsets[i].toLong()); long(section.bytes.size.toLong())
                fields(section.stride, 0)
            }
            sections.forEachIndexed { i, section ->
                repeat(offsets[i] - size()) { write(0) }
                write(section.bytes)
            }
        }.toByteArray()
    }

    private fun compareBytes(left: ByteArray, right: ByteArray): Int {
        for (index in 0 until minOf(left.size, right.size)) {
            val order = (left[index].toInt() and 255) - (right[index].toInt() and 255)
            if (order != 0) return order
        }
        return left.size.compareTo(right.size)
    }

    private class Section(val count: Int, val stride: Int, fill: Bytes.() -> Unit = {}) {
        val bytes = Bytes().apply(fill).toByteArray()
        init { check(stride == 0 || count * stride == bytes.size) }
    }

    private class Bytes : ByteArrayOutputStream() {
        fun short(value: Int) { repeat(2) { write(value ushr (it * 8)) } }
        fun int(value: Int) { repeat(4) { write(value ushr (it * 8)) } }
        fun long(value: Long) { repeat(8) { write((value ushr (it * 8)).toInt()) } }
        fun fields(vararg values: Int) = values.forEach(::int)
    }
}

internal object AppSourceMap {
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
