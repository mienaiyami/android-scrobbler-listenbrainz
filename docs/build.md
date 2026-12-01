# Build

The APK is built with the Gradle wrapper and a toolchain that lives in this repo. Android Studio, the NDK, and a system JDK are not required. The machine JDK may be newer than the Android Gradle Plugin accepts, so the script downloads Temurin 17 and uses it only for the build process.

## What the script does

`scripts/build.ps1`:

1. Downloads Temurin JDK 17 into `.toolchain/jdk` if `java.exe` is not already there.
2. Downloads Android command-line tools into `.toolchain/sdk` and installs platform 34 and its build-tools.
3. Sets `JAVA_HOME`, `ANDROID_HOME`, and `GRADLE_USER_HOME` for that process. `GRADLE_USER_HOME` is `.toolchain/gradle`, so the dependency cache stays in the repo.
4. Writes `local.properties` with `sdk.dir` pointing at `.toolchain/sdk`. That file is gitignored.
5. Downloads the Gradle 8.2 distribution into `.toolchain/gradle-8.2` with curl, because the wrapper's own download times out on a short connect limit. Then runs that `gradle.bat --no-daemon test assembleDebug`.

Run it from the repo root:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1
```

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Install it with `adb install -r` or by copying it to the phone. The application id is `io.github.mienaiyami.listenbrainz`. Uninstall any older package before installing this one; Android will not treat it as an update.

## Removing the tools

Delete `.toolchain/`. That removes the JDK, the SDK, and the Gradle cache. `local.properties` can be deleted with them; the script writes it again.

## What this environment cannot check

Unit tests and `assembleDebug` run here. A live Poweramp listen does not. The phone checks are in [scrobbling.md](scrobbling.md). A tagged release is built on GitHub, as described in [release.md](release.md).
