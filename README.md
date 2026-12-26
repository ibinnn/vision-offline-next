# Nexa (Vision Offline Next)

Proyek Android **Vision Offline** dengan antarmuka **Nexa** (*Dynamic Island · Smart Dashboard · Glass Experience*), dibangun ulang dengan Kotlin dan Jetpack Compose tanpa iklan maupun sistem pembayaran.

## Tujuan
- Mempertahankan fitur fungsional dari proyek referensi `projek_vision.zip`.
- Menghapus iklan, billing, langganan, paywall, dan penguncian fitur berbasis pembayaran.
- Mengutamakan fungsi yang benar, responsivitas, efisiensi baterai, dan kompatibilitas perangkat Android target (termasuk POCO/HyperOS).

## Status saat ini
- [x] Fondasi Android Kotlin, penerimaan notifikasi, rekonsiliasi notifikasi aktif, dan event store dalam memori.
- [x] Preferensi lokal: sakelar notifikasi global, daftar paket yang diblokir, tema visual, animasi, dan ikon idle.
- [x] **Sistem Tema Nexa** dengan 4 preset dark glass gradient (*Aurora Blue*, *Nebula Purple*, *Sunset Coral*, *Cyber Teal*) + sinkronisasi instan ke overlay.
- [x] **Idle State** kapsul gelap dengan logo sparkle Nexa.
- [x] **Notifikasi Compact** (ikon aplikasi, judul + isi 2 baris, badge jumlah pesan + chevron `2 >`).
- [x] **Music Player** (klasifikasi `CATEGORY_TRANSPORT`/`EXTRA_MEDIA_SESSION`, artis, visualizer equalizer 5-bar, kontrol Play/Pause).
- [x] **Timer & Stopwatch** (deteksi `EXTRA_SHOW_CHRONOMETER` / `CATEGORY_ALARM` / `CATEGORY_STOPWATCH`, hitung waktu real-time, tombol Pause/aksi).
- [x] **Nexa Dashboard** (avatar maskot, sapaan waktu Indonesia, jam/tanggal/baterai, tile *DND* / *Rekam Layar* / *Screenshot* / *Hotspot*, dan kartu *Acara Mendatang* opsional dari kalender lokal).
- [x] **Notifikasi Stacked** (daftar notifikasi aktif, ikon aplikasi, timestamp relatif, indikator belum dibaca, progress ring unduhan, dismiss satuan, dan tombol *Hapus Semua*).
- [x] **UI Aplikasi Utama (`NexaMainScreen`)** bergaya dark glassmorphism lengkap dengan pratinjau interaktif ke-6 mode, *Pilihan Tema*, 4 kartu pilar fitur, pengaturan izin opsional, dan *Filter Notifikasi per Aplikasi* dengan pencarian.
- [x] Deduplikasi event berdasarkan fingerprint konten (termasuk progress, kategori, kronometer, dan aksi).
- [x] Workflow GitHub Actions untuk membangun APK debug.
- [ ] Uji perangkat fisik untuk semua state overlay baru (Dashboard, Stacked, Media, Timer) dan variasi cutout HyperOS.

## Dokumentasi
- [Inventaris fitur referensi](docs/REFERENCE_FEATURE_INVENTORY.md)
- [Peta kompatibilitas Android dan permission](docs/ANDROID_COMPATIBILITY.md)
- [Fondasi pipeline notifikasi](docs/NOTIFICATION_PIPELINE.md)
- [Dynamic Island UI dan overlay](docs/DYNAMIC_ISLAND_UI.md)

## Prinsip implementasi
- Fitur ditulis ulang dalam Kotlin; tidak ada SDK iklan atau sistem pembayaran.
- Data notifikasi dan `PendingIntent` hanya disimpan di memori proses selama aplikasi aktif.
- Izin tambahan (*DND Access*, `READ_CALENDAR`) bersifat opsional dan diminta hanya saat pengguna membutuhkannya.
- Penyelesaian tombol *Hotspot*, *Rekam Layar*, dan *Screenshot* mengikuti batasan keamanan Android modern (membuka pengaturan/pintasan sistem tanpa *bypass* izin).
