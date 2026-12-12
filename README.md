# Ntfyre

Alerts you can acknowledge. An unofficial [ntfy](https://ntfy.sh) client for Android (prototype).

## Build

Needs JDK 17 and the Android SDK (platform 36).

    JAVA_HOME=$(/usr/libexec/java_home -v 17) ./gradlew :app:assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

## Third-party

Icons: Google Material Symbols (Apache License 2.0).
