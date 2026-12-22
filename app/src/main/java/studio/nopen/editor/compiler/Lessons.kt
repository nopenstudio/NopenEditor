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
    Lesson("Canlı nesneler", "Bir nesne oluştur, değerini oku ve nesneyi sil.",
        """
        oluştur |Puan|: 7.
        Puan'ın değeri tut.
        Puan'ı sil.
        """.trimIndent(), "7", "Başlangıç değerini 11 yap ve konsolu kontrol et."),
    Lesson("İşlev ve dönüş değeri", "İki parametreli bir işlev tanımla ve çağır.",
        """
        oluştur |Topla|: Tam Sayı a, Tam Sayı b {
            (a + b) tut.
        }
        Sonuç: Topla(4, 6).
        Sonuç tut.
        """.trimIndent(), "10", "Topla çağrısında 4 yerine 9 yaz. Sonuç 15 olmalı."),
    Lesson("Konsoldan girdi", "C11 çalışma zamanına satır gönder ve geri yazdır.",
        """
        İsim: satıroku().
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
