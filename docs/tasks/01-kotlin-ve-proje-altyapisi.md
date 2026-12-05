# 01 - Kotlin Altyapısı, Paket Adı ve Uygulama İskeleti

- **Durum:** `[x]` Tamamlandı
- **Bağımlılıklar:** `-`
- **Hedef Kapsam:** 1 oturumda tamamlanıp doğrulanabilecek dengeli iş paketi

## Amaç

Boş Java şablonunu `CPdf` projesine uygun olarak Kotlin tabanlı, `com.cpdf.app` paket kimliğine sahip, ViewBinding + Coroutines + Material 3 DayNight tema ve görünür sürüm alt bilgisi (`CPdf v1.0`) içeren derlenebilir Android temel iskeletine dönüştürmek.

## İlgili Dosyalar (Scope)

- `settings.gradle.kts`
- `gradle/libs.versions.toml`
- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`
- `app/src/main/java/com/cpdf/app/CPdfApp.kt`
- `app/src/main/java/com/cpdf/app/MainActivity.kt`
- `app/src/main/java/com/cpdf/app/model/GestureConfig.kt`
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/res/values/colors.xml`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values/themes.xml`
- `app/src/main/res/values-night/themes.xml`
- `app/src/test/java/com/cpdf/app/GestureConfigTest.kt`
- `app/src/androidTest/java/com/cpdf/app/AppContextInstrumentedTest.kt`

## Yapılacaklar

- [x] `settings.gradle.kts` içinde proje adını `CPdf` yapmak, `gradle/libs.versions.toml` ve `app/build.gradle.kts` dosyalarında `com.cpdf.app` namespace/applicationId, `compileSdk = 36`, `ViewBinding`, `BuildConfig` ve Kotlin bağımlılıklarını (`core-ktx`, `coroutines`, `lifecycle-runtime-ktx`, `recyclerview`, `documentfile`) tanımlamak.
- [x] Eski `com.s.defaultandroidapplication` Java sınıflarını kaldırıp Kotlin `CPdfApp.kt`, `MainActivity.kt` ve test sınıflarını (`GestureConfigTest.kt`, `AppContextInstrumentedTest.kt`) `com.cpdf.app` paketine taşımak.
- [x] `GestureConfig.kt` içinde temel kalem/silgi/jest domain modellerini (`PenType`, `EraserMode`, `GestureAction`, `GestureConfig`) doğrulama kurallarıyla oluşturmak.
- [x] `AndroidManifest.xml` üzerinde `android:largeHeap="true"`, `android:hardwareAccelerated="true"` ve `Theme.CPdf` ayarlarını yapılandırmak.
- [x] Material 3 DayNight tema, renk paleti, Türkçe metinler ve ana ekranda özel jest özet kartı ile görünür `CPdf v1.0` sürüm alt bilgisini oluşturmak.

## Doğrulama / Kabul Kriterleri

- [x] `./gradlew assembleDebug testDebugUnitTest --stacktrace` hatasız geçer (`app-debug.apk` üretilir).
- [x] `GestureConfigTest` birim testleri geçer.
- [x] Uygulama içinde güncel sürüm bilgisi (`CPdf v1.0`) görünür şekilde yer alır.

## Notlar ve Kararlar

- AGP 9.0.1 built-in Kotlin desteğiyle harici `kotlin-android` eklentisi gerekmeden `compileDebugKotlin` ve `compileDebugUnitTestKotlin` sorunsuz çalıştı.
- İlk derlemede Gradle 9.2.1 wrapper ve Android SDK Build-Tools 36.0.0 otomatik indirildi; `./gradlew assembleDebug testDebugUnitTest --stacktrace` `BUILD SUCCESSFUL` ile tamamlandı (`app/build/outputs/apk/debug/app-debug.apk` üretildi ve `GestureConfigTest` içindeki 4 test geçti).
