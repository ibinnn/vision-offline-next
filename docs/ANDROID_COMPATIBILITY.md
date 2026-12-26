# Android compatibility and permission map

This document records identifiers confirmed in the reference archive's binary Android manifest.
It is a planning aid, not a claim that every permission is required by every feature. Each permission
must be requested only when its feature is enabled and explained in context.

## Manifest permissions observed

| Permission | Likely feature area to verify |
|---|---|
| `POST_NOTIFICATIONS` | App notifications and reminder alerts |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | Notification listener service declaration |
| `BIND_ACCESSIBILITY_SERVICE` | Accessibility-based monitoring; require clear disclosure and explicit user opt-in |
| `SYSTEM_ALERT_WINDOW` | Dynamic Island overlay |
| `READ_CALENDAR` | Calendar agenda cards |
| `SCHEDULE_EXACT_ALARM` | Precisely timed reminders |
| `RECEIVE_BOOT_COMPLETED` | Restore eligible scheduled work after reboot |
| `BLUETOOTH_CONNECT` | Earbud/device status |
| `ACCESS_COARSE_LOCATION` | Location-dependent prayer/weather features |
| `INTERNET` | Network-dependent information and optional update checks |
| `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Connectivity state |
| `ACTIVITY_RECOGNITION` | Step counting |
| `health.READ_STEPS`, `health.READ_HEALTH_DATA_IN_BACKGROUND` | Health Connect step data integration |
| `VIBRATE` | Haptic feedback |

The reference manifest also includes Google Play Billing declarations and billing proxy activities.
Those payment components are explicitly excluded from the new app.

## Rebuild rules

- Do not request all permissions during first launch.
- Ask for each permission only when the user activates its related feature.
- Provide a useful disabled state when a permission is declined.
- Keep notification and accessibility access opt-in, with a clear explanation of what is read and why.
- Treat notification content, OTP-like content, calendar entries, health data, and location as private.
- Keep sensitive processing on-device where possible; do not add analytics or ad SDKs.
- Use Android-supported foreground-service types and background scheduling APIs for the final target SDK.
- Validate behavior on the target POCO/HyperOS device, including battery restrictions and autostart settings.

## Implementation sequence

1. Complete manifest, resource, and feature-call-site inventory.
2. Define data models and permission state for each feature.
3. Implement core Dynamic Island and notification event pipeline.
4. Add media, charging, call, and device-state cards.
5. Add tools and optional modules (agenda, reminders, focus, prayer, health, weather, pet/recap).
6. Add settings, themes, backup/restore, diagnostics, and accessibility disclosures.
7. Run unit tests, lint, debug build, and on-device smoke tests.

## Current status

Implemented on branch `feature/ios-classic-island`:
- Core notification listener, deduplication, privacy redaction on lock screen, and in-memory event store.
- Optional privacy-minimal `NexaAccessibilityService` (`canRetrieveWindowContent="false"`, `accessibilityEventTypes=""`) used strictly for `TYPE_ACCESSIBILITY_OVERLAY` status-bar/camera-cutout centering on HyperOS, with safe `TYPE_APPLICATION_OVERLAY` fallback.
- Classic Island & Nexa Glass modes sharing the unified `IslandActivityCoordinator`, `IslandMotionController`, `IslandGestureDetector`, `MediaSessionHelper`, and `MonotonicTimerCalculator`.
- Remaining items to test on physical POCO/HyperOS hardware: cutout calibration, Spotify/YouTube Music transport callbacks, external Clock timer actions, lock-screen redaction, and idle battery impact.
