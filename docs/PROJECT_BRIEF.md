# Proje Özeti ve Kalıcı Bağlam

## Proje Durumu

- **Durum:** `BOŞ DEFAULT ŞABLON (Template)`
- **Amaç:** Bu proje şimdilik belirli bir uygulama için oluşturulmamıştır; diğer Android projelerine temel kopya (starter template) olması için boş default proje olarak bırakılmıştır.
- **Koruma Kuralı:** Kullanıcı yeni bir uygulama amacı vermedikçe veya şablonun kendisinde değişiklik istemedikçe Android uygulama kodlarına, kaynaklarına (`app/`) ve Gradle dosyalarına dokunulmaz.

## Mevcut Şablon Teknik Yapısı

- **Proje Adı (`settings.gradle.kts`):** `Default Android(Application`
- **Package / Namespace:** `com.s.defaultandroidapplication`
- **Dil & Derleme:** Java 11, Gradle Kotlin DSL (`gradle/libs.versions.toml`), giriş noktası `MainActivity.java`
- **SDK Sürümü:** `minSdk = 29`, `targetSdk = 36` (`compileSdk = 36`, minor API level 1)
- **UI Kütüphaneleri:** XML Views (`appcompat`, `material`, `activity`, `constraintlayout`)

## Kullanıcının Kalıcı Çalışma Kuralları ve Tercihleri

- **Kalıcı Bellek:** Söylenen tüm talimatlar, kararlar ve proje kuralları `.md` dosyalarına kaydedilir; yeni sohbette her şeyi baştan yazmak gerekmez.
- **Sürekli İlerleme Kaydı:** Yapılan her işlemden sonra ilerleme `.md` dosyalarına işlenir; yeni sohbette `"haydi devam"` denildiğinde kaldığımız yerden devam edilir.
- **Dengeli Görev Boyutu:** Görevler ne bir buton rengi değiştirmek kadar aşırı küçük (gereksiz tam proje okumasını önlemek için) ne de tek `.md` dosyasına sığmayacak kadar aşırı uzun olmalıdır.
- **Şablonun Korunması:** Bu ana kopya boş default Android projesi olarak korunur.
- **GitHub ve Bulut Sürekliliği:** Mümkünse her yeni proje için GitHub üzerinde ayrı bir repo oluşturulur ve güncel tutulur ki buluttan da devam edilebilsin. (Bu şablon repo zaten `muhammedcihansahin/DefaultAndroidApplication` olarak GitHub'dadır.)
- **Sürümlü Derleme Çıktıları (`apkler/` ve `exeler/`):** Android projelerinde ana dizinde `apkler/` klasörü; Windows projelerinde ise önceki sürümü kaldırmayı soran `setup.exe` dosyasını da içeren `exeler/` klasörü oluşturulur. Güncel derleme çıktıları sürümlü olarak (`v1.0`, `v1.1`, ...) her zaman bu klasörde tutulur.
- **Uygulama İçi Sürüm Gösterimi:** Güncel sürüm bilgisi (`v1.0`, `v1.1`, ...) uygulamanın içinde kullanıcı tarafından görülebilen bir yerde mutlaka yazdırılır.

---

## Yeni Proje Başlatıldığında Doldurulacak Bölümler

> Bu klasör yeni bir Android uygulaması için kopyalandığında aşağıdaki alanlar doldurulup yukarıdaki **Proje Durumu** güncellenecektir.

### Proje Amacı ve Özeti

_Henüz tanımlanmadı — yeni proje kopyalandığında doldurulacak._

### Kapsam ve Özellik Listesi

- _Henüz tanımlanmadı._

### Mimari & Teknoloji Tercihleri

- _Henüz tanımlanmadı._

### UI / UX Tercihleri

- _Henüz tanımlanmadı._

### Kısıtlar ve Özel Notlar

- _Henüz tanımlanmadı._

---

## Karar Günlüğü

| Tarih | Karar | Gerekçe |
| :--- | :--- | :--- |
| 2026-12-05 | Kalıcı `.md` bellek ve dengeli görev takip sistemi kuruldu; Android projesi boş default şablon olarak bırakıldı. | Yeni sohbetlerde bağlam kaybını önlemek, `"haydi devam"` ile kaldığımız yerden devam etmek ve gereksiz tam proje okumalarını engellemek. |
| 2026-12-05 | Yeni projeler için GitHub repo, `apkler/` (Android) / `exeler/` (Windows + önceki sürümü kaldırmayı soran `setup.exe`) sürüm klasörleri ve uygulama içi sürüm gösterimi kuralları eklendi; ana dizinde `apkler/` klasörü oluşturuldu. | Buluttan kesintisiz devam etmek, her sürümün (`v1.0`, `v1.1`...) güncel kurulum/APK çıktısını tek yerde saklamak ve uygulama içinde sürümü görünür kılmak. |
