# Dynamic Island UI dan Overlay Nexa

## Arsitektur saat ini

Implementasi **Nexa** memisahkan layer tampilan menjadi dua surface yang berbagi state dan tema secara real-time melalui `NotificationEventStore`, `IslandActivityCoordinator`, dan `NexaSettingsBus`:

1. **Pratinjau Interaktif dalam Aplikasi (`ui/island/DynamicIslandHost.kt`)**
   - Dibangun dengan Jetpack Compose.
   - Mendukung pratinjau kedua mode tampilan (**Classic Island** dan **Nexa Glass**).
   - Menyediakan switcher mode: **Idle**, **WhatsApp (Notifikasi Compact)**, **Musik**, **Timer**, **Split (Musik + Timer)**, **Dashboard**, dan **Stacked**.

2. **Overlay di Atas Aplikasi Lain (`ui/island/DynamicIslandOverlayService.kt`)**
   - Memakai `View` native ringan dan Canvas custom (`ProgressRingView`, `EqualizerView`) dengan `LruCache` ikon & label aplikasi (`AppIconCache`).
   - **Accessibility Overlay untuk posisi kamera (`accessibility/NexaAccessibilityService.kt`)**:
     - Ketika pengguna mengaktifkan *Izin Aksesibilitas*, overlay menggunakan `TYPE_ACCESSIBILITY_OVERLAY` sehingga kapsul dapat digambar **langsung di dalam area status bar tepat di tengah kamera depan** pada Xiaomi/POCO HyperOS.
     - `NexaAccessibilityService` bersifat *privacy-minimal*: `canRetrieveWindowContent="false"`, `accessibilityEventTypes=""`, tidak membaca teks layar, tidak merekam ketukan.
     - Jika *Izin Aksesibilitas* belum aktif, layanan otomatis *fallback* ke `TYPE_APPLICATION_OVERLAY` dengan kompensasi offset layar satu kali (`CutoutPositionHelper`).
   - **Dua Mode Tampilan (tanpa restart service)**:
     - **Classic Island**: kapsul hitam murni (`#000000`), tanpa border, tanpa glow, sudut kapsul halus *anti-aliased*, menyatu dengan kamera depan.
     - **Nexa Glass**: mempertahankan 4 tema gradien (*Aurora Blue*, *Nebula Purple*, *Sunset Coral*, *Cyber Teal*), *Nexa Dashboard*, *Notifikasi Stacked*, dan *progress ring*.
   - **Animasi Spring (`ui/island/IslandMotionController.kt`)**:
     - Interpolasi lebar, tinggi, sudut kapsul, dan bubble sekunder berbasis kurva *damped harmonic spring*.
     - Menangani pembatalan/interupsi secara aman saat ketukan berulang cepat.
     - *WindowManager* hanya diperluas saat transisi/expanded dan dirapatkan kembali ke ukuran kapsul saat idle (*Sentuhan Aman*).
   - **Interaksi iOS (`ui/island/IslandGestureDetector.kt`)**:
     - Default (`Tap to Expand` = OFF): ketuk sekali membuka aplikasi/aktivitas, tekan lama (*long press*) memperbesar panel, *swipe* horizontal berpindah aktivitas / menutup banner notifikasi, *swipe* atas menutup panel.
     - Mode kompatibilitas (`Tap to Expand` = ON): ketuk sekali langsung memperbesar panel seperti versi Nexa sebelumnya.
   - **Live Activities**:
     - **Musik (`MediaSessionHelper.kt`)**: metadata, album art (≤192px), posisi & *progress bar* dari `MediaController.Callback`, kontrol *Play/Pause*, *Previous*, *Next*, dan *seek* (bila didukung aplikasi media seperti Spotify/YouTube Music). Indikator *waveform* menampilkan aktivitas pemutaran, bukan amplitudo FFT audio asli.
     - **Timer (`MonotonicTimerCalculator.kt` + `LocalTimerStore`)**: kalkulasi waktu berbasis `SystemClock.elapsedRealtime()` agar tidak terpengaruh drift jam sistem, termasuk timer lokal 5 menit yang dipersistenkan.
     - **Multiple Live Activities (`IslandActivityCoordinator.kt`)**: notifikasi sementara tidak menggantikan musik/timer secara permanen; dua aktivitas langsung bersamaan tampil dalam mode *split* (kapsul utama + *bubble* sekunder).
   - **Privasi Layar Kunci (`NotificationPrivacyHelper`)**:
     - Saat perangkat terkunci dan opsi diaktifkan, notifikasi `VISIBILITY_PRIVATE` dan `VISIBILITY_SECRET` disamarkan.

## Batasan Android yang diketahui
- **Overlay tanpa Aksesibilitas pada HyperOS**: beberapa build Xiaomi/POCO HyperOS membatasi `TYPE_APPLICATION_OVERLAY` sehingga kapsul terdorong di bawah status bar. Mengaktifkan `NexaAccessibilityService` (`TYPE_ACCESSIBILITY_OVERLAY`) adalah solusi resmi Android untuk menggambar di area status bar.
- **Screenshot & Rekam Layar**: diarahkan ke pintasan/panel sistem karena pembatasan Android modern tanpa *MediaProjection* atau otomatisasi gestur.
- **Hotspot**: membuka pengaturan tethering sistem karena API toggle langsung dibatasi pada Android 10+.
- **DND**: memerlukan *Notification Policy Access* eksplisit dari pengguna.
- **Waveform Musik**: menggambarkan status pemutaran (*playing* vs *paused*), bukan spektrum audio *real-time* (memerlukan izin mikrofon/Visualizer yang berisiko terhadap privasi & baterai).
- **Durasi total Timer eksternal**: tidak semua aplikasi Clock mengekspose total durasi awal di notifikasi, sehingga progress ring penuh hanya akurat bila durasi diketahui (misalnya timer lokal Nexa).
- **Validasi perangkat fisik**: kode dan unit test JVM diverifikasi di lingkungan CI/VM; uji sentuh, posisi kamera fisik, dan perilaku baterai pada perangkat POCO/HyperOS nyata tetap perlu dilakukan oleh pengguna.
