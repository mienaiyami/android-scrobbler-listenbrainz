# android-scrobbler-listenbrainz

Unofficial Android app that submits what you play to [ListenBrainz](https://listenbrainz.org). It is not affiliated with MetaBrainz or ListenBrainz. Poweramp is the player it supports now. Another player can be added later. The notification names the track and says why a listen was submitted, cached, or skipped.

Music files are only read, to attach tags that are already there. The app does not write tags and does not use Poweramp ratings.

Application id: `io.github.mienaiyami.listenbrainz`.

## Screens

<img src="docs/screenshots/screen.png" alt="Main screen while a track is submitted" width="270">
<img src="docs/screenshots/other-devices.png" alt="Another device playing, with love and hate" width="270">
<img src="docs/screenshots/notification-playing.png" alt="Notification with love, hate, and skip" width="270">
<img src="docs/screenshots/notification-other-devices.png" alt="Notification showing another device playing" width="270">

## Build

No Android Studio install. From the repo root:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1
```

The script downloads a portable JDK 17 and the Android command-line SDK into `.toolchain/` and writes the debug APK to `app/build/outputs/apk/debug/app-debug.apk`. Deleting `.toolchain/` removes those tools. Details are in [docs/build.md](docs/build.md).

## Docs

- [docs/scrobbling.md](docs/scrobbling.md) - when a listen is sent, and how to check it on a phone
- [docs/poweramp.md](docs/poweramp.md) - broadcasts this app depends on
- [docs/listenbrainz.md](docs/listenbrainz.md) - API calls, headers, and the token
- [docs/decisions.md](docs/decisions.md) - choices that are easy to undo by accident
- [docs/release.md](docs/release.md) - version numbers and the GitHub release that builds the APK
