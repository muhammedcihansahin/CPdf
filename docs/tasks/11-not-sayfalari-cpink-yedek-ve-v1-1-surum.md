# 11 - Sayfalar Arasına Not Sayfası Ekleme, `.cpink` Yedek Paketi ve `v1.1` APK Çıkışı

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `10`
- **Hedef Kapsam:** Sanal not sayfaları (çizgili/kareli/noktalı), `.cpink` yedekleme/geri yükleme ve `v1.1` sürüm çıkışı

## Amaç

Kullanıcının herhangi bir PDF sayfasının önüne veya arkasına **çizgili, kareli, noktalı veya boş sanal not sayfası** ekleyebilmesini (gömülü PDF dışa aktarımına da tam sayfa olarak dahil olacak şekilde), tüm kütüphane klasörlerini ve el yazısı sidecar verilerini tek taşınabilir **`.cpink` yedek paketi** halinde dışa/içe aktarabilmesini sağlamak ve `CPdf v1.1` sürümünü yayınlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/pdf/VirtualNotePages.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfDocumentSession.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/export/PdfVectorExporter.kt`
- `app/src/main/java/com/cpdf/app/storage/CpinkBackupManager.kt`
- `app/src/main/java/com/cpdf/app/MainActivity.kt`
- `app/build.gradle.kts`
- `apkler/CPdf-v1.1.apk`
- `app/src/test/java/com/cpdf/app/pdf/VirtualNotePagesTest.kt`
- `app/src/test/java/com/cpdf/app/storage/CpinkBackupManagerTest.kt`

## Yapılacaklar

- [x] PDF dosya yapısını bozmadan sidecar manifestinde tutulan **Sanal Not Sayfaları** (`BLANK`, `LINED`, `GRID`, `DOTS`) modelini ve sayfa indeks eşlemesini oluştur.
- [x] `PdfCanvasView`, `PageNavigatorSheet` ve `PdfVectorExporter` içine çizgili/kareli/noktalı şablon çizimini ve gerçek PDF sayfası olarak dışa aktarmayı entegre et.
- [x] Tüm klasör indeksini, yer imlerini, not sayfalarını ve binary ink sidecar dosyalarını ZIP tabanlı **`.cpink`** arşivine yazan ve çakışma güvenli geri yükleyen `CpinkBackupManager` modülünü yaz ve kütüphane menüsüne bağla.
- [x] `app/build.gradle.kts` içinde `versionCode = 2`, `versionName = "1.1"` yap; `MainActivity` ve `GestureGuideDialog` içinde `CPdf v1.1` gösterimini doğrula.
- [x] Birim testleri, `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` ile doğrula ve `apkler/CPdf-v1.1.apk` çıktısını üret.

## Doğrulama / Kabul Kriterleri

- [x] Ara not sayfaları hem düzenleme modunda hem dışa aktarılan PDF dosyasında eksiksiz görünür.
- [x] `.cpink` yedeklemesi başka bir cihaza/temiz depolamaya geri yüklendiğinde tüm klasörler, renkler ve el yazısı notları korunur.
- [x] `apkler/CPdf-v1.1.apk` hazır ve `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` hatasız geçer.

## Notlar ve Kararlar

- Sanal not sayfaları orijinal salt-okunur PDF'yi değiştirmez; indeks eşlemesi (`PageSlot` listesi) belgenin sidecar klasöründe saklanır.
