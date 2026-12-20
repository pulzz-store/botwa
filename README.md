# Asisten JP v2.0 (Android Kotlin)

Aplikasi otomasi Jasa Post (JP) WhatsApp berbasis **AccessibilityService** + **FloatingOverlayService** dengan pemisahan kecepatan **cek cepat** dan **kirim/teruskan ulang terukur (total siklus minimal 10 detik)**, cooldown per nomor, serta istirahat otomatis.

## Fitur Utama
- **Antrean Nomor Berurutan & Impor Massal:** format `6281234567890|NamaAdmin|10` (atau cukup nomor per baris, awalan `0` otomatis diubah ke `62`).
- **Poin 1.a — Total Waktu Siklus 10 Detik (Default):** waktu dihitung mulai saat nomor dicek sampai aksi teruskan/JP dijalankan. Jika cek selesai dalam 2 detik, aplikasi menunggu sisa 8 detik baru eksekusi JP.
- **Poin 1.b — Cooldown Nomor yang Sama:** default 10 detik, bisa diatur khusus per admin. Nomor yang masih dalam cooldown langsung di-skip cepat tanpa menunggu 10 detik.
- **Jarak Aman Antar JP Berbeda:** minimal 10 detik (bisa diatur).
- **Istirahat Otomatis:** default aktif 3 menit istirahat tiap 10 menit berjalan.
- **Cek Cepat / Skip Cepat:** jika chat tidak cocok kata kunci atau gagal terbuka, langsung skip cepat tanpa menahan antrean.
- **Eksekusi Teruskan Pelan & Anti-Error:** jeda klik bertahap (default 600ms) + tunggu elemen layar muncul dengan timeout + backoff 30 detik jika terjadi error UI.
- **Tombol Melayang (Overlay):** `[JP]` mulai/pause, `[Tanya]` rekam format unik chat admin, `[Stop]` hentikan semua proses seketika.
- **Target Forward:** default **Ke nomor yang sama**, atau bisa diubah ke **Nama kontak/grup tertentu**.
- **Tanpa Izin Berlebihan:** tidak meminta izin SMS, Kontak, Lokasi, Kamera, atau Internet.

## Cara Build APK di HP via GitHub Actions
1. Push seluruh isi ZIP ini ke repo GitHub (`main`).
2. Workflow `.github/workflows/build-apk.yml` langsung berjalan otomatis memakai Android SDK bawaan runner + JDK 17 + `actions/setup-java@v5` + Gradle 8.7.
3. Buka tab **Actions** -> pilih run terbaru yang hijau -> unduh Artifact **AsistenJP-debug-apk**.
4. Ekstrak lalu pasang `app-debug.apk`.

## Catatan Pengaturan di HP (Oppo A18 / ColorOS)
1. Jika Play Protect memblokir instalasi *sideload* karena izin Aksesibilitas, nonaktifkan pemindaian Play Protect sementara saat install lalu aktifkan lagi sesudahnya.
2. Jika toggle **Asisten JP (Aksesibilitas)** abu-abu (*Setelan terbatas*): ketuk baris abu-abunya sekali -> buka **Info aplikasi Asisten JP** -> titik tiga pojok kanan atas (`⋮`) -> **Izinkan setelan terbatas** -> kembali dan aktifkan Aksesibilitas.
