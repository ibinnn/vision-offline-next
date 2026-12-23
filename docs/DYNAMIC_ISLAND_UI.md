# Dynamic Island UI tahap awal

## Referensi sumber

Pemetaan `IslandView.smali` menunjukkan bahwa tampilan lama memiliki beberapa keadaan dan jenis konten, termasuk notifikasi (`K_NOTIF`), panggilan (`K_CALL`), incoming call (`K_INCOMING`), musik (`K_MUSIC`), alarm (`K_ALARM`), baterai/pengisian, navigasi, timer, agenda, buds, focus, dan beberapa kartu utilitas lain. Karena itu Dynamic Island bukan satu banner notifikasi saja; ia merupakan host beberapa jenis sesi dan kartu.

Di `NotifService.smali`, alur notifikasi memeriksa preferensi global `notif`, daftar paket yang diblokir pengguna (`notif_blocked`), kategori transport, serta ranking sistem. Notifikasi panggilan, alarm, dan ongoing/live dialihkan ke handler khusus sebelum alur notifikasi biasa. Konten yang sama juga dideduplikasi memakai signature per notification key.

## UI Kotlin yang sudah ditambahkan

File: `app/src/main/java/com/visionoffline/next/ui/island/DynamicIslandHost.kt`

- Menampilkan notifikasi terbaru dari `NotificationEventStore`.
- Pill dapat diketuk untuk membuka/menutup detail.
- Ukuran dan visibilitas dianimasikan menggunakan Compose.
- Observer dilepas saat composable keluar dari komposisi.
- Komponen di-host di layar aplikasi utama sebagai prototipe integrasi.

## Batasan penting

Komponen ini **belum merupakan overlay di atas aplikasi lain**. Belum ada `WindowManager` overlay service, kontrol posisi berdasarkan cutout perangkat, animasi transisi antar jenis sesi, preferensi daftar aplikasi, deduplikasi signature yang setara sumber, atau dukungan panggilan/alarm/live/media. Semua itu perlu ditambahkan per tahap setelah alur referensi diverifikasi.

Build Gradle dan uji di perangkat belum dijalankan dalam lingkungan ini. Jangan anggap prototipe ini sebagai APK siap pakai.
