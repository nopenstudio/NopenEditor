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
    Lesson("İlk program", "Bir metni konsola yazdır ve .app çıktısını tanı.",
        """ "Merhaba, Nopen!" tut. """.trim(), "Merhaba, Nopen!",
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
    Lesson("Tür çıkarımı ve tür kilidi",
        "oluştur başlangıç değerinden türü çıkarır. Tam Sayı oluştur açık bir tür kilidi koyar. Yazı ile türü açıkça değiştir.",
        """
        oluştur |Sayac|: 0.
        Tam Sayı oluştur |X|: 5.
        Sayac: Sayac + X.
        Sayac tut.
        Sayac: Yazı "on".
        Sayac tut.
        """.trimIndent(), "5\non", "X'e bir Yazı değeri atamayı dene ve E_TYPE hatasını gözlemle."),
    Lesson("Nesne ve Fiil",
        "Parametreli blok otomatik olarak Fiil olur. Argümanları fiil adından önce ile veya >> ile yaz. " +
            "Parametresiz fiili Fiil oluştur ile bildirip adıyla çalıştır. Bir Nesne çağrılamaz, ancak Fiil'e dönüştürülebilir.",
        """
        oluştur |Ekran|: { Genişlik: 800. }
        oluştur |Mesaj|: "".
        oluştur |Topla|: Tam Sayı a, Tam Sayı b {
            (a + b) tut.
        }
        Fiil oluştur |Selamla|: { Mesaj: "Merhaba!". }
        30, 12 ile Topla tut.
        30, 12 >> Topla tut.
        Selamla.
        Mesaj tut.
        Ekran: Fiil { Mesaj: "Ekran hazır.". }
        Ekran.
        Mesaj tut.
        """.trimIndent(), "42\n42\nMerhaba!\nEkran hazır.",
        "Ekran. satırını tür dönüşümünün önüne taşı ve E_NOT_CALLABLE hatasını gözlemle."),
    Lesson("Konsoldan girdi", "C11 çalışma zamanına satır gönder ve geri yazdır.",
        """
        İsim: >> satıroku.
        İsim tut.
        """.trimIndent(), "Deniz", "Editör içinde ve Runtime’da farklı bir ad girip çıktıyı karşılaştır.",
        input = "Deniz"),
    Lesson("Operatör tablosu", "Aynı kanonik operatöre iki ek ad tanımla.",
        """
        create |Birinci|: 2.
        yap |İkinci|: 3.
        (Birinci'nin değeri + İkinci'nin değeri) tut.
        """.trimIndent(), "5", "nopen.nst dosyasına ikinci bir create satırı ekle. Çakışma hatasını doğrula.",
        table = "# Ek operatör adları\noluştur create\noluştur yap\n"),
)
