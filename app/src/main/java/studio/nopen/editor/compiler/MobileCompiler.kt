package studio.nopen.editor.compiler

import java.util.regex.Pattern

internal class CompileProblem(val line: Int, val column: Int, message: String) : IllegalArgumentException(message)

internal object MobileCompiler {
    fun compile(path: String, source: String, table: OperatorTable.Model = OperatorTable.parse("")): ByteArray {
        table.rows.firstOrNull { it.error != null }?.let { throw CompileProblem(it.line, 1, it.error.orEmpty()) }
        val parser = Parser(source, table.aliases)
        parser.program()
        return AppWire.write(path, source, parser.functions, parser.imports)
    }
}

internal data class Mark(val start: Int, val end: Int, val line: Int, val column: Int, val endLine: Int, val endColumn: Int)
internal data class Literal(val tag: Int, val value: Any)
internal data class AbiType(val kind: Int, val nominal: String? = null)
internal data class Parameter(val type: AbiType, val role: Int, val mode: Int = 0)
internal data class Signature(
    val params: List<Parameter> = emptyList(),
    val receiver: Parameter? = null,
    val destination: Parameter? = null,
)
internal data class Instruction(
    val code: Int, val mark: Mark, var x: Int = 0, val y: Int = 0, val z: Int = 0,
    val literal: Literal? = null, val name: String? = null, val type: AbiType? = null,
    val signature: Signature? = null,
)
internal class CodeFunction(
    val name: String,
    val signature: Signature = Signature(),
    val flags: Int = 0,
    val parent: Int = -1,
    val capture: Int = -1,
) {
    val code = mutableListOf<Instruction>()
    var locals = 0
    var stack = 0
    var maxStack = 0
}

private data class Token(val raw: String, val word: String, val mark: Mark, val offset: Int)
private enum class Role(val mask: Int) { READ(2), TRANSFER(4), CONFIGURE(8), ENTER(16), INNER(32) }

private class Parser(source: String, aliases: Map<String, String>) {
    val functions = mutableListOf(CodeFunction("main", flags = 1))
    val imports = linkedMapOf<String, Signature>()
    private val tokens = scan(source, aliases)
    private var at = 0
    private var context = Scope(0)
    private var nesting = 0
    private var coordinateDepth = 0
    private val here get() = tokens[at]
    private fun ahead(n: Int = 1) = tokens[minOf(at + n, tokens.lastIndex)]
    private val function get() = functions[context.index]

    private class Scope(val index: Int, val parent: Scope? = null) {
        val slots = mutableMapOf<String, Address>()
        val parameters = mutableMapOf<String, Int>()
        var owner: Address? = null
    }

    private class Address(
        val name: String,
        val scope: Scope,
        val slot: Int = -1,
        val owner: Address? = null,
        val type: AbiType = AbiType(7),
        val pure: Boolean = false,
    ) {
        var call: Signature? = null
        val children = mutableMapOf<String, Address>()
    }

    private sealed interface Expr {
        val token: Token
        data class Constant(val value: Literal, override val token: Token) : Expr
        data class Ref(val address: Address, override val token: Token) : Expr
        data class Child(val owner: Expr, val name: String, override val token: Token) : Expr
        data class Param(val ordinal: Int, override val token: Token) : Expr
        data class WithRole(val expr: Expr, val role: Role, override val token: Token) : Expr
        data class Apply(val op: Int, val operands: List<Expr>, override val token: Token) : Expr
        data class Call(val name: String, val args: List<Expr>, override val token: Token) : Expr
        data class Inner(val owner: Expr, val name: String, val args: List<Expr>, override val token: Token) : Expr
    }

    fun program() {
        while (here.raw.isNotEmpty()) statement()
        emit(0x34, here)
        check(function.stack == 0)
    }

    private fun statement(): Unit = bounded {
        val start = here
        when {
            take("oluştur") != null -> declare(start, false)
            take("fiil") != null -> { expect("oluştur"); declare(start, true) }
            take("tekrarla") != null -> {
                if (context.owner != null) fail(start, "tekrarla NESNE başlangıç gövdesinde kullanılamaz.")
                expect(".")
                emit(0x32, start)
            }
            here.word == "konsol" && lookup("konsol") == null && ahead().raw in setOf("'", "’") &&
                roles[ahead(2).word] == Role.TRANSFER -> {
                repeat(3) { next() }
                val value = expression()
                val verb = next()
                if (verb.word !in setOf("yazdır", "sayıyazdır")) fail(verb, "Konsol için yazdır veya sayıyazdır bekleniyor.")
                expect(".")
                call(verb.word, listOf(value), verb)
                emit(2, verb, delta = -1)
            }
            namePattern.matches(here.raw) && ahead().raw == ":" && lookup(here.word) == null -> {
                val name = next()
                expect(":")
                val value = expression()
                expect(".")
                val owner = context.owner
                val address = Address(name.word, context, slot = if (owner == null) function.locals++ else -1,
                    owner = owner, pure = true)
                (owner?.children ?: context.slots)[name.word] = address
                if (owner != null) {
                    declarationTarget(address, name)
                    construct(address, name)
                }
                place(address, name)
                lower(value)
                emit(8, name, delta = -2)
            }
            take("{") != null -> {
                val parent = context
                val id = functions.size
                functions.add(CodeFunction("block", flags = 2, parent = parent.index, capture = function.code.size))
                context = Scope(id, parent)
                block()
                context = parent
                emit(0x1a, start, x = id, delta = 1)
                emit(2, start, delta = -1)
            }
            else -> {
                var value = expression()
                val boundary = here
                when {
                    take(":") != null -> {
                        when (value) {
                            is Expr.Ref -> place(value.address, boundary)
                            is Expr.Child -> {
                                reference(value.owner)
                                emit(9, boundary, name = value.name)
                            }
                            else -> fail(boundary, "Bağlama için nesne alanı veya dosya kapsamındaki ad gerekir.")
                        }
                        lower(expression())
                        expect(".")
                        emit(8, boundary, delta = -2)
                    }
                    take("ise") != null -> {
                        lower(value)
                        take(":")
                        val branch = emit(0x31, boundary, delta = -1)
                        statement()
                        function.code[branch].x = function.code.size
                    }
                    take("tut") != null -> {
                        lower(value)
                        expect(".")
                        emit(0x33, boundary, delta = -1)
                    }
                    take("sil") != null -> {
                        if (knownAddress(unrole(value))?.pure == true) fail(boundary, "Saf veri için sil kullanılamaz.")
                        reference(unrole(value))
                        expect(".")
                        emit(0x15, boundary, delta = -1)
                    }
                    else -> {
                        if (here.word in natives && here.word != "satıroku") {
                            val verb = next()
                            value = Expr.Call(verb.word, listOf(value), verb)
                        } else if (here.word == "satıroku" && roleOf(value) == Role.TRANSFER) {
                            fail(here, "satıroku. bir hedef gerektirmez.")
                        }
                        expect(".")
                        when (value) {
                            is Expr.Ref -> {
                                if (value.address.call == null) fail(start, "Nesne çağrılabilir bir fiil değil.")
                                call(value.address.name, emptyList(), start, value.address)
                            }
                            else -> lower(value, unwrap = false)
                        }
                        emit(2, start, delta = -1)
                    }
                }
            }
        }
    }

    private fun declare(at: Token, inner: Boolean) {
        val nameToken = next()
        if (!nameToken.raw.startsWith('|')) fail(nameToken, "Bildirim adı |Ad| biçiminde olmalı.")
        val name = canonicalName(nameToken.raw.substring(1, nameToken.raw.length - 1))
        val owner = context.owner
        if (inner && owner == null) fail(at, "İç fiil bir NESNE gövdesinde bildirilmeli.")
        val empty = take(".") != null
        if (!empty) expect(":")
        val callable = !empty && (inner || here.raw == "(" && ahead().raw == ")" && ahead(2).raw == "{" ||
            here.word in typeNames && (ahead().raw != "." && ahead().raw != "tut"))
        val address = Address(name, context, slot = if (owner == null) function.locals++ else -1, owner = owner,
            type = if (callable) AbiType(6) else AbiType(9, name))
        val names = owner?.children ?: context.slots
        if (names.putIfAbsent(name, address) != null || name in natives) fail(nameToken, "Ad zaten kullanılıyor.")
        if (callable) {
            val arguments = mutableListOf<Pair<String?, Parameter>>()
            if (take("(") != null) expect(")")
            else if (here.raw != "{") {
                do {
                    val type = parameterType()
                    val argName = if (here.raw != "," && here.raw != "{") next().word else null
                    arguments.add(argName to Parameter(type, if (type.kind == 9) 4 else 2, if (type.kind == 9) 1 else 0))
                } while (take(",") != null)
            }
            val receiver = if (owner != null) Parameter(owner.type, 32, 1) else null
            val destination = if (receiver != null && arguments.firstOrNull()?.second?.type?.kind == 9) arguments.first().second else null
            val signature = Signature(arguments.drop(if (destination != null) 1 else 0).map { it.second }, receiver, destination)
            address.call = signature
            val parentContext = context
            val id = functions.size
            val skip = startDeclaration(address, at)
            val capture = function.code.size
            functions.add(CodeFunction(name, signature, parent = parentContext.index, capture = capture))
            construct(address, at, id)
            function.code[skip].x = function.code.size
            context = Scope(id, parentContext)
            arguments.forEachIndexed { index, (arg, _) -> if (arg != null) context.parameters[arg] = index + 1 }
            expect("{")
            block()
            context = parentContext
        } else {
            val skip = startDeclaration(address, at)
            construct(address, at)
            if (empty) {
                function.code[skip].x = function.code.size
                return
            }
            if (take("{") != null) {
                val previous = context.owner
                context.owner = address
                // An object declaration body initializes its children in the enclosing frame.
                bounded {
                    while (here.raw != "}") {
                        if (here.raw.isEmpty()) fail(here, "NESNE gövdesi '}' ile bitmeli.")
                        statement()
                    }
                    expect("}")
                }
                context.owner = previous
            } else {
                place(address, at)
                lower(expression())
                expect(".")
                emit(8, at, delta = -2)
            }
            function.code[skip].x = function.code.size
        }
    }

    private fun startDeclaration(address: Address, token: Token): Int {
        declarationTarget(address, token)
        if (address.owner == null) emit(0x1b, token)
        else emit(0x1c, token, name = address.name)
        val whenMissing = emit(0x31, token, delta = -1)
        val skip = emit(0x30, token)
        function.code[whenMissing].x = function.code.size
        declarationTarget(address, token)
        return skip
    }

    private fun parameterType(): AbiType {
        val token = next()
        val kind = when (token.word) {
            "tam", "ondalıklı" -> { expect("sayı"); if (token.word == "tam") 1 else 2 }
            "byte" -> 3
            "karakter" -> 4
            "yazı" -> 5
            "liste" -> 7
            else -> lookup(token.word)?.type?.kind ?: fail(token, "Desteklenmeyen parametre türü.")
        }
        return if (kind == 9) requireNotNull(lookup(token.word)).type else AbiType(kind)
    }

    private fun declarationTarget(address: Address, token: Token) {
        if (address.owner == null) place(address, token)
        else reference(Expr.Ref(address.owner, token))
    }

    private fun construct(address: Address, token: Token, fn: Int = -1) {
        if (address.owner == null) emit(7, token, y = fn, type = address.type)
        else emit(0x0a, token, z = fn, type = address.type, name = address.name)
        emit(2, token, delta = -1)
    }

    private fun block() = bounded {
        while (here.raw != "}") {
            if (here.raw.isEmpty()) fail(here, "Gövde '}' ile bitmeli.")
            statement()
        }
        emit(0x34, next())
    }

    private fun expression(min: Int = 0): Expr = bounded {
        var left = primary()
        while (true) {
            val op = when (here.word) {
                "=" -> 1 to 0x25
                "ile" -> 2 to 0x11
                "+" -> 3 to 0x20
                "-" -> 3 to 0x21
                "*", "×" -> 4 to 0x22
                "/", "÷" -> 4 to 0x23
                else -> break
            }
            if (op.first < min) break
            val token = next()
            val right = expression(op.first + 1)
            val previous = left as? Expr.Apply
            val operands = if (op.second == 0x11 && previous?.op == 0x11) previous.operands + right else listOf(left, right)
            left = Expr.Apply(op.second, operands, token)
        }
        if (min == 0) take("değil")?.let { left = Expr.Apply(0x26, listOf(left), it) }
        left
    }

    private fun primary(): Expr {
        val token = next()
        var value = when {
            token.raw == "-" -> Expr.Apply(0x24, listOf(expression(5)), token)
            token.raw == "(" -> expression().also { expect(")") }
            token.raw == "[" -> Expr.Apply(0x10, arguments("]"), token)
            token.raw.startsWith('"') -> Expr.Constant(Literal(5, decode(token)), token)
            token.raw.startsWith("‘") || token.raw.startsWith("'") && token.raw.length > 1 -> {
                val text = decode(token)
                if (text.codePointCount(0, text.length) != 1) fail(token, "Karakter sabiti tek Unicode karakteri olmalı.")
                Expr.Constant(Literal(4, text.codePointAt(0)), token)
            }
            token.raw.startsWith("0x") -> Expr.Constant(Literal(3, token.raw.drop(2).toInt(16)), token)
            token.raw.firstOrNull()?.isDigit() == true -> {
                if (here.raw == "." && ahead().word.startsWith("parametre")) {
                    next()
                    val param = next()
                    val ordinal = token.raw.toIntOrNull() ?: fail(token, "Geçersiz parametre numarası.")
                    if (param.word.endsWith("ye") && function.signature.destination != null) {
                        Expr.Param(0, token)
                    } else {
                        Expr.Param(ordinal, token)
                    }
                } else if ('.' in token.raw) {
                    val number = token.raw.toDoubleOrNull()?.takeIf(Double::isFinite) ?: fail(token, "Ondalık sayı sınırı aşıldı.")
                    Expr.Constant(Literal(2, number.toBits()), token)
                } else Expr.Constant(Literal(1, token.raw.toLongOrNull() ?: fail(token, "Tam sayı sınırı aşıldı.")), token)
            }
            token.word == "doğru" || token.word == "yanlış" -> Expr.Constant(Literal(1, if (token.word == "doğru") 1L else 0L), token)
            token.word == "değil" -> Expr.Apply(0x26, listOf(expression(5)), token)
            token.word == "bu" -> Expr.Param(-1, token)
            token.word in natives || takeCallAhead(token) -> {
                val args = if (take("(") != null) arguments(")") else emptyList()
                Expr.Call(token.word, args, token)
            }
            else -> {
                val ordinal = context.parameters[token.word]
                if (ordinal != null) Expr.Param(ordinal, token)
                else Expr.Ref(lookup(token.word) ?: fail(token, "Tanımsız veya desteklenmeyen ifade: ${token.raw}"), token)
            }
        }
        while (true) {
            if (coordinateDepth == 0 && take("_") != null) {
                coordinateDepth++
                val coordinates = try { arguments("_") } finally { coordinateDepth-- }
                if (coordinates.isEmpty()) fail(here, "İndis boş olamaz.")
                value = Expr.Apply(0x12, listOf(value) + coordinates, token)
                continue
            }
            val roleToken = here
            val apostrophe = take("'") != null || take("’") != null
            val role = roles[here.word]
            if (role == null) {
                if (apostrophe) fail(here, "Geçerli rol eki bekleniyor.")
                break
            }
            // Bare suffixes also support existing v6 project sources and quoted tut literals.
            val legacyKeep = value is Expr.Constant && role == Role.CONFIGURE && ahead().word == "tut"
            val legacyCall = role == Role.CONFIGURE && value !is Expr.Ref && lookup(ahead().word)?.call != null
            if (!apostrophe && role != Role.READ && role != Role.ENTER && !legacyKeep && !legacyCall) break
            next()
            value = when (role) {
                Role.ENTER -> Expr.Child(value, identifier(), roleToken)
                Role.READ -> {
                    if (apostrophe) expect("değeri") else take("değeri")
                    Expr.WithRole(value, role, roleToken)
                }
                Role.INNER -> {
                    val child = identifier()
                    Expr.Inner(value, child, if (take("(") != null) arguments(")") else emptyList(), roleToken)
                }
                else -> Expr.WithRole(value, role, roleToken)
            }
        }
        return value
    }

    private fun takeCallAhead(token: Token) = here.raw == "(" && lookup(token.word)?.call != null

    private fun arguments(end: String): List<Expr> {
        if (take(end) != null) return emptyList()
        val items = mutableListOf(expression())
        while (take(",") != null) items.add(expression())
        expect(end)
        return items
    }

    private fun lower(value: Expr, unwrap: Boolean = true): Unit = bounded {
        val token = value.token
        when (value) {
            is Expr.Constant -> emit(1, token, literal = value.value, delta = 1)
            is Expr.Ref, is Expr.Child -> {
                reference(value)
                emit(0x0c, token, x = 2)
            }
            is Expr.Param -> when (value.ordinal) {
                -1 -> {
                    if (function.signature.receiver == null) fail(token, "bu yalnızca iç fiilde kullanılabilir.")
                    emit(0x0d, token, delta = 1)
                }
                0 -> emit(0x0f, token, delta = 1)
                else -> {
                    val ordinal = value.ordinal - if (function.signature.destination != null) 1 else 0
                    if (ordinal == 0) emit(0x0f, token, delta = 1)
                    else {
                        val slot = function.signature.params.getOrNull(ordinal - 1) ?: fail(token, "Parametre numarası geçersiz.")
                        if (slot.mode == 1) emit(0x28, token, x = value.ordinal, delta = 1)
                        else emit(0x0e, token, x = value.ordinal, y = slot.role, delta = 1)
                    }
                }
            }
            is Expr.WithRole -> {
                if (value.role == Role.CONFIGURE && value.expr is Expr.Constant) lower(value.expr)
                else {
                    reference(value.expr)
                    if (value.role == Role.READ || value.role == Role.CONFIGURE) emit(0x0c, token, x = value.role.mask)
                }
            }
            is Expr.Apply -> {
                value.operands.forEachIndexed { index, operand -> lower(operand, unwrap = value.op != 0x12 || index != 0) }
                val n = value.operands.size
                val operand = when (value.op) { 0x10, 0x11 -> n; 0x12 -> n - 1; else -> 0 }
                emit(value.op, token, x = operand, delta = 1 - n)
                if (unwrap && value.op in 0x20..0x26) unwrapResult(token)
            }
            is Expr.Call -> {
                call(value.name, value.args, token)
                if (unwrap) unwrapResult(token)
            }
            is Expr.Inner -> {
                val owner = knownAddress(value.owner) ?: fail(token, "İç rol için bilinen bir NESNE gerekir.")
                val signature = owner.children[value.name]?.call ?: fail(token, "İç fiil bulunamadı.")
                val explicit = value.args.drop(if (signature.destination != null) 1 else 0)
                if (explicit.size != signature.params.size || signature.destination != null && value.args.isEmpty()) {
                    fail(token, "İç fiil argüman sayısı geçersiz.")
                }
                reference(value.owner)
                emit(0x2b, token, name = value.name, signature = signature)
                signature.destination?.let { argument(value.args.first(), it) }
                explicit.zip(signature.params).forEach { (arg, slot) -> argument(arg, slot) }
                emit(0x43, token, name = value.name, signature = signature, delta = -value.args.size)
                if (unwrap) unwrapResult(token)
            }
        }
    }

    private fun unwrapResult(token: Token) {
        emit(1, token, literal = Literal(1, 1L), delta = 1)
        emit(0x12, token, x = 1, delta = -1)
    }

    private fun call(name: String, args: List<Expr>, token: Token, target: Address? = lookup(name)) {
        val native = natives[name]
        val signature = native ?: target?.call ?: fail(token, "Fiil bulunamadı: $name")
        if (signature.receiver != null || args.size != signature.params.size) fail(token, "Fiil argümanları geçersiz: $name")
        if (native == null) reference(Expr.Ref(requireNotNull(target), token))
        args.zip(signature.params).forEach { (arg, slot) -> argument(arg, slot) }
        if (native != null) {
            imports[name] = native
            emit(0x41, token, name = name, signature = native, delta = 1 - args.size)
        } else emit(0x42, token, signature = signature, delta = -args.size)
    }

    private fun argument(value: Expr, slot: Parameter) {
        val role = roleOf(value)
        if (role != null && role.mask != slot.role) fail(value.token, "Argüman rolü fiil imzasıyla eşleşmiyor.")
        if (slot.mode == 1) reference(unrole(value)) else lower(unrole(value))
        emit(0x1f, value.token)
        emit(0x17, value.token, x = slot.role)
    }

    private fun place(address: Address, token: Token) {
        if (address.owner != null) {
            reference(Expr.Ref(address.owner, token))
            emit(9, token, name = address.name)
        } else {
            var depth = 0
            var scope: Scope? = context
            while (scope != address.scope) {
                scope = scope?.parent ?: fail(token, "Nesne bu kapsamda erişilemez.")
                depth++
            }
            emit(4, token, x = address.slot, y = depth, delta = 1)
        }
    }

    private fun reference(expr: Expr) {
        when (expr) {
            is Expr.Ref -> { place(expr.address, expr.token); emit(6, expr.token) }
            is Expr.Child -> {
                reference(expr.owner)
                emit(9, expr.token, name = expr.name)
                emit(6, expr.token)
            }
            is Expr.Param -> lower(expr)
            else -> fail(expr.token, "Bu rol canlı NESNE referansı gerektirir.")
        }
    }

    private fun knownAddress(expr: Expr): Address? = when (expr) {
        is Expr.Ref -> expr.address
        is Expr.Child -> knownAddress(expr.owner)?.children?.get(expr.name)
        is Expr.Param -> if (expr.ordinal == -1) context.parent?.owner else null
        else -> null
    }

    private fun lookup(name: String): Address? {
        var scope: Scope? = context
        while (scope != null) {
            scope.owner?.children?.get(name)?.let { return it }
            scope.slots[name]?.let { return it }
            scope = scope.parent
        }
        return null
    }

    private fun unrole(value: Expr) = (value as? Expr.WithRole)?.expr ?: value
    private fun roleOf(value: Expr) = (value as? Expr.WithRole)?.role
    private fun emit(
        code: Int, token: Token, x: Int = 0, y: Int = 0, z: Int = 0, literal: Literal? = null,
        name: String? = null, type: AbiType? = null, signature: Signature? = null, delta: Int = 0,
    ): Int {
        function.stack += delta
        check(function.stack >= 0)
        function.maxStack = maxOf(function.maxStack, function.stack)
        return function.code.size.also { function.code.add(Instruction(code, token.mark, x, y, z, literal, name, type, signature)) }
    }

    private fun identifier(): String {
        val token = next()
        if (!namePattern.matches(token.raw)) fail(token, "Bir ad bekleniyor.")
        return token.word
    }
    private fun next(): Token = here.also { if (at < tokens.lastIndex) at++ }
    private fun take(word: String): Token? = if (here.word == word) next() else null
    private fun expect(word: String): Token = take(word) ?: fail(here, "'$word' bekleniyor.")
    private fun fail(token: Token, message: String): Nothing = throw CompileProblem(token.mark.line, token.mark.column, message)
    private inline fun <T> bounded(action: () -> T): T {
        if (++nesting > 96) fail(here, "İfade iç içe geçme sınırını aşıyor.")
        try { return action() } finally { nesting-- }
    }

    private fun decode(token: Token): String = buildString {
        var pos = 1
        while (pos < token.raw.lastIndex) {
            val char = token.raw[pos++]
            if (char != '\\') append(char)
            else append(when (val escape = token.raw[pos++]) {
                'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                '"', '\'', '\\' -> escape
                else -> fail(token, "Geçersiz metin kaçışı: $escape")
            })
        }
    }

    private companion object {
        val namePattern = Regex("[\\p{L}][\\p{L}\\p{M}\\p{N}]*(?:_[\\p{L}][\\p{L}\\p{M}\\p{N}]*)*")
        val typeNames = setOf("tam", "ondalıklı", "byte", "karakter", "yazı", "liste")
        val natives = mapOf(
            "bas" to Signature(listOf(Parameter(AbiType(5), 2))),
            "yazdır" to Signature(listOf(Parameter(AbiType(5), 2))),
            "sayıyazdır" to Signature(listOf(Parameter(AbiType(1), 2))),
            "yazıyaçevir" to Signature(listOf(Parameter(AbiType(1), 2))),
            "satıroku" to Signature(),
        )
        val roles = listOf(
            Role.READ to "ın in un ün nın nin nun nün",
            Role.TRANSFER to "a e ya ye",
            Role.CONFIGURE to "ı i u ü yı yi yu yü nı ni nu nü",
            Role.ENTER to "daki deki taki teki ndaki ndeki",
            Role.INNER to "dan den tan ten ndan nden",
        ).flatMap { (role, names) -> names.split(' ').map { it to role } }.toMap()
    }
}

private val tokenPattern = Pattern.compile(
    """//[^\r\n]*|#[^\r\n]*|\|[\p{L}][\p{L}\p{M}\p{N}_]*\||"(?:\\[^\r\n]|[^"\\\r\n])*+"|(?<![\p{L}\p{N}\p{M})\]])'(?:\\[^\r\n]|[^'\\\r\n])'|0x[0-9a-fA-F]{2}|[0-9]+(?:\.[0-9]+)?|[\p{L}][\p{L}\p{M}\p{N}]*(?:_[\p{L}][\p{L}\p{M}\p{N}]*)*|[{}\[\]().,:_+'’×÷*/=\-]"""
)

private fun scan(source: String, aliases: Map<String, String>): List<Token> {
    val tokens = mutableListOf<Token>()
    val matcher = tokenPattern.matcher(source)
    var offset = 0
    var bytes = 0
    var line = 1
    var column = 1
    var lastCr = false
    fun advance(end: Int) {
        while (offset < end) {
            val code = source.codePointAt(offset)
            offset += Character.charCount(code)
            bytes += when { code < 128 -> 1; code < 2048 -> 2; code < 65536 -> 3; else -> 4 }
            when (code) {
                13 -> { line++; column = 1 }
                10 -> { if (!lastCr) line++; column = 1 }
                else -> column++
            }
            lastCr = code == 13
        }
    }
    if (source.startsWith('\uFEFF')) { advance(1); column = 1 }
    while (offset < source.length) {
        if (source[offset].isWhitespace()) {
            advance(offset + 1)
            continue
        }
        if (!matcher.region(offset, source.length).useTransparentBounds(true).lookingAt()) {
            throw CompileProblem(line, column, "Geçersiz veya desteklenmeyen simge: ${source[offset]}")
        }
        val raw = matcher.group()
        val start = offset
        val byte = bytes
        val row = line
        val col = column
        advance(matcher.end())
        if (raw.startsWith('#') || raw.startsWith("//")) continue
        val canonical = canonicalName(raw)
        val word = canonicalName(aliases[canonical] ?: canonical)
        tokens.add(Token(raw, if (word == "satir_oku" || word == "satır_oku") "satıroku" else word,
            Mark(byte, bytes, row, col, line, column), start))
    }
    tokens.add(Token("", "", Mark(bytes, bytes, line, column, line, column), offset))
    return tokens
}
