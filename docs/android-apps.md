# Nopen Editor ve Nopen Runtime

Nopen Editor kaynak dosyalarını ve projeleri düzenler. Nopen Runtime, ABI 1.1 biçimindeki .app paketlerini C11 üzerinde yürütür. İkisi ayrı Android uygulamasıdır ve aynı koyu temayı, konsolu ve çalışma zamanı köprüsünü kullanır.

## Birlikte kullanım

1. Editör’ün Proje Merkezi’nde **Adım Adım NopenScript** bölümüne girin. Her ders bir amaç, düzenlenebilir örnek, beklenen sonuç ve alıştırma içerir. **Projeyi aç** ilk seferde ayrı bir eğitim projesi oluşturur, sonraki açılışlarda düzenlemelerinizi korur.
2. **Araçlar → Derle ve Runtime’da Aç** derlemeyi yapar ve paketi Runtime’a gönderir. Ağaçtaki mevcut bir .app dosyasında uzun basıp **Runtime’da aç** komutunu da kullanabilirsiniz.
3. Runtime kartında **Çalıştır** komutuna dokunun. Konsol girdi isteyince gönderme alanı açılır. Durdurma düğmesi yürütmeyi ve bekleyen girdi isteğini iptal eder.
4. Bağımsız kullanım için **.app dosyası aç** veya **Klasörde .app ara** komutunu kullanın. Arama, Android dosya seçicisinde izin verilen klasörle sınırlıdır ve alt dizinleri de tarar. Tek belge seçildiğinde sağlayıcı bu dosyanın kardeşlerine erişim vermez. Kitaplık gerektiren paketleri proje klasörü üzerinden açın.
5. Runtime’daki **Nopen Editor’ü aç** düğmesi Editör’e döner. Gönderilen dosyalar Android’in geçici, salt okunur içerik izinleriyle erişilebilir.

**NSDemo Örneği** düğmesi tür çıkarımı, tür dönüşümü ve fiil çağrılarını deneyebileceğiniz bir proje oluşturur. **JSON, Sözlük ve Türkçe Metin** ve **Gzip, ZIP ve Desen** örnekleri API 1 ve 2A fiillerini `>>` ve `ile` ile çalıştırır. **HTTP/WebSocket İstemci (API 3.5)** ve **Topluyo Bot Şablonu (API 3.5)** ağ örneklerini sunar. **NopenOS API 3.5 standart kitaplığı** 16 sağlayıcının 224 fiilini (`os.ag` dâhil) gösterir. Alt paneldeki **Kütüphaneler** sekmesi `ns-packages` HTTPS kataloğundan SHA-256 doğrulamalı `.nbl` paketlerini kurar, günceller ve kaldırır.

## Derleyici ve çalışma zamanı

- İki bileşen de [sabitlenmiş NopenScript revizyonundan](../scripts/nopenscript-revision) üretilir. Derleyici, üst deponun C# proje derleme hattını kullanır ve Android için .NET 10 NativeAOT kütüphanesine dönüşür. Köprü, JSON için kaynak üretimi ve Unicode 15 NFC için sabitlenmiş utf8proc normalizasyonu kullanır.
- İki APK, arm64-v8a ve x86_64 için aynı NDK C11 kütüphanesini kullanır (`NopenOS API 3.5 (API 1/2A uyumlu)`). [Sabitlenmiş NopenOS revizyonunun](../scripts/nopenos-revision) API 1, 2A ve 3.5 (`os.ag`) sağlayıcıları bu kütüphaneye yerleşik bağlıdır; TLS 1.2/1.3 arka ucu Android’in `SSLEngine` / `X509TrustManager` JNI köprüsüdür (`tls_android_jni.c`).
- Konsol ve ağ (`os:ag`) izinleri varsayılan olarak kapalıdır. `POLICY_REQUEST os:ag` isteyen paketler çalıştırılmadan önce açık `--net-allow` (`alanadi:port`) onay kutusu gösterilir; reddedilirse oturum `NPA_DENIED` ile güvenli durdurulur. `■ Durdur` düğmesi aktif `HTTP.Gönder`, `WebSocket.Bekle`/`Al`, `Zaman.Bekle` ve PBKDF2 işlerini `cancel_flag` ile anında keser.
- Derlenmiş ve `Kütüphaneler` üzerinden kurulmuş `.nbl` dosyaları `libs/` altından derleyiciye ve Runtime’a eksiksiz aktarılır.
- Kanonik derleyici hazırlanmadığında Editör sınırlı Kotlin derleyicisini kullanabilir. C11 kitaplığı bulunmuyorsa Runtime arayüzü açılır ve çalıştırmanın kullanılamadığı gösterilir.

## Derleme ve kontrol

Java 17, Android API 35, NDK 27.2.12479018, CMake 3.22.1, .NET 10 SDK ve Linux derleme ortamı gerekir. Üst depoya erişmek için mevcut Git oturumu veya salt okunur NOPEN_RUNTIME_TOKEN kullanılabilir. DOTNET_BIN ile SDK yolu verilebilir.

    ./scripts/build-canonical-compiler.sh
    ./gradlew testDebugUnitTest lintDebug assembleDebug
    ./scripts/test-native-host.sh
    bash scripts/verify-debug-apks.sh

Editör APK’sı app/build/outputs/apk/debug/app-debug.apk, Runtime APK’sı runtime-app/build/outputs/apk/debug/runtime-app-debug.apk yolundadır. Doğrulama komutu APK imzasını ve 16 KiB ZIP/ELF hizalamasını denetler, SHA-256 dosyalarını APK’ların yanına yazar.
