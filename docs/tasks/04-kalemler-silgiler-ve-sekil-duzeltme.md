# 04 - Kalem Çeşitleri, Favori Çubuğu, Çift Modlu Silgi ve Şekil Düzeltme

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `03`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Samsung Notes benzeri zengin çizim deneyimini sağlamak için 3 farklı kalem motorunu (Tükenmez, hız/basınç duyarlı Dolma Kalem, yarı saydam Fosforlu), hızlı geçiş sağlayan Favori Kalem Çubuğunu, çift modlu silgiyi (Çizgi silgisi + vektör bölme yapan Alan silgisi) ve parmağı çizim sonunda kısa süre tutunca çalışan Otomatik Şekil Düzeltme (Hold-to-Snap) algoritmasını eklemek.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/ink/PenRenderer.kt`
- `app/src/main/java/com/cpdf/app/ink/PenPreset.kt`
- `app/src/main/java/com/cpdf/app/ink/StrokeEraser.kt`
- `app/src/main/java/com/cpdf/app/ink/ShapeRecognizer.kt`
- `app/src/main/java/com/cpdf/app/editor/FavoritePensBarView.kt`
- `app/src/main/java/com/cpdf/app/editor/PenSettingsSheet.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/res/layout/view_favorite_pens_bar.xml`
- `app/src/test/java/com/cpdf/app/ink/StrokeEraserAndShapeTest.kt`

## Yapılacaklar

- [x] `PenRenderer` içinde 3 kalem tipini düşük gecikmeli `Path` / değişken genişlikli poligon render ile gerçeklemek:
  - `BALLPOINT`: sabit kalınlık + quadratic Bezier yumuşatma
  - `FOUNTAIN`: kalem hızı (EMA) ve stylus basıncına göre dinamik incelip kalınlaşan poligon şerit ucu
  - `HIGHLIGHTER`: yarı saydam, kare uçlu (`BlendMode.MULTIPLY`) fosforlu çizim
- [x] `PenPreset` ve Samsung Notes tarzı daraltılabilir/sabitlenebilir **Favori Kalem Çubuğu** (`FavoritePensBarView`) + canlı önizlemeli renk/kalınlık/kalem tipi/silgi ayar penceresi (`PenSettingsSheet`) eklemek.
- [x] `StrokeEraser` içinde iki silgi tipini Undo/Redo destekli olarak gerçeklemek:
  - **Çizgi (Stroke) silgisi:** dokunulan tüm vuruşu tek hamlede siler
  - **Alan (Area) silgisi:** silgi yarıçapıyla kesişen segmentleri daire-doğru parçası kesişimiyle kesip vuruşu alt parçalara bölerek gerçek kısmi silme yapar (`PageSnapshotDelta` ile atomik Undo/Redo)
- [x] `ShapeRecognizer` ile çizim bitiminde parmak/kalem ~450 ms sabit kaldığında (Hold-to-Snap) vuruşu geometrik olarak düz çizgi, dikdörtgen, daire, elips veya üçgene dönüştürmek ve titreşim (`CLOCK_TICK`) + mod göstergesi geri bildirimi vermek.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [x] `StrokeEraserAndShapeTest` hem alan silgisinin çizgiyi doğru bölmesini hem de `ShapeRecognizer`'ın çizgi/daire/elips/dikdörtgen/üçgen tespitini birim testlerle doğrular.

## Notlar ve Kararlar

- `PenPreset`, `StrokeEraser` ve `ShapeRecognizer` saf Kotlin (Android framework bağımlılığı olmadan) tutuldu; `PenRenderer` ise `BlendMode.MULTIPLY` ve `LruCache` yol önbelleğiyle sıfır-GC çizim yapacak şekilde ayrıştırıldı.
- Çok adımlı Çizgi/Alan silme sürüklemelerinde Z-sırasını bozmadan tek hamlede geri alabilmek için `InkCommand.PageSnapshotDelta` ve `PageInkLayer.setStrokes` eklendi.
- `ShapeRecognizer` kenar ortasından başlayan dikdörtgen/üçgen çizimlerinde RDP birleşme noktası (seam) köşelerini açı eşiğiyle temizleyerek yüksek doğruluk sağlar; Hold-to-Snap gerçekleştikten sonra parmak kaldırma noktasının eklenmesi engellendi.
- Doğrulama: `./gradlew assembleDebug testDebugUnitTest --stacktrace` ile `BUILD SUCCESSFUL` ve toplam `38/38` test geçti (`StrokeEraserAndShapeTest` 8/8, `GestureStateMachineTest` 13/13, `InkCommandStackTest` 4/4, `PdfViewportMathTest` 9/9, `GestureConfigTest` 4/4).
