# NopenScript v2 dil anayasası

1. Yerleşik operatörler tek kelime ve küçük harflidir. `oluştur`, `ise`, `değil`, `tekrarla`, `tut`, `sil`, `ile` ve `kat` kanonik biçimlerdir. `>>` çağrıda `ile` ile eşdeğerdir. `.nst` eşlemeleri kanonik biçimleri korur.
2. Nesneler, değişkenler ve şablonlar büyük harfle başlar. Örnekler `Sayaç`, `Tam`, `Tablo`, `Bot`, `Komut`, `Zamanlayıcı`, `Duyuru`, `Pencere`, `Kart` ve `Düğme`. ("Buton" kesinlikle yasaktır.)
3. Fiiller küçük harfle başlar. Örnekler `topla`, `yaz`, `bas`, `başlat`, `anahtar`, `yanıtla` ve `gönder`.
4. Adlarda kısa, doğal Türkçe ve tam Türkçe karakterler kullanın. Birden çok kelimeyi boşlukla ayırın. Kaynak adlarında alt çizgi kullanmayın. ABI ve haricî veri anahtarları kendi biçimlerini korur.
5. Türden sonra `oluştur` yazın. `Fiil` bir türdür. `Fiil oluştur |topla|: Tam A, Tam B { (A + B) tut. }` örneğinde çizgiler isteğe bağlıdır.
6. Çağrıları `30, 12 >> topla.` veya `30, 12 ile topla.` biçiminde yazın. Parantezler ifadeleri gruplar. Bir nesne tek şablondan miras alır ve blokta oluşturulan nesneler otomatik olarak üst nesneye eklenir.

`"Merhaba" >> bas.` satır sonu eklemeden yazar. Standart konsol fiili `"Merhaba" >> yaz.` satır sonu ekler. Kütüphane kapsamını `kat "topluyo".` veya `kat "arayüz".` ile açın. Tırnaklı bildirim dosya kapsamında yazılır. `--export` ile dışa aktarılan fiiller dış yerel değişkenleri yakalayamaz.

Geliştirme ve CI derlemelerinde `--katı` kullanın veya `nopen.project.json` dosyasına `"strict": true` ekleyin.

PR öncesinde `./scripts/build-canonical-compiler.sh`, `python3 scripts/ns-style-check.py --self-test`, `python3 scripts/ns-style-check.py`, `./gradlew testDebugUnitTest lintDebug assembleDebug`, `./scripts/test-native-host.sh` ve `bash scripts/verify-debug-apks.sh` kapılarını çalıştırın ve `APK_HISTORY=0` kuralını koruyun.
