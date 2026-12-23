# Reference feature inventory

Source reference: `projek_vision.zip` (decompiled Android application).

Initial archive inspection:
- 1,224 ZIP entries and 889 Smali files.
- Application code package: `com.kitostudio.vision`.
- The archive contains an app-level `Billing` class and Google Play Billing client classes.
- The app-level billing code references the `vision_premium` product and `coffee_10`, `coffee_25`, and `coffee_50` products.
- This is a class/resource inventory, not yet a complete verified feature specification. Each behavior must be traced through manifest declarations, resources, call sites, and runtime behavior.

## Candidate feature groups

- Dynamic island and overlays: `IslandService`, `IslandView`, `LandPill`, `MusicPill`, `PillSkins`
- Notifications and quick replies: `NotifService`, `IslandView$Msg`, `RemoteInput`
- Visual themes: `LiquidGlass`, `GlassHost`, `Accents`, `IdleStyles`, `LockStyles`
- Media: `Lyrics`, `Lyrics$Track`, `Earbuds`, `IslandView$Bud`
- Planning: `Agenda`, `Reminders`, `ReminderReceiver`
- Focus: `FocusMode`, `BankPause`, `PauseTile`
- Device status: `ChargeEta`
- Backup: `Backup`, `Backup$Result`
- Lock screen effects: `AuroraLock`, `AuroraLock$Fx`
- Accessibility: `A11yConsent`, `A11yWatch`
- Prayer utilities: `PrayerTimes`, `Qibla`
- Wellness utilities: `Steps`, `Stats`, `WaterTracker`, `HealthPrivacy`
- Context cards: `Weather`, `NavInfo`
- Pet and recap: `Pet`, `PetArt`, `Quest`, `Recap`, `RecapActivity`, `RecapProvider`, `RecapArt`
- Setup and settings: `SetupActivity`, `PermissionActivity`, `ThemePreview`, `ThemeUnlock`, `Prefs`, `Tools`, `WhatsNew`, `Updates`
- Diagnostics and lifecycle: `ErrorLog`, `KeepAlive`, `Rebind`, `ScrollGuard`, `VisionCore`
- Payment-related code to remove after mapping its feature gates: `Billing`, `Premium`, `Order`, `Otp`, plus the Google Play Billing client package.

## Rebuild constraints

1. Preserve every verified user-facing feature and meaningful interaction.
2. Remove advertising SDKs, ad placements, billing, subscriptions, paywalls, and purchase locks.
3. Make features previously gated by payment available without payment.
4. Remove payment-only flows and dependencies without removing unrelated functionality (for example, order notification parsing).
5. Reimplement in maintainable Kotlin; do not copy decompiled Smali as production code.
6. Verify Android permissions, foreground-service declarations, background limits, and target-device behavior.
7. Add tests for core logic and permission-dependent flows.

## Current implementation status

The initial Android scaffold is committed. It contains a Compose app shell, manifest, Gradle configuration, and a notification-listener entry point. The feature groups above are not implemented yet. The source archive is being mapped before feature implementation begins.
