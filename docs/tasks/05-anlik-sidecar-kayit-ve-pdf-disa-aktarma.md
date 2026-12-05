# 05 - Anlık Hafif Sidecar Vektör Kayıt ve Gömülü PDF Dışa Aktarma

- **Durum:** `[ ]` Beklemede
- **Bağımlılıklar:** `04`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Büyük boyutlu PDF dosyalarında her kalem darbesinde tüm PDF dosyasını baştan yazarak kasmaya yol açmamak için sayfa bazlı yüksek hızlı ikili (binary) sidecar vektör kayıt altyapısını kurmak; ayrıca kullanıcı istediğinde tüm notları PDF sayfalarının üzerine vektör/yüksek kaliteli katman olarak gömüp yeni bir PDF dosyası olarak dışa aktarmayı sağlamak.

## İlgili Dosyalar (Scope)

- `app/src/main/java/com/cpdf/app/storage/SidecarBinaryCodec.kt`
- `app/src/main/java/com/cpdf/app/storage/InkSidecarRepository.kt`
- `app/src/main/java/com/cpdf/app/export/PdfVectorExporter.kt`
- `app/src/main/java/com/cpdf/app/editor/EditorActivity.kt`
- `app/src/main/java/com/cpdf/app/editor/PdfCanvasView.kt`
- `app/src/test/java/com/cpdf/app/storage/SidecarBinaryCodecTest.kt`

## Yapılacaklar

- [ ] Sayfa bazlı kompakt ikili format (`SidecarBinaryCodec`) tasarlamak (sürüm başlığı, vuruş sayısı, kalem tipi, ARGB renk, kalınlık, nokta dizileri); tek bir sayfanın kaydedilmesini/okunmasını milisaniyeler seviyesinde tutmak.
- [ ] `InkSidecarRepository` ile belge kimliğine (`documentKey`) göre yalnızca değişen (dirty) sayfaları arka planda otomatik/anlık diske yazmak ve sayfa görünür olduğunda tembel (lazy) yüklemek.
- [ ] `PdfVectorExporter` ile seçilen sayfa aralığını veya tüm belgeyi, üzerindeki vektör kalem çizimlerini gömerek SAF üzerinden kullanıcının seçtiği hedefe yeni `.pdf` olarak dışa aktarmak (ilerleme göstergesi ve iptal desteğiyle, OOM korumalı sayfa sayfa akış).
- [ ] `EditorActivity` menüsüne "PDF Olarak Dışa Aktar" ve anlık kayıt durum göstergesini bağlamak.

## Doğrulama / Kabul Kriterleri

- [ ] `./gradlew assembleDebug testDebugUnitTest` hatasız geçer.
- [ ] `SidecarBinaryCodecTest` farklı kalem tipleri ve çok noktalı vuruşların kayıpsız round-trip seri/deseri edilmesini doğrular.
- [ ] Büyük PDF'de tek sayfa düzenlemesi diğer sayfaları yeniden yazmaz.

## Notlar ve Kararlar

- _Görev yürütülürken alınan teknik kararlar ve gözlemler buraya eklenir._
