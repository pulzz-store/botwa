# Asisten JP (Android Hybrid: Kotlin AccessibilityService + HTML UI)

Proyek Android native hybrid dengan tampilan UI web (`app/src/main/assets/index.html`) dan mesin **AccessibilityService + Floating Overlay** berbasis Kotlin untuk mempercepat workflow JP WhatsApp tanpa langganan API AI.

## Struktur Penting
- `.github/workflows/build-apk.yml` — Workflow otomatis GitHub Actions untuk compile `.apk`
- `app/src/main/assets/index.html` — Desain UI (bisa kamu edit bebas kapan saja)
- `app/src/main/java/id/asistenjp/app/JpAccessibilityService.kt` — Pembaca layar WA, matcher isi produk, scroll, long-press, multi-select gambar, klik Teruskan, exact-match kontak
- `app/src/main/java/id/asistenjp/app/FloatingOverlayService.kt` — Tombol melayang `[JP] [Tanya] [Stop]`
- `app/src/main/java/id/asistenjp/app/JpMatcher.kt` — Normalisasi NFKD & pencocokan murni isi produk
- `app/src/main/java/id/asistenjp/app/ConfigStore.kt` — Sinkronisasi aturan produk, setelan, riwayat, & log
- `app/src/main/java/id/asistenjp/app/WebAppBridge.kt` — Jembatan `@JavascriptInterface` antara HTML & Kotlin
- `app/src/main/java/id/asistenjp/app/MainActivity.kt` — Host WebView

## Cara Build APK Lewat GitHub Actions (Tanpa PC)
1. Buat repository baru di GitHub (disarankan Private atau Public).
2. Ekstrak ZIP ini, lalu upload semua file & folder ke root repository.
   - **Penting:** jika file tersembunyi `.github/workflows/build-apk.yml` tidak ikut ter-upload lewat HP, buat manual di GitHub: klik **Add file → Create new file**, ketik nama `.github/workflows/build-apk.yml`, lalu tempel isinya.
3. Buka tab **Actions** → pilih workflow **Build AsistenJP APK** → klik **Run workflow**.
4. Tunggu sekitar 2–4 menit sampai centang hijau.
5. Klik hasil run tersebut → scroll ke bagian **Artifacts** → download **`AsistenJP-debug-apk`** → ekstrak ZIP-nya → install `app-debug.apk`.
