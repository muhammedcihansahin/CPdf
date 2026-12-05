# 02 - Yüksek Performanslı Büyük PDF Motoru

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `01`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Yüzlerce sayfalık veya yüzlerce MB boyutundaki PDF dosyalarını belleği taşırmadan ve kasmadan açan; native C++ PDFium tabanlı `PdfRenderer`, viewport bölgesel karo (tile) render sistemi, LRU bitmap havuzu ve hızlı kaydırmada görünmeyen render işlerini anında iptal eden yüksek performanslı PDF görüntüleme motorunu oluşturmak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/pdf/PdfDocumentSession.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfPageMetrics.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfTileKey.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfTileCache.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfRenderCoordinator.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/MainActivity.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/AndroidManifest.xml`
- `app/src/test/java/com/cpdf/app/pdf/PdfViewportMathTest.kt`

## Yapılacaklar

- [x] SAF URI / `ParcelFileDescriptor` üzerinden tek seferlik `PdfRenderer` oturumu açıp tüm sayfaların yalnızca hafif boyut/ofset indeksini (`PdfPageMetrics`) önbelleğe alan `PdfDocumentSession` sınıfını yazmak.
- [x] Sayfa/karo anahtarlı bellek-duyarlı `PdfTileCache` (LRU bitmap havuzu + güvenli bellek kırpma) oluşturmak.
- [x] Öncelikli kuyruk + `CoroutineDispatcher` (sınırlı eşzamanlılık, düşük çözünürlüklü önizleme + yüksek çözünürlüklü yakınlaştırma karoları) ve görünür alandan çıkan işlerin anında iptalini sağlayan `PdfRenderCoordinator` geliştirmek.
- [x] Donanım hızlandırmalı özel 2D `PdfCanvasView` bileşeninde çok sayfalı dikey kaydırma, `OverScroller` ile akıcı ivmeli kaydırma (fling), iki parmak pinch-zoom ve tek parmak kaydırma desteğini kurmak.
- [x] `EditorActivity` ve hızlı sayfa atlama / durum çubuğu (sayfa X / N, zoom %, slider) arayüzünü bağlamak ve cihazdan SAF ile PDF seçip doğrudan açmayı (`MainActivity` + `ACTION_VIEW` PDF intent) etkinleştirmek.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug testDebugUnitTest --stacktrace` hatasız geçer (`app-debug.apk` üretilir).
- [x] `PdfViewportMathTest` (9 test: karışık boyut yerleşimi, 2000 sayfalık O(log N) binary search, karo grid bölme, zoom bucket, scroll clamp, pinch anchor ve lazy sayfa boyutu güncelleme) ve `GestureConfigTest` (4 test) geçer.
- [x] Tek parmak kaydırma ve pinch-zoom sırasında UI thread'de bloklayıcı PDF render çağrısı bulunmaz; tüm `PdfRenderer` işlemleri tekil arka plan iş parçacığında serileştirilir ve ekrandan çıkan görevler anında düşürülür.

## Notlar ve Kararlar

- Büyük PDF'lerin milisaniyeler içinde açılması için ilk 16 sayfanın boyutları açılışta okunur, kalan sayfalar 0. sayfanın boyutunu başlangıç tahmini olarak alır ve kullanıcı o sayfalara geldiğinde gerçek boyutlar görünür sayfa çapasını bozmadan otomatik güncellenir.
- `PdfTileCache` içinde API 29+ donanım bitmap çizimiyle yarış durumunu (recycled bitmap hatası) önlemek için `entryRemoved` içinde manuel `recycle()` çağrılmadı; bellek sınırları `LruCache` (önizlemeler max 24 MB, karolar max 64 MB) + `onTrimMemory` ile yönetildi.
- Görev 03'te dokunmadan eklenebilmesi için `PdfCanvasView` içine `PageOverlayDrawer` ve `externalTouchInterceptor` kancaları hazır bırakıldı.
