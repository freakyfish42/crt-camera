# CRT Camera

An Android camera app for filming CRTs without rolling bars or flicker.

This is step 1, a test app that answers one question: does the phone hold the shutter that a CRT needs, also while it records?

## How it works

A band shows up when the shutter is open for a different length of time than the CRT takes to draw one picture. The app asks for a shutter of exactly one refresh, such as 20.0000 ms for 50 Hz, and shows what the camera reports back for each frame.

- **Off from refresh** should be close to 0%.
- **Match CRT** makes every video frame last a whole number of refreshes, so a leftover band stands still.
- **Copy report** copies the phone's camera limits and the figures from each recording.

Videos have no sound and are saved to `Movies/CRT Camera`.

## Build

Needs JDK 17 or later and Android SDK 36.

```
./gradlew testDebugUnitTest assembleDebug
```

`app/debug.keystore` is a throwaway debug key with the standard Android password. It is in the repo so that each build installs over the last one. Don't use it for a store release.
