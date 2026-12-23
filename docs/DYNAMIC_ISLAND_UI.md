# Dynamic Island UI dan overlay tahap awal

## Referensi sumber

Pemetaan `IslandView.smali` menunjukkan bahwa tampilan lama memiliki beberapa keadaan dan jenis konten, termasuk notifikasi (`K_NOTIF`), panggilan (`K_CALL`), incoming call (`K_INCOMING`), musik (`K_MUSIC`), alarm (`K_ALARM`), baterai/pengisian, navigasi, timer, agenda, buds, focus, dan beberapa kartu utilitas lain. Karena itu Dynamic Island bukan satu banner notifikasi saja; ia merupakan host beberapa jenis sesi dan kartu.

Di `NotifService.smali`, alur notifikasi memeriksa preferensi global `notif`, daftar paket yang diblokir pengguna (`notif_blocked`), kategori transport, serta ranking sistem. Notifikasi panggilan, alarm, dan ongoing/live dialihkan ke handler khusus sebelum alur notifikasi biasa. Konten yang sama juga dideduplikasi memakai signature per notification key.

## UI Kotlin dalam aplikasi

File: `app/src/main/java/com/visionoffline/next/ui/island/DynamicIslandHost.kt`

- Menampilkan notifikasi terbaru dari `NotificationEventStore`.
- Pill dapat diketuk untuk membuka/menutup detail.
- Ukuran dan visibilitas dianimasikan menggunakan Compose.
- Observer dilepas saat composable keluar dari komposisi.
- Komponen di-host di layar aplikasi utama sebagai pratinjau.

## Overlay di atas aplikasi lain — tahap pertama

File: `app/src/main/java/com/visionoffline/next/ui/island/DynamicIslandOverlayService.kt`

- Menggunakan `WindowManager.TYPE_APPLICATION_OVERLAY` dan tampilan native `TextView`, bukan `ComposeView` di dalam Service. Ini menghindari kebutuhan memasang ViewTree lifecycle owner sintetis pada tahap awal.
- Overlay baru dibuat setelah pengguna memberikan izin tampil di atas aplikasi lain.
- Kontrol jalankan dan hentikan tersedia dari layar utama.
- Mengamati `NotificationEventStore`, menampilkan notifikasi aktif terbaru, dan memperbarui isi saat notifikasi masuk/dihapus.
- Pill dapat diketuk untuk memperluas/meringkas teks.
- Lebar dibatasi agar tidak memenuhi layar pada perangkat kecil.
- Tampilan memakai posisi atas tengah dan mode cutout short-edges pada Android 9+.

Ini adalah milestone overlay fungsional dasar, belum replika penuh dari Dynamic Island referensi. Service saat ini dimulai secara eksplisit dari Activity dan memakai `START_NOT_STICKY`; ketahanan saat sistem menghentikan proses, posisi presisi di berbagai cutout, dan kebijakan foreground-service perlu diuji sebelum dibuat persisten.

## Batasan dan langkah berikutnya

1. Build Gradle dan periksa kompatibilitas API.
2. Uji izin overlay dan tampilan pada perangkat fisik, termasuk POCO/HyperOS.
3. Kalibrasi posisi berdasarkan inset/status bar dan cutout, bukan asumsi ukuran layar.
4. Ganti tampilan placeholder dengan komponen visual island yang lebih kaya setelah perilaku window stabil.
5. Tambahkan daftar aplikasi yang diblokir dan deduplikasi signature.
6. Implementasikan panggilan, alarm, media, ongoing/live, OTP, dan inline reply melalui jalur terpisah yang diverifikasi.

Belum ada APK yang dinyatakan siap dipasang atau diuji pengguna. Tahap ini belum selesai tanpa build dan uji perangkat.
