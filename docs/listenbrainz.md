# ListenBrainz

This app is an unofficial client. It is not affiliated with MetaBrainz or ListenBrainz.

Default API root: `https://api.listenbrainz.org`. The debug screen can replace it with another compatible root. If the saved value ends in `/1/submit-listens`, that suffix is removed so the other calls still use the same host.

Every request sends:

- `Authorization: Token <token>`
- `User-Agent: mienaiyami-listenbrainz/<version> ( https://github.com/mienaiyami/android-scrobbler-listenbrainz )`
- `Content-Type: application/json` on posts

Calls from this client are one at a time, with at least a second between them.

## Calls

| Call | When |
| --- | --- |
| `POST /1/submit-listens` with `playing_now` | After about 2 seconds of played time. Not cached if it fails. |
| `POST /1/submit-listens` with `single` | When the listen target is reached. |
| `POST /1/submit-listens` with `import` | When more than one cached listen is sent together. |
| `GET /1/validate-token` | Before loading recent listens, to learn `user_name`. |
| `GET /1/user/{user_name}/listens?count=10` | When the screen asks to refresh. There is no poll loop. |
| `GET /1/user/{user_name}/playing-now` | While the screen is open with "Show other devices" on, or while "Show other devices in the notification" is on. A now-playing whose `submission_client` is this app is hidden. The screen button fetches once without starting that repeat. |
| `POST /1/feedback/recording-feedback` | Love or Hate for the current track, from the screen or the notification, and for the other-device now-playing from the screen. |

`listened_at` is unix seconds for the start of the play. Now-playing omits it. Empty optional fields are left out. Client names are included only while "Send player and client names" is on. `media_player` is `Poweramp`. `submission_client` is `mienaiyami listenbrainz`.

A non-success response or a transport failure stores the single-listen payload under the app files directory. Those files are deleted only after a later post accepts them.

The token is stored in the `scrobbler` preferences file. Backup rules exclude that file from cloud backup and device transfer.

Cleartext HTTP is allowed so a compatible server on a local network can be used. The default host is HTTPS.

Love/hate feedback is not sent. Clearing "playing now" on quit is not implemented.
