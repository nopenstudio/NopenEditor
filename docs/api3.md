# API 3 Editor ve Runtime teslimi

Editor ve Runtime 0.3.0 aynı sabitlenmiş NopenScript çekirdeğini ve NopenOS
API 1 + 2A + 3 kitaplığını içerir. `scripts/nopenscript-revision` ve
`scripts/nopenos-revision` kullanılan commit'leri kaydeder.

Editor'ün kanonik derleyicisi APK içindeki `api3/api3.editor.json` ve 18 NPM2
bildirimini geçici proje köküne kopyalar. `nativeSdk` proje alanı bu kataloğu
etkinleştirir. API 3 fiilleri yalnız boşluklu Türkçe kanonik adlarıyla derlenir.
Katalog toplam 205 fiildir. Dil çevirileri değiştirilmedi.

Runtime C11 köprüsü her oturum için API bağlamı ve API 3 durumunu yaratır;
bitimde işçileri iptal edip birleştirir ve tüm kaynakları kapatır. Konsol izni
kullanıcının mevcut anahtarına bağlıdır. Çekirdek sabitleme Android uygulama
host'unda varsayılan olarak kapalıdır; ayrıcalık miras alınmaz.

## İşçi paketleri

İşçi kaynaklarını önceden `.app` olarak derleyin. Ana paket ile işçi paketlerini
aynı Android belge klasörüne koyun ve Runtime'da **Klasörde .app ara** komutunu
kullanın. Seçilen ana paketin aynı klasördeki diğer `.app` dosyaları işçi
paketleri olarak oturuma kopyalanır. Editor'deki **Derle ve Runtime’da Aç** ve derlenmiş paket açma yolları da aynı
klasördeki işçi paketlerini adlarıyla birlikte geçici salt okunur URI izinleriyle
iletir. Editor içindeki çalıştırma aynı paket kümesini kullanır. Tek belge seçimi
kardeş dosya okuma izni vermez. İşçi adı yalnız bu açıkça seçilmiş paket kümesinde çözülür;
`"hesapla.ns"` adı `hesapla.app` paketine karşılık gelir. En fazla 16 işçi paket
kaynağı / toplam 32 MiB / her paket 8 MiB, aynı anda en fazla 8 çalışan işçi
vardır. İşçiler yerleşik API'leri kullanabilir, harici `.nbl` yükleyemez.

```nopenscript
İşçi: "hesapla.ns" >> Görev'deki İşçi Başlat.
Veri: "Merhaba" >> Bayt'taki Metinden.
Veri, İşçi >> Görev'deki Mesaj Gönder.
Yanıt: İşçi >> Görev'deki Sonuç Bekle.
Yanıt >> Bayt'taki Metne tut.
İşçi >> Görev'deki İşçi Durdur.
```

İşçi kaynağı:

```nopenscript
Veri: 0 >> Görev'deki Mesaj Al.
Veri tut.
```

## Yeniden üretme

Java 17, .NET 10 SDK, Android API 35, NDK **27.3.13750724 (r27d)** ve CMake
3.22.1 gerekir. Yerel checkout kullanmak için `NOPEN_SCRIPT_DIR` ve
`NOPEN_OS_DIR` verilebilir; her ikisinin HEAD'i sabitlenmiş commit'leri içermeli.

```sh
./scripts/build-canonical-compiler.sh
./gradlew testDebugUnitTest lintDebug assembleDebug
./scripts/test-native-host.sh
```

Çıktılar `app/build/outputs/apk/debug/app-debug.apk` ve
`runtime-app/build/outputs/apk/debug/runtime-app-debug.apk`.
Debug imzalı test paketleridir; mağaza yayını yapılmaz.

Özel depolar için mevcut Git oturumu veya salt okunur `NOPEN_RUNTIME_TOKEN`
ve `NOPEN_API_TOKEN` kullanılabilir. API token verilmezse Runtime token denenir;
seçilen token NopenOS deposuna da salt okuma erişimi taşımalıdır.

## Doğrulanan teslim

- Editor: 50 test (10 gerçek NativeAOT/C11/JNI testi dahil), shared: 1 test,
  Runtime: 2 test; toplam 53 test, sıfır hata.
- API 3: 8 izole VM / 10.000 mesaj, ASan/UBSan/LSan/TSan; NopenOS host E2E.
- İzinli Linux affinity çağrısı OS maskesini tek CPU'ya indirdi ve eski maskeyi
  geri yükledi; izinsiz çağrı ve varsayılan POLICY_REQUEST reddi de doğrulandı.
- Mevcut C11 Runtime: 51 çekirdek + 5 gömme testi ve CLI smoke PASS.
- Fiziksel Android cihazı ve Linux-Zen 7.3.9 QEMU/pid=1 boot testi yapılmadı.
