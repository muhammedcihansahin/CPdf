# 02 - Yüksek Performanslı Büyük PDF Motoru

- **Durum:** `[ ]` Beklemede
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

- [ ] SAF URI / `ParcelFileDescriptor` üzerinden tek seferlik `PdfRenderer` oturumu açıp tüm sayfaların yalnızca hafif boyut/ofset indeksini (`PdfPageMetrics`) önbelleğe alan `PdfDocumentSession` sınıfını yazmak.
- [ ] Sayfa/karo anahtarlı bellek-duyarlı `PdfTileCache` (LRU bitmap havuzu + `inBitmap` yeniden kullanımı) oluşturmak.
- [ ] Öncelikli kuyruk + `CoroutineDispatcher` (sınırlı eşzamanlılık, düşük çözünürlüklü önizleme + yüksek çözünürlüklü yakınlaştırma karoları) ve görünür alandan çıkan işlerin anında iptalini sağlayan `PdfRenderCoordinator` geliştirmek.
- [ ] Donanım hızlandırmalı özel 2D `PdfCanvasView` bileşeninde çok sayfalı dikey kaydırma, `OverScroller` ile akıcı ivmeli kaydırma (fling), iki parmak pinch-zoom ve tek parmak kaydırma desteğini kurmak.
- [ ] `EditorActivity` ve hızlı sayfa atlama / durum çubuğu (sayfa X / N, zoom %, sürüm) arayüzünü bağlamak ve cihazdan SAF ile PDF seçip doğrudan açmayı (`MainActivity` + `ACTION_VIEW` PDF intent) etkinleştirmek.

## Doğrulama / Kabul Kriterleri

- [ ] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [ ] `PdfViewportMathTest` (karo grid bölme, görünür sayfa aralığı binary search ve zoom clamp matematiği) birim testleri geçer.
- [ ] Tek parmak kaydırma ve pinch-zoom sırasında UI thread'de bloklayıcı PDF render çağrısı bulunmaz.

## Notlar ve Kararlar

- _Görev yürütülürken alınan teknik kararlar ve gözlemler buraya eklenir._
