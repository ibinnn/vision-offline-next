# Vision Offline Next

Proyek Android Vision Offline yang dibangun ulang secara bertahap dengan Kotlin.

## Tujuan
- Mempertahankan fitur fungsional dari proyek referensi `projek_vision.zip`.
- Menghapus iklan, billing, langganan, paywall, dan penguncian fitur berbasis pembayaran.
- Mengutamakan fungsi yang benar, responsivitas, efisiensi baterai, dan kompatibilitas perangkat Android target.

## Status saat ini
- [x] Repository dan fondasi Android Kotlin dibuat.
- [x] Penerimaan notifikasi, rekonsiliasi notifikasi aktif, dan event store dalam memori.
- [x] Preferensi notifikasi lokal: sakelar global dan daftar paket yang diblokir (API penyimpanan tersedia).
- [x] UI onboarding akses notifikasi dan sakelar global notifikasi.
- [x] Prototipe Dynamic Island Compose terhubung ke event notifikasi pada layar utama.
- [x] Inventaris awal kelas aplikasi dan peta permission didokumentasikan.
- [ ] UI daftar aplikasi yang diblokir dan deduplikasi signature.
- [ ] Overlay WindowManager di atas aplikasi lain dan penyesuaian cutout perangkat.
- [ ] Implementasi panggilan, alarm, ongoing/live notification, media, OTP, dan inline reply.
- [ ] Pemetaan lengkap semua fitur, build Gradle, dan pengujian perangkat.

## Dokumentasi
- [Inventaris fitur referensi](docs/REFERENCE_FEATURE_INVENTORY.md)
- [Peta kompatibilitas Android dan permission](docs/ANDROID_COMPATIBILITY.md)
- [Fondasi pipeline notifikasi](docs/NOTIFICATION_PIPELINE.md)
- [Dynamic Island UI tahap awal](docs/DYNAMIC_ISLAND_UI.md)

## Prinsip implementasi
Setiap fitur ditelusuri dan ditulis ulang dalam Kotlin yang terawat. Kode hasil dekompilasi tidak digunakan sebagai kode produksi. Permission diminta sesuai kebutuhan fitur dan dengan penjelasan yang jelas. Tidak ada SDK iklan atau sistem pembayaran dalam aplikasi.

## Status pengujian
Belum ada APK yang dinyatakan siap dipasang. Build Gradle dan pengujian di perangkat fisik masih diperlukan sebelum tahap uji pengguna.
