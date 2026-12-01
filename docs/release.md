# Release

A GitHub release is an installable APK for this Android app. The first cut is `0.1.0` (`versionCode` 3). It is a pre-release because the app is not fully tested and is not shipped outside GitHub. There is no store listing.

Pushing a tag `v*` runs [`.github/workflows/release.yml`](../.github/workflows/release.yml). That workflow runs the unit tests, builds an APK, and publishes a GitHub release. The release body starts with the full commit SHA and which signature the APK used, then GitHub's generated notes from the commits since the previous tag. A `0.*` tag is marked as a pre-release.

## Without a signing key

Add nothing to Actions. The workflow builds the debug APK, the same kind `scripts/build.ps1` builds.

Gradle signs it with the debug key created on the machine that built it. The phone accepts the file. A build from GitHub and a build from your PC use different debug keys, and two GitHub builds do too. When Android says the signatures do not match, uninstall the app and install the new APK. That removes the token and the other data stored in the app.

## Optional signing key

A key is only for keeping one signature across GitHub builds, so a later APK can replace the previous one without an uninstall. It is not required, and it is not a store upload.

Create it once:

```powershell
keytool -genkeypair -v -keystore listenbrainz-android.keystore -alias listenbrainz -keyalg RSA -keysize 2048 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("listenbrainz-android.keystore")) | Set-Clipboard
```

Keep the `.keystore` file somewhere private. `*.keystore` is gitignored.

If all four of these Actions secrets are set, the workflow builds a release APK with that key instead of the debug APK. `RELEASE_KEYSTORE_BASE64` is the switch. Leave it unset to keep the debug APK.

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | The base64 from the command above |
| `RELEASE_STORE_PASSWORD` | The keystore password |
| `RELEASE_KEY_ALIAS` | `listenbrainz`, unless you chose another alias |
| `RELEASE_KEY_PASSWORD` | The key password |

## Versions

Both numbers live in `app/build.gradle`.

- `versionName` is the text on the release and in the ListenBrainz user agent. This cut is `0.1.0`.
- `versionCode` is the integer Android compares. It must go up by at least 1 for every APK you install over an older one. This cut is `3`, because the debug build already on a phone is `2`.

The tag must be `v` plus `versionName`, such as `v0.1.0`. The workflow stops when they differ.

## Cut a release

1. Raise `versionCode`. Set `versionName` to the version you are shipping.
2. Commit those numbers.
3. Tag and push the tag:

```powershell
git tag v0.1.0
git push origin v0.1.0
```

The workflow uploads `listenbrainz-android-0.1.0.apk` on the release page. Install that file on the phone.
