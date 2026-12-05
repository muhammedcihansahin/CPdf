# APK Çıktıları (`apkler/`)

Bu klasör, Android projesinin güncel ve sürümlü APK dosyalarını saklamak için kullanılır.

## Kurallar

- **Adlandırma / Sürümleme:** Her anlamlı sürüm `v1.0`, `v1.1`, `v1.2`, ... şeklinde sürümlenerek bu klasöre kopyalanır (ör. `<UygulamaAdi>-v1.0.apk`).
- **Sürüm Tutarlılığı:** APK sürümü `app/build.gradle.kts` içindeki `versionName` (`1.0`, `1.1`, ...) ve uygulama içinde kullanıcıya gösterilen sürüm metni ile birebir aynı olmalıdır.
- **Şablon Durumu:** Bu repo şu anda `BOŞ DEFAULT ŞABLON` durumunda olduğu için şablon adına APK derlenmemiştir. Yeni bir Android uygulaması başlatıldığında ilk çalışan sürümden itibaren güncel APK'lar burada tutulacaktır.
