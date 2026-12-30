package studio.nopen.editor.editor

import android.content.Context
import org.json.JSONObject
import java.util.Locale

internal data class CompletionItem(
    val label: String,
    val insertText: String,
    val detail: String,
    val source: String,
    val owner: String? = null,
)

internal object SdkCatalog {
    const val CURRENT_OS_API = "4.0"
    private val tr = Locale.forLanguageTag("tr")

    data class VerbDescriptor(val provider: String, val alias: String, val symbol: String)

    /** Built-in NopenOS API 4 os.ag (34 short v2 verbs) fallback for completion/highlighting. */
    val networkVerbs: List<VerbDescriptor> = listOf(
        VerbDescriptor("os.ag", "Ağ.al", "ağ al"),
        VerbDescriptor("os.ag", "Ağ.aç", "ağ aç"),
        VerbDescriptor("os.ag", "Ağ.bayt al", "ağ bayt al"),
        VerbDescriptor("os.ag", "Ağ.bayt gönder", "ağ bayt gönder"),
        VerbDescriptor("os.ag", "Ağ.bağlan", "ağ bağlan"),
        VerbDescriptor("os.ag", "Ağ.durum", "ağ durum"),
        VerbDescriptor("os.ag", "Ağ.gönder", "ağ gönder"),
        VerbDescriptor("os.ag", "Ağ.kapat", "ağ kapat"),
        VerbDescriptor("os.ag", "Ağ.tls bağlan", "ağ tls bağlan"),
        VerbDescriptor("os.ag", "Ağ.udp al", "ağ udp al"),
        VerbDescriptor("os.ag", "Ağ.udp aç", "ağ udp aç"),
        VerbDescriptor("os.ag", "Ağ.udp gönder", "ağ udp gönder"),
        VerbDescriptor("os.ag", "HTTP.bayt", "http bayt"),
        VerbDescriptor("os.ag", "HTTP.bayt yaz", "http bayt yaz"),
        VerbDescriptor("os.ag", "HTTP.başlık", "http başlık"),
        VerbDescriptor("os.ag", "HTTP.başlık yaz", "http başlık yaz"),
        VerbDescriptor("os.ag", "HTTP.başlıklar", "http başlıklar"),
        VerbDescriptor("os.ag", "HTTP.durum", "http durum"),
        VerbDescriptor("os.ag", "HTTP.gönder", "http gönder"),
        VerbDescriptor("os.ag", "HTTP.gövde", "http gövde"),
        VerbDescriptor("os.ag", "HTTP.gövde yaz", "http gövde yaz"),
        VerbDescriptor("os.ag", "HTTP.istek", "http istek"),
        VerbDescriptor("os.ag", "HTTP.kapat", "http kapat"),
        VerbDescriptor("os.ag", "HTTP.sorgu kodla", "http sorgu kodla"),
        VerbDescriptor("os.ag", "HTTP.süre", "http süre"),
        VerbDescriptor("os.ag", "WebSocket.al", "websocket al"),
        VerbDescriptor("os.ag", "WebSocket.bayt al", "websocket bayt al"),
        VerbDescriptor("os.ag", "WebSocket.bayt gönder", "websocket bayt gönder"),
        VerbDescriptor("os.ag", "WebSocket.bağlan", "websocket bağlan"),
        VerbDescriptor("os.ag", "WebSocket.bekle", "websocket bekle"),
        VerbDescriptor("os.ag", "WebSocket.gönder", "websocket gönder"),
        VerbDescriptor("os.ag", "WebSocket.kapanış", "websocket kapanış"),
        VerbDescriptor("os.ag", "WebSocket.kapat", "websocket kapat"),
        VerbDescriptor("os.ag", "WebSocket.yokla", "websocket yokla"),
    )

    val policyLabels: List<CompletionItem> = listOf(
        CompletionItem("Ağ Yetkisi", "Ağ Yetkisi", "os:ag yetki tanıtıcısı", "NopenOS 3.5"),
        CompletionItem("Konsol Yetkisi", "Konsol Yetkisi", "os:konsol yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Varlık Yetkisi", "Varlık Yetkisi", "os:assets yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Kayıt Yetkisi", "Kayıt Yetkisi", "os:save yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Rastgele Yetkisi", "Rastgele Yetkisi", "os:kripto yetki tanıtıcısı", "NopenOS 2A"),
        CompletionItem("Dizin Yetkisi", "Dizin Yetkisi", "os:dosya sistemi yetki tanıtıcısı", "NopenOS 4"),
        CompletionItem("Süreç Yetkisi", "Süreç Yetkisi", "os:süreç yetki tanıtıcısı", "NopenOS 4"),
        CompletionItem("Uçbirim Yetkisi", "Uçbirim Yetkisi", "os:uçbirim yetki tanıtıcısı", "NopenOS 4"),
        CompletionItem("Üs Yetkisi", "Üs Yetkisi", "os:üs yetki tanıtıcısı", "NopenOS 4"),
    )

    /** Built-in arayüz.nbl UI templates (zero forbidden terms). */
    val uiTemplateItems: List<CompletionItem> = listOf(
        CompletionItem("arayüz (kat)", "kat \"arayüz\".", "arayüz.nbl bileşen şablonlarını kapsam içine katar", "arayüz.nbl"),
        CompletionItem("Pencere (Şablon)", "Pencere oluştur ", "şablon · ana uygulama penceresi", "arayüz.nbl"),
        CompletionItem("Kart (Şablon)", "Kart oluştur ", "şablon · çerçeveli içerik kartı", "arayüz.nbl"),
        CompletionItem("Düğme (Şablon)", "Düğme oluştur ", "şablon · tıklanabilir arayüz düğmesi", "arayüz.nbl"),
        CompletionItem("Sütun (Şablon)", "Sütun oluştur ", "şablon · dikey düzen kapsayıcısı", "arayüz.nbl"),
        CompletionItem("Satır (Şablon)", "Satır oluştur ", "şablon · yatay düzen kapsayıcısı", "arayüz.nbl"),
        CompletionItem("Başlık (Şablon)", "Başlık oluştur ", "şablon · bölüm başlığı", "arayüz.nbl"),
        CompletionItem("Metin (Şablon)", "Metin oluştur ", "şablon · metin etiketi", "arayüz.nbl"),
        CompletionItem("Girdi (Şablon)", "Girdi oluştur ", "şablon · metin giriş alanı", "arayüz.nbl"),
        CompletionItem("Liste (Şablon)", "Liste oluştur ", "şablon · kaydırılabilir öğe listesi", "arayüz.nbl"),
    )

    fun parseCatalogJson(rawJson: String): List<VerbDescriptor> {
        val root = JSONObject(rawJson)
        val providers = root.getJSONObject("providers")
        return buildList {
            for (provider in providers.keys().asSequence().sorted()) {
                val arr = providers.getJSONArray(provider)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(VerbDescriptor(provider, obj.getString("alias"), obj.getString("symbol")))
                }
            }
        }
    }

    fun loadFromAssets(context: Context): List<VerbDescriptor> = runCatching {
        context.assets.open("nopen-sdk/api4.editor.json").bufferedReader().use {
            parseCatalogJson(it.readText())
        }
    }.getOrElse { networkVerbs }

    fun toCompletionItems(verbs: List<VerbDescriptor>): List<CompletionItem> =
        verbs.map { verb ->
            val callForm = toTurkishCallForm(verb.alias)
            CompletionItem(
                label = verb.alias,
                insertText = callForm,
                detail = verb.provider,
                source = "SDK 4.0",
            )
        } + policyLabels + uiTemplateItems

    /** Converts `HTTP.gönder` -> `HTTP'deki gönder`, `Ağ.aç` -> `Ağ'daki aç`, `WebSocket.bağlan` -> `WebSocket'teki bağlan`. */
    fun toTurkishCallForm(alias: String): String {
        val parts = alias.split('.')
        if (parts.size < 2) return alias
        val sb = StringBuilder()
        for (i in 0 until parts.size - 1) {
            if (i > 0) sb.append(' ')
            sb.append(parts[i]).append(locativeSuffix(parts[i]))
        }
        sb.append(' ').append(parts.last())
        return sb.toString()
    }

    /** Returns NopenScript v2 canonical library import directive `kat "<module>".`. */
    fun toTurkishKat(moduleName: String): String =
        "kat \"${moduleName.trim().lowercase(tr)}\"."

    private fun locativeSuffix(word: String): String {
        val lower = word.lowercase(tr)
        val lastVowel = lower.lastOrNull { it in "aeıioöuü" }
        if (lastVowel == null) return "'deki"
        val lastChar = lower.lastOrNull() ?: return "'daki"
        val hard = lastChar in "fstkçşhp"
        val front = lastVowel in "eiöü"
        val consonant = if (hard) "t" else "d"
        val vowel = if (front) "e" else "a"
        return "'${consonant}${vowel}ki"
    }
}

internal object CodeCompletion {
    private val tr = Locale.forLanguageTag("tr")

    data class PrefixMatch(val start: Int, val query: String)

    fun extractPrefix(text: CharSequence, cursor: Int): PrefixMatch {
        val safeCursor = cursor.coerceIn(0, text.length)
        var start = safeCursor
        while (start > 0) {
            val ch = text[start - 1]
            if (ch.isLetterOrDigit() || ch == '_' || ch == '.' || ch == '\'' || ch == '’') {
                start--
            } else {
                break
            }
        }
        // After a call operator, replace the complete multiword prefix.
        val lineStart = text.lastIndexOf('\n', safeCursor - 1) + 1
        val line = text.subSequence(lineStart, safeCursor)
        val tokens = NopenSyntax.tokenize(line)
        val call = tokens.lastOrNull { token ->
            when (token.kind) {
                NopenSyntax.Kind.OPERATOR -> line.subSequence(token.start, token.end).toString() == ">>"
                NopenSyntax.Kind.KEYWORD -> line.subSequence(token.start, token.end).toString() == "ile"
                else -> false
            }
        }
        if (call != null) {
            val phrase = line.subSequence(call.end, line.length)
            if (phrase.all { it.isLetterOrDigit() || it.isWhitespace() || it in "._'’" }) {
                start = lineStart + call.end + (phrase.length - phrase.trimStart().length)
            }
        }
        return PrefixMatch(start, text.subSequence(start, safeCursor).toString())
    }

    data class IndexedItem(
        val item: CompletionItem,
        val label: String,
        val insertion: String,
        val tail: String,
        val owner: String?,
    )

    fun index(items: List<CompletionItem>): List<IndexedItem> = items.distinctBy { it.label to it.owner }.map {
        IndexedItem(it, normalizeQuery(it.label), normalizeQuery(it.insertText),
            normalizeQuery(it.label.substringAfterLast('.')), it.owner?.let(::normalizeQuery))
    }

    fun suggest(
        text: CharSequence,
        cursor: Int,
        sdkItems: List<CompletionItem>,
        packageExports: List<CompletionItem> = emptyList(),
        limit: Int = 12,
        context: List<String> = emptyList(),
        symbols: List<CompletionItem> = emptyList(),
    ): List<CompletionItem> = suggestIndexed(text, cursor, index(packageExports + sdkItems), limit, context, symbols)

    fun suggestIndexed(
        text: CharSequence,
        cursor: Int,
        indexed: List<IndexedItem>,
        limit: Int,
        context: List<String>,
        symbols: List<CompletionItem>,
    ): List<CompletionItem> {
        val prefix = extractPrefix(text, cursor)
        val query = prefix.query.trim()
        val normalized = normalizeQuery(query)
        val scoped = context.map(::normalizeQuery)
        val explicitOwner = normalized.substringBeforeLast('.', "")
        if (query.isEmpty() && scoped.isEmpty()) return emptyList()
        val all = index(symbols) + indexed
        val localSymbols = symbols.toSet()
        val scored = all.mapNotNull { entry ->
            val item = entry.item
            val owner = entry.owner
            val contextRank = if (owner == null) scoped.size else scoped.indexOf(owner)
            if (owner != null && contextRank == -1 && !(explicitOwner.isNotEmpty() && owner.startsWith(explicitOwner))) {
                return@mapNotNull null
            }
            if (query.isEmpty() && owner == null && item !in localSymbols) return@mapNotNull null
            val labelNorm = entry.label
            val insertNorm = entry.insertion
            val tailNorm = entry.tail
            val rank = when {
                item.insertText.startsWith("kat \"") && "." !in normalized && labelNorm.startsWith(normalized) -> -2
                item.label.endsWith("(Şablon)") && "." !in normalized && labelNorm.startsWith(normalized) -> -1
                labelNorm.startsWith(normalized) -> 0
                insertNorm.startsWith(normalized) -> 1
                tailNorm.startsWith(normalized) -> 2
                labelNorm.contains(normalized) || insertNorm.contains(normalized) -> 3
                else -> return@mapNotNull null
            }
            Triple(if (contextRank == -1) 0 else contextRank, rank, item)
        }
        return scored.sortedWith(compareBy({ it.first }, { it.second }, { it.third.label.length }, { it.third.label }))
            .distinctBy { it.third.insertText }
            .take(limit)
            .map { it.third }
    }

    private fun normalizeQuery(value: String): String = value
        .replace('’', '\'')
        .replace("'daki", ".")
        .replace("'deki", ".")
        .replace("'taki", ".")
        .replace("'teki", ".")
        .replace(" ", "")
        .lowercase(tr)
}
