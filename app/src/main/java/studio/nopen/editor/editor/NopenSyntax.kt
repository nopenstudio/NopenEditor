package studio.nopen.editor.editor

import studio.nopen.editor.compiler.canonicalName

internal object NopenSyntax {
    enum class Kind { KEYWORD, BOOLEAN, TYPE, COMMENT, STRING, SUFFIX, SDK }
    data class Token(val start: Int, val end: Int, val kind: Kind)

    private val keywords = setOf(
        "oluştur", "fiil", "Fiil", "ise", "tekrarla", "tut", "değil", "ile", "bu",
        "sil", "satıroku", "yazdır", "sayıyazdır", "yazıyaçevir", ">>",
    )
    private val booleans = setOf("Doğru", "Yanlış")
    private val types = setOf("Byte", "Karakter", "Yazı", "Komut", "Liste", "Nesne")
    private val networkSdkSymbols = setOf(
        "Ağ", "HTTP", "WebSocket",
        "Aç", "Bağlan", "TLSBağlan", "Gönder", "BaytGönder", "Al", "BaytAl",
        "Durum", "UDPAç", "UDPGönder", "UDPAl", "Kapat",
        "İstekOluştur", "BaşlıkEkle", "GövdeAyarla", "BaytGövdeAyarla",
        "ZamanAşımıAyarla", "DurumKodu", "BaşlıkAl", "Başlıklar", "Gövde",
        "BaytGövde", "SorguKodla", "MetinGönder", "PingGönder", "Bekle", "KapatKodu",
    )
    private val pattern = Regex(
        """(?<comment>(?:#|//)[^\r\n]*)|(?<string>"(?:\\[^\r\n]|[^"\\\r\n])*+(?:"|\\)?)|""" +
            """(?<suffix>['’](?:ndaki|ndeki|daki|deki|taki|teki|ndan|nden|dan|den|tan|ten|nın|nin|nun|nün|ın|in|un|ün|ya|ye|yı|yi|yu|yü|nı|ni|nu|nü|a|e|ı|i|u|ü)(?!['\p{L}\p{M}\p{N}_]))|""" +
            """(?<temelal>(?<![\p{L}\p{M}\p{N}_])[Tt][Ee][Mm][Ee][Ll][\t ]+[Aa][Ll](?!['’\p{L}\p{M}\p{N}_]))|""" +
            """(?<type>(?<![\p{L}\p{M}\p{N}_])(?:Tam|Ondalıklı)[\t ]+Sayı(?![\p{L}\p{M}\p{N}_]))|""" +
            """(?<policy>(?<![\p{L}\p{M}\p{N}_])(?:Ağ|Konsol|Varlık|Kayıt|Rastgele)[\t ]+Yetkisi(?![\p{L}\p{M}\p{N}_]))|""" +
            """>>|[\p{L}\p{M}\p{N}_]+"""
    )

    fun tokenize(
        text: CharSequence,
        aliases: Set<String> = emptySet(),
        extraSymbols: Set<String> = emptySet(),
    ): List<Token> = buildList {
        val extraWords = if (extraSymbols.isEmpty()) emptySet() else buildSet {
            for (sym in extraSymbols) {
                add(sym)
                sym.split(' ', '\t').filter { it.isNotEmpty() }.forEach { add(it) }
            }
        }
        for (match in pattern.findAll(text)) {
            val kind = when {
                match.groups["comment"] != null -> Kind.COMMENT
                match.groups["string"] != null -> Kind.STRING
                match.groups["suffix"] != null -> Kind.SUFFIX
                match.groups["temelal"] != null -> Kind.KEYWORD
                match.groups["policy"] != null -> Kind.SDK
                match.value in keywords || aliases.isNotEmpty() && canonicalName(match.value) in aliases -> Kind.KEYWORD
                match.value in booleans -> Kind.BOOLEAN
                match.groups["type"] != null || match.value in types -> Kind.TYPE
                match.value in networkSdkSymbols || (extraWords.isNotEmpty() && match.value in extraWords) -> Kind.SDK
                else -> continue
            }
            add(Token(match.range.first, match.range.last + 1, kind))
        }
    }
}
