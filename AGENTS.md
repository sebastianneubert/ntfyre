# For coding agents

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
