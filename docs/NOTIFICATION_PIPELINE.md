# Fondasi pipeline notifikasi

## Perilaku yang diverifikasi dari aplikasi referensi

Pemeriksaan `NotifService.smali` dan pemanggilan preferensi di `Prefs.smali` menunjukkan alur berikut:

- Menerima notifikasi baru dan notifikasi yang dihapus melalui `NotificationListenerService`.
- Menghormati sakelar global `notif` dan daftar paket yang dikecualikan `notif_blocked`.
- Mengecualikan notifikasi milik aplikasi sendiri dan kategori `transport`.
- Memakai ranking sistem untuk menyaring notifikasi berprioritas rendah, yang tidak cocok dengan interruption filter, atau ambient.
- Menghindari pemrosesan ulang konten notifikasi yang sama melalui signature.
- Memulihkan daftar notifikasi aktif setelah listener tersambung kembali.
- Mengambil judul/pesan dan mendukung pesan terbaru dari notifikasi percakapan.
- Memiliki jalur khusus untuk OTP, notifikasi ongoing/live, panggilan, dan alarm. Jalur khusus ini belum direimplementasikan pada tahap ini.

## Implementasi Kotlin tahap awal

- `VisionNotificationListener` menerima event posted/removed dan merekonsiliasi notifikasi aktif saat listener tersambung.
- `NotificationEvent` menormalkan key, package, judul, teks, kategori, waktu, dan status ongoing.
- `NotificationEventStore` menyimpan snapshot aktif hanya di memori proses dan menyediakan observer untuk lapisan UI.
- `NotificationPreferences` menyediakan sakelar global dan daftar paket yang diblokir, disimpan lokal di SharedPreferences.
- UI utama kini memeriksa status akses Notification Listener dari pengaturan aman Android dan memperbarui status saat Activity kembali aktif.
- Pengguna dapat membuka halaman pengaturan akses notifikasi Android dari aplikasi.
- Sakelar global di UI terhubung langsung ke `NotificationPreferences`; menonaktifkannya menghentikan event yang lolos filter.
- Notifikasi terbaru yang diperbarui dipindahkan ke posisi terakhir agar pemilihan notifikasi terbaru tetap benar.
- Isi pesan tidak ditulis ke log dan tidak disimpan permanen.
- Listener tidak menghapus notifikasi dari sistem dan belum mengakses action atau inline reply.

## Batasan yang masih terbuka

1. Tambahkan UI daftar aplikasi yang diblokir.
2. Implementasikan deduplikasi signature sesuai perilaku sumber.
3. Sambungkan event store ke overlay Dynamic Island di atas aplikasi lain.
4. Implementasikan deteksi panggilan, alarm, OTP, serta ongoing/live notification.
5. Telusuri dan implementasikan inline reply secara terpisah setelah jalur `RemoteInput` pada sumber diverifikasi.
6. Uji ranking dan perilaku notifikasi pada Android/HyperOS target.

Tahap ini adalah fondasi penerimaan event, bukan klaim bahwa seluruh fitur notifikasi sudah selesai. Build Android dan pengujian perangkat masih harus dilakukan.
