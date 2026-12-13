# Ntfyre

[![Version](https://img.shields.io/github/v/release/sebastianneubert/ntfyre?label=version)](https://github.com/sebastianneubert/ntfyre/releases/latest)
[![Release](https://img.shields.io/github/actions/workflow/status/sebastianneubert/ntfyre/release.yaml?label=release)](https://github.com/sebastianneubert/ntfyre/actions/workflows/release.yaml)
[![Tests](https://img.shields.io/github/actions/workflow/status/sebastianneubert/ntfyre/ci.yaml?branch=main&label=tests)](https://github.com/sebastianneubert/ntfyre/actions/workflows/ci.yaml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

An Android app for [ntfy](https://ntfy.sh) alerts that you have to deal with. Unofficial, not part of the ntfy project.

Website with a live demo: <https://sebastianneubert.github.io/ntfyre/>

<p>
  <img src="docs/screenshots/open.png" width="32%" alt="Open alerts">
  <img src="docs/screenshots/stats.png" width="32%" alt="Statistics">
  <img src="docs/screenshots/closed.png" width="32%" alt="Closed alerts">
</p>

## Why

ntfy is great at getting a message from a server to a phone. What I was missing is what comes next.
Is this important? Then someone should take it. If not, it should shut up for a while.

So every alert here stays on the list until you close it. You can mute it for a bit, and it rings
again when the time is up. Priority 5 sets off a siren, even in Do Not Disturb. If a whole stack of
messages arrives at once, only the first few make noise.

There is not much to set up. Add a topic and you are done. Color, icon and tone per topic are there if you want them.
A topic you do not want for a while can be switched off in the list under "Settings", "Topics".

## Install

Android 12 or newer. Get the APK from the [latest release](https://github.com/sebastianneubert/ntfyre/releases/latest),
open it on your phone and allow the installation. Allow notifications, and let the app run without
battery restrictions, otherwise Android will put it to sleep and you miss things.

Then add a topic. On ntfy.sh anybody who knows the name can read along, so pick one nobody will guess,
or use your own server.

## Sending something

    curl -H "Title: Disk almost full" -H "Priority: 4" -d "/data at 92 %" ntfy.sh/your-topic

| Priority | What the phone does |
|---|---|
| 5 | siren and full screen until you react |
| 4 | notification with sound |
| 3 | notification |
| 1-2 | nothing to hear |

An alert closes by itself when the sender deletes or clears the message in ntfy, or sends a title starting
with `[RESOLVED]` that otherwise matches the `[FIRING:1]` one, as Grafana does. An emoji in front is fine.
Alerts muted forever stay.

## Working with others

"Ack" tells the others that you are on it. For that the app needs a second topic it can write to.
Open the topic under "Settings", "Topics" and switch on "Back channel". Everyone who uses the same one sees who
has the alert, can take it over, and can see when it is handed back.

It can live on your own server or on ntfy.sh. On ntfy.sh the app makes up a name nobody will guess;
send it to the others with "Share with this topic",
or copy it. On your own server the user needs write access, and the app shows the command
if it is missing:

    ntfy access <user> <topic>-ack rw

Sharing sends a quiet message to the alert topic, so it needs write access there. Ntfyre raises no alert
for it and asks whether to join; only the server of the topic or ntfy.sh is accepted. Whoever can read the
alert topic learns the back channel and could acknowledge alerts falsely, which silences them. ntfy.sh
keeps messages for 12 hours, and a phone only sees invitations sent after it added the topic.

## State of things

The app tells you when it would miss something: no connection for more than five minutes, a refused
login, notifications switched off, alarm volume at zero. It cannot do that when the phone is off or the
app has been force-stopped.

With a back channel it also tests the way there and back: a silent message every hour (24 a day, which
counts towards the limit of ntfy.sh).

To check the whole way from your monitoring to the phone, set "Sign of life" in the topic and
let the monitoring send one regularly:

    curl -H "Tags: heartbeat" -H "Priority: 1" -d alive ntfy.sh/your-topic

For tools that can only call a webhook, `ntfy.sh/your-topic?tags=heartbeat&priority=1` does the same.
These messages raise no alert. If none arrives for twice the chosen time, the app raises one itself.

If nothing gets through, it raises an alert about that and turns it up every ten minutes: quiet at
first, the siren after fifty. Acknowledge or mute it to make it wait.

For a server of your own that only exists in your home network (not ntfy.sh), switch on "Only reachable at home" under "Home Wi-Fi" in the topic.
Away from that Wi-Fi the app stays calm. Android hands out Wi-Fi names only with the location
permission, set to "all the time".

This is young. I use it myself, but it has not been through months of reboots, bad networks and
long nights yet. Do not make it the only way you learn that something is on fire.

What changed is in the [changelog](CHANGELOG.md).

## Building it

JDK 17 and the Android SDK (platform 36):

    export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS
    ./gradlew :app:assembleDebug

Pull requests that change code run the unit tests and Android lint; the release build happens when a
version is tagged. To run all of it locally:

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

`main` only changes through pull requests. For a release, the changes have to be written down under
`[Unreleased]` in `CHANGELOG.md`. Then, on an up to date `main`:

    scripts/release.sh 0.3.0    # opens a pull request with the changelog section
    # merge it
    git pull
    scripts/release.sh 0.3.0    # tags main
    git push origin 0.3.0       # builds and publishes the release

The version comes from the git tag, and only commits on `main` are released. GitHub builds and signs the APK and needs the secrets
`NTFYRE_KEYSTORE_BASE64` and `NTFYRE_KEYSTORE_PASSWORD` for that. Local release builds read `storeFile`
and `password` from `~/.config/ntfyre/signing.properties`. Do not lose the key, or installed apps
cannot be updated.

## Credits

Icons are Google's Material Symbols (Apache 2.0). Built with [Claude Code](https://claude.com/claude-code).

## License

[Apache 2.0](LICENSE)
