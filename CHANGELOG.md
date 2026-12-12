# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- The back channel can be put on the server of the topic or on ntfy.sh, and shows where it is.
- On ntfy.sh it gets a name that cannot be guessed, and only a hash of the alert is sent there.
- Without write access on your own server, the app shows the command that grants it.

## [0.1.0] - 2026-12-12

First release.

### Added

- Subscribe to ntfy topics on ntfy.sh or your own server, with user and password or access token.
- Priority 5 rings with its own siren, also in Do Not Disturb, with a full-screen alarm. A volume or
  power key mutes it for 5 minutes.
- Mute for 5 minutes, 30 minutes, 1 hour, until tomorrow or forever; timed mutes ring again.
- Swipe to acknowledge or close; close all, mute all and acknowledge all.
- Optional back channel to share acknowledgements: take over, release, own name per topic.
- Flood protection that silences repeats and bursts and lists what it silenced.
- Statistics: time without alerts, activity, response times, muted alerts with countdown.
- Color, icon and alarm tone per topic.
- Logins are encrypted with a key from the Android Keystore.
- About screen with version, privacy and license information.
