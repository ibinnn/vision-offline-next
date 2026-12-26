# Dynamic Island UI dan Overlay Nexa

## Arsitektur saat ini (Universal Android 8.0 – 15+)

Implementasi **Nexa** memisahkan layer tampilan menjadi dua surface yang berbagi state dan tema secara real-time melalui `NotificationEventStore` dan `NexaSettingsBus`:

1. **Pratinjau Interaktif dalam Aplikasi (`ui/island/DynamicIslandHost.kt`)**
   - Dibangun dengan Jetpack Compose dan tema *dark glassmorphism*.
   - Switcher mode langsung untuk meninjau ke-6 state: **Idle**, **WhatsApp (Notifikasi Compact)**, **Musik**, **Timer**, **Dashboard**, dan **Stacked**.

2. **Overlay Dynamic Island Real Physics (`ui/island/DynamicIslandOverlayService.kt` + `ui/island/OverlayViews.kt`)**
   - **Single-Capsule Spring Morphing**: Satu kapsul `FrameLayout` persisten yang menganimasikan **lebar, tinggi, dan corner radius** dengan `ValueAnimator` + `OvershootInterpolator` tanpa memanggil `updateViewLayout()` saat berpindah antar mode compact (`IDLE` ↔ `NOTIF` ↔ `MEDIA` ↔ `TIMER`).
   - **Split / Dual Bubble**: Otomatis menampilkan gelembung kedua di samping kapsul utama saat dua aktivitas live berjalan bersamaan (misalnya Musik + Timer atau Notifikasi + Timer).
   - **Gesture Lengkap**:
     - *Tap singkat*: buka aplikasi sumber (`contentIntent`) atau Dashboard.
     - *Long-press*: *haptic feedback* + expand panel besar.
     - *Swipe atas*: sembunyikan/tutup sementara.
     - *Swipe kiri/kanan*: berpindah antar sesi aktif (`Notif ↔ Musik ↔ Timer`).
     - *Tap luar panel* (`FLAG_WATCH_OUTSIDE_TOUCH`): tutup panel otomatis.
   - **Inline Quick Reply (`RemoteInput`)**: Tombol **Balas** di dalam kartu notifikasi pesan; membuka fokus input sementara hanya selama pengguna mengetik lalu langsung mengembalikan `FLAG_NOT_FOCUSABLE`.
   - **Kompatibel Semua Android (`API 26–35+`)**:
     - Deteksi `DisplayCutout` otomatis (Android 11+ via `currentWindowMetrics`, Android 9–10 via `rootWindowInsets`, Android 8 fallback aman).
     - **Kalibrasi Kamera Live** di aplikasi (`offsetX`, `offsetY`, `idleWidth`, `idleHeight`) + preset **Auto**, **Punch-Hole** (cocok sebagai titik awal POCO X8 Pro), dan **Pill Lebar**.
   - **Mode Persisten Opsional (`specialUse` Foreground Service)**: Deklarasi sesuai Android 14+ agar layanan tidak mudah dimatikan OEM/HyperOS.

## Batasan keamanan Android
- **DND**: toggle langsung aktif bila pengguna memberikan *Notification Policy Access*; jika belum, membuka halaman pengaturan DND.
- **Acara Mendatang**: membaca kalender lokal hanya bila izin `READ_CALENDAR` diberikan.
- **Hotspot & Rekam Layar**: diarahkan ke panel/aplikasi sistem karena pembatasan Android 10–15+.
- **Screenshot**: menampilkan panduan pintasan sistem agar tidak memaksa izin `AccessibilityService`.
