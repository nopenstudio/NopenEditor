package studio.nopen.editor.compiler

internal data class Lesson(
    val title: String,
    val objective: String,
    val source: String,
    val expected: String,
    val exercise: String,
    val table: String = "",
    val input: String? = null,
)

internal val lessons = listOf(
    Lesson("İlk program", "Bir metni konsola yaz ve .app çıktısını tanı.",
        """ "Merhaba, Nopen!" >> yaz. """.trim(), "Merhaba, Nopen!",
        "Mesajı kendi adını içerecek şekilde değiştir. Derle ve Runtime’da aç."),
    Lesson("Saf veri ve işlemler", "İsimli veri oluştur, sayıları topla ve sonucu göster.",
        """
        Başlangıç Puanı: 12.
        Bonus: 8.
        Toplam: Başlangıç Puanı + Bonus.
        Toplam tut.
        """.trimIndent(), "20", "Bonus değerini 13 yap. Sonuç 25 olmalı."),
    Lesson("Koşullar", "Bir koşul doğru olduğunda bir blok yürüt.",
        """
        Devam: Doğru.
        Devam ise {
            "Koşul doğru" tut.
        }
        """.trimIndent(), "Koşul doğru", "Devam değerini Yanlış yap. Mesaj görünmemeli."),
    Lesson("Tür kilidi ve bas",
        "Türden sonra oluştur yazarak açık tür kilidi koy. bas satır atlamadan, yaz satır atlayarak yazar.",
        """
        Tam oluştur |Sayaç|: 0.
        Tam oluştur |Artış|: 5.
        Sayaç: Sayaç + Artış.
        "Merhaba " >> bas.
        "v2!" >> yaz.
        Sayaç tut.
        """.trimIndent(), "Merhaba v2!\n5", "Artış değerine Yazı atamayı dene ve E_TYPE hatasını gözlemle."),
    Lesson("Nesne ve Fiil",
        "Fiil bir türdür: Fiil oluştur küçük harfli fiil bildirir. Argümanları >> veya ile ile gönder.",
        """
        Nesne oluştur |Ekran|: { Genişlik: 800. }
        Yazı oluştur |Mesaj|: "".
        Fiil oluştur |topla|: Tam İlk, Tam İkinci {
            (İlk + İkinci) tut.
        }
        Fiil oluştur |selamla|: { Mesaj: "Merhaba!". }
        30, 12 ile topla tut.
        30, 12 >> topla tut.
        selamla.
        Mesaj tut.
        Ekran: Fiil { Mesaj: "Ekran hazır.". }
        Ekran.
        Mesaj tut.
        """.trimIndent(), "42\n42\nMerhaba!\nEkran hazır.",
        "Ekran. satırını tür dönüşümünün önüne taşı ve E_NOT_CALLABLE hatasını gözlemle."),
    Lesson("Konsoldan girdi", "C11 çalışma zamanına satır gönder ve geri yaz.",
        """
        İsim: >> satıroku.
        İsim tut.
        """.trimIndent(), "Deniz", "Editör içinde ve Runtime’da farklı bir ad girip çıktıyı karşılaştır.",
        input = "Deniz"),
    Lesson("Operatör tablosu", "Aynı kanonik operatöre iki ek ad tanımla.",
        """
        Tam create |Birinci|: 2.
        Tam yap |İkinci|: 3.
        (Birinci'nin değeri + İkinci'nin değeri) tut.
        """.trimIndent(), "5", "nopen.nst dosyasına ikinci bir create satırı ekle. Çakışma hatasını doğrula.",
        table = "# Ek operatör adları\noluştur create\noluştur yap\n"),
)
