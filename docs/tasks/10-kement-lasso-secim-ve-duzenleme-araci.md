# 10 - Kement (Lasso) Seçim, Taşıma, Boyutlandırma, Renk Değiştirme ve Kopyalama Aracı

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `09`
- **Hedef Kapsam:** Çizilen vektör mürekkep izlerini seçip dönüştüren etkileşimli Lasso aracı ve geri al/ileri al komutları

## Amaç

Samsung Notes tarzı **Kement (Lasso) Seçim Aracını** favori araç çubuğuna ekleyerek kullanıcının mevcut el yazısı çizimlerini çevreleyip seçmesini; seçim kutusuyla taşımasını, köşelerden ölçekleyip döndürmesini, rengini veya kalınlığını sonradan değiştirmesini, kopyalayıp aynı veya başka sayfaya yapıştırmasını sağlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/ink/LassoTool.kt`
- `app/src/main/java/com/cpdf/app/ink/InkStroke.kt`
- `app/src/main/java/com/cpdf/app/ink/InkCommandStack.kt`
- `app/src/main/java/com/cpdf/app/ink/PageInkLayer.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/editor/FavoritePensBarView.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/res/layout/view_favorite_pens_bar.xml`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/test/java/com/cpdf/app/ink/LassoToolTest.kt`
- `app/src/test/java/com/cpdf/app/ink/InkCommandStackTest.kt`

## Yapılacaklar

- [x] `LassoTool.kt` içinde çokgen içi test (`point-in-polygon`) ve çizgi-kement kesişim algoritmasıyla hızlı vektör seçimi ve bounding-box hesaplamasını yaz.
- [x] Seçili çizgiler için taşıma, köşeden orantılı ölçekleme, döndürme ve renk/kalınlık toplu güncelleme dönüşümlerini `InkCommandStack` üzerinden **Undo/Redo** uyumlu komutlar halinde uygula.
- [x] Belge içi **Kopyala / Yapıştır / Sil** panosunu ekle (sayfa değiştirdikten sonra yapıştırabilme).
- [x] `PdfCanvasView` üzerinde kesik çizgili kement izi, seçim çerçevesi tutamaçları ve yüzen hızlı aksiyon çubuğunu (`Renk`, `Kalınlık`, `Kopyala`, `Sil`) ekle.
- [x] `LassoToolTest` ve `InkCommandStackTest` birim testleriyle dönüştürme ve Undo/Redo doğruluğunu test et.

## Doğrulama / Kabul Kriterleri

- [x] Seçili çizgiler taşınıp rengi değiştirildikten sonra 2 parmak Undo ile tam eski haline döner ve anlık sidecar kaydına işlenir.
- [x] `./gradlew assembleDebug assembleRelease testDebugUnitTest --stacktrace` hatasız geçer.

## Notlar ve Kararlar

- Seçim dönüşümleri sayfa koordinatında (`pt`) yeni `InkStroke` kopyaları üretir; böylece PDF dışa aktarım ve sidecar formatıyla %100 uyumlu kalır.
