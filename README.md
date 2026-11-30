# mienaiyami listenbrainz

Submits music you play in Poweramp to [ListenBrainz](https://listenbrainz.org). The notification names the track and says why a listen was submitted, cached, or skipped.

Music files are only read, to attach tags that are already there. The app does not write tags and does not use Poweramp ratings.

Application id: `io.github.mienaiyami.listenbrainz`.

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
