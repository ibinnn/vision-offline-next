# Vision Offline Next

Proyek Android Vision Offline yang dibangun ulang secara bertahap dengan Kotlin.

## Tujuan
- Mempertahankan fitur fungsional dari proyek referensi `projek_vision.zip`.
- Menghapus iklan, billing, langganan, paywall, dan penguncian fitur berbasis pembayaran.
- Mengutamakan performa, responsivitas, efisiensi baterai, dan kompatibilitas perangkat Android target.

## Status saat ini
- [x] Repository dan fondasi Android Kotlin dibuat.
- [x] Kerangka Jetpack Compose dan manifest awal ditambahkan.
- [x] Fondasi penerimaan notifikasi Kotlin dan event store dalam memori dibuat.
- [x] Inventaris awal kelas aplikasi dari arsip referensi dicatat.
- [x] Peta awal permission dan kompatibilitas Android didokumentasikan.
- [ ] Hubungkan event notifikasi ke UI Dynamic Island/overlay.
- [ ] Implementasikan panggilan, alarm, ongoing/live notification, dan inline reply.
- [ ] Pemetaan lengkap manifest, resource, dan seluruh alur fitur.
- [ ] Build dan pengujian perangkat belum dilakukan.

## Dokumentasi
- [Inventaris fitur referensi](docs/REFERENCE_FEATURE_INVENTORY.md)
- [Peta kompatibilitas Android dan permission](docs/ANDROID_COMPATIBILITY.md)
- [Fondasi pipeline notifikasi](docs/NOTIFICATION_PIPELINE.md)

## Prinsip implementasi
Setiap fitur akan ditelusuri dan ditulis ulang dalam Kotlin yang terawat. Kode hasil dekompilasi tidak digunakan sebagai kode produksi. Permission diminta sesuai kebutuhan fitur dan dengan penjelasan yang jelas. Tidak ada SDK iklan atau sistem pembayaran dalam aplikasi baru.
