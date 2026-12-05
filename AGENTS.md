# Proje Bellek ve Çalışma Kuralları

Bu dosya Antigravity tarafından her yeni sohbette otomatik olarak yüklenir. Tüm proje kararları, kalıcı kullanıcı talimatları ve ilerleme durumu `docs/` altındaki Markdown dosyalarında tutulur.

## 1. Proje Bellek Yapısı

- `docs/PROJECT_BRIEF.md`: Projenin amacı, kalıcı kullanıcı tercihleri, teknik yapı, mimari kararlar ve kısıtlar.
- `docs/PROGRESS.md`: Güncel durum, aktif görev, son tamamlanan işlem, doğrulama sonucu ve sıradaki adım.
- `docs/TASKS.md`: Tüm görev paketlerinin durum haritası ve boyutlandırma kuralları.
- `docs/tasks/<NN>-<kisa-ad>.md`: Tekil görev paketlerinin kapsam, ilgili dosya listesi (scope) ve alt adımları (`_TEMPLATE.md` tabanlı).

## 2. Yeni Sohbet / "haydi devam" Protokolü

1. Yeni bir sohbet başladığında veya kullanıcı **"haydi devam"** dediğinde ilk iş olarak `docs/PROGRESS.md` ve `docs/PROJECT_BRIEF.md` dosyalarını oku.
2. `docs/PROGRESS.md` içinde aktif bir görev tanımlıysa `docs/TASKS.md` ve **yalnızca aktif görev dosyasını** (`docs/tasks/<NN>-*.md`) oku; ardından o görev dosyasının **İlgili Dosyalar (Scope)** bölümünde listelenen kod dosyalarına odaklan.
3. Küçük veya odaklı bir görev için tüm projeyi baştan sona tarama; gereksiz dosya okuma ve token tüketiminden kaçın.
4. `docs/PROJECT_BRIEF.md` içinde proje durumu hâlâ **`BOŞ DEFAULT ŞABLON`** olarak işaretliyse, kullanıcı yeni proje amacını belirtmeden veya özellikle şablon değişikliği istemeden `app/` altındaki Android kodlarına, kaynaklarına ve Gradle ayarlarına dokunma.

## 3. Kullanıcı Talimatlarını Kalıcı Kaydetme

- Kullanıcının proje hakkında verdiği her yeni gereksinim, mimari/teknoloji tercihi, UI/UX kararı, kısıt veya çalışma kuralını hemen `docs/PROJECT_BRIEF.md` dosyasına özet ve düzenli biçimde işle.
- Aynı bilgiyi tekrar ederek dosyayı şişirme; mevcut ilgili bölümü güncelle ve önemli kararları Karar Günlüğü tablosuna ekle.

## 4. Her İşlemden Sonra İlerleme Kaydı

Anlamlı bir kod değişikliği, görev adımı veya dokümantasyon işlemi tamamlandığında yanıtı bitirmeden önce mutlaka:

1. `docs/PROGRESS.md` dosyasını güncelle (güncel durum, aktif görev, son yapılan işlem, değişen dosyalar, derleme/test sonucu ve net "Sıradaki Adım").
2. Aktif görev dosyasında (`docs/tasks/<NN>-*.md`) tamamlanan alt maddeleri `- [x]` olarak işaretle ve varsa teknik notları ekle.
3. `docs/TASKS.md` tablosundaki görev durumunu (`[ ]`, `[/]`, `[x]`, `[!]`) güncelle.

## 5. Görev Parçalama ve Boyutlandırma Kuralları

Yeni görevler `docs/tasks/_TEMPLATE.md` şablonu kullanılarak `docs/tasks/01-<kisa-ad>.md` formatında oluşturulur ve `docs/TASKS.md` içinde indekslenir.

- **Aşırı küçük (mikro) görev açma:** Tek bir buton rengini değiştirme, tek metin/ikon düzeltme gibi çok küçük işler için ayrı `.md` görev dosyası oluşturma. Bu tür işleri ilgili ekran/özellik görevine veya toplu bir iyileştirme paketine dahil et; böylece sonraki sohbetlerde ufak bir değişiklik için proje bağlamının gereksiz yere tekrar okunmasını önle.
- **Aşırı büyük (monolitik) görev açma:** Tüm uygulamayı veya birden fazla bağımsız ekran/modülü tek bir `.md` dosyasına doldurma. Tek görev dosyası 1 oturumda güvenle tamamlanıp doğrulanabilecek odakta olmalıdır (ideal: 3–8 alt madde, yaklaşık 50–150 satır).
- **İdeal görev boyutu:** Kendi içinde anlamlı, bağımsız derlenip test edilebilen dikey bir özellik dilimi veya teknik altyapı modülü (ör. bir ekran + mantık + veri bağlantısı veya veritabanı/repository kurulumu).
- **Scope (İlgili Dosyalar) zorunluluğu:** Her görev dosyasında okunacak ve değiştirilecek dosya yollarını açıkça listele; sonraki sohbette AI tüm projeyi taramadan doğrudan ilgili dosyalara gidebilsin.

## 6. GitHub ve Bulut Sürekliliği

- Mümkünse her yeni proje başlatıldığında GitHub üzerinde ayrı bir repository oluştur (veya bağlı GitHub reposunu güncel tut) ki buluttan ve farklı sohbetlerden kolayca devam edilebilsin.
- Anlamlı geliştirme adımları ve dokümantasyon güncellemeleri tamamlandığında değişiklikleri bağlı GitHub reposuna işleyerek (commit/push) kalıcılığı sağla.

## 7. Derleme Çıktıları ve Sürümleme (`apkler/` / `exeler/`)

- **Android projeleri:** Projenin ana klasöründe `apkler/` klasörü oluşturulur ve uygulamanın güncel derlenmiş APK dosyaları sürümlü olarak (`v1.0`, `v1.1`, ... — ör. `<UygulamaAdi>-v1.0.apk`) burada tutulur.
- **Windows projeleri:** Projenin ana klasöründe `exeler/` klasörü oluşturulur; güncel çalıştırılabilir çıktılar sürümlü olarak (`v1.0`, `v1.1`, ...) ve önceki sürümü kaldırmayı soran bir `setup.exe` kurulum dosyası da dahil olacak şekilde burada tutulur.
- **Sürüm Takibi ve Uygulama İçi Gösterim:** Her yeni sürümde sürüm numarası (`v1.0`, `v1.1`, ...; Android'de `app/build.gradle.kts` içindeki `versionName` ve `versionCode`) güncellenir, güncel çıktı ilgili klasöre eklenir ve bu sürüm bilgisi uygulamanın içinde görünür bir yerde (ör. ana ekran alt bilgisi veya Hakkında/Ayarlar ekranı) mutlaka gösterilir.
- **Boş Şablon İstisnası:** `docs/PROJECT_BRIEF.md` içinde proje durumu `BOŞ DEFAULT ŞABLON` olarak işaretliyse `apkler/` klasörü boş şablonun parçası olarak hazır tutulur; ancak kullanıcı yeni proje başlatmadan veya özellikle şablon değişikliği istemeden `app/` kodlarına dokunulmaz ve boş şablon için APK üretilmez.
