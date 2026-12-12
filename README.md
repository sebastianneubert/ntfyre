# Ntfyre

Alerts you can acknowledge. An unofficial [ntfy](https://ntfy.sh) client for Android 12 and newer.

Get notified, decide quickly whether it matters, then mute it or take care of it. Sensible defaults,
hardly any settings. See the [changelog](CHANGELOG.md) for what it can do.

## Priorities

| Priority | Behaviour |
|---|---|
| 5 | siren and full-screen alarm until you react, also in Do Not Disturb |
| 4 | notification with sound |
| 3 | notification |
| 1-2 | silent |

## Install

Download the APK from the latest release, open it on the phone and allow the installation.
Then allow notifications and unrestricted battery use, and subscribe to a topic.

Anyone who knows a topic name on ntfy.sh can read it. Pick one that is hard to guess, or use your own server.

## Acknowledging

"Ack" needs a back channel: a second topic you may write to. Set it per topic under "Topics".
On a self-hosted server: `ntfy access <user> <topic>-ack rw`.

## Build

Needs JDK 17 and the Android SDK (platform 36).

    export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS
    ./gradlew :app:assembleDebug

## Release

Versions follow [Semantic Versioning](https://semver.org/); the version of a build comes from the git tag.

1. Describe the changes under `[Unreleased]` in `CHANGELOG.md` and commit.
2. `scripts/release.sh 0.2.0`
3. `git push origin main 0.2.0`

The workflow builds the signed APK and publishes it with the changelog section. It needs the repository
secrets `NTFYRE_KEYSTORE_BASE64` and `NTFYRE_KEYSTORE_PASSWORD`.

A local signed build (`./gradlew :app:assembleRelease`) reads `~/.config/ntfyre/signing.properties`
with `storeFile` and `password`. Keep that key safe: without it, installed apps cannot be updated.

## Credits

Icons: Google Material Symbols (Apache License 2.0). Built with [Claude Code](https://claude.com/claude-code).

## License

[Apache License 2.0](LICENSE)
