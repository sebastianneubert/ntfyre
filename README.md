# Ntfyre

[![Version](https://img.shields.io/github/v/release/sebastianneubert/ntfyre?label=version)](https://github.com/sebastianneubert/ntfyre/releases/latest)
[![Tests](https://img.shields.io/github/actions/workflow/status/sebastianneubert/ntfyre/ci.yaml?branch=main&label=tests)](https://github.com/sebastianneubert/ntfyre/actions/workflows/ci.yaml)
[![Emulator tests](https://img.shields.io/github/actions/workflow/status/sebastianneubert/ntfyre/instrumented.yaml?branch=main&event=push&label=emulator%20tests)](https://github.com/sebastianneubert/ntfyre/actions/workflows/instrumented.yaml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

An Android app for [ntfy](https://ntfy.sh) alerts that you have to deal with. Unofficial, not part of the ntfy project.

Website with a live demo: <https://sebastianneubert.github.io/ntfyre/>

<p>
  <img src="docs/screenshots/open.png" width="23%" alt="Open alerts, tinted by priority">
  <img src="docs/screenshots/stats.png" width="23%" alt="Statistics">
  <img src="docs/screenshots/look.png" width="23%" alt="Name, color and icon of a topic">
  <img src="docs/screenshots/quiet.png" width="23%" alt="All quiet">
</p>

## Why

ntfy is great at getting a message from a server to a phone. What I was missing is what comes next.
Is this important? Then someone should take it. If not, it should shut up for a while.

So every alert here stays on the list until you close it. You can mute it for a bit, and it rings
again when the time is up, or when it rises to priority 5. Priority 5 sets off a siren, even in Do Not Disturb, as long as alarms are
allowed there. If a whole stack of messages arrives at once, only the first few make noise.

There is not much to set up. On the first start an assistant leads to a topic and tries it out; add a topic and you are done. Name, color, icon and alarm tone per topic are there if you want them
(thirty colors in six rows of shades, a good number of icons, and eleven tones, all of them made for Ntfyre).
A topic you do not want for a while can be switched off in the list under "Settings", "Topics".

## What you see

- **Priority at a glance.** A card takes the color of its topic, and the higher the priority the stronger it gets: pale at 1,
  a glow at 5. A tag with five dots and the age sits above the title.
- **Markdown.** Headings, bold, italic, code, lists, quotes and links are formatted in the card and on the alarm screen.
  A link shows where it really leads. The notification itself stays plain.
- **Open and Closed.** Swipe between the two lists. When nothing is open you see "All quiet" and a pale line with the numbers.
- **Statistics.** Activity by topic in the colors of the topics, per-topic bars split by priority, and how fast alerts are acknowledged and closed.
- **Calm by default.** While the siren sounds, the app says on every page who it is and why, with a button to stop it; a tap on the ringing card does the same. Either volume key silences it for five minutes, also from outside the app. The connection notification Android requires can be hidden under "General".

## Install

Android 12 or newer. Get the APK from the [latest release](https://github.com/sebastianneubert/ntfyre/releases/latest),
open it on your phone and allow the installation. Allow notifications, and let the app run without
battery restrictions, otherwise Android will put it to sleep and you miss things.

To get updates through the F-Droid app, add this repository under "Settings", "Repositories". It carries
the same APKs as the releases:

```
https://sebastianneubert.github.io/ntfyre/fdroid/repo?fingerprint=D6F8AE94B006D8DD760FB570B76A082ED41ADAC26BA5DCA831C5125C85B9C8CD
```

The setup assistant of the first start does the rest: server, topics with their name, color and icon,
response channel, heartbeat, what Android has to allow, and a test that shows whether the alert arrived.
Every step can be passed over, and it is under "Settings", "Setup assistant" later. On ntfy.sh anybody who
knows the name of a topic can read along, so keep the suggested one or pick one nobody will guess.

## A new phone

Nothing of Ntfyre is backed up, and a transfer from the old phone leaves it out. On `ntfy.sh` the name of a
topic is all it takes to read along, so it should not end up anywhere else. Set the app up again: Android
wants its permissions and battery settings for it anyway, and an alarm is worth trying on a new phone.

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
Open the topic under "Settings", "Topics" and switch on "Response channel". Everyone who uses the same one sees who
has the alert, can take it over, and can see when it is handed back.

It can live on your own server or on ntfy.sh. On ntfy.sh the app makes up a name nobody will guess;
send it to the others with "Share with this topic",
or copy it. On your own server the user needs write access, and the app shows the command
if it is missing:

    ntfy access <user> <topic>-ack rw

Sharing sends a quiet message to the alert topic, so it needs write access there. Ntfyre raises no alert
for it and asks whether to join; only the server of the topic or ntfy.sh is accepted. Whoever can read the
alert topic learns the response channel and could acknowledge alerts falsely, which silences them. ntfy.sh
keeps messages for 12 hours, and a phone only sees invitations sent after it added the topic.

## State of things

The app tells you when it would miss something: no connection for more than five minutes, a refused
login, notifications switched off, alarm volume at zero. It cannot do that when the phone is off or the
app has been force-stopped.

With a response channel it also tests the way there and back: a silent message every hour (24 a day, which
counts towards the limit of ntfy.sh).

To check the whole way from your monitoring to the phone, set "Heartbeat" in the topic and
let the monitoring send one regularly:

    curl -H "Tags: heartbeat" -H "Priority: 1" -d alive ntfy.sh/your-topic

For tools that can only call a webhook, `ntfy.sh/your-topic?tags=heartbeat&priority=1` does the same.
These messages raise no alert. Any other message on the topic counts as a sign of life too. If none arrives for twice the chosen time plus two minutes, the app raises one itself.

If nothing gets through, it raises an alert about that and turns it up every ten minutes: quiet at
first, the siren after fifty. Acknowledge or mute it to make it wait.

For a server of your own that only exists in your home network (not ntfy.sh), switch on "Only reachable at home" under "Home Wi-Fi" in the topic.
Away from that Wi-Fi the app stays calm. Android hands out Wi-Fi names only with the location
permission, set to "precise" and "all the time", and only while location is switched on. The app says so if one of them is missing.
The app uses it for nothing but that name, which it reads once when the phone joins a Wi-Fi (or
every ten minutes while it cannot be read). Without "Only reachable at home" it reads nothing.

This is young. I use it myself, but it has not been through months of reboots, bad networks and
long nights yet. Do not make it the only way you learn that something is on fire.

What changed is in the [changelog](CHANGELOG.md).

## Building it

JDK 17 and the Android SDK (platform 37.1):

    export JAVA_HOME=$(/usr/libexec/java_home -v 17)   # macOS
    ./gradlew :app:assembleDebug

Pull requests that change code run the unit tests and Android lint; the release build happens when a
version is tagged. To run all of it locally:

    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease

In pull requests a new warning of the Kotlin compiler or of lint fails the check. Add
`-PwarningsAsErrors` to the command above to get the same locally.

The tests that need Android run on an emulator at GitHub: on every commit of a pull request with the label
`emulator-tests`, and on `main` when the app has changed.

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

Everything is open source or made for this project:

- Icons: [Google Material Symbols](https://fonts.google.com/icons), Apache License 2.0.
- Libraries: [AndroidX](https://developer.android.com/jetpack/androidx) (Core, Activity), [Jetpack Compose](https://developer.android.com/jetpack/compose) with Material 3, and [Kotlin](https://kotlinlang.org), all Apache License 2.0. For tests, [JUnit 4](https://junit.org/junit4/) (Eclipse Public License 1.0).
- Build: the Android Gradle Plugin and [Gradle](https://gradle.org), Apache License 2.0.
- Text: the system font of the phone. The website loads no fonts and no scripts from anywhere else.
- Sounds: all alarm tones and beeps were created for Ntfyre and are part of its Apache 2.0 license.
- Built with [Claude Code](https://claude.com/claude-code).

[NOTICE](NOTICE) lists the same.

## License

[Apache 2.0](LICENSE)
