# Poweramp contract

Checked against [powerampapi](https://github.com/maxmpz/powerampapi) `master` (`PowerampAPI.java` and `poweramp_api_lib/readme.md`) on 2026-12-01.

## Broadcasts

The service registers for the sticky actions while it is in the foreground, and the manifest receives the explicit ones:

- `com.maxmpz.audioplayer.TRACK_CHANGED`
- `com.maxmpz.audioplayer.TRACK_CHANGED_EXPLICIT`
- `com.maxmpz.audioplayer.STATUS_CHANGED`
- `com.maxmpz.audioplayer.STATUS_CHANGED_EXPLICIT`

Poweramp documents the explicit status action as delivered to a manifest receiver. It caches the list of apps it will notify, and refreshes that list when playback resumes. The first listen after install can wait until Poweramp is paused and resumed, or until Poweramp restarts.

On Android 13 and newer the dynamic receivers are registered with `RECEIVER_EXPORTED`, because the broadcasts come from another app.

Track fields are read from the `track` bundle first, then from top-level extras. Since build 948 the same fields are on the intent itself. This app reads:

| Extra | Role |
| --- | --- |
| `id` | Identity of the play. A repeat of the same id does not reset the clock. |
| `title`, `artist`, `album` | Names. File tags fill a blank only. |
| `durMs`, else `dur` | Length. `dur` is seconds. |
| `path` | File to read for tags. An absolute `/storage` path is used directly. A path that starts with a volume id, such as `ABCD-1234/Music/a.flac`, is the same document with a slash instead of a colon. Any other relative path is resolved inside a folder this app was granted. |
| `fileType` | `23` is a stream and uses the 4 minute wait. |
| `flags` | Bit `0x80` means Poweramp failed to load the track. |
| `pos` | Seconds, top-level only, and only on a track-change, to detect a restart. |
| `state` | `-1` unknown, `0` stopped, `1` playing, `2` paused. |

`rating` is not read. Genre is not in the track extras, so genre comes from the file.

## What this app does not send

No Poweramp commands. No scanner, no preference writes, and no rating changes. The manifest does not declare a `queries` intent for `API_COMMAND`.

Sticky intents are read when the service starts only if Poweramp's player process is running. A sticky "playing" left behind after Poweramp exits is ignored, and a later check drops the track if that process is gone. A stopped state clears the track from the screen and the notification. A new player is another `PlayerSource` added in `ScrobbleService`.
