package studio.nopen.editor.editor

import android.content.Context
import org.json.JSONObject
import java.util.Locale

internal data class CompletionItem(
    val label: String,
    val insertText: String,
    val detail: String,
    val source: String,
)

internal object SdkCatalog {
    const val CURRENT_OS_API = "3.5"
    private val tr = Locale.forLanguageTag("tr")

    data class VerbDescriptor(val provider: String, val alias: String, val symbol: String)

    /** Built-in API 3.5 os.ag (34 verbs) + policy descriptors always available for completion/highlighting. */
    val networkVerbs: List<VerbDescriptor> = listOf(
        VerbDescriptor("os.ag", "Ağ.Aç", "ağaç"),
        VerbDescriptor("os.ag", "Ağ.Bağlan", "ağbağlan"),
        VerbDescriptor("os.ag", "Ağ.TLS Bağlan", "ağtlsbağlan"),
        VerbDescriptor("os.ag", "Ağ.Gönder", "ağgönder"),
        VerbDescriptor("os.ag", "Ağ.Bayt Gönder", "ağbaytgönder"),
        VerbDescriptor("os.ag", "Ağ.Al", "ağal"),
        VerbDescriptor("os.ag", "Ağ.Bayt Al", "ağbaytal"),
        VerbDescriptor("os.ag", "Ağ.Durum", "ağdurum"),
        VerbDescriptor("os.ag", "Ağ.UDP Aç", "ağudpaç"),
        VerbDescriptor("os.ag", "Ağ.UDP Gönder", "ağudpgönder"),
        VerbDescriptor("os.ag", "Ağ.UDP Al", "ağudpal"),
        VerbDescriptor("os.ag", "Ağ.Kapat", "ağkapat"),
        VerbDescriptor("os.ag", "HTTP.İstek Oluştur", "httpistekoluştur"),
        VerbDescriptor("os.ag", "HTTP.Başlık Ekle", "httpbaşlıkekle"),
        VerbDescriptor("os.ag", "HTTP.Gövde Ayarla", "httpgövdeayarla"),
        VerbDescriptor("os.ag", "HTTP.Bayt Gövde Ayarla", "httpbaytgövdeayarla"),
        VerbDescriptor("os.ag", "HTTP.Zaman Aşımı Ayarla", "httpzamanaşımıayarla"),
        VerbDescriptor("os.ag", "HTTP.Gönder", "httpgönder"),
        VerbDescriptor("os.ag", "HTTP.Durum Kodu", "httpdurumkodu"),
        VerbDescriptor("os.ag", "HTTP.Başlık Al", "httpbaşlıkal"),
        VerbDescriptor("os.ag", "HTTP.Başlıklar", "httpbaşlıklar"),
        VerbDescriptor("os.ag", "HTTP.Gövde", "httpgövde"),
        VerbDescriptor("os.ag", "HTTP.Bayt Gövde", "httpbaytgövde"),
        VerbDescriptor("os.ag", "HTTP.Sorgu Kodla", "httpsorgukodla"),
        VerbDescriptor("os.ag", "HTTP.Kapat", "httpkapat"),
        VerbDescriptor("os.ag", "WebSocket.Bağlan", "websocketbağlan"),
        VerbDescriptor("os.ag", "WebSocket.Metin Gönder", "websocketmetingönder"),
        VerbDescriptor("os.ag", "WebSocket.Bayt Gönder", "websocketbaytgönder"),
        VerbDescriptor("os.ag", "WebSocket.Ping Gönder", "websocketpinggönder"),
        VerbDescriptor("os.ag", "WebSocket.Bekle", "websocketbekle"),
        VerbDescriptor("os.ag", "WebSocket.Al", "websocketal"),
        VerbDescriptor("os.ag", "WebSocket.Bayt Al", "websocketbaytal"),
        VerbDescriptor("os.ag", "WebSocket.Kapat Kodu", "websocketkapatkodu"),
        VerbDescriptor("os.ag", "WebSocket.Kapat", "websocketkapat"),
    )

    val policyLabels: List<CompletionItem> = listOf(
        CompletionItem("Ağ Yetkisi", "Ağ Yetkisi", "os:ag yetki tanıtıcısı", "NopenOS 3.5"),
        CompletionItem("Konsol Yetkisi", "Konsol Yetkisi", "os:konsol yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Varlık Yetkisi", "Varlık Yetkisi", "os:assets yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Kayıt Yetkisi", "Kayıt Yetkisi", "os:save yetki tanıtıcısı", "NopenOS 1"),
        CompletionItem("Rastgele Yetkisi", "Rastgele Yetkisi", "os:kripto yetki tanıtıcısı", "NopenOS 2A"),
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
        context.assets.open("nopen-sdk/api35.editor.json").bufferedReader().use {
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
                source = "SDK 3.5",
            )
        } + policyLabels

    /** Converts `HTTP.Gönder` -> `HTTP'deki Gönder`, `Ağ.Aç` -> `Ağ'daki Aç`, `WebSocket.Bağlan` -> `WebSocket'teki Bağlan`. */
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

    /** Converts `Topluyo` -> `Topluyo'yu Temel Al.`, `HTTP` -> `HTTP'yi Temel Al.`, `WebSocket` -> `WebSocket'i Temel Al.`. */
    fun toTurkishTemelAl(moduleName: String): String =
        "$moduleName${accusativeSuffix(moduleName)} Temel Al."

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

    private fun accusativeSuffix(word: String): String {
        val lower = word.lowercase(tr)
        val lastVowel = lower.lastOrNull { it in "aeıioöuü" } ?: return "'yi"
        val lastChar = lower.lastOrNull() ?: return "'ı"
        val buffer = if (lastChar in "aeıioöuü") "y" else ""
        val vowel = when (lastVowel) {
            'a', 'ı' -> "ı"
            'e', 'i' -> "i"
            'o', 'u' -> "u"
            'ö', 'ü' -> "ü"
            else -> "i"
        }
        return "'$buffer$vowel"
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
        return PrefixMatch(start, text.subSequence(start, safeCursor).toString())
    }

    fun suggest(
        text: CharSequence,
        cursor: Int,
        sdkItems: List<CompletionItem>,
        packageExports: List<CompletionItem> = emptyList(),
        limit: Int = 12,
    ): List<CompletionItem> {
        val prefix = extractPrefix(text, cursor)
        val query = prefix.query.trim()
        if (query.isEmpty()) return emptyList()
        val normalized = normalizeQuery(query)
        val all = (packageExports + sdkItems).distinctBy { it.label }
        val scored = all.mapNotNull { item ->
            val labelNorm = normalizeQuery(item.label)
            val insertNorm = normalizeQuery(item.insertText)
            val tailNorm = normalizeQuery(item.label.substringAfterLast('.'))
            val isTemelAl = item.insertText.endsWith("Temel Al.")
            val rank = when {
                isTemelAl && "." !in normalized && labelNorm.startsWith(normalized) -> -1
                labelNorm.startsWith(normalized) -> 0
                insertNorm.startsWith(normalized) -> 1
                tailNorm.startsWith(normalized) -> 2
                labelNorm.contains(normalized) || insertNorm.contains(normalized) -> 3
                else -> return@mapNotNull null
            }
            rank to item
        }
        return scored
            .sortedWith(compareBy<Pair<Int, CompletionItem>>({ it.first }, { it.second.label.length }, { it.second.label }))
            .take(limit)
            .map { it.second }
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
