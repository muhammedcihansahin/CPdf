# 06 - Klasörlü Kütüphane, Son Açılanlar, Jest Rehberi ve v1.0 APK Çıkışı

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `05`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Samsung Notes benzeri son açılanlar ve klasörlü PDF kütüphanesi ekranını, kalıcı SAF URI yönetimini, etkileşimli jest/S-Pen kullanım rehberini ve ayarlar penceresini tamamlayarak uygulamanın `v1.0` sürümünü derleyip `apkler/CPdf-v1.0.apk` olarak yayınlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/library/LibraryModels.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryRepository.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryAdapter.kt`
- `app/src/main/java/com/cpdf/app/storage/InkSidecarRepository.kt`
- `app/src/main/java/com/cpdf/app/MainActivity.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/editor/GestureGuideDialog.kt`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/res/layout/item_library_entry.xml`
- `app/src/main/res/layout/dialog_gesture_guide.xml`
- `app/build.gradle.kts`
- `apkler/CPdf-v1.0.apk`
- `app/src/test/java/com/cpdf/app/library/LibraryRepositoryTest.kt`

## Yapılacaklar

- [x] `LibraryModels` ve `LibraryRepository` ile klasörler, son açılan PDF kayıtları (son kaldığı sayfa + kalıcı SAF URI izni + notlu sayfa sayısı/düzenleme tarihi) ve hızlı arama/sıralama desteğini eklemek.
- [x] `MainActivity` ve `LibraryAdapter` ile Samsung Notes benzeri klasörlü kütüphane, "Son Açılanlar" bölümü, "Klasör Oluştur", "PDF İçe Aktar / Aç" FAB butonu ve kayıp URI uyarısı/yeniden bağlama (`migrateDocumentSidecars` ile notları koruyarak) akışını kurmak.
- [x] İlk açılışta ve kütüphane/editör içinden ulaşılabilen görsel **Özel Jest & S-Pen Rehberi** (`GestureGuideDialog`) ile `0.8 sn` devamlı yazım süresi, S-Pen doğrudan yazım ve varsayılan silgi ayarı ekranını eklemek.
- [x] Uygulama içi sürüm bilgisini (`CPdf v1.0`) hem kütüphane ekranında hem Jest Rehberi penceresinde görünür tutmak.
- [x] `./gradlew assembleDebug assembleRelease testDebugUnitTest` çalıştırmak ve imzalı/debug kurulabilir `CPdf-v1.0.apk` çıktısını `apkler/CPdf-v1.0.apk` konumuna kopyalamak.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug assembleRelease testDebugUnitTest` hatasız geçer ve `LibraryRepositoryTest` klasör/son açılanlar mantığını doğrular.
- [x] `apkler/CPdf-v1.0.apk` dosyası oluşturulmuş ve `app/build.gradle.kts` (`versionName = "1.0"`, `versionCode = 1`) ile uygulama içi sürüm metni tutarlıdır.

## Notlar ve Kararlar

- `LibraryModels` ve `LibraryRepository` Android SDK ve `org.json` bağımlılığı olmadan saf Kotlin (`CPDF_LIB_V1` yüzde-kaçışlı TSV + atomik `.tmp` değişimi) ile geliştirildi ve `LibraryRepositoryTest` üzerinde doğrulandı.
- Kayıp/taşınmış PDF yeniden bağlandığında `InkSidecarRepository.migrateDocumentSidecars` eski belge anahtarındaki `.cpink` not dosyalarını yeni URI anahtarına kayıpsız taşır.
- `EditorActivity` açılışta belgeleri otomatik kütüphaneye işler, kaldığı son sayfaya (`lastPageIndex`) otomatik kaydırır ve `onPause`/kapanışta okuma ilerlemesini kaydeder.
- Doğrulama: `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` → `BUILD SUCCESSFUL`; `46/46` test geçti (`LibraryRepositoryTest` 3/3 + önceki 43 test) ve `apkler/CPdf-v1.0.apk` (16 MB) oluşturuldu.
