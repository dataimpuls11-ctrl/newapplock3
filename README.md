# NightLock

Blocks selected apps during a nightly window (overnight-aware) on chosen weekdays, for a custom number of lock days. Kotlin + Jetpack Compose, minSdk 26, targetSdk 35.

## Setup
1. Android Studio (Ladybug or newer) -> **Open** the `NightLock` folder. Let Gradle sync (it fetches the wrapper automatically; JDK 17).
2. Run on a device/emulator (API 26+).
3. In the app, grant, in order:
   - **Accessibility** -> NightLock -> On (instant blocking + settings protection)
   - **Display over other apps** (fallback overlay type)
   - **Device admin** -> Activate (Android won't uninstall an active admin)
   - Battery -> "Unrestricted" (recommended), allow notifications
4. Pick apps, night window, active days, enter the number of lock days, tap **Start lock**.

Note: Android 13+ may grey out the Accessibility toggle for sideloaded apps. Open App info -> "⋮" -> **Allow restricted settings**, then enable it.

## How it works
| Requirement | Implementation |
|---|---|
| Any number of lock days | Free numeric field; stored as an end timestamp. Re-starting only ever keeps the **longest** end time (`LockRepository.activate`). |
| Night window across midnight | `LockLogic`: end <= start means overnight; a window belongs to the weekday it *starts* on. |
| Near-zero delay | `BlockerAccessibilityService`: `notificationTimeout=0`, no package filter, in-memory state (no disk on hot path), pre-built overlay. On `TYPE_VIEW_CLICKED` (launcher/recents icon tap) the overlay is added **before** the app opens; `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOWS_CHANGED` cover recents, notifications, deep links, split-screen. Overlay (accessibility overlay type, falling back to `TYPE_APPLICATION_OVERLAY`) + `GLOBAL_ACTION_HOME` happen in the same callback. |
| Window start while app is open | Exact alarms (`AlarmReceiver`) + in-service timer fire at the boundary and cover any already-open blocked app. |
| Reliability | `GuardService` (foreground), boot/update/time-change receiver, alarms, nags if Accessibility/Admin get disabled. |
| Anti-tamper | Settings / installer screens that mention NightLock (App info, Uninstall, Device admin, Accessibility) and Date & time, Developer options, Factory reset are bounced Home for the whole lock period. Device admin active = uninstall refused by the system. Settings are frozen: only add apps/days or extend. Clock can't be rolled back (`TrustedClock`). |

## Optional: strongest protection (Device Owner)
Without this, a normal app cannot block Safe Mode or ADB. On a **fresh/factory-reset device with no accounts**:
```
adb shell dpm set-device-owner com.nightlock.app/.receiver.AdminReceiver
```
Then during a lock NightLock sets: uninstall blocked by the system, Safe Mode disabled, USB debugging disabled; all lifted when the lock ends. (Device Owner can only be removed by factory reset or by the app itself, so test with an emulator first.)

## Honest limits of Android
- **Safe Mode** disables third-party accessibility services. Only Device Owner can block it.
- **ADB** (`adb uninstall`, `pm disable`) bypasses everything without Device Owner.
- **Factory reset** (recovery mode) wipes it; cannot be prevented by an app.
- Device admin cannot *veto* deactivation; NightLock instead blocks the Settings screens that reach it and warns if it's turned off.
- Settings screens vary by OEM; the matching is text/class based and best-effort. Add OEM package names to `SETTINGS_PKGS` if needed.
- Aggressive OEM battery managers can kill services; set battery to Unrestricted.
- "Zero delay" is bounded by Android delivering the accessibility event (typically a few ms to ~1 frame); an app can't be prevented from being *started* by the system, only covered immediately.
- Disabling the Accessibility service stops blocking; mitigated by the Settings guard + notifications.
