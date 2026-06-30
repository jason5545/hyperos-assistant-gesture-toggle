# Agent Brief: HyperOS Assistant Gesture Toggle App

## Goal

Build a small Android app that toggles the Xiaomi / HyperOS bottom-corner Google Assistant gesture on and off, while trying to preserve OK Google / hotword behavior.

Target device used during investigation:

- Xiaomi `25102PCBEG`
- Codename: `myron` / `myron_tw_global`
- HyperOS V816 / OS 3.0
- Android 16 / SDK 36
- Preferred privilege model: one-time ADB grant of `android.permission.WRITE_SECURE_SETTINGS`
- SystemUI package: `com.android.systemui`
- Launcher package: `com.mi.android.globallauncher`

The app should be practical and boring: one clear status view, one on/off switch, and a restore button.

## Verified Settings

The effective off state found during investigation:

```bash
settings put --user 0 secure assist_touch_gesture_enabled 0
settings delete --user 0 secure assistant
```

The expected preserved hotword state:

```bash
settings get --user 0 secure voice_interaction_service
# com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
```

Restore state:

```bash
settings put --user 0 secure assistant com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
settings delete --user 0 secure assist_touch_gesture_enabled
```

Important: `secure assistant` and `secure voice_interaction_service` may be the same component on this device. Do not modify `voice_interaction_service` unless the user explicitly chooses a dangerous / advanced option.

## Why These Keys

SystemUI reads:

```text
secure assist_touch_gesture_enabled
```

Not:

```text
secure assistant_touch_gesture_enabled
```

From decompiled SystemUI:

```java
// com/android/systemui/navigationbar/NavBarHelper.java
Settings.Secure.getIntForUser(
    contentResolver,
    "assist_touch_gesture_enabled",
    defaultValue,
    userId
)
```

SystemUI also registers a ContentObserver for `assist_touch_gesture_enabled`, so changing it is live and does not require restarting SystemUI.

However, the remaining real trigger path is in MiLauncherGlobal:

```text
com.miui.home.recents.FsGestureAssistHelper
com.miui.home.recents.FsGestureAssistEnableHelper
com.miui.home.recents.NavStubView
```

MiLauncherGlobal ignores SystemUI's assistant availability callback:

```java
public void onAssistantAvailable(boolean available, boolean longPressHomeEnabled) {
}
```

So `assist_touch_gesture_enabled=0` alone is not enough. Deleting `secure assistant` made the same left-bottom swipe stop launching Google Assistant during testing.

## App Behavior

### Main Screen

Show these fields:

- Secure settings permission status: granted / missing
- Current Android user id
- `secure assistant`
- `secure voice_interaction_service`
- `secure assist_touch_gesture_enabled`
- Gesture status estimate:
  - Off if `assistant` is null or empty and `assist_touch_gesture_enabled == 0`
  - On if `assistant` points to Google or another assistant component
  - Unknown if values do not match known states

### Actions

Turn off gesture:

```kotlin
Settings.Secure.putInt(contentResolver, "assist_touch_gesture_enabled", 0)
Settings.Secure.putString(contentResolver, "assistant", null)
```

Turn on / restore:

```kotlin
Settings.Secure.putString(contentResolver, "assistant", savedAssistantComponent)
Settings.Secure.putString(contentResolver, "assist_touch_gesture_enabled", null)
```

The first run should capture and persist the original `secure assistant` value before deleting it.

Default fallback restore component:

```text
com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
```

Do not hardcode this as the only restore source. Prefer the saved original value.

## Permission Model

The app should not require Shizuku for normal use.

Declare this permission in `AndroidManifest.xml`:

```xml
<uses-permission android:name="android.permission.WRITE_SECURE_SETTINGS" />
```

The user grants it once with ADB:

```bash
adb shell pm grant tw.jasonchien.hyperosassisttoggle android.permission.WRITE_SECURE_SETTINGS
```

After that, the app can directly read/write `Settings.Secure` through the Android framework APIs.

Minimum framework operations:

```kotlin
Settings.Secure.getString(contentResolver, "assistant")
Settings.Secure.getString(contentResolver, "voice_interaction_service")
Settings.Secure.getString(contentResolver, "assist_touch_gesture_enabled")
Settings.Secure.putInt(contentResolver, "assist_touch_gesture_enabled", 0)
Settings.Secure.putString(contentResolver, "assistant", null)
Settings.Secure.putString(contentResolver, "assistant", savedAssistantComponent)
Settings.Secure.putString(contentResolver, "assist_touch_gesture_enabled", null)
```

After writing `null`, always read the key back and confirm it is actually `null`. If a future platform stores an unexpected value instead of deleting the row, use a tiny fallback path:

```bash
settings delete secure assistant
settings delete secure assist_touch_gesture_enabled
```

That fallback may be implemented with Shizuku or shown as an ADB command, but it should not be the normal path.

Do not require root.

Do not kill SystemUI.

Do not force-stop MiLauncherGlobal.

## Safety Rules

- Never modify `voice_interaction_service` in the normal toggle flow.
- Always save the original `secure assistant` component before deleting it.
- Show a restore button even when status detection is unknown.
- If `WRITE_SECURE_SETTINGS` is missing, show the exact one-time ADB grant command.
- If direct framework writes fail, show the exact adb `settings` commands for manual use.
- If `assistant` is already null and `voice_interaction_service` still points to Google, treat that as likely "gesture off, hotword potentially preserved".
- Make the UI explicit that OK Google must be tested by the user after toggling off.

## Manual Verification Commands

After turning off:

```bash
adb shell settings get --user 0 secure assistant
adb shell settings get --user 0 secure voice_interaction_service
adb shell settings get --user 0 secure assist_touch_gesture_enabled
```

Expected:

```text
assistant = null
voice_interaction_service = com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
assist_touch_gesture_enabled = 0
```

Gesture test used during investigation:

```bash
adb shell input keyevent HOME
adb logcat -c
adb shell input swipe 5 2570 180 2050 220
adb shell dumpsys activity activities | rg -i "topResumedActivity|googlequicksearchbox|FloatyActivity|globallauncher"
```

Expected off result:

```text
topResumedActivity = com.mi.android.globallauncher/com.miui.home.launcher.Launcher
```

Expected bad / still-on result:

```text
com.google.android.googlequicksearchbox/...FloatyActivity
```

## Keys Tested And Rejected

### `secure assistant_touch_gesture_enabled`

Rejected. This was the wrong AOSP-looking key. SystemUI does not read it on this build.

### `secure google_assist_enable`

Rejected for this device. It appears to matter only on KDDI builds:

```java
if (DeviceConfigs.IS_KDDI_BUILD) {
    mIsAssistantAvailable =
        isSupportGoogleAssist
        && Settings.Secure.getInt(contentResolver, "google_assist_enable", 0) != 0;
}
```

This device reports:

```text
ro.miui.region=TW
ro.product.mod_device=myron_tw_global
```

Testing `google_assist_enable=0` did not stop the gesture.

### `secure entity_config_key_voice_assistant`

Rejected for this specific problem. It is related to navigation bar long-press / double-tap shortcut config, not the bottom-corner swipe assistant gesture.

## Suggested Implementation

Recommended stack:

- Kotlin
- Jetpack Compose
- Direct `Settings.Secure` reads/writes with one-time `WRITE_SECURE_SETTINGS` grant
- DataStore or SharedPreferences for saved original values

Suggested package name:

```text
tw.jasonchien.hyperosassisttoggle
```

Suggested app name:

```text
HyperOS Assist Toggle
```

Keep the app single-purpose. Avoid adding unrelated MIUI tweaks.

## UX Notes

Jason's operation cost is high. Avoid small fiddly UI.

Use:

- One large toggle
- One large restore button
- One refresh button
- Copyable command block for manual fallback
- Clear status labels

Do not make the user hunt through menus.

## Known Limitation

The clean software boundary is imperfect. On this HyperOS build, MiLauncherGlobal effectively ties the bottom-corner gesture to whether `secure assistant` resolves to Google Assistant. There may not be a separate public setting for "corner swipe only".

If deleting `secure assistant` breaks OK Google on a future build, the app should allow one-tap restore immediately.

Higher-privilege alternatives, not for this app:

- LSPosed hook `FsGestureAssistHelper.canTriggerAssistantAction()` to always return false
- LSPosed hook `FsGestureAssistEnableHelper.supportAssistantGesture()` only for corner gesture
- Modified launcher / overlay, not realistic on locked bootloader
