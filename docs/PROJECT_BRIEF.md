# Proje Özeti ve Kalıcı Bağlam

## Proje Durumu

- **Durum:** `CPdf v1.1 Yayınlandı (Görev 01–11 tamamlandı; v1.0 ve v1.1 APK'lar hazır)`
- **Amaç:** Samsung Notes benzeri, çok büyük boyutlu ve çok sayfalı PDF dosyalarında bile kasmadan çalışan, özel jest (gesture) ve S-Pen/Stylus destekli yüksek performanslı Android PDF okuma, yazma ve çizim uygulaması.
- **Mevcut Aşama:** `v1.1` yayınlandı (`apkler/CPdf-v1.1.apk`, `versionCode = 2`, `versionName = "1.1"`); kullanıcı tarafından seçilen tüm `v1.1` GUI ve üretkenlik özellikleri (`Görev 07–11`) tamamlandı.

## Teknik Altyapı (CPdf)

- **Proje Adı (`settings.gradle.kts`):** `CPdf`
- **Package / Namespace:** `com.cpdf.app`
- **Dil & Derleme:** Kotlin (AGP 9.0.1 built-in Kotlin, Gradle 9.2.1 Kotlin DSL, JVM 11) + Kotlin Coroutines + ViewBinding
- **SDK Sürümü:** `minSdk = 29`, `targetSdk = 36`, `compileSdk = 36`
- **UI & Çizim Katmanı:** XML Views (Material 3 DayNight) + saf Native Android Donanım Hızlandırmalı Özel 2D `View`/`Canvas` (`android:largeHeap="true"`)

## Kullanıcının Kalıcı Çalışma Kuralları ve Tercihleri

- **Kalıcı Bellek:** Söylenen tüm talimatlar, kararlar ve proje kuralları `.md` dosyalarına kaydedilir; yeni sohbette her şeyi baştan yazmak gerekmez.
- **Sürekli İlerleme Kaydı:** Yapılan her işlemden sonra ilerleme `.md` dosyalarına işlenir; yeni sohbette `"haydi devam"` denildiğinde kaldığımız yerden devam edilir.
- **Dengeli Görev Boyutu:** Görevler ne bir buton rengi değiştirmek kadar aşırı küçük (gereksiz tam proje okumasını önlemek için) ne de tek `.md` dosyasına sığmayacak kadar aşırı uzun olmalıdır.
- **GitHub ve Bulut Sürekliliği:** Proje GitHub üzerinde `muhammedcihansahin/CPdf` reposunda tutulur ve anlamlı adımlar sonrasında güncel tutulur ki buluttan da kesintisiz devam edilebilsin.
- **Sürümlü Derleme Çıktıları (`apkler/` ve `exeler/`):** Android projelerinde ana dizinde `apkler/` klasörü; Windows projelerinde ise önceki sürümü kaldırmayı soran `setup.exe` dosyasını da içeren `exeler/` klasörü oluşturulur. Güncel derleme çıktıları sürümlü olarak (`v1.0`, `v1.1`, ...) her zaman bu klasörde tutulur.
- **Uygulama İçi Sürüm Gösterimi:** Güncel sürüm bilgisi (`v1.0`, `v1.1`, ...) uygulamanın içinde kullanıcı tarafından görülebilen bir yerde mutlaka yazdırılır.

---

## CPdf Proje Özellikleri ve Tasarım Kararları

### Proje Amacı ve Özeti

Samsung Notes benzeri yüksek performanslı Android PDF okuma, yazma ve çizim uygulaması (`CPdf`). Çok büyük ve çok sayfalı PDF dosyalarında bile akıcı gezinme, milisaniyelik anlık kayıt ve düşük gecikmeli çizim deneyimi hedeflenir.

### Kapsam ve Özellik Listesi

- **Büyük PDF Okuma & Gezinme:** Native C++ PDFium (`PdfRenderer`), viewport tile rendering, LRU bitmap havuzu ve hızlı kaydırmada görünmeyen render işlerini anında iptal etme.
- **Kalemler ve Favori Çubuğu:**
  - 3 kalem tipi: **Tükenmez (Ballpoint)**, **Dolma (hız/basınç duyarlı Fountain)** ve **Fosforlu (yarı saydam Highlighter)**.
  - Samsung Notes tarzı hızlı geçiş sağlayan **Favori Kalem Çubuğu**.
- **Çift Modlu Silgi:** **Çizgi (Stroke) silgisi** ve vektör çizgi bölme ile gerçek kısmi silme yapan **Alan (Area) silgisi**.
- **Otomatik Şekil Düzeltme (Hold-to-Snap):** Çizim sonunda parmağı ~450 ms sabit tutunca düz çizgi, dikdörtgen, daire/elips veya üçgene otomatik düzeltme.
- **Dosya Yönetimi ve PDF Akışı:**
  - Son açılanlar + klasörlü kütüphane.
  - Cihazdan SAF ile PDF açma (kalıcı URI izni) + dış `ACTION_VIEW` PDF açma desteği.
  - Sayfa bazlı hafif ikili (binary) sidecar vektör formatı ile milisaniyelik anlık otomatik kayıt.
  - İsteğe bağlı olarak tüm çizimlerin PDF sayfasına gömülü olduğu yeni PDF dosyası olarak dışa aktarma.

### `v1.1` Onaylanan GUI ve Üretkenlik Kapsamı (Görev 07–11)

- **Kütüphane Kapak Önizlemeleri, Grid/Liste & Klasör Renkleri:** PDF'lerin 1. sayfasından disk/RAM önbellekli kapak küçük resmi üretimi, Samsung Notes tarzı 2–4 sütunlu Grid / kompakt Liste görünümü geçişi, okuma ilerleme çubuğu ve 7 renkli klasör seçimi/görünümü.
- **Editör Tam Ekran, Hızlı Sayfa Sürgüsü, Yatay Kilidi & Gece/Sepya Filtreleri:** Üst/alt çubukları gizleyen sürükleyici tam ekran modu, sağ kenarda parmakla tutulabilen hızlı sayfa sürgüsü, yatay kaymayı engelleyen sayfa genişliği kilidi ve mürekkep renklerini koruyan Akıllı Gece / Sepya okuma filtresi.
- **Sayfa Küçük Resim Izgarası, Yer İmleri & Notlu Sayfa Filtresi:** Büyük PDF'lerde tüm sayfaları veya yalnızca yıldızlı yer imlerini / el yazısı notu bulunan sayfaları listeleyen görsel sayfa gezgini.
- **Kement (Lasso) Seçim Aracı:** Çizilen el yazısı ve şekilleri kementle çevreleyip taşıma, boyutlandırma/döndürme, renk/kalınlık değiştirme ve kopyalayıp yapıştırma.
- **Sayfalar Arasına Not Sayfası Ekleme & `.cpink` Yedek Paketi:** PDF sayfaları arasına çizgili/kareli/noktalı sanal not sayfası ekleme (vektör PDF dışa aktarımına dahil) ve tüm kütüphane + sidecar notlarını tek `.cpink` paketi olarak yedekleyip geri yükleme.

### Mimari & Teknoloji Tercihleri

- **Kesinleşen Mimari (Onaylandı):** Kotlin + saf Native Android Donanım Hızlandırmalı Custom 2D `View`/`Canvas` + native C++ PDFium tabanlı Android `PdfRenderer` + viewport tile rendering & LRU bitmap havuzu + hızlı kaydırmada anlık iş iptali + milisaniyelik kayıt için sayfa bazlı hafif binary sidecar vektör katmanı + isteğe bağlı vektör PDF dışa aktarımı.

### UI / UX Tercihleri (Özel Jest & Stylus Kuralları)

- **Parmak Öncelikli Özel Jest Akışı:**
  - **Tek parmakla tutup kaydırma:** Sayfa kaydırma / gezinme (Pan & Scroll + Fling).
  - **Çift tıkla + basılı tut + sürükle:** Seçili kalemle anında çizim.
  - **Ardışık Yazım Penceresi (Grace Window):** Çizimden sonra parmak kaldırıldığında kısa süre (varsayılan `0.8 sn` / `800 ms`, ayarlardan özelleştirilebilir) tek dokunuşla yazmaya devam edilir; her yeni çizimde süre sıfırlanır, süre dolunca otomatik kaydırma moduna dönülür. Hafif görsel durum göstergesiyle kullanıcı bilgilendirilir.
  - **Üçlü tıkla + basılı tut + sürükle:** Anında silgiyi etkinleştirip silme.
  - **İki parmak kıstırma (Pinch):** Yakınlaştırma / uzaklaştırma + 2 parmak kaydırma (devamlı yazım penceresini anında iptal eder).
  - **İki parmakla tek dokunuş:** Geri al (Undo).
  - **Üç parmakla tek dokunuş:** İleri al (Redo).
- **Stylus / S-Pen Desteği:** `TOOL_TYPE_STYLUS` algılandığında tek dokunuşla doğrudan yazar (basınç duyarlı + avuç içi reddi / palm rejection), stylus silgi/yan tuşu siler; parmak aynı anda özel parmak jestleriyle kaydırmaya devam eder.

### Kısıtlar ve Özel Notlar

- Büyük PDF dosyalarında bellek taşması (OOM) ve kare düşüşü (jank/kasma) yaşanmamalı; tüm sayfalar RAM'e yüklenmemeli, her çizimde PDF dosyası baştan yazılmamalı.
- Çizim tamponlarında GC (Garbage Collector) baskısını önlemek için primitive `FloatArray` ve yeniden kullanılabilir çizim yolları tercih edilir.

---

## Karar Günlüğü

| Tarih | Karar | Gerekçe |
| :--- | :--- | :--- |
| 2026-12-05 | Kalıcı `.md` bellek ve dengeli görev takip sistemi kuruldu; Android projesi boş default şablon olarak bırakıldı. | Yeni sohbetlerde bağlam kaybını önlemek, `"haydi devam"` ile kaldığımız yerden devam etmek ve gereksiz tam proje okumalarını engellemek. |
| 2026-12-05 | Yeni projeler için GitHub repo, `apkler/` (Android) / `exeler/` (Windows + önceki sürümü kaldırmayı soran `setup.exe`) sürüm klasörleri ve uygulama içi sürüm gösterimi kuralları eklendi; ana dizinde `apkler/` klasörü oluşturuldu. | Buluttan kesintisiz devam etmek, her sürümün (`v1.0`, `v1.1`...) güncel kurulum/APK çıktısını tek yerde saklamak ve uygulama içinde sürümü görünür kılmak. |
| 2026-12-05 | CPdf projesi başlatıldı: Samsung Notes benzeri büyük PDF destekli çizim uygulaması, performans odaklı dil/mimari serbestisi ve özel tek/çift/üçlü dokunuş-sürükle jest kuralları kaydedildi. | Kullanıcının ilk proje tanımı ve alışılmışın dışında hızlı parmak jesti odaklı kullanım hedefi. |
| 2026-12-05 | Tüm mimari ve UX kararları kullanıcıyla netleştirildi (Kotlin + Native Canvas + `PdfRenderer`/Tile+LRU, 0.8 sn devamlı yazım penceresi, 2/3 parmak Undo/Redo + Pinch, S-Pen doğrudan yazım, 3 kalem + favori çubuk + çizgi/alan silgisi + şekil düzeltme, klasörlü kütüphane + sidecar/PDF dışa aktarma) ve 6 görevlik yol haritası oluşturuldu. | Büyük PDF dosyalarında maksimum performans sağlamak ve kullanıcıya özel parmak/S-Pen jest akışını aşamalı, doğrulanabilir dikey dilimlerle hayata geçirmek. |
| 2026-12-05 | `CPdf v1.0` sürümü tamamlandı: 6 dikey görev paketi, 46/46 birim test ve `apkler/CPdf-v1.0.apk` üretildi. | Tüm temel özellikler (büyük PDF motoru, özel parmak/S-Pen jestleri, kalem/silgi/şekil, sidecar/PDF dışa aktarma ve klasörlü kütüphane) doğrulanmış v1.0 çıkışına ulaştı. |
| 2026-12-05 | Kullanıcı seçimi doğrultusunda `v1.1` kapsamı belirlendi ve 5 görevlik (`07`–`11`) yol haritası oluşturuldu (kapak/grid/renkli klasörler, tam ekran/sürgü/okuma filtreleri, sayfa ızgarası/yer imleri, Kement/Lasso aracı, ara not sayfaları + `.cpink` yedekleme). | Seçilen 7 GUI ve üretkenlik özelliğini dengeli, test edilebilir dikey görev paketleriyle sırasıyla geliştirmek ve `v1.1` APK çıkışına ulaştırmak. |
| 2026-12-06 | `CPdf v1.1` tamamlandı: `Görev 07–11` uygulandı, `65/65` birim test + `lintVitalRelease` geçti ve `apkler/CPdf-v1.1.apk` (`versionCode = 2`, `versionName = "1.1"`) üretildi. | Sanal ara not sayfaları (`BLANK`/`LINED`/`GRID`/`DOTS`), ZIP tabanlı `.cpink` yedekleme/geri yükleme ve önceki `v1.1` özelliklerinin tamamını kararlı sürüme ulaştırmak. |
