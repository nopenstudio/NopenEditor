# Nopen Editor & Nopen Runtime (Android)

Android için resmi **Nopen Editor** (`studio.nopen.editor`) ve **Nopen Runtime** (`studio.nopen.runner`) uygulama paketi.

> **Kodlama Tertibi ve Yapay Zekâ Kılavuzu:** Bu depodaki tüm şablonlar, SDK katalogları ve katkılar [AGENTS.md](AGENTS.md) içindeki **NopenScript Dil ve İsimlendirme Anayasası**'na (küçük harfli gömülü operatörler `bas`/`yazdır`/`ise`/`tekrarla`, boşluklu doğal Türkçe fiil adları, eksiksiz Türkçe karakter, alt çizgisiz yüzey) uymak zorundadır. CI üzerinde `python3 scripts/ns-style-check.py` çalışır.

## Öne Çıkan Özellikler (`v0.4.3`)

- **6 Rollü Deterministik Semantik Renklendirme & Editör Cilası:**
  - Tek geçişli, deterministik token tarayıcı ([`NopenSyntax.kt`](app/src/main/java/studio/nopen/editor/editor/NopenSyntax.kt)) ile koyu karbon zemin üzerinde 6 semantik rol: anahtar kelimeler (`#F87171`), metinler (`#86EFAC`), fiil / çağrı hedefleri (`#7DD3FC`), sayılar ve sabitler (`#C4B5FD`), operatörler ve kesme ekleri (`#CBD5E1`), değişkenler (`#E6E8EC`) ve italik yorumlar (`#71717A`).
  - Aktif mantıksal satır vurgusu, metin/yorum dışı eşleşen `{ }` blok parantezi işaretlemesi ve sabit sol satır numarası şeridiyle 1:1 hizalı temiz satır kaydırma ([`CodeEditor.kt`](app/src/main/java/studio/nopen/editor/editor/CodeEditor.kt)).
- **`bas` Satır Atlamasız Anında Konsol Çıktısı:**
  - `"Merhaba " >> bas.` ve `"Dünya" >> bas.` aynı satırda anında `Merhaba Dünya` yazar (`on_stdout_raw` JNI köprüsü + [`ConsoleBuffer.kt`](shared/src/main/java/studio/nopen/editor/runtime/ConsoleBuffer.kt)).
- **NopenOS API 3.5 (API 1 / 2A uyumlu):**
  - 16 sağlayıcı, 224 boşluklu doğal Türkçe fiil (`os.ag` ağ katmanı dâhil), yerleşik C11 `libnopen_runtime.so` (`arm64-v8a` + `x86_64`, **16 KiB ELF + ZIP hizalamalı**).
- **Android TLS Arka Ucu & Açık Ağ İzni (`os:ag` Varsayılan Ret):**
  - `SSLEngine` / `X509TrustManager` JNI köprüsü ([`tls_android_jni.c`](shared/src/main/cpp/tls_android_jni.c), [`AndroidTlsBridge.kt`](shared/src/main/java/studio/nopen/editor/runtime/AndroidTlsBridge.kt)): TLS 1.2/1.3, zorunlu SNI, X.509/alan adı doğrulaması, `F1`/`F2`/`F3`/`F8` korumaları ve `■ Durdur` ile `cancel_flag` anında iptal.
  - Arka planda kesintisiz yürütme için ön plan hizmeti (Foreground Service) desteği.
- **`Kütüphaneler` (`.nbl` Paket Yöneticisi) ve Topluyo Bot v0.3.0:**
  - Varsayılan katalog [`nopenstudio/ns-packages`](https://github.com/nopenstudio/ns-packages) (`index.json`), çevrimdışı önbellek, `minOsApi` uyumluluk denetimi, yalnızca HTTPS, disk yazımı öncesi SHA-256 doğrulama, `libs/<id>.nbl` + `nopen.project.json` bağımlılık/politika kaydı ve `manifest.json` `exports` kod tamamlaması (`Topluyo'yu Temel Al.` öncelikli).
  - Proje Merkezi'nde hazır 10 satırlık **Topluyo Bot Şablonu (`v0.3.0`)**.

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

Üretilen APK dosyaları git geçmişine eklenmez (`APK_HISTORY=0`); yayınlar GitHub Actions üzerinden [Releases](https://github.com/nopenstudio/NopenEditor/releases) sayfasına `SHA256SUMS.txt` ile birlikte yüklenir.

## Lisans

Nopen Editor ve Nopen Runtime kaynakları [Apache-2.0](LICENSE) ile lisanslanır. Editördeki Topluyo Bot Şablonu’nun ürettiği NopenScript bot kaynak örneği ve [Topluyo Bot SDK](https://github.com/nopenstudio/topluyo-ns) [MIT](LICENSES/MIT.txt) kapsamındadır. Üçüncü taraf bileşenleri kendi bildirimlerini taşır. [Telif bildirimi](NOTICE)
