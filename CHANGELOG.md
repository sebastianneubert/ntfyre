# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Changed

- The settings of a topic are split into "Look", "Alerts" and "Names"; the choice is remembered per topic.
- The topics overview has the sections "Channels", "Names" and "Maintenance".

### Added

- "Reset stats" empties the history and starts the response times again.
- "Clean closed messages" deletes the closed alerts, without them coming back on the next reconnect.
  Alerts muted forever stay.
- Ntfyre says when alerts would not get through: connection lost or refused, notifications off, alarm
  volume at zero and the like. A card with a fix button, a dot in the header and a notification.
- While nothing is received, Ntfyre raises an alert of its own that goes up one priority every
  10 minutes, up to the siren after 50. Ack or mute stops it, close starts the count again.
- "Only reachable at home" per server: away from that Wi-Fi a missing connection raises no alarm.
- Back channels are tested with a silent message every hour, or with "Test now". If it does not come
  back after two tries, Ntfyre says so.
- Optional heartbeat per topic: expect a sign of life from your monitoring and raise the alarm when it
  stays away. This checks the whole way from the sender to the phone.
- A watchdog checks every 15 minutes and restarts the service if it has died.
- A new network reconnects at once.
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
