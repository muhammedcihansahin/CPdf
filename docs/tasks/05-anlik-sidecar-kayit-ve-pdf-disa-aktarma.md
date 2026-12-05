# 05 - Anlık Hafif Sidecar Vektör Kayıt ve Gömülü PDF Dışa Aktarma

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `04`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Büyük boyutlu PDF dosyalarında her kalem darbesinde tüm PDF dosyasını baştan yazarak kasmaya yol açmamak için sayfa bazlı yüksek hızlı ikili (binary) sidecar vektör kayıt altyapısını kurmak; ayrıca kullanıcı istediğinde tüm notları PDF sayfalarının üzerine vektör/yüksek kaliteli katman olarak gömüp yeni bir PDF dosyası olarak dışa aktarmayı sağlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/storage/SidecarBinaryCodec.kt`
- `app/src/main/java/com/cpdf/app/storage/InkSidecarRepository.kt`
- `app/src/main/java/com/cpdf/app/export/PdfVectorExporter.kt`
- `app/src/main/java/com/cpdf/app/ink/PageInkLayer.kt`
- `app/src/main/java/com/cpdf/app/pdf/PdfDocumentSession.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/test/java/com/cpdf/app/storage/SidecarBinaryCodecTest.kt`

## Yapılacaklar

- [x] Sayfa bazlı kompakt ikili format (`SidecarBinaryCodec`) tasarlamak (sürüm başlığı, vuruş sayısı, kalem tipi, ARGB renk, kalınlık, nokta dizileri); tek bir sayfanın kaydedilmesini/okunmasını milisaniyeler seviyesinde tutmak.
- [x] `InkSidecarRepository` ile belge kimliğine (`documentKey`) göre yalnızca değişen (dirty) sayfaları arka planda otomatik/anlık diske yazmak ve sayfa görünür olduğunda tembel (lazy) yüklemek.
- [x] `PdfVectorExporter` ile seçilen sayfa aralığını veya tüm belgeyi, üzerindeki vektör kalem çizimlerini gömerek SAF üzerinden kullanıcının seçtiği hedefe yeni `.pdf` olarak dışa aktarmak (ilerleme göstergesi ve iptal desteğiyle, OOM korumalı sayfa sayfa akış).
- [x] `EditorActivity` menüsüne "PDF Olarak Dışa Aktar" ve anlık kayıt durum göstergesini bağlamak.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [x] `SidecarBinaryCodecTest` farklı kalem tipleri ve çok noktalı vuruşların kayıpsız round-trip seri/deseri edilmesini doğrular.
- [x] Büyük PDF'de tek sayfa düzenlemesi diğer sayfaları yeniden yazmaz.

## Notlar ve Kararlar

- `SidecarBinaryCodec` (`MAGIC = 0x43504446`, v1 big-endian ikili format) ve `InkSidecarRepository` saf Kotlin tutularak tüm seri/deseri, kirli sayfa ve eşzamanlılık testleri JVM üzerinde doğrulandı.
- Arka plan kaydı sırasında yeni çizimlerin kaybolmasını önlemek için `PageInkLayer` üzerine monoton `revision` / `savedRevision` takibi, `markSaved` ve yarış-güvenli `loadPersistedStrokes` birleştirmesi eklendi.
- `PdfVectorExporter`, sayfa sayfa `PdfDocumentSession.renderPageForExport` + `PenRenderer` kullanır; bellekteki ve yalnızca diskteki sayfaları birleştirir ve her sayfanın `Bitmap` kaynağını `pdfDocument.finishPage` sonrasında anında geri kazandırarak (recycle) OOM riskini ortadan kaldırır.
- Doğrulama: `./gradlew assembleDebug testDebugUnitTest --stacktrace` ile `BUILD SUCCESSFUL` ve toplam `43/43` test geçti (`SidecarBinaryCodecTest` 5/5, `StrokeEraserAndShapeTest` 8/8, `GestureStateMachineTest` 13/13, `InkCommandStackTest` 4/4, `PdfViewportMathTest` 9/9, `GestureConfigTest` 4/4).
