package studio.nopen.editor.project

internal val nsDemoSource = """
    Fiil oluştur |topla|: Tam İlk, Tam İkinci {
        (İlk + İkinci) tut.
    }
    Yazı oluştur |Mesaj|: "".
    Fiil oluştur |selamla|: { Mesaj: "Merhaba, Nopen!". }
    Nesne oluştur |Ekran|: { Başlık: "NSDemo". }

    Tam oluştur |Sayaç|: 0.
    Tam oluştur |Ek|: 5.
    Sayaç: Sayaç, Ek >> topla.
    Sayaç tut.
    Yazı oluştur |Etiket|: "on".
    Etiket tut.

    30, 12 ile topla tut.
    selamla.
    Mesaj tut.
    Ekran: Fiil { Mesaj: "Ekran hazır.". }
    Ekran.
    Mesaj tut.
""".trimIndent() + "\n"

internal data class BclExample(val title: String, val name: String, val source: String)

internal val bclExamples = listOf(
    BclExample("JSON, Sözlük ve Türkçe Metin", "JSON Sözlük", """
        Belge: "{\"ad\":\"ışık\"}" ile JSON'daki ayrıştır.
        Ad: Belge, "ad" >> JSON'daki alan.
        Alan: >> Koleksiyon'daki Sözlük'teki kur.
        Alan, "renk", Ad >> Koleksiyon'daki Sözlük'teki koy.
        Seçilen: Alan, "renk" >> Koleksiyon'daki Sözlük'teki al.
        Sonuç: Seçilen >> Metin'deki büyüt.
        Sonuç tut.
        Alan >> Koleksiyon'daki kapat.
        Belge >> JSON'daki kapat.
    """.trimIndent() + "\n"),
    BclExample("Gzip, ZIP ve Desen", "Arşiv Desen", """
        Ölçüm: >> Saat'teki başlat.
        Kaynak: "kod=NPA; sonuç=geçti" >> Bayt'taki metinden.
        Paket: Kaynak >> Sıkıştırma'daki gzip.
        Açılan: Paket, 512 ile Sıkıştırma'daki gzip aç.
        Arşiv: >> Sıkıştırma'daki zip kur.
        Arşiv, "rapor.txt", Açılan >> Sıkıştırma'daki zip ekle.
        Zip: Arşiv >> Sıkıştırma'daki zip yaz.
        Okuyucu: Zip >> Sıkıştırma'daki zip aç.
        Alınan: Okuyucu, "rapor.txt", 512 >> Sıkıştırma'daki zip oku.
        Metin Değeri: Alınan >> Bayt'taki metne.
        Kural: "^kod=[A-Z]{3}; " >> Desen'deki derle.
        Sonuç: Kural, Metin Değeri, "" ile Desen'deki değiştir.
        Sonuç tut.
        Geçen: Ölçüm >> Saat'teki ölçümü al.
        Geçen tut.
    """.trimIndent() + "\n"),
)

internal val api35Examples = listOf(
    BclExample("HTTP/WebSocket İstemci (API 4)", "Ağ İstemci", """
        // NopenOS API 4 — Güvenli HTTPS ve RFC 6455 WebSocket istemci şablonu
        // Çalıştırırken os:ag izni için alan adı:port kuralı (ör. httpbin.org:443) istenir.
        Oturum: Ağ Yetkisi >> Ağ'daki aç.
        İstek: Oturum, "GET", "https://httpbin.org/get" >> HTTP'deki istek.
        İstek, "Accept", "application/json" >> HTTP'deki başlık yaz.
        İstek, 10000 >> HTTP'deki süre.
        Yanıt: İstek >> HTTP'deki gönder.
        Kod: Yanıt >> HTTP'deki durum.
        Kod tut.
        Gövde: Yanıt >> HTTP'deki gövde.
        Gövde tut.
        Yanıt >> HTTP'deki kapat.
        İstek >> HTTP'deki kapat.
        Oturum >> Ağ'daki kapat.
    """.trimIndent() + "\n"),
    BclExample("Topluyo Bot v2 Şablonu", "Topluyo Bot", """
        // Topluyo Bot v2 — Lisans: MIT (LICENSES/MIT.txt)
        // Kütüphaneler sekmesinden topluyo-bot (2.0.0) paketini projeye ekleyin.
        kat "topluyo".

        Bot oluştur Yankı Bot: {
            "TOPLUYO BOT ANAHTARI" >> anahtar.
            "!" >> önek. 1 >> yeniden bağlan. 30 >> kalp atışı.
            Fiil oluştur hazır: { "BAĞLANDI" >> yaz. }
            Komut oluştur Durum: {
                "Bot durumunu gösterir" >> açıklama.
                Fiil oluştur çalış: { "Aktifim! NopenScript v2." >> bu'daki yanıtla. }
            }
            { Olay: adım. Olay = "hazır" ise { hazır. } (Kutu, "durum" >> Durum'daki uygun mu) = 1 ise { Durum'daki çalış. } (aktif mi) = 1 ise tekrarla. }
        }
    """.trimIndent() + "\n"),
    BclExample("Arayüz Pencere Şablonu (arayüz.nbl)", "Arayüz Pencere", """
        // NopenEngine arayüz.nbl deklaratif pencere şablonu
        kat "arayüz".

        Pencere oluştur Ana Ekran: {
            Karbon Tema >> tema.
            "Nopen Studio" >> metin.
            Sütun oluştur Gövde: {
                16 >> boşluk.
                Kart oluştur Bilgi Kartı: {
                    "Hoş geldiniz" >> metin.
                    Düğme oluştur Başlat Düğmesi: {
                        "Başlat" >> metin.
                        Birincil >> rol.
                        Fiil oluştur tıkla: { "Başlatıldı" >> bu'daki metin. }
                    }
                }
            }
        }
    """.trimIndent() + "\n"),
    BclExample("Mobil Arayüz ve Bildirim", "Mobil Arayüz ve Bildirim", """
        kat "arayüz".
        kat "bildirim".

        Pencere oluştur Ana Ekran: {
            Karbon Tema >> tema.
            "Mobil Arayüz" >> metin.
            Düğme oluştur Bildirim Düğmesi: {
                "Bildirim gönder" >> metin.
                Birincil >> rol.
                Fiil oluştur tıkla: {
                    Sonuç: "Nopen", "Bildirim hazır.", "Örnek", "örnek", 0, 0 >> Bildirim'deki gönder.
                    Sonuç = 1 ise { "Bildirim gönderildi" >> bu'daki metin. }
                    Sonuç = 0 ise { "Bildirim izni gerekli" >> bu'daki metin. }
                }
            }
        }
    """.trimIndent() + "\n"),
)
