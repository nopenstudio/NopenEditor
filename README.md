# Nopen Editor & Nopen Runtime (Android)

Android için resmi **Nopen Editor** (`studio.nopen.editor`) ve **Nopen Runtime** (`studio.nopen.runtime`) uygulama paketi.

## Özellikler

- **NopenOS API 3.5 (API 1 / 2A uyumlu):** 16 sağlayıcı, 224 fiil (`os.ag` ağ katmanı dâhil), yerleşik C11 `libnopen_runtime.so` (`arm64-v8a` + `x86_64`, 16 KiB ELF + ZIP hizalamalı).
- **Android TLS Arka Ucu:** `SSLEngine` / `X509TrustManager` JNI köprüsü ([`tls_android_jni.c`](shared/src/main/cpp/tls_android_jni.c), [`AndroidTlsBridge.kt`](shared/src/main/java/studio/nopen/editor/runtime/AndroidTlsBridge.kt)) — TLS 1.2/1.3, zorunlu SNI, X.509/hostname doğrulama, temiz olmayan EOF reddi, `https -> http` downgrade reddi, post-DNS özel IP koruması ve `cancel_flag` ile anında iptal.
- **Açık Ağ İzni (`os:ag` Varsayılan Ret):** `POLICY_REQUEST os:ag` isteyen `.app`/`.nbl` paketleri için izin verilecek `host:port` listesi onay kutusu ve `■ Durdur` ile anında iptal.
- **Kütüphaneler (`.nbl` Paket Yöneticisi):** Varsayılan katalog [`nopenstudio/ns-packages`](https://github.com/nopenstudio/ns-packages) (`index.json`), çevrimdışı önbellek, `minOsApi` uyumluluk denetimi, HTTPS zorunluluğu, disk yazımı öncesi SHA-256 doğrulama, `libs/<id>.nbl` + `nopen.project.json` bağımlılık/politika yönetimi ve `manifest.json` `exports` kod tamamlaması.
- **Gömülü Kanonik Derleyici:** Sabitlenmiş [`nopenstudio/NopenScript`](https://github.com/nopenstudio/NopenScript) ve [`nopenstudio/nopenos`](https://github.com/nopenstudio/nopenos) revizyonlarıyla birebir `.app` / `.nbl` derleme.

## Derleme ve Doğrulama

Gereksinimler: JDK 17, .NET 10 SDK, Android SDK (`platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`, `cmake;3.22.1`), Python 3.

```bash
./scripts/build-canonical-compiler.sh
./gradlew testDebugUnitTest lintDebug assembleDebug
./scripts/test-native-host.sh
bash scripts/verify-debug-apks.sh
```

Üretilen APK dosyaları git geçmişine eklenmez (`APK_HISTORY=0`); yayınlar GitHub Actions üzerinden [Releases](https://github.com/nopenstudio/NopenEditor/releases) sayfasına `SHA256SUMS.txt` ile birlikte yüklenir.
