# APK Çıktıları (`apkler/`)

Bu klasör, Android projesinin güncel ve sürümlü APK dosyalarını saklamak için kullanılır.

## Kurallar

- **Adlandırma / Sürümleme:** Her anlamlı sürüm `v1.0`, `v1.1`, `v1.2`, ... şeklinde sürümlenerek bu klasöre kopyalanır (ör. `CPdf-v1.0.apk`).
- **Sürüm Tutarlılığı:** APK sürümü `app/build.gradle.kts` içindeki `versionName` (`1.0`, `1.1`, ...) ve uygulama içinde kullanıcıya gösterilen sürüm metni ile birebir aynı olmalıdır.
- **İlk Çıkış Hedefi:** İlk çalışan yayınlanabilir APK çıktısı (`CPdf-v1.0.apk`) Görev 06 sonunda burada oluşturulacaktır.
