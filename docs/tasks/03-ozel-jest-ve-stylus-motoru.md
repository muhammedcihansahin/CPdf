# 03 - Özel Jest Durum Makinesi, 0.8 sn Devamlı Yazım ve S-Pen Motoru

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `02`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Uygulamanın kalbi olan özel dokunma jest durum makinesini (1 parmak kaydır, çift tıkla-tut-sürükle çiz, çizim sonrası `0.8 sn` devamlı yazım penceresi, üçlü tıkla-tut-sürükle sil, 2 parmak geri al, 3 parmak ileri al, pinch-zoom iptali) ile `TOOL_TYPE_STYLUS` (S-Pen) doğrudan yazım & avuç içi reddi (palm rejection) desteğini ve temel düşük gecikmeli vektör mürekkep katmanını kurmak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/gesture/GestureStateMachine.kt`
- `app/src/main/java/com/cpdf/app/gesture/TouchRouter.kt`
- `app/src/main/java/com/cpdf/app/ink/InkStroke.kt`
- `app/src/main/java/com/cpdf/app/ink/PageInkLayer.kt`
- `app/src/main/java/com/cpdf/app/ink/InkCommandStack.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/res/layout/activity_editor.xml`
- `app/src/test/java/com/cpdf/app/gesture/GestureStateMachineTest.kt`
- `app/src/test/java/com/cpdf/app/ink/InkCommandStackTest.kt`

## Yapılacaklar

- [x] Android `View` bağımlılığından bağımsız, saf zaman/koordinat tabanlı `GestureStateMachine` geliştirmek:
  - 1. basışta parmak sürüklenirse anında `PAN_SCROLL`
  - 2. basışta parmak kalkmadan sürüklenirse (3. tıkı beklemeden) anında `DRAW_PEN`
  - Çizim bitip parmak kalkınca `drawGraceWindowMs` (`800 ms`, özelleştirilebilir) boyunca `DRAW_GRACE` aktif kalması; süre içinde tek dokunuşta yeni çizime girip süreyi sıfırlaması; süre dolunca veya pinch yapılınca `IDLE`/`PAN_SCROLL`'a dönmesi
  - 3. basışta parmak kalkmadan sürüklenirse anında `ERASE`
  - Çoklu parmak dokunuşunda hareket olmadan kalkarsa 2 parmak = Undo, 3 parmak = Redo tetiklenmesi
- [x] `TouchRouter` ile `TOOL_TYPE_STYLUS` algılaması: stylus yakında/temastayken tek dokunuşla doğrudan çizim, stylus yan tuşu/silgisi ile silme ve parmak avuç içi reddi; stylus yokken parmak jestlerinin çalışması.
- [x] Sıfır GC baskısı hedefli primitive `FloatArray` nokta tamponları (`x`, `y`, `pressure`, `timestamp`) ile sayfa koordinatlarında (PDF point tabanlı `0..page.widthPt, 0..page.heightPt`) `InkStroke`, `PageInkLayer` ve sayfa bazlı `InkCommandStack` (Undo/Redo) yazmak.
- [x] `PdfCanvasView` üzerinde canlı çizim önizlemesi + `EditorActivity` içinde hafif mod göstergesi (`Kaydırma` / `Yazım (0.8s)` / `Silgi` / `S-Pen`) ve grace süresi ayar seçeneği eklemek.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [x] `GestureStateMachineTest` tüm senaryoları (tek parmak kaydır, çift tık-tut çiz, 0.8 sn grace penceresi devam/bitiş, üçlü tık-tut sil, 2/3 parmak Undo/Redo, pinch iptali, stylus önceliği) kapsamlı biçimde doğrular.

## Notlar ve Kararlar

- `GestureStateMachine`, `InkStroke`, `PageInkLayer` ve `InkCommandStack` tamamen saf Kotlin (Android framework bağımlılığı olmadan) yazılarak hızlı JVM birim testleri sağlandı.
- Vuruş koordinatları yakınlaştırmadan bağımsız olması ve Görev 04/05 ile doğrudan uyumlu olması için sayfa yerel PDF point (`0..page.widthPt`, `0..page.heightPt`) uzayında saklandı.
- `TouchRouter`, Android `MotionEvent.eventTime` ile uyumlu olması için `SystemClock.uptimeMillis()` zaman tabanını kullandı, stylus çizim/silmede `historySize` örneklerini oynattı ve API 33+ `MotionEvent.FLAG_CANCELED` OS avuç reddi sinyallerini işledi.
- `PageInkLayer.insertStrokes` ardışık silgi sürüklemelerinde Z-sırasını birebir korumak için silme kayıtlarını ters kronolojik sırayla geri oynatacak şekilde tasarlandı (`InkCommandStackTest` ile doğrulandı).
- Doğrulama: `./gradlew assembleDebug testDebugUnitTest --stacktrace` ile `BUILD SUCCESSFUL` ve toplam `30/30` test geçti (`GestureStateMachineTest` 13/13, `InkCommandStackTest` 4/4, `PdfViewportMathTest` 9/9, `GestureConfigTest` 4/4).
