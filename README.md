# Vision Offline Next

Proyek Android Vision Offline yang dibangun ulang secara bertahap dengan Kotlin.

## Tujuan
- Mempertahankan fitur fungsional dari proyek referensi `projek_vision.zip`.
- Menghapus iklan, billing, langganan, paywall, dan penguncian fitur berbasis pembayaran.
- Mengutamakan fungsi yang benar, responsivitas, efisiensi baterai, dan kompatibilitas perangkat Android target.

## Status saat ini
- [x] Fondasi Android Kotlin, penerimaan notifikasi, rekonsiliasi notifikasi aktif, dan event store dalam memori.
- [x] Preferensi lokal: sakelar notifikasi global dan API daftar paket yang diblokir.
- [x] UI onboarding akses notifikasi dan sakelar global.
- [x] Pratinjau Dynamic Island Compose dan layanan overlay WindowManager native tahap pertama.
- [x] Overlay menerima event terbaru, dapat diperluas, dan memiliki kontrol izin/jalankan/hentikan.
- [x] Deduplikasi event berdasarkan fingerprint konten dalam cache memori.
- [x] Rekonsiliasi listener membangun ulang snapshot dari notifikasi aktif sistem.
- [x] Workflow GitHub Actions untuk membangun APK debug.
- [x] Build debug berhasil di GitHub Actions dan enam skenario dasar berhasil diuji pada perangkat POCO.
- [ ] Uji overlay pada perangkat nyata: cutout/status bar dan HyperOS.
- [x] UI filter notifikasi per aplikasi melalui daftar aplikasi peluncur.
- [ ] Penyempurnaan visual/animasi serta fitur panggilan, alarm, media, ongoing/live, OTP, dan inline reply.
- [ ] Pemetaan lengkap semua fitur dan pengujian perangkat.

## Dokumentasi
- [Inventaris fitur referensi](docs/REFERENCE_FEATURE_INVENTORY.md)
- [Peta kompatibilitas Android dan permission](docs/ANDROID_COMPATIBILITY.md)
- [Fondasi pipeline notifikasi](docs/NOTIFICATION_PIPELINE.md)
- [Dynamic Island UI dan overlay](docs/DYNAMIC_ISLAND_UI.md)

## Prinsip implementasi
Fitur ditelusuri dan ditulis ulang dalam Kotlin; kode hasil dekompilasi tidak dipakai sebagai kode produksi. Permission diminta sesuai kebutuhan. Tidak ada SDK iklan atau sistem pembayaran.

## Status pengujian
Belum ada APK yang dinyatakan siap dipasang. Build Android dan pengujian perangkat fisik masih diperlukan.
