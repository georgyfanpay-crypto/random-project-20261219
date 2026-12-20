# random-project-20261219
A randomly created GitHub repository.

## Build

Requirements: JDK 17 and Android SDK Platform 34. Android Studio can install the Android SDK; ensure `ANDROID_HOME` or `ANDROID_SDK_ROOT` points to it.

Build the debug APK from the repository root:

```sh
./gradlew assembleDebug
```

On Windows, run `gradlew.bat assembleDebug`. The Gradle Wrapper downloads the project's pinned Gradle 8.9 distribution on its first run. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The GitHub Actions build uses JDK 17 and the same wrapper command.
