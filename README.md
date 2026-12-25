# Jackaroo Assistant

Android overlay for counting remaining copies of each rank in a WePlay Jackaroo match. See [GLOSSARY.md](GLOSSARY.md) for the domain rules and [AGENTS.md](AGENTS.md) for project guidance.

Requires JDK 17 and Android SDK 34. Configure the SDK through `ANDROID_HOME` or a local `local.properties` file.

On Windows:

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Capture is started by the user; optional auto-click requires manually enabling the Android accessibility service and the widget setting.

Local screenshots, photos, photo-derived test data, build output and machine-specific files are excluded from Git. Private image tests are skipped without their local fixtures. See [model-lab/README.md](model-lab/README.md) for saved-frame replay requirements.
