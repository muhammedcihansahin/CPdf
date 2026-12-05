# 04 - Kalem Çeşitleri, Favori Çubuğu, Çift Modlu Silgi ve Şekil Düzeltme

- **Durum:** `[ ]` Beklemede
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

- [ ] `PenRenderer` içinde 3 kalem tipini düşük gecikmeli `Path` / değişken genişlikli poligon render ile gerçeklemek:
  - `BALLPOINT`: sabit kalınlık + Catmull-Rom/quadratic Bezier yumuşatma
  - `FOUNTAIN`: kalem hızı ve stylus basıncına göre dinamik incelip kalınlaşan uç
  - `HIGHLIGHTER`: yarı saydam, düz/kare uçlu fosforlu çizim
- [ ] `PenPreset` ve Samsung Notes tarzı kaydırılabilir/sabitlenebilir **Favori Kalem Çubuğu** (`FavoritePensBarView`) + renk/kalınlık/kalem tipi ayar penceresi (`PenSettingsSheet`) eklemek.
- [ ] `StrokeEraser` içinde iki silgi tipini Undo/Redo destekli olarak gerçeklemek:
  - **Çizgi (Stroke) silgisi:** dokunulan tüm vuruşu tek hamlede siler
  - **Alan (Area) silgisi:** silgi yarıçapıyla kesişen segmentleri kesip vuruşu alt parçalara bölerek gerçek kısmi silme yapar
- [ ] `ShapeRecognizer` ile çizim bitiminde parmak/kalem ~450 ms sabit kaldığında (Hold-to-Snap) vuruşu geometrik olarak düz çizgi, dikdörtgen, daire/elips veya üçgene dönüştürmek ve hafif titreşim/görsel geri bildirim vermek.

## Doğrulama / Kabul Kriterleri

- [ ] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [ ] `StrokeEraserAndShapeTest` hem alan silgisinin çizgiyi doğru bölmesini hem de `ShapeRecognizer`'ın çizgi/daire/dikdörtgen/üçgen tespitini birim testlerle doğrular.

## Notlar ve Kararlar

- _Görev yürütülürken alınan teknik kararlar ve gözlemler buraya eklenir._
