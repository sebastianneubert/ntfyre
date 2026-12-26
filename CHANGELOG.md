# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.11.1] - 2026-12-26

### Fixed

- A priority 5 alert that was ringing rings again after the phone restarts or the app is updated. Before, it stayed open without a sound. What was silenced, muted, acknowledged or closed stays quiet; the app first asks the servers, for up to 25 seconds, whether somebody has dealt with it meanwhile.
- "Only reachable at home" no longer fails without a word. The app says what is missing: location is switched off on the device, only the approximate location is allowed, or the Wi-Fi has no name yet. A button leads to the right setting, and the name is filled in once it can be read.
- Location that is switched on again is noticed at once. Before, the app could take up to ten minutes to read the name of the Wi-Fi.
- Before the app says for the first time that it receives nothing, it tries once more to connect, for half a minute and without a word. A connection that is just coming back no longer raises an alert.
- Turning the volume down silences the siren for five minutes also when the volume is at zero already. Before, only turning it up did.
- While the siren sounds, the app shows on every page which alert it is, where it comes from and why, with a button to stop it. Before, nothing said so if notifications were not allowed.
- The app's own alert rings with the tone "Ntfyre", like a new topic, and no longer with "Siren". If it is about the missing heartbeat of a single topic, it keeps the tone of that topic.
- The setup assistant no longer claims that nothing rings without notifications: the siren does, but nothing shows why.

### Changed

- The logs say why a server could not be connected to, for example ECONNREFUSED (nothing listens there) or ENETUNREACH (no way to it).

## [0.11.0] - 2026-12-25

### Fixed

- A response channel that does not answer no longer delays the alerts of all topics.
- What a server refuses to take for a response channel (no permission, too many messages) is no longer sent again every 30 seconds without end. The pauses grow up to an hour, a new login is tried at once, and the alert says that the server refused. However many messages wait, none about an alert that is still open gets lost.
- Removing a topic removes its alerts and notifications too, and stops its siren. Before, a muted alert of a removed topic could ring again.
- An alert that was released and muted at once no longer ignores that somebody else takes it.
- A muted alert that rises to priority 5 rings, unless it is muted forever. Before, it stayed silent until the mute ended.
- The setup assistant no longer loses the topic: "Next" checks and adds the one in the field, also after you had to sign in.

### Added

- A notice on the home screen when a newer release exists. Off until you switch on "Tell me about new versions" in the settings; it then asks github.com once a day for the latest release and sends nothing else. Close the notice or swipe it away to hide that version.
- "Check for new versions" under "About Ntfyre" asks once, whether the daily check is on or not.

### Changed

- The default server is filled in with ntfy.sh, and the setup assistant says how to go on once the server has answered.
- In the setup assistant, name, color and icon of the topic have a step of their own.
- "About Ntfyre" is laid out anew, in groups like the rest of the settings.

## [0.10.0] - 2026-12-21

### Fixed

- Acknowledge, release and take over follow the stream of the back channel, which all phones read in the same order, and no longer the clocks of the phones. Before, a phone whose clock was a few seconds ahead could make another phone's take over count as older than its release, and the two phones disagreed about who holds the alert.
- Closing an alert now reaches the other phones that share the back channel. Muting stays on the phone where it was done, and a close by the sender still comes by the topic of the alert.
- A phone that learned about a recurring alert later follows the others again. Until that alert has come back once on it, it may ignore their acknowledgements and closes for it, and stays loud rather than being silenced by mistake.

### Added

- Our own F-Droid repository, with the APKs of the releases, at `https://sebastianneubert.github.io/ntfyre/fdroid/repo`.

## [0.9.1] - 2026-12-20

### Changed

- Internal restructuring of the back channel and the handling of alerts; nothing works differently.

## [0.9.0] - 2026-12-20

### Changed

- A transfer to a new phone takes nothing of Ntfyre along, as there is no backup either.
- The APK no longer carries the list of its libraries that only Google could read.

### Fixed

- Away from home, a server that is only reachable there is tried less often, and the log no longer
  fills up with the same failure.
- A volume key that silenced the siren could leave the volume changed.
- On Android 12 the alarms that end a mute and look at the connections were not exact, so both could
  come late.
- The closed alert about receiving nothing said "Topic: removed" although no topic had been removed.

## [0.8.0] - 2026-12-19

### Added

- Logs of what connections and alarms did, to be shared from Maintenance when an alert comes
  without an obvious reason, or to be put into a GitHub issue with servers and topics renamed (#78).

### Fixed

- A connection that was lost while the phone slept could stay down until the screen came on, and
  the app said it received nothing. The alarms that look at the connections now open silent ones
  again and keep the phone awake for that, as does a change of the network (#75).

## [0.7.0] - 2026-12-19

### Added

- A setup assistant for the first start (also in the settings): server with a check, topics with their name, color and icon, your name, response channel, heartbeat, what Android has to allow, and a test that shows whether the alert arrived, the response channel answered and a heartbeat was seen. The page of a topic has the same test.

### Changed

- The app no longer asks for permissions on its own when it starts. The setup assistant asks, with the reason next to each question, and the card above the alerts shows what is missing.
- With "Only reachable at home", the name of the Wi-Fi is read once per connection and not every half minute. Android counts each reading as a location access.

### Fixed

- An alert whose mute ended while the app was not running (an update, a restart, a phone that was off) opens again without a sound, as it is no news; only a mute that ends on time rings. Before, it rang when the app started, at any hour.

## [0.6.0] - 2026-12-17

### Added

- Markdown in messages: headings, bold, italic, strike-through, code, code blocks, lists, quotes,
  rules and web links are formatted in the card of an alert. The notification shows the title only,
  or, without a title, the text without any marks.
- The priority of an alert is visible in its card: a tag with five dots and its name next to the
  age, and a tint and edge in the color of the topic that grow from priority 1 to 5, where the
  card also glows.
- Five more icons for topics (sensor, battery, speed, printer, door) and seven more alarm
  tones (Chime, Pulse, Rising, Digital, Submarine, Radar and a short one composed for Ntfyre).
- Fire orange, the color of the logo, as a row of shades; it is also what new topics start with.
- A switch under "General" to show or hide the notification of the connection. It opens the
  Android settings of that notification and shows its state.
- Swiping between "Open" and "Closed", which follows the finger and moves the dock along. In the
  open list only an empty one swipes, as the cards swipe on their own.

### Changed

- The state of the app (topics, alerts, history, settings) is kept in a small database, one row each, instead of one long text that was written whole on every change. Only the rows that change are written, and a row that cannot be read no longer takes the rest with it. What earlier versions stored is taken over at the first start.
- The time of day in the closed list and the labels of the activity chart follow the date format chosen under "General", not only the full dates: the 12-hour clock and the order of day and month included.
- All texts of the app are in `strings.xml`, with plurals where a number decides the wording, so that the app can be translated. Nothing changes in the English wording.
- New screenshots in the README and on the website, which also credits the open source parts used
  (icons, libraries) and says that the sounds were made for Ntfyre.
- A calmer home screen: a pale green check mark with "All quiet" and how long nothing new came in
  replaces the big number. The statistics shrink to a pale "Notification Stats" line at the bottom.
- The statistics open at full height, from the line as well as from the icon.
- Statistics: the activity chart is stacked by topic in the colors of the topics, the five busiest
  and the rest as "Others"; the bars per topic are stacked by priority in shades of the topic
  color. A second tap on a bar lets go of it.
- Name, color and icon of a topic are one setting, with a preview that looks like a card. The alarm
  tone and your name in the topic moved into the "Channel" group.
- Colors come in six rows of five shades; the icon grid spreads evenly.
- The alarm tones are listed in two columns under "Sounds", the one of the app first, and new topics start
  with it.
- Icons on light topic colors are black, not white.
- Tapping a card while the siren rings for it stops the sound without muting the alert.
- The notification of the connection says that it can be hidden by pressing and holding it.

### Fixed

- A server that redirects to its own address (for example from `/old` to `/topic`) works with a login now. The login still goes to no other server.
- The colors and icons of a topic are named for screen readers (color and shade, and the name of the icon); before, they read only "radio button".
- The test messages of the maintenance page say that they come from Ntfyre, as they go to topics anybody may read.
- A message that cannot be handled is skipped instead of making the connection fetch it again every second.
- A stored state that cannot be read no longer crashes the app at every start: it is kept aside and the app starts anew.
- The question to exempt the app from battery optimization is asked once, not at every start.
- Acknowledgements that arrive for alerts that never come are kept in limited number only.
- A login is never sent along a redirect to another host.
- Nothing is written when a change leaves the state as it was.
- The notification of an alert also finds closed and muted alerts, and marks the alert with a white
  edge that fades out after three seconds.
- Links in Markdown show where they lead, in grey after the text, as anyone can write to a public topic.

## [0.5.0] - 2026-12-17

### Changed

- Tapping the notification of an alert opens the list with that alert in view, opened and
  highlighted, instead of the app as it was left.

## [0.4.0] - 2026-12-13

### Added

- A status table on the heartbeat page of a topic: last and next heartbeat, countdown to the alert,
  interval, last gap, number received and since when the connection is open.
- The last and next heartbeat in the list of topics and on the page of a topic.
- A choice of date formats under "General", with the time zone.

### Changed

- "Sign of life" is now called "Heartbeat", and "Back channel" is now "Response channel".
- Any message of a topic counts as a heartbeat.
- A heartbeat counts as missing after twice its interval plus two minutes.
- The alert about a missing heartbeat is called "Missing heartbeat". It shows the name and color of
  the topic and has a button that leads to it.
- "Fix" on a problem of a single topic opens that topic.
- New topics start with the flame as their icon. The bell of the logo sits higher in the flame and
  is cut out of it in the app icon.

## [0.3.0] - 2026-12-13

### Added

- A switch per topic in the list under "Topics". A topic that is off has no connection, raises
  nothing and is left out of the alerts and statistics. Its alerts are kept and come back without
  sound when it is switched on; what was sent in between is not fetched.

### Fixed

- On Android 12 the siren of a priority 5 alert used a vibration call that only exists from
  Android 13 on.

## [0.2.2] - 2026-12-12

### Added

- A "[RESOLVED]" message from Grafana or Alertmanager closes its alert instead of raising another one.
  Changing numbers in "[FIRING:2]" count as the same alert.

## [0.2.1] - 2026-12-12

### Added

- An alert says so while an acknowledgement or release has not reached the others yet.
- After a reboot or update the open alerts get their notification back, without sound.

### Changed

- The power button mutes the siren only while the alarm screen holds the display on. A screen timing out
  or another app waking it no longer counts as a key press. The volume keys mute at any time.

### Fixed

- With more than 300 alerts in the list, old open ones were dropped. Closed ones go first now.
- After a change of network a topic could still count as connected.
- An acknowledgement that could not be sent waited for the next reconnect. It is tried again every 30
  seconds.
- Editing the name of a back channel while it was being checked enabled the unchecked name.
- The notification about alerts that would be silent did not come back after a reboot.
- A message deleted by its sender now closes its alert also without a sequence id, and no longer
  changes who closed an alert.
- The average time to acknowledge left out alerts that were handed back.
- An alarm whose sound failed set itself up a second time with the next one.

## [0.2.0] - 2026-12-12

### Changed

- The settings fill the screen, with a menu for "Topics", "General" and "Maintenance". Each topic has an
  overview that shows what is set and leads to a page per setting.
- Removing a topic asks first.
- "Only reachable at home" is for your own servers and switched off for ntfy.sh.
- Ten topic colors in the order of the rainbow instead of seven; the teal that looked like the green is
  now cyan. Two new icons: the Ntfyre flame and a message prompt. The message prompt is
  the default for every topic without an icon of its own choosing.

### Added

- "Share with this topic" on the "Back channel" page sends the channel to everyone reading the alerts.
  Ntfyre raises no alert for it and asks whether to join.
- The name made up for a back channel on ntfy.sh ends in 12 random characters instead of a UUID.
- A display name per topic, and server and topic can be changed afterwards. Alerts and history come
  along.
- A default server under "General": topics added by name alone are looked for there.
- Server addresses are checked strictly and written one way, so that ntfy.sh is recognised however it
  is typed.
- The command for write access names no account that a shell could read as more than a name.
- A topic cannot be subscribed or moved onto a back channel.
- "Send test messages" sends three messages of priority 2 to 4 to a topic of your choice.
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
