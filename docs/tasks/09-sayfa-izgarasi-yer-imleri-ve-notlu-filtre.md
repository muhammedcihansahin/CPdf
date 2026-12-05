# 09 - Sayfa Küçük Resim Izgarası, Yer İmleri ve "Sadece Notlu Sayfalar" Filtresi

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `08`
- **Hedef Kapsam:** Çok sayfalı PDF belgelerinde görsel sayfa gezgini, yer imi yönetimi ve notlu sayfa filtreleme

## Amaç

Editör içerisinden açılan **Sayfa Küçük Resim Izgarası** panelini geliştirerek kullanıcının 500+ sayfalık PDF'lerde tüm sayfaları hızlıca önizleyip atlayabilmesini, sayfalara **Yer İmi (Bookmark)** ekleyebilmesini ve sayfaları **Tümü / Yer İmleri / Sadece Notlu Sayfalar** olarak filtreleyebilmesini sağlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/editor/PageNavigatorModels.kt`
- `app/src/main/java/com/cpdf/app/editor/PageNavigatorSheet.kt`
- `app/src/main/java/com/cpdf/app/editor/PageThumbnailAdapter.kt`
- `app/src/main/java/com/cpdf/app/editor/PageThumbnailLoader.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfDocumentSession.kt`
- `app/src/main/java/com/cpdf/app/storage/InkSidecarRepository.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/res/layout/sheet_page_navigator.xml`
- `app/src/main/res/layout/item_page_thumbnail.xml`
- `app/src/main/res/drawable/ic_pages_grid.xml`
- `app/src/main/res/drawable/ic_bookmark_filled.xml`
- `app/src/main/res/drawable/ic_bookmark_outline.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/cpdf/app/editor/PageNavigatorAndBookmarksTest.kt`

## Yapılacaklar

- [x] Belge bazlı yer imi (`Set<Int>`) kalıcılığını ve URI yeniden bağlama taşımasını (`bookmarks.v1`) `InkSidecarRepository` içine ekle.
- [x] `PdfDocumentSession.renderPageThumbnail` ve `PageThumbnailLoader` üzerinden görünür aralıkları tembel (lazy) ve küçük çözünürlüklü render eden sayfa küçük resim yükleyici oluştur.
- [x] Sayfa kartlarında not rozeti (`✎`), yer imi yıldız düğmesi ve aktif sayfa vurgusu gösteren ızgara arayüzünü tasarla (`sheet_page_navigator.xml`, `item_page_thumbnail.xml`).
- [x] **Tümü / Yer İmleri / Notlu Sayfalar** filtre çiplerini, hızlı alt yıldız düğmesini ve tıklandığında ilgili sayfaya anında sıçramayı bağla.
- [x] Birim testleri (`PageNavigatorAndBookmarksTest`) ve Gradle build ile doğrula.

## Doğrulama / Kabul Kriterleri

- [x] 1000+ sayfalık PDF'lerde bile küçük resim ızgarası OOM olmadan yalnızca ekrandaki kartları render eder.
- [x] Yer imleri oturumlar arası korunur ve `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` geçer.

## Notlar ve Kararlar

- Küçük resimler düşük bellekli LRU havuzundan sunulur ve sheet kapatıldığında geçici bitmaps temizlenir.
