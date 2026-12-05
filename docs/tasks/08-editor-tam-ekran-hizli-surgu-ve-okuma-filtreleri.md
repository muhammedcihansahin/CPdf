# 08 - Editörde Tam Ekran Modu, Hızlı Sayfa Sürgüsü, Genişlik Kilidi ve Gece/Sepya Okuma Filtresi

- **Durum:** `[ ]` Beklemede
- **Bağımlılıklar:** `07`
- **Hedef Kapsam:** Büyük PDF okuma/yazma oturumlarında odak, hızlı sayfa gezintisi ve göz konforu paketi

## Amaç

Editör arayüzüne tek dokunuşla üst/alt çubukları gizleyen **Tam Ekran Modu**, uzun belgelerde sağ kenardan hızlı sayfa atlamayı sağlayan baloncuklu **Hızlı Sayfa Sürgüsü (Fast Scroller)**, **Yatay Genişlik Kilidi (Fit-to-Width Lock)** ve el yazısı mürekkep renklerini bozmadan sayfayı dönüştüren **Gece / Sepya Okuma Filtresi** eklemek.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/model/GestureConfig.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/cpdf/app/pdf/PdfViewportMathTest.kt`

## Yapılacaklar

- [ ] Sistem barları ve editör üst/alt çubuklarını yumuşak geçişle gizleyip tek dokunuş/yüzen düğme ile açan **Tam Ekran Modu** ekle.
- [ ] Sağ kenarda aktif kaydırmada beliren, tutulup sürüklendiğinde canlı sayfa önizleme baloncuğu gösteren **Hızlı Sayfa Sürgüsü** ekle.
- [ ] `PdfCanvasView` içine yatay kaydırmayı ve sayfa genişliği dışına taşmayı kilitleyen **Genişlik Kilidi (Fit-to-Width Lock)** desteğini ekle.
- [ ] PDF katmanına mürekkep katmanından bağımsız `ColorMatrixColorFilter` uygulayan **Normal / Akıllı Gece (Ters Çevrilmiş) / Sepya** okuma filtresi seçici ekle ve tercihi kalıcı yap.
- [ ] Birim testleri (`PdfViewportMathTest` / okuma modu konfigürasyonu) ve Gradle build ile doğrula.

## Doğrulama / Kabul Kriterleri

- [ ] Gece filtresinde PDF sayfası koyulaşırken kalem/fosforlu mürekkep renkleri bozulmadan okunaklı kalır.
- [ ] `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` hatasız geçer.

## Notlar ve Kararlar

- Okuma filtresi yalnızca ekran çizim katmanına (`PdfTileCache` bitmaps çizilirken `Paint.colorFilter`) uygulanır; `PdfVectorExporter` orijinal PDF renklerini korur.
