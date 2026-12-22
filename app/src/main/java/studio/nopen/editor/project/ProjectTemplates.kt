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
