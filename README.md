# Vision Offline Next

Proyek Android Vision Offline yang dibangun ulang secara bertahap dengan Kotlin.

## Tujuan
- Mempertahankan fitur fungsional dari proyek referensi `projek_vision.zip`.
- Menghapus iklan, billing, langganan, paywall, dan penguncian fitur berbasis pembayaran.
- Mengutamakan performa, responsivitas, efisiensi baterai, dan kompatibilitas perangkat Android target.

## Status saat ini
- [x] Repository dan fondasi Android Kotlin dibuat.
- [x] Fondasi penerimaan notifikasi Kotlin dan event store dalam memori dibuat.
- [x] Prototipe Dynamic Island Compose terhubung ke event notifikasi pada layar utama.
- [x] Inventaris awal kelas aplikasi dan peta permission didokumentasikan.
- [ ] Overlay WindowManager di atas aplikasi lain dan penyesuaian cutout perangkat.
- [ ] Preferensi notifikasi, filter paket, dan deduplikasi signature sesuai aplikasi referensi.
- [ ] Implementasi panggilan, alarm, ongoing/live notification, media, dan inline reply.
- [ ] Pemetaan lengkap semua fitur, build Gradle, dan pengujian perangkat.

## Dokumentasi
- [Inventaris fitur referensi](docs/REFERENCE_FEATURE_INVENTORY.md)
- [Peta kompatibilitas Android dan permission](docs/ANDROID_COMPATIBILITY.md)
- [Fondasi pipeline notifikasi](docs/NOTIFICATION_PIPELINE.md)
- [Dynamic Island UI tahap awal](docs/DYNAMIC_ISLAND_UI.md)

## Prinsip implementasi
Setiap fitur ditelusuri dan ditulis ulang dalam Kotlin yang terawat. Kode hasil dekompilasi tidak digunakan sebagai kode produksi. Permission diminta sesuai kebutuhan fitur dan dengan penjelasan yang jelas. Tidak ada SDK iklan atau sistem pembayaran dalam aplikasi baru.
