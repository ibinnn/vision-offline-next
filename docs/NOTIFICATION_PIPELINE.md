# Fondasi pipeline notifikasi

## Perilaku yang diverifikasi dari aplikasi referensi

Pemeriksaan `NotifService.smali` menunjukkan alur berikut:

- Menerima notifikasi baru dan notifikasi yang dihapus melalui `NotificationListenerService`.
- Memeriksa preferensi notifikasi, mengecualikan notifikasi milik aplikasi sendiri, notifikasi yang diblokir pengguna, ringkasan grup, dan kategori transport/media.
- Memakai ranking sistem untuk menyaring notifikasi berprioritas rendah atau ambient.
- Menghindari pemrosesan ulang konten notifikasi yang sama.
- Memulihkan daftar notifikasi aktif setelah listener tersambung kembali.
- Mengambil judul dan pesan, termasuk pesan terbaru dari notifikasi bergaya percakapan.
- Memiliki jalur khusus untuk notifikasi ongoing, panggilan, dan alarm. Jalur khusus ini belum direimplementasikan pada tahap ini.

## Implementasi Kotlin tahap awal

- `VisionNotificationListener` menerima event posted/removed.
- `NotificationEvent` menormalkan key, package, judul, teks, kategori, waktu, dan status ongoing.
- `NotificationEventStore` menyimpan snapshot aktif hanya di memori proses dan menyediakan observer untuk lapisan UI/overlay.
- Listener melakukan rekonsiliasi notifikasi aktif ketika tersambung kembali.
- Isi pesan tidak ditulis ke log dan tidak disimpan permanen.
- Listener tidak menghapus notifikasi dari sistem dan belum mengakses action atau inline reply.

## Batasan yang masih terbuka

1. Sambungkan event store ke UI Dynamic Island/overlay.
2. Tambahkan preferensi pengguna untuk mengaktifkan notifikasi dan daftar aplikasi yang dikecualikan.
3. Implementasikan ulang deteksi panggilan, alarm, serta ongoing/live notification.
4. Telusuri dan implementasikan inline reply secara terpisah setelah jalur `RemoteInput` pada sumber diverifikasi.
5. Uji ranking dan perilaku notifikasi pada Android/HyperOS target.

Tahap ini adalah fondasi penerimaan event, bukan klaim bahwa seluruh fitur notifikasi sudah selesai. Build Android dan pengujian perangkat masih harus dilakukan.
