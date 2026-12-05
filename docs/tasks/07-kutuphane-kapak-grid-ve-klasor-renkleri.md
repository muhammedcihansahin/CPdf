# 07 - Kütüphane 1. Sayfa Kapak Önizlemeleri, Grid/Liste Görünümü ve Klasör Renkleri

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `06`
- **Hedef Kapsam:** Kütüphane ekranını görsel kapak kartları, Grid/Liste geçişi ve renkli klasörlerle zenginleştiren dikey özellik paketi

## Amaç

Kütüphane ekranındaki PDF belgeleri için 1. sayfadan hızlı kapak küçük resmi (`CoverThumbnailStore` + `CoverThumbnailLoader`) üretip disk/RAM önbelleğinde saklamak, 2–4 sütunlu Grid / kompakt Liste görünümü geçişini ve okuma ilerleme çubuğunu sunmak ve her klasör için 7 seçenekli özel renk ataması eklemek.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/library/LibraryModels.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryRepository.kt`
- `app/src/main/java/com/cpdf/app/library/CoverThumbnailStore.kt`
- `app/src/main/java/com/cpdf/app/library/CoverThumbnailLoader.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryAdapter.kt`
- `app/src/main/java/com/cpdf/app/MainActivity.kt`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/res/layout/item_library_entry.xml`
- `app/src/main/res/layout/item_library_grid_folder.xml`
- `app/src/main/res/layout/item_library_grid_doc.xml`
- `app/src/main/res/drawable/ic_view_grid.xml`
- `app/src/main/res/drawable/ic_view_list.xml`
- `app/src/main/res/values/colors.xml`
- `app/src/main/res/values-night/colors.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/cpdf/app/library/LibraryRepositoryTest.kt`
- `app/src/test/java/com/cpdf/app/library/CoverThumbnailStoreTest.kt`

## Yapılacaklar

- [x] `LibraryModels.kt` ve `LibraryRepository.kt` içine `LibraryViewMode` (`LIST`/`GRID`), 7 renkli `FolderColor`, geriye uyumlu TSV klasör renk kaydı ve belgeye klasör rengi aktarımı ekle.
- [x] `CoverThumbnailStore.kt` (saf Kotlin disk dosya yönetimi, oran hesaplama, migration, orphan temizliği) ve `CoverThumbnailLoader.kt` (LRU RAM cache + sınırlı IO pool + `PdfRenderer` 1. sayfa JPEG önbellekleme) oluştur.
- [x] Grid ve Liste kart yerleşimlerini (`item_library_grid_folder.xml`, `item_library_grid_doc.xml`, güncellenen `item_library_entry.xml`, `activity_main.xml`) ve ikonları ekle.
- [x] `LibraryAdapter.kt` içinde ViewHolder geri dönüşümü güvenli asenkron kapak bağlama, okuma ilerleme çubuğu ve renkli klasör rozetleri uygula.
- [x] `MainActivity.kt` içinde Grid/Liste görünüm geçişi (`SharedPreferences` kalıcı), 7 renkli klasör oluşturma/düzenleme diyaloğu, breadcrumb klasör rengi ve URI relink/silme kapak senkronizasyonunu bağla.
- [x] `LibraryRepositoryTest` ve `CoverThumbnailStoreTest` birim testlerini ekle ve `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` ile doğrula.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` `BUILD SUCCESSFUL` ve tüm birim testler 0 hata ile geçer.
- [x] Grid ↔ Liste geçişinde bölüm başlıkları tam genişlikte, belgeler 1. sayfa kapak önizlemesi ve okuma ilerleme çubuğuyla akıcı listelenir.
- [x] Eski `v1.0` `library_index.v1` kayıtları kırılmadan okunur (`FolderColor.AMBER` varsayılanı).

## Notlar ve Kararlar

- `minSdk = 29` uyumluluğu nedeniyle disk önbelleğinde `Bitmap.CompressFormat.WEBP_LOSSY` (API 30+) yerine `Bitmap.CompressFormat.JPEG` (%85 kalite) kullanılır.
