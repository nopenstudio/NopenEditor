package studio.nopen.editor.project

internal val nsDemoSource = """
    oluştur |Topla|: Tam Sayı a, Tam Sayı b {
        (a + b) tut.
    }
    oluştur |Mesaj|: "".
    Fiil oluştur |Selamla|: { Mesaj: "Merhaba, Nopen!". }
    oluştur |Ekran|: { Başlık: "NSDemo". }

    oluştur |Sayac|: 0.
    Tam Sayı oluştur |X|: 5.
    Sayac: Sayac, X >> Topla.
    Sayac tut.
    Sayac: Yazı "on".
    Sayac tut.

    30, 12 ile Topla tut.
    Selamla.
    Mesaj tut.
    Ekran: Fiil { Mesaj: "Ekran hazır.". }
    Ekran.
    Mesaj tut.
""".trimIndent() + "\n"

internal data class BclExample(val title: String, val name: String, val source: String)

internal val bclExamples = listOf(
    BclExample("JSON, Sözlük ve Türkçe Metin", "JSONSozluk", """
        Belge: "{\"ad\":\"ışık\"}" ile JSON'daki Ayrıştır.
        Ad: Belge, "ad" >> JSON'daki Alan.
        Alan: Koleksiyon'daki Sözlük'teki Oluştur.
        Alan, "renk", Ad >> Koleksiyon'daki Sözlük'teki Koy.
        Seçilen: Alan, "renk" >> Koleksiyon'daki Sözlük'teki Al.
        Sonuç: Seçilen >> Metin'deki BüyükHarf.
        Sonuç tut.
        Alan >> Koleksiyon'daki Kapat.
        Belge >> JSON'daki Kapat.
    """.trimIndent() + "\n"),
    BclExample("Gzip, ZIP ve Desen", "ArsivDesen", """
        Saat: Ölçüm'deki KronometreBaşlat.
        Kaynak: "kod=NPA; sonuç=geçti" >> Bayt'taki Metinden.
        Paket: Kaynak >> Sıkıştırma'daki GzipSıkıştır.
        Açılan: Paket, 512 ile Sıkıştırma'daki GzipAç.
        Arşiv: Sıkıştırma'daki ZipOluştur.
        Arşiv, "rapor.txt", Açılan >> Sıkıştırma'daki ZipEkle.
        Zip: Arşiv >> Sıkıştırma'daki ZipYaz.
        Okuyucu: Zip >> Sıkıştırma'daki ZipAç.
        Alınan: Okuyucu, "rapor.txt", 512 >> Sıkıştırma'daki ZipOku.
        Metin Değeri: Alınan >> Bayt'taki Metne.
        Kural: "^kod=[A-Z]{3}; " >> Desen'deki Derle.
        Sonuç: Kural, Metin Değeri, "" ile Desen'deki Değiştir.
        Sonuç tut.
        Geçen: Saat >> Ölçüm'deki GeçenMikrosaniye.
        Geçen tut.
    """.trimIndent() + "\n"),
)

internal val api35Examples = listOf(
    BclExample("HTTP/WebSocket İstemci (API 3.5)", "AgIstemci", """
        // NopenOS API 3.5 — Güvenli HTTPS ve RFC 6455 WebSocket istemci şablonu
        // Çalıştırırken os:ag izni için alan adı:port kuralı (ör. httpbin.org:443) istenir.
        Oturum: Ağ Yetkisi >> Ağ'daki Aç.
        İstek: Oturum, "GET", "https://httpbin.org/get" >> HTTP'deki İstekOluştur.
        İstek, "Accept", "application/json" >> HTTP'deki BaşlıkEkle.
        İstek, 10000 >> HTTP'deki ZamanAşımıAyarla.
        Yanıt: İstek >> HTTP'deki Gönder.
        Kod: Yanıt >> HTTP'deki DurumKodu.
        Kod tut.
        Gövde: Yanıt >> HTTP'deki Gövde.
        Gövde tut.
        Yanıt >> HTTP'deki Kapat.
        İstek >> HTTP'deki Kapat.
        Oturum >> Ağ'daki Kapat.
    """.trimIndent() + "\n"),
    BclExample("Topluyo Bot Şablonu (API 3.5)", "TopluyoBot", """
        // Topluyo Bot SDK v0.2.1 Şablonu (API 3.5 + Temel Al)
        // Kütüphaneler sekmesinden `topluyo-bot` (.nbl) paketini projeye ekleyin.
        // Çalıştırırken `topluyo.com:443` için os:ag iznini onaylayın.
        Topluyo'yu Temel Al.

        Token Anahtarı: Topluyo'daki Token Adı.
        Token: "TOPLUYO_BOT_TOKEN".
        Oturum: Token >> Oturum Aç.
        Bağlandı: Oturum, 5000 >> Bağlan.
        Bağlandı = 0 ise {
            (Oturum >> Son Hata) tut.
            Oturum >> Kapat.
        }
        Bağlandı = 1 ise {
            "BAGLANDI" tut.
            Olay: Oturum, 5000 >> Olay Al.
            Tür: Olay, "tur" >> Metin Al.
            Tür tut.
            Olay >> Kayıt Kapat.
            Oturum >> Kapat.
        }
    """.trimIndent() + "\n"),
)

