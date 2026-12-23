# Fondasi pipeline notifikasi

## Perilaku yang diverifikasi dari aplikasi referensi

Pemeriksaan `NotifService.smali` dan `Prefs.smali` menunjukkan bahwa sumber menerima event posted/removed, menghormati preferensi `notif` dan `notif_blocked`, mengecualikan aplikasi sendiri serta kategori transport, memakai ranking sistem, memulihkan notifikasi aktif setelah tersambung kembali, dan mendeduplikasi konten menggunakan signature per notification key. Sumber juga memiliki jalur khusus untuk OTP, ongoing/live, panggilan, dan alarm yang belum direimplementasikan.

## Implementasi Kotlin saat ini

- `VisionNotificationListener` menerima event dan merekonsiliasi notifikasi aktif.
- `NotificationEvent` menormalkan key, package, judul, teks, kategori, waktu, dan status ongoing.
- `NotificationEventStore` menyimpan snapshot hanya di memori dan menyediakan observer.
- `NotificationPreferences` menyimpan sakelar global dan daftar paket terblokir secara lokal.
- UI utama memeriksa akses Notification Listener saat Activity kembali aktif.
- `NotificationSignature` membuat fingerprint dari judul, teks, big text, serta pesan terbaru (waktu dan URI data jika tersedia).
- Fingerprint disimpan dalam cache memori per notification key; fingerprint sama tidak diterbitkan ulang. Cache dibatasi hingga 300 key.
- Saat listener tersambung kembali, snapshot lama dibersihkan dan dibangun ulang dari daftar aktif sistem, sekaligus menyemai cache fingerprint.
- Saat notifikasi dihapus atau tidak eligible, fingerprint key terkait dibuang.
- Isi pesan tidak ditulis ke log atau disimpan permanen. Listener tidak menghapus notifikasi sistem dan belum menangani inline reply.

## Batas kesetaraan dengan sumber

Fingerprint Kotlin meniru tujuan deduplikasi, bukan menjamin kesetaraan byte-for-byte. Token gambar sumber belum dipetakan penuh dan perilaku khusus progress notification masih perlu ditelusuri serta diuji. Jangan menganggap deduplikasi sudah identik sepenuhnya.

## Pekerjaan berikutnya

1. UI daftar aplikasi yang diblokir.
2. Verifikasi deduplikasi untuk pesan, gambar, dan progress notification.
3. Uji overlay di perangkat Android/HyperOS.
4. Implementasikan panggilan, alarm, OTP, ongoing/live, media, dan inline reply setelah tiap alur sumber diverifikasi.

Tahap ini fondasi penerimaan event, bukan klaim seluruh fitur telah selesai. Build dan uji perangkat tetap diperlukan.
