# HyperOS Assist Toggle

A small Android utility for Xiaomi / HyperOS devices. It toggles the bottom-corner Google Assistant gesture while trying to keep OK Google / hotword behavior intact.

The app is intentionally narrow:

- one status screen
- one main open/close button
- one refresh button
- copyable ADB fallback commands when permission or writes fail

## What It Changes

Normal close flow:

```text
secure assist_touch_gesture_enabled = 0
secure assistant = null
```

Normal open flow:

```text
secure assistant = saved original assistant component
secure assist_touch_gesture_enabled = deleted
```

The app does not modify:

```text
secure voice_interaction_service
```

That boundary matters because `voice_interaction_service` is the setting most likely to preserve OK Google / hotword behavior.

## Target Device

This was built from investigation on:

- Xiaomi `25102PCBEG`
- Codename `myron` / `myron_tw_global`
- HyperOS V816 / OS 3.0
- Android 16 / SDK 36

Other HyperOS builds may behave differently. The app always keeps a restore path visible.

## Install

Download the debug APK from GitHub Releases, or build it locally.

After installing, grant the protected settings permission once:

```bash
adb shell pm grant tw.jasonchien.hyperosassisttoggle android.permission.WRITE_SECURE_SETTINGS
```

Without this grant, the app can show status and fallback commands, but it cannot write secure settings directly.

## Build

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleDebug
```

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Verify

After closing the gesture:

```bash
adb shell settings get --user 0 secure assistant
adb shell settings get --user 0 secure voice_interaction_service
adb shell settings get --user 0 secure assist_touch_gesture_enabled
```

Expected off state:

```text
assistant = null
voice_interaction_service = com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
assist_touch_gesture_enabled = 0
```

Still test OK Google on the device after closing the gesture. The software boundary is imperfect on this HyperOS build: MiLauncher appears to tie the corner gesture to whether `secure assistant` resolves to Google Assistant.

## Manual Fallback

Close:

```bash
adb shell settings put --user 0 secure assist_touch_gesture_enabled 0
adb shell settings delete --user 0 secure assistant
```

Restore:

```bash
adb shell settings put --user 0 secure assistant com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService
adb shell settings delete --user 0 secure assist_touch_gesture_enabled
```
