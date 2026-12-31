# Nopen Editor & Nopen Runtime (Android)

Android için resmi **Nopen Editor** (`studio.nopen.editor`) ve **Nopen Runtime** (`studio.nopen.runner`) uygulama paketi.

> **Kodlama Tertibi ve Yapay Zekâ Kılavuzu:** Bu depodaki tüm şablonlar, SDK katalogları ve katkılar [AGENTS.md](AGENTS.md) içindeki **NopenScript v2 Dil Anayasası**'na (küçük harfli gömülü operatörler `oluştur`/`ise`/`değil`/`tekrarla`/`tut`/`sil`/`ile`/`kat`, Büyük harfli Şablon/Nesne adları, küçük harfli boşluklu Türkçe fiiller, eksiksiz Türkçe karakter, alt çizgisiz yüzey, `--katı` modu) uymak zorundadır. CI üzerinde `python3 scripts/ns-style-check.py` çalışır.

## Öne Çıkan Özellikler (`v0.5.2-alpha`)

- **NopenScript v2 (`--katı`) Sözdizimi & Hızlı Tuş Çubuğu:**
  - Tek geçişli, deterministik token tarayıcı ([`NopenSyntax.kt`](app/src/main/java/studio/nopen/editor/editor/NopenSyntax.kt)) ile v2 operatörleri (`kat`, `oluştur`, `Fiil oluştur`, `ise`, `değil`, `tekrarla`, `tut`, `sil`, `ile`, `>>`), Büyük harfli Şablon/Nesne adları ve küçük harfli fiiller ayrı semantik rollerle vurgulanır.
  - Hızlı tuş çubuğunda `kat`, `oluştur`, `Fiil`, `>>`, `ile`, `ise`, `değil`, `tut`, `sil`, `tekrarla` doğrudan erişilebilir.
- **`bas` ve `yaz` Konsol Çıktısı:**
  - `"Merhaba " >> bas.` satır sonu eklemeden anında yazar; `"v2!" >> yaz.` satır atlayarak yazar (`on_stdout_raw` JNI köprüsü + [`ConsoleBuffer.kt`](shared/src/main/java/studio/nopen/editor/runtime/ConsoleBuffer.kt)).
- **NopenOS API 4.0 (API 1 / 2A / 3.5 uyumlu):**
  - 20 sağlayıcı, 273 kısa v2 Türkçe fiil (`os.ag`, `os.dosya.sistem`, `os.surec`, `os.ucbirim`, `os.us` dâhil), yerleşik C11 `libnopen_runtime.so` (`arm64-v8a` + `x86_64`, **16 KiB ELF + ZIP hizalamalı**).
- **Android TLS Arka Ucu & Açık Ağ İzni (`os:ag` Varsayılan Ret):**
  - `SSLEngine` / `X509TrustManager` JNI köprüsü ([`tls_android_jni.c`](shared/src/main/cpp/tls_android_jni.c), [`AndroidTlsBridge.kt`](shared/src/main/java/studio/nopen/editor/runtime/AndroidTlsBridge.kt)): TLS 1.2/1.3, zorunlu SNI, X.509/alan adı doğrulaması, `F1`/`F2`/`F3`/`F8` korumaları ve `■ Durdur` ile `cancel_flag` anında iptal.
  - Arka planda kesintisiz yürütme için ön plan hizmeti (Foreground Service) desteği.
- **`Kütüphaneler` (`.nbl` Paket Yöneticisi) & Şablon/Fiil Tamamlaması:**
  - Varsayılan katalog [`index-v2.json`](https://github.com/nopenstudio/ns-packages/blob/main/index-v2.json). Editor HTTPS üzerinden indirir, `minOsApi` uyumluluğunu ve SHA-256 özetini doğrular, sonra `libs/<id>.nbl` ile `nopen.project.json` kayıtlarını yazar.
  - `.nbl` manifestlerinden gelen hem fiil hem **şablon** (`Bot`, `Komut`, `Zamanlayıcı`, `Duyuru`, `Pencere`, `Kart`, `Düğme` vb.) kod tamamlamaları ve `kat "topluyo".` yönlendirmesi.
  - Proje Merkezi'nde hazır 14 satırlık **Topluyo Bot v2 Şablonu**, `arayüz.nbl` Pencere şablonu ve NopenScript v2 `--katı` eğitimi.

Topluyo projesinde önce **Kütüphaneler** sekmesinden `topluyo-bot` 2.0.0 paketini ekleyin. Şablon dosyası modülü `kat "topluyo".` ile açar. Çalıştırırken `topluyo.com:443` için `os:ag` iznini seçin. [Topluyo SDK kılavuzu](https://github.com/nopenstudio/topluyo-ns)

Kurulabilir Android sürümleri [Releases](https://github.com/nopenstudio/NopenEditor/releases) sayfasında yer alır. Mevcut kurulumun üzerine güncellemede uygulama kimliği ve APK imza sertifikası eşleşmelidir.

## Editör davranışı

Alt panelin tutamacı 48 dp yüksekliğindedir. Hızlı sürüklemede yaklaşık %17, yavaş sürüklemede %28 hareketten sonra panel yayla hedefe oturur. Panel içindeki kaydırma bağımsızdır.

Proje veya dosya açıldığında ve paket eklenip kaldırıldığında indeks hazır olur olmaz tek tanı ve kullanılmayan sembol taraması çalışır. Tamamlanmamış ifadede alt bilgi satırı noktayı bekler. Nokta eklenince tek tarama çalışır. Noktalı ifade değiştiğinde tarama varsayılan olarak son değişiklikten 5 saniye sonra çalışır. **Ayarlar → Tarama gecikmesi** ile süreyi 0–10 saniye arasında değiştirin. 0 saniyede tamamlanmış ifadeler her düzenlemede taranır. **Çalıştır** ve **Derle** sayacı iptal edip derlemeyi hemen başlatır. Öneriler açık blok, proje sembolleri ve kurulu kitaplıkların indeksinden gelir.

Paket kurulduğunda `dependencies`, projeye göre `.nbl` yollarını içerir. Editör sürüm, kaynak adresi ve SHA-256 bilgilerini aynı dosyanın `packageMetadata` alanında saklar. Eski projeleri açarken kayıtlar dönüştürülür. Salt okunur projelerde dönüşüm derleme kopyasına uygulanır.

Yazı değişmezleri turuncu renkte gösterilir. Sakin tarama kullanılmayan yerel tanımları karbon griyle gösterir. Şablon kancaları ve kitaplık dışa aktarımları kendi renklerini korur.

## Derleme ve Doğrulama

Gereksinimler: JDK 17, .NET 10 SDK, Android SDK (`platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`, `cmake;3.22.1`), Python 3.

```bash
./scripts/build-canonical-compiler.sh
python3 scripts/ns-style-check.py --self-test
python3 scripts/ns-style-check.py
./gradlew testDebugUnitTest lintDebug assembleDebug
./scripts/test-native-host.sh
bash scripts/verify-debug-apks.sh
```

Üretilen APK dosyaları git geçmişine eklenmez (`APK_HISTORY=0`); yayınlar GitHub Actions üzerinden [Releases](https://github.com/nopenstudio/NopenEditor/releases) sayfasına `SHA256SUMS.txt` ile birlikte yüklenir. CI, iki debug APK'nın imza sertifikasını karşılaştırır. Birden çok sürüm arasında aynı sertifikayı kullanmak için GitHub Actions'a `NOPEN_ANDROID_DEBUG_KEYSTORE_B64` sırrı olarak aynı debug anahtar deposu verilir.

## Lisans

Nopen Editor ve Nopen Runtime kaynakları [Apache-2.0](LICENSE) ile lisanslanır. Editördeki Topluyo Bot Şablonu’nun ürettiği NopenScript bot kaynak örneği ve [Topluyo Bot SDK](https://github.com/nopenstudio/topluyo-ns) [MIT](LICENSES/MIT.txt) kapsamındadır. Üçüncü taraf bileşenleri kendi bildirimlerini taşır. [Telif bildirimi](NOTICE)

## Android NopenUI ve host denemeleri

Android derlemesinden önce `./scripts/sync-android-ui.sh` komutunu çalıştırın.
Shader derlemesi için `glslangValidator` gerekir. `ne:ekran` isteyen
arayüz belgeleri Nopen Runtime'ın Vulkan yüzeyinde açılır. Android Vulkan
desteği bulunamazsa Runtime bir hata gösterir.

`android:arkaplan` onayıyla konsol programı Android ön plan servisinde
çalıştırılabilir. Android, derin Doze sırasında ağ erişimini askıya alabilir.
`android:bildirim` ve sistem bildirim izni, konsol programının
`bildirim.nbl` üzerinden sistem bildirimi göndermesini sağlar.
`scripts/build-android-host-library.sh` ayrı Android manifestini ve
`bildirim.nbl` kütüphanesini üretir.
