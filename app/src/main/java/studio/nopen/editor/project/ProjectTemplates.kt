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
