# Scrobbling

This Android app listens for Poweramp, counts played time, and submits a listen when the rules below pass. The notification and the main screen show the same decision. Copy debug puts that decision, the path, and the last HTTP status on the clipboard. It does not include the token.

## When a listen is sent

All of these have to be true:

- Submission was on when the play started, and it is still on when the target is reached.
- The track has an artist and a title. A blank Poweramp name is filled from the file when the file could be read.
- Poweramp did not mark the track as failed to load.
- The track is at least 5 seconds, or it is a stream or has no known length.
- Played time reached half the length, capped at 4 minutes. Streams and unknown lengths use 4 minutes. The status says when that fixed wait is in use.
- The artist, title, and genre skip lists did not match. Matching is a case-insensitive substring. Lists are comma-separated.
- This play was not skipped from the notification.

Pause freezes the clock. A repeated playing status does not move it. Seek does not reset it. A second broadcast for the same track id does not start the clock over.

A now-playing submission goes out after about 2 seconds of played time. `listened_at` is when this play started, in unix seconds, with no timezone offset.

## Restart and skip

If the same track id starts again from the beginning after a listen was already submitted, that is a new play. A status update is not treated as that restart, so seeking back to the start does not create another listen.

Skip scrobble applies only to the current play.

Quit sets a latch, stops the foreground service, and kills the process. Poweramp broadcasts do not start it again until the activity is opened. Opening the activity clears the latch. After a force-stop or a reboot the system may refuse a background start; the screen shows that error, and opening the app starts the service.

## Tags

File tags are optional. The listen still goes out with Poweramp's artist, title, album, and duration when the file cannot be opened. If a genre skip list is set and the file could not be read, the status says the genre filter was not applied.

When a read works, the listen can also include album artist, date, track and disc numbers, ISRC, genre tags, and artist, release, recording, release-group, and work MBIDs. Only the first artist value is sent. Multi-value artist credits are not joined.

Reads use read mode only. The folder grant is `FLAG_GRANT_READ_URI_PERMISSION`. The tag library is never asked to save.

## Offline

A failed listen is stored under the app's files directory. The next successful submit, and service start, try to send the stored listens. The status says how many were sent. Cached files stay when the request fails.

## Check on a phone

1. Install the debug APK and open the app. Allow notifications, audio read, and unrestricted battery if prompted.
2. Paste a ListenBrainz token. Play a tagged file in Poweramp for longer than half its length (or 4 minutes).
3. The notification should show `Artist - Title` and a played-time line, then Submitted.
4. Play a track under 5 seconds, and a track whose artist or genre is on a skip list. The notification should name the reason.
5. Turn on repeat-one, let a listen submit, and confirm the next loop starts the clock again.
6. Copy debug and confirm the path and the decision are in the text.
7. Quit from the notification. Change tracks in Poweramp and confirm the process stays stopped until the app is opened.
8. Confirm the listen on ListenBrainz, including MBIDs when the file had them.
