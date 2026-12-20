# For coding agents

## Ways of working

- Long builds are for CI: push and let GitHub check. Build here only what CI cannot, such as a demo APK,
  and say so before.
- `main` changes only through pull requests. Merge, tag and release only when asked to.
- A change a user notices gets a line in `CHANGELOG.md` under `[Unreleased]`.
- Fix warnings, or suppress them at the spot with the reason. No new lint baseline.

## What the app stays

- No Google dependencies, and releases can be rebuilt from their source (F-Droid relies on it, see
  `.github/workflows/reproducible.yaml`).
- No backup and no transfer to another device.
- Logins, tokens and texts of messages never go into a log. Real server or topic names do not go into
  issues or pull requests: on `ntfy.sh` the name of a topic is enough to read and write it.

## Trying it on a device

- Use the demo app (`-PidSuffix=.demo`) and leave the real one alone.
- Test messages say that they come from Ntfyre.
- **Nothing that rings or notifies on a real phone without asking first.** People may be asleep, or have
  it on their ears.

## Emulator tests

The tests in `app/src/androidTest` need Android. The workflow `.github/workflows/instrumented.yaml`
runs them.

- **Run them at GitHub only, never on the developer's machine**: no `connectedAndroidTest`, no
  managed-device task, no local emulator. The machine cannot take it.
- **To run them on a pull request, set the label `emulator-tests`.** They then run on every commit of
  it. Set it on a pull request that touches what they cover; leave it off otherwise.
- On `main` they run by themselves when the app or the build changed.
- One emulator, Android 14 (`atd34` in `app/build.gradle`). No matrix of versions for now. Should
  tests start to depend on the version, take the two ends: `minSdk` and the newest.

## Writing one

- Tests that ring, notify or start the service extend `DeviceTest`. It skips them on anything but an
  emulator, so that no real phone makes a noise or loses its data.
- Logic that needs no Android belongs in the unit tests in `app/src/test`, which are much faster.
- Do not let a test pass for the wrong reason: wait for the old state to be gone before waiting for
  the new one, and check that it can fail.
- A test that fails only now and then is a fault to find, not one to run again.

## The workflow

- A run in which no test ran fails. Keep it that way.
- Only actions of GitHub and of Gradle, pinned by commit hash.
- The emulator is cached under a key with a number (`emulator-atd34-1`). Raise it when the device
  changes.

## Before a merge

Every pull request gets a review of its own before it is merged, also a small one. Read the whole diff
closely, as an Android expert, with an eye on:

- **Security:** what leaves the phone or ends up in logs, permissions, exported components, how logins and
  topic names are handled, what a sender of a message could do with it.
- **Performance:** work on the main thread, wake locks, alarms and battery, reads and writes that grow
  with the amount of data.
- **Best practices:** how Android wants it done on every version from `minSdk` to the newest, no
  deprecated calls, lifecycle and threads.

Green checks are not this review. Note its result as a comment on the pull request: what was fixed, what
was left and why, and what was not tried. Changes after the review mean looking again at what changed.
