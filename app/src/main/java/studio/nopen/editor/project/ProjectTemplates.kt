package studio.nopen.editor.project

internal val nsDemoSource = """
    oluştur |Topla|: Tam Sayı a, Tam Sayı b {
        (a + b) tut.
    }
    oluştur |Mesaj|: "".
    Fiil oluştur |Selamla|: { Mesaj: "Merhaba, Nopen!". }
    oluştur |Ekran|: { Başlık: "NSDemo". }

    oluştur |Sayaç|: 0.
    Tam Sayı oluştur |X|: 5.
    Sayaç: Sayaç, X >> Topla.
    Sayaç tut.
    Sayaç: Yazı "on".
    Sayaç tut.

    30, 12 ile Topla tut.
    Selamla.
    Mesaj tut.
    Ekran: Fiil { Mesaj: "Ekran hazır.". }
    Ekran.
    Mesaj tut.
""".trimIndent() + "\n"

internal data class BclExample(val title: String, val name: String, val source: String)

internal val bclExamples = listOf(
    BclExample("JSON, Sözlük ve Türkçe Metin", "JSON Sözlük", """
        Belge: "{\"ad\":\"ışık\"}" ile JSON'daki Ayrıştır.
        Ad: Belge, "ad" >> JSON'daki Alan.
        Alan: Koleksiyon'daki Sözlük'teki Oluştur.
        Alan, "renk", Ad >> Koleksiyon'daki Sözlük'teki Koy.
        Seçilen: Alan, "renk" >> Koleksiyon'daki Sözlük'teki Al.
        Sonuç: Seçilen >> Metin'deki Büyük Harf.
        Sonuç tut.
        Alan >> Koleksiyon'daki Kapat.
        Belge >> JSON'daki Kapat.
    """.trimIndent() + "\n"),
    BclExample("Gzip, ZIP ve Desen", "Arşiv Desen", """
        Saat: Ölçüm'deki Kronometre Başlat.
        Kaynak: "kod=NPA; sonuç=geçti" >> Bayt'taki Metinden.
        Paket: Kaynak >> Sıkıştırma'daki Gzip Sıkıştır.
        Açılan: Paket, 512 ile Sıkıştırma'daki Gzip Aç.
        Arşiv: Sıkıştırma'daki Zip Oluştur.
        Arşiv, "rapor.txt", Açılan >> Sıkıştırma'daki Zip Ekle.
        Zip: Arşiv >> Sıkıştırma'daki Zip Yaz.
        Okuyucu: Zip >> Sıkıştırma'daki Zip Aç.
        Alınan: Okuyucu, "rapor.txt", 512 >> Sıkıştırma'daki Zip Oku.
        Metin Değeri: Alınan >> Bayt'taki Metne.
        Kural: "^kod=[A-Z]{3}; " >> Desen'deki Derle.
        Sonuç: Kural, Metin Değeri, "" ile Desen'deki Değiştir.
        Sonuç tut.
        Geçen: Saat >> Ölçüm'deki Geçen Mikrosaniye.
        Geçen tut.
    """.trimIndent() + "\n"),
)

internal val api35Examples = listOf(
    BclExample("HTTP/WebSocket İstemci (API 3.5)", "Ağ İstemci", """
        // NopenOS API 3.5 — Güvenli HTTPS ve RFC 6455 WebSocket istemci şablonu
        // Çalıştırırken os:ag izni için alan adı:port kuralı (ör. httpbin.org:443) istenir.
        Oturum: Ağ Yetkisi >> Ağ'daki Aç.
        İstek: Oturum, "GET", "https://httpbin.org/get" >> HTTP'deki İstek Oluştur.
        İstek, "Accept", "application/json" >> HTTP'deki Başlık Ekle.
        İstek, 10000 >> HTTP'deki Zaman Aşımı Ayarla.
        Yanıt: İstek >> HTTP'deki Gönder.
        Kod: Yanıt >> HTTP'deki Durum Kodu.
        Kod tut.
        Gövde: Yanıt >> HTTP'deki Gövde.
        Gövde tut.
        Yanıt >> HTTP'deki Kapat.
        İstek >> HTTP'deki Kapat.
        Oturum >> Ağ'daki Kapat.
    """.trimIndent() + "\n"),
    BclExample("Topluyo Bot Şablonu (v0.3.0)", "Topluyo Bot", """
        // Topluyo Bot SDK v0.3.0 — 10 Satırlık Hızlı Bot Şablonu
        // Kütüphaneler sekmesinden topluyo-bot (.nbl) paketini projeye ekleyin.
        Topluyo'yu Temel Al.

        Bot: "TOPLUYO BOT TOKEN" >> Başlat.
        {
            Komut: Bot >> Komut Bekle.
            Ad: Komut, "ad" >> Metin Al.
            Ad = "durum" ise { Bot, "Aktifim! NopenScript ile çalışıyorum." >> Yanıtla. }
            Ad = "kapat" ise { Bot >> Durdur. }
            (Bot >> Aktif Mi) = 1 ise tekrarla.
        }
    """.trimIndent() + "\n"),
)
