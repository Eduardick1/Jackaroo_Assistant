# Jackaroo Assistant

[Русская версия](README.ru.md)

A small Android overlay for WePlay Jackaroo that keeps track of the remaining copies of each rank. It tracks rounds, marks the ranks in your hand with a green dot, and counts confirmed whole-hand discards. You can correct counts manually or enable auto-click for the “Сбросить все” button.

## How to use

1. Install the app and allow it to appear over other apps.
2. Tap **Старт**, approve screen capture, and open WePlay.
3. Adjust the hand and center card areas if needed.

Auto-click is off by default. To use it, enable the app’s accessibility service in Android settings and turn on auto-click in the widget.

## Build

You need JDK 17 and Android SDK 34. On Windows:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

The APK will be in `app/build/outputs/apk/debug/app-debug.apk`.

Local screenshots and private test images stay out of Git. Tests that need those images are skipped when they’re missing.
