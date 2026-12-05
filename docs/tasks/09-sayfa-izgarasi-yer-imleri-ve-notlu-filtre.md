# 09 - Sayfa Küçük Resim Izgarası, Yer İmleri ve "Sadece Notlu Sayfalar" Filtresi

- **Durum:** `[ ]` Beklemede
- **Bağımlılıklar:** `08`
- **Hedef Kapsam:** Çok sayfalı PDF belgelerinde görsel sayfa gezgini, yer imi yönetimi ve notlu sayfa filtreleme

## Amaç

Editör içerisinden açılan **Sayfa Küçük Resim Izgarası** panelini geliştirerek kullanıcının 500+ sayfalık PDF'lerde tüm sayfaları hızlıca önizleyip atlayabilmesini, sayfalara **Yer İmi (Bookmark)** ekleyebilmesini ve sayfaları **Tümü / Yer İmleri / Sadece Notlu Sayfalar** olarak filtreleyebilmesini sağlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/editor/PageNavigatorSheet.kt`
- `app/src/main/java/com/cpdf/app/editor/PageThumbnailAdapter.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryModels.kt`
- `app/src/main/java/com/cpdf/app/library/LibraryRepository.kt`
- `app/src/main/java/com/cpdf/app/storage/InkSidecarRepository.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/res/layout/sheet_page_navigator.xml`
- `app/src/main/res/layout/item_page_thumbnail.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/cpdf/app/library/LibraryRepositoryTest.kt`

## Yapılacaklar

- [ ] Belge bazlı yer imi (`Set<Int>`) ve filtre durumunu kalıcı/hızlı okunur şekilde `LibraryRepository` veya sidecar meta dosyasına ekle.
- [ ] `PdfDocumentSession` üzerinden görünür aralıkları tembel (lazy) ve küçük çözünürlüklü render eden sayfa küçük resim yükleyici oluştur.
- [ ] Sayfa kartlarında not rozeti (`✎`), yer imi yıldız düğmesi ve aktif sayfa vurgusu gösteren ızgara arayüzünü tasarla (`sheet_page_navigator.xml`, `item_page_thumbnail.xml`).
- [ ] **Tümü / Yer İmleri / Notlu Sayfalar** filtre çiplerini ve tıklandığında ilgili sayfaya anında sıçramayı bağla.
- [ ] Birim testleri ve Gradle build ile doğrula.

## Doğrulama / Kabul Kriterleri

- [ ] 1000+ sayfalık PDF'lerde bile küçük resim ızgarası OOM olmadan yalnızca ekrandaki kartları render eder.
- [ ] Yer imleri oturumlar arası korunur ve `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` geçer.

## Notlar ve Kararlar

- Küçük resimler düşük bellekli LRU havuzundan sunulur ve sheet kapatıldığında geçici bitmaps temizlenir.
