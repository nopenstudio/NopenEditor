# Android v0.2

Proje Gezgininde metin dosyaları ve manifest editörde açılır. `.nst` dosyasının başlangıç görünümü iki sütunludur. `Ham Metin` ve `Tablo` aynı taslağı kullanır. Geçersiz tablo satırları derlemeyi durdurur. Geçerli takma adlar sözcük sınırında tanınır ve dizeleri veya yorumları değiştirmez.

Yerel projelerde kayıt ve başarılı derleme çıktısı atomik olarak değiştirilir. SAF dosya taslakları korunur. Mevcut bir SAF dosyasındaki değişiklik kullanıcı tarafından yeni kopyaya kaydedilebilir. Sağlayıcının kendisi yeniden adlandırma veya silme yetkisi veriyorsa gezgin bu işlemleri sunar. Harici klasörde var olan bir `.app` üzerine atomik yazım gerektiğinde projeyi yerel bir kopyada derleyin.

Proje ZIP'leri manifesti kökte taşır. İçeri aktaran katman boş dizinler ve ikili verileri korur, yinelenen veya kapsam dışı yolları reddeder ve açılmış arşivi 128 MiB ile sınırlar. Paylaşım, yalnızca seçilen arşiv veya `.app` için geçici URI izni verir.

## Kotlin derleme profili

`Derle` manifestin `entry` ve isteğe bağlı `table` yollarını kullanır. `▶ Run` aynı derleme yolundan geçer. APK'da C11 bulunduğunda üretilen bytecode, eski yapıt değiştirilmeden önce ABI doğrulayıcıdan geçer. Gezgin 16 MiB sınırı içindeki bir `.app` dosyasını doğrudan çalıştırabilir. Hazır `.nbl` paketleri çalışma zamanı bağlantısına sunulur.

Bu mobil profil tek kaynak dosyasında skalerler, liste/indis ve temel işlemler, saf veri, canlı nesne ve alt alan, yerel ve iç fiil, koşul, tekrar ve `tut` için ABI 1.1 üretir. Gösterilen biçimler mobil profilin desteklenen girişleridir.

~~~nopenscript
oluştur |Hedef|.
oluştur |Nesne|: {
    oluştur |Sayı|: 3.
    fiil oluştur |Oku|: () { bu'daki Sayı'in değeri tut. }
    fiil oluştur |Aktar|: Hedef { 21 tut. }
}
oluştur |Kare|: Tam Sayı n { (n * n) tut. }
Sonuc: Kare(4).
Konsol'a Sonuc sayıyazdır.
Nesne'den Aktar(Hedef'e) tut.
yazdır(yazıyaçevir(17)).
satıroku() tut.
~~~

Yerel üretici kanonik C# derleyicisinin bütün dil ve modül kapsamını taşımıyor. Çok dosyalı kaynak derleme, kullanıcı tanımlı dış sağlayıcı bildirimi, tüm bağlamsal sözcük çözümlemeleri ve kanonik tanı eşdeğerliği açık. Destek dışı sözdizimi kaynak satırında hata verir.

## Yerel doğrulama ve CI

~~~sh
./scripts/sync-runtime.sh
./gradlew testDebugUnitTest lintDebug assembleDebug
./scripts/test-native-host.sh
~~~

NDK 27.2.12479018 ve CMake 3.22.1, senkronize Runtime ile `arm64-v8a` ve `x86_64` üretir. NopenScript etiketi ve commit'i betikte sabittir. GitHub Actions, özel NopenScript deposuna salt okuma erişimli `NOPEN_RUNTIME_TOKEN` secret'ını kullanabilir. Runtime kaynakları hazır değilse Gradle, yerel önizleme ve bytecode üreticisini içeren NDK'sız APK üretir. `.app` yürütmesi C11 paketi gerektirir.

C11 standart I/O kancaları süreç geneli olduğu için JNI bir anda tek yürütme kullanır. Bir oturum tek kullanımlık Runtime nesnesine sahiptir. Android'e özgü derleme, upstream'in `run` girişindeki iptal sıfırlamasını bu nesneden kaldırır. Böylece Stop, yürütme başlamadan hemen önce geldiyse de kaybolmaz.
