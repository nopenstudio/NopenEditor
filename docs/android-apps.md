# Nopen Editor ve Nopen Runtime

Nopen Editor kaynak dosyalarını ve projeleri düzenler. Nopen Runtime, ABI 1.1 biçimindeki .app paketlerini C11 üzerinde yürütür. İkisi ayrı Android uygulamasıdır ve aynı koyu temayı, konsolu ve çalışma zamanı köprüsünü kullanır.

## Birlikte kullanım

1. Editör’ün Proje Merkezi’nde **Adım Adım NopenScript** bölümüne girin. Her ders bir amaç, düzenlenebilir örnek, beklenen sonuç ve alıştırma içerir. **Projeyi aç** ilk seferde ayrı bir eğitim projesi oluşturur, sonraki açılışlarda düzenlemelerinizi korur.
2. **Araçlar → Derle ve Runtime’da Aç** derlemeyi yapar ve paketi Runtime’a gönderir. Ağaçtaki mevcut bir .app dosyasında uzun basıp **Runtime’da aç** komutunu da kullanabilirsiniz.
3. Runtime kartında **Çalıştır** komutuna dokunun. Konsol girdi isteyince gönderme alanı açılır. Durdurma düğmesi yürütmeyi ve bekleyen girdi isteğini iptal eder.
4. Bağımsız kullanım için **.app dosyası aç** veya **Klasörde .app ara** komutunu kullanın. Arama, Android dosya seçicisinde izin verilen klasörle sınırlıdır ve alt dizinleri de tarar. Tek belge seçildiğinde sağlayıcı bu dosyanın kardeşlerine erişim vermez. Kitaplık gerektiren paketleri proje klasörü üzerinden açın.
5. Runtime’daki **Nopen Editor’ü aç** düğmesi Editör’e döner. Gönderilen dosyalar Android’in geçici, salt okunur içerik izinleriyle erişilebilir.

**NSDemo Örneği** düğmesi tür çıkarımı, tür dönüşümü ve fiil çağrılarını deneyebileceğiniz bir proje oluşturur. **JSON, Sözlük ve Türkçe Metin** ve **Gzip, ZIP ve Desen** örnekleri API 1 ve 2A fiillerini `>>` ve `ile` ile çalıştırır. **NopenOS standart kitaplığı** 15 sağlayıcının 190 fiilini gösterir.

## Derleyici ve çalışma zamanı

- İki bileşen de [sabitlenmiş NopenScript revizyonundan](../scripts/nopenscript-revision) üretilir. Derleyici, üst deponun C# proje derleme hattını kullanır ve Android için .NET 10 NativeAOT kütüphanesine dönüşür. Köprü, JSON için kaynak üretimi ve Unicode 15 NFC için sabitlenmiş utf8proc normalizasyonu kullanır.
- İki APK, arm64-v8a ve x86_64 için aynı NDK C11 kütüphanesini kullanır. [Sabitlenmiş NopenOS revizyonunun](../scripts/nopenos-revision) API 1 ve 2A sağlayıcıları bu kütüphaneye statik bağlıdır. Derleyici aynı revizyondan üretilen NPM2 bildirimlerini kullanır.
- Konsol izni varsayılan olarak kapalıdır ve kullanıcı tarafından açılabilir. `Dosya` ve `Depo`, proje için uygulamanın `filesDir` dizininde oluşturulan salt okunur `assets` ve yazılabilir `save` köklerini kullanır. Harici dosya seçicisi bu köklerin yerini değiştirmez. Durdurma, çalışma zamanı iptaliyle birlikte bekleyen `Zaman.Bekle` ve PBKDF2 işlerini keser.
- Derlenmiş .nbl dosyaları .app yanında pakete ve bytecode özetine göre gruplanır. Runtime taranan klasördeki eşleşen kitaplıkları alır. Elle eklenmiş kitaplıklar için proje klasörünün standart libs dizini kullanılır. Editör uygulamalar arasında gerekli kitaplıkları aynı içerik izinleriyle iletir.
- Kanonik derleyici hazırlanmadığında Editör sınırlı Kotlin derleyicisini kullanabilir. C11 kitaplığı bulunmuyorsa Runtime arayüzü açılır ve çalıştırmanın kullanılamadığı gösterilir.

## Derleme ve kontrol

Java 17, Android API 35, NDK 27.2.12479018, CMake 3.22.1, .NET 10 SDK ve Linux derleme ortamı gerekir. Üst depoya erişmek için mevcut Git oturumu veya salt okunur NOPEN_RUNTIME_TOKEN kullanılabilir. DOTNET_BIN ile SDK yolu verilebilir.

    ./scripts/build-canonical-compiler.sh
    ./gradlew testDebugUnitTest lintDebug assembleDebug
    ./scripts/test-native-host.sh
    bash scripts/verify-debug-apks.sh

Editör APK’sı app/build/outputs/apk/debug/app-debug.apk, Runtime APK’sı runtime-app/build/outputs/apk/debug/runtime-app-debug.apk yolundadır. Doğrulama komutu APK imzasını ve 16 KiB ZIP/ELF hizalamasını denetler, SHA-256 dosyalarını APK’ların yanına yazar.
