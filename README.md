# CRT Camera

An Android camera app for filming CRT TVs and monitors without rolling bars or flicker.

## How it works

A band shows up when the shutter is open for a different length of time than the CRT takes to draw one picture. The app opens the shutter for exactly one refresh, such as 20.000 ms for 50 Hz.

- **Detect** measures the screen's refresh rate in about 11 seconds. It films with a very short shutter and works the rate out from how the bright stripe moves between frames.
- **Hold band still** makes each camera frame last a whole number of refreshes and corrects small drifts, so a leftover band stays where it is parked.
- **Move band** shifts it out of sight. If you keep moving it the same way, the app takes that as a slightly wrong rate and trims it.
- Over 110 presets for consoles, computers and monitors, with search. Your own screens can be saved with their rate, ISO, white balance and look.
- Tap the picture to focus, or focus by hand. White balance can be automatic, locked or set in kelvin.
- Videos have an exact frame rate. Camera frames are repeated or left out where needed, so sound stays in step.
- **Copy report** copies what the phone's camera can do and what it really did in each recording.

## Code

- `sync/`: refresh detection, frame planning, band hold and frame rate conforming. Plain Kotlin, tested against a simulated CRT.
- `video/`: draws camera frames with the look onto the preview, videos and photos. Records sound.
- `ui/`: the screen. `UiApi.kt` is what it shows and what it can ask for.
- `CameraController.kt` runs Camera2, and `MainActivity.kt` connects the parts.

The debug build has a `PreviewActivity` that shows the screen without a camera.

## Build

Needs JDK 17 or later and Android SDK 36.

```
./gradlew testDebugUnitTest assembleDebug
```

`app/debug.keystore` is a throwaway debug key with the standard Android password. It is in the repo so that each build installs over the last one. Don't use it for a store release.
