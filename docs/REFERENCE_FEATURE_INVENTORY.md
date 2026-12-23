# Reference feature inventory

Source reference: `projek_vision.zip` (decompiled Android application).

This is a preliminary class-name inventory, not yet a verified feature specification.
Each item must be traced through the manifest, resources, call sites, and runtime behavior
before implementation is considered complete.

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

## Rebuild constraints

1. Preserve every verified user-facing feature and meaningful interaction.
2. Remove advertising SDKs, ad placements, billing, subscriptions, paywalls, and purchase locks.
3. Make features previously gated by payment available without payment.
4. Reimplement in maintainable Kotlin; do not copy decompiled Smali as production code.
5. Verify Android permissions, foreground-service declarations, background limits, and target-device behavior.
6. Add tests for core logic and permission-dependent flows.

## Current implementation status

Only the initial Android scaffold exists. The listed feature groups are not implemented yet.
