# Dynamic Island UI dan Overlay Nexa

## Arsitektur saat ini

Implementasi **Nexa** memisahkan layer tampilan menjadi dua surface yang berbagi state dan tema secara real-time melalui `NotificationEventStore` dan `NexaSettingsBus`:

1. **Pratinjau Interaktif dalam Aplikasi (`ui/island/DynamicIslandHost.kt`)**
   - Dibangun dengan Jetpack Compose dan tema *dark glassmorphism*.
   - Menyediakan switcher mode langsung untuk meninjau seluruh 6 state desain: **Idle**, **WhatsApp (Notifikasi Compact)**, **Musik**, **Timer**, **Dashboard**, dan **Stacked**.
   - Menampilkan data asli dari `NotificationEventStore` bila tersedia, serta *sample preview* yang rapi ketika belum ada notifikasi aktif.

2. **Overlay di Atas Aplikasi Lain (`ui/island/DynamicIslandOverlayService.kt` + `ui/island/OverlayViews.kt`)**
   - Memakai `View` native ringan dan Canvas custom (`ProgressRingView`, `EqualizerView`) dengan `LruCache` ikon aplikasi (`AppIconCache`) agar hemat baterai dan responsif.
   - **HyperOS-safe window management**:
     - Menempatkan `TYPE_APPLICATION_OVERLAY` tepat di bawah status bar dan display cutout (tanpa `FLAG_LAYOUT_IN_SCREEN` / `FLAG_LAYOUT_NO_LIMITS`, serta mengatur `fitInsetsTypes = statusBars() | displayCutout()` di Android 11+) agar sentuhan tidak tertelan `TYPE_STATUS_BAR`.
     - Ukuran window dicocokkan 1:1 dengan pill compact (`IDLE`/`TIMER`/`NOTIF`/`MEDIA`) maupun panel expanded (`DASHBOARD`/`STACKED`) sehingga area layar lain dan gestur tarik status bar tetap dapat disentuh.
     - Perubahan ukuran window (`updateViewLayout`) hanya terjadi satu kali saat berpindah mode — tidak pernah melakukan animasi *relayout* window per-frame, dan teks jam/timer diperbarui *in-place* tanpa menghancurkan view saat pengguna menyentuh.
     - Menggunakan `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` (*Sentuhan Aman*), serta menambahkan `FLAG_WATCH_OUTSIDE_TOUCH` hanya saat panel expanded agar ketuk di luar menutup panel tanpa memblokir aplikasi lain.
     - Mendukung ketuk tunggal (expand/collapse), tekan lama (*long press* + haptic untuk kontrol cepat), geser horizontal (pindah notifikasi / mode / tab panel), dan geser ke atas (tutup Dashboard).
   - **6 State Overlay**:
     - `IDLE`: kapsul gelap dengan ikon sparkle `ic_nexa_sparkle`.
     - `NOTIF`: ikon aplikasi + judul/subjudul 2 baris + badge jumlah pesan & chevron (`2 >`).
     - `MEDIA`: ikon aplikasi/musik + judul & artis + visualizer 5-bar + tombol Play/Pause.
     - `TIMER`: ikon timer oranye + hitung mundur/stopwatch real-time + tombol Pause/aksi.
     - `DASHBOARD`: maskot robot, sapaan waktu lokal, jam/tanggal/baterai, tile *DND* / *Rekam Layar* / *Screenshot* / *Hotspot*, dan kartu *Acara Mendatang*.
     - `STACKED`: daftar notifikasi aktif, timestamp relatif, indikator belum dibaca, progress ring unduhan, dismiss satuan, dan tombol *Hapus Semua*.

## Batasan keamanan Android
- **DND**: toggle langsung aktif bila pengguna memberikan *Notification Policy Access*; jika belum, membuka halaman pengaturan DND.
- **Acara Mendatang**: membaca kalender lokal hanya bila izin `READ_CALENDAR` diberikan.
- **Hotspot & Rekam Layar**: diarahkan ke panel/aplikasi sistem karena pembatasan Android 10–15+ untuk aplikasi pihak ketiga.
- **Screenshot**: menampilkan panduan pintasan sistem agar tidak memaksa izin `AccessibilityService`.

## Langkah pengujian fisik berikutnya
1. Uji *compact pill* dan *expanded panel* pada perangkat POCO/HyperOS nyata.
2. Verifikasi kontrol Play/Pause pada Spotify/YouTube Music serta hitung waktu real-time pada aplikasi Clock/Timer.
3. Uji tombol *Hapus Semua* dan dismiss satuan pada notifikasi *clearable* vs *ongoing*.
4. Verifikasi tampilan ke-4 tema (*Aurora Blue*, *Nebula Purple*, *Sunset Coral*, *Cyber Teal*) dan responsivitas saat animasi dimatikan.
