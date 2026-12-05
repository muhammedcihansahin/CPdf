# Görev Haritası

## Durum Göstergeleri

- `[ ]` Beklemede
- `[/]` Devam Ediyor
- `[x]` Tamamlandı
- `[!]` Engellendi

## Görev Boyutlandırma Rehberi

| Boyut | Örnek | Kural |
| :--- | :--- | :--- |
| **Çok Küçük (Kaçın)** | Tek bir buton rengi veya metin değiştirme | Ayrı görev dosyası açma; ilgili ekran görevine veya toplu UI ince ayar paketine ekle. |
| **İdeal (Hedef)** | Tek bir ekranın UI + mantık + veri bağlantısı veya veritabanı/Repository kurulumu | 1 oturumda tamamlanabilir, 3–8 alt maddeli, `Scope` listesi net görev dosyası (`~50–150` satır). |
| **Çok Büyük (Kaçın)** | Tüm uygulamayı veya 4-5 bağımsız ekranı tek dosyada toplama | Mantıklı dikey dilimlere bölerek `01-...`, `02-...` şeklinde sırala. |

## Görev Listesi

Aşağıdaki 6 dikey görev paketi, `CPdf` uygulamasını yüksek performanslı büyük PDF çizim, özel jest, kalem/silgi/şekil, anlık sidecar kayıt, dışa aktarma ve klasörlü kütüphane özellikleriyle `v1.0` sürümüne ulaştırır.

| ID | Görev | Durum | Bağımlılık | Dosya |
| :--- | :--- | :---: | :--- | :--- |
| 01 | Kotlin altyapısı, paket adı (`com.cpdf.app`) ve uygulama iskeleti | `[x]` | `-` | [01-kotlin-ve-proje-altyapisi.md](tasks/01-kotlin-ve-proje-altyapisi.md) |
| 02 | Yüksek performanslı büyük PDF motoru (`PdfRenderer`, tile rendering, LRU) | `[x]` | `01` | [02-yuksek-performansli-pdf-motoru.md](tasks/02-yuksek-performansli-pdf-motoru.md) |
| 03 | Özel jest durum makinesi, 0.8 sn devamlı yazım, S-Pen ve temel mürekkep | `[x]` | `02` | [03-ozel-jest-ve-stylus-motoru.md](tasks/03-ozel-jest-ve-stylus-motoru.md) |
| 04 | Kalem çeşitleri, favori çubuğu, çift modlu silgi ve şekil düzeltme | `[x]` | `03` | [04-kalemler-silgiler-ve-sekil-duzeltme.md](tasks/04-kalemler-silgiler-ve-sekil-duzeltme.md) |
| 05 | Anlık hafif sidecar vektör kayıt ve gömülü PDF dışa aktarma | `[x]` | `04` | [05-anlik-sidecar-kayit-ve-pdf-disa-aktarma.md](tasks/05-anlik-sidecar-kayit-ve-pdf-disa-aktarma.md) |
| 06 | Klasörlü kütüphane, son açılanlar, jest rehberi ve `v1.0` APK çıkışı | `[x]` | `05` | [06-kutuphane-klasorler-ve-v1-surum.md](tasks/06-kutuphane-klasorler-ve-v1-surum.md) |

### `v1.1` Yol Haritası (Görev 07–11)

Kullanıcının onayladığı GUI iyileştirmeleri ve üretkenlik özelliklerini (`v1.1`) kapsayan 5 dikey görev paketi:

| ID | Görev | Durum | Bağımlılık | Dosya |
| :--- | :--- | :---: | :--- | :--- |
| 07 | Kütüphane 1. sayfa kapak önizlemeleri, Grid/Liste görünümü ve klasör renkleri | `[x]` | `06` | [07-kutuphane-kapak-grid-ve-klasor-renkleri.md](tasks/07-kutuphane-kapak-grid-ve-klasor-renkleri.md) |
| 08 | Editörde tam ekran modu, hızlı sayfa sürgüsü, genişlik kilidi ve Gece/Sepya okuma filtresi | `[ ]` | `07` | [08-editor-tam-ekran-hizli-surgu-ve-okuma-filtreleri.md](tasks/08-editor-tam-ekran-hizli-surgu-ve-okuma-filtreleri.md) |
| 09 | Sayfa küçük resim ızgarası, yer imleri ve "Sadece Notlu Sayfalar" filtresi | `[ ]` | `08` | [09-sayfa-izgarasi-yer-imleri-ve-notlu-filtre.md](tasks/09-sayfa-izgarasi-yer-imleri-ve-notlu-filtre.md) |
| 10 | Kement (Lasso) seçim, taşıma, boyutlandırma, renk değiştirme ve kopyalama aracı | `[ ]` | `09` | [10-kement-lasso-secim-ve-duzenleme-araci.md](tasks/10-kement-lasso-secim-ve-duzenleme-araci.md) |
| 11 | Sayfalar arasına not sayfası ekleme, `.cpink` yedek paketi ve `v1.1` APK çıkışı | `[ ]` | `10` | [11-not-sayfalari-cpink-yedek-ve-v1-1-surum.md](tasks/11-not-sayfalari-cpink-yedek-ve-v1-1-surum.md) |
