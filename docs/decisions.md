# Decisions

## Kotlin, no NDK

The previous scrobbler did the listen rules, tag reads, and HTTP in a Rust library. That needed the Android NDK, and failures became panics instead of a reason on the notification. The rules now live in `listen/ListenRules.kt` and are covered by JVM tests. Tag reads use jaudiotagger. HTTP uses OkHttp.

## Read-only files

The library is already tagged. The app opens files with mode `r`, requests only read permission for a granted folder, and never calls a tag save. Poweramp write commands are not used. Rating is ignored because it is not part of how this install is used.

## Genre comes from the file

The Poweramp track broadcast has no genre extra. The skip list and `additional_info.tags` use the file's genre values. If the file cannot be opened, a configured genre list is not applied, and the status says so.

## Streams

foo_listenbrainz2 ignores unknown lengths. This app submits a stream, or a track with no length, after 4 minutes of played time, and the notification says that is the rule in use.

## Restart

A track-change for an id that already submitted, with position at the start, is a new play. Status broadcasts do not do that, so a seek back to the start is not a second listen.

## Token backup

`android:allowBackup` stays on for the rest of the app, but `scrobbler.xml` is excluded. That is the file that holds the token.

## Not done

Joining multi-value artist tags was rejected. The first artist value is sent.

Clearing ListenBrainz "playing now" on quit, and Love/Hate actions that would use a recording MBID from the file, are not in this version.

## Package id

`applicationId` and the source package are `io.github.mienaiyami.listenbrainz`. That id is this app's own. It does not replace an install of the older package. The visible name is `mienaiyami listenbrainz`.
