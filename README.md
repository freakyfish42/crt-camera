# CRT Camera

An Android camera app for filming CRT TVs and monitors without rolling bars or flicker.

## How it works

A band shows up when the shutter is open for a different length of time than the CRT takes to draw one picture. The app opens the shutter for exactly one refresh, such as 20.000 ms for 50 Hz.

- **Detect** measures the screen's refresh rate in about 11 seconds. It films with a very short shutter and works the rate out from how the bright stripe moves between frames.
- **Hold band still** makes each camera frame last a whole number of refreshes and corrects small drifts, so a leftover band stays where it is parked.
- **Move band** shifts it out of sight. If you keep moving it the same way, the app takes that as a slightly wrong rate and trims it.
- Over 110 presets for consoles, computers and monitors, with search. Your own screens can be saved with their rate, ISO, white balance and look.
- The automatic ISO goes by the picture on the CRT, not the dark room around it, so bright parts keep their color. It holds still while recording.
- **Soft focus against moiré** moves the lens slightly off the sharpest point after a tap, so the color stripes of the CRT blend before the sensor sees them. Scanlines stay visible. On Auto it tries eight amounts and keeps the one with the least moiré.
- Tap the picture to focus, or focus by hand. White balance is fixed at 6500 K to begin with, because a colorful game misleads an automatic one. **Match** sets it from a white or gray spot on the CRT.
- Framing guides for 4:3 and 16:9 screens.
- Photos use the camera's largest size, up to 4K, with the same shutter as videos.
- **True CRT colors** undoes the way the camera mixes the CRT's red, green and blue. **Calibrate** fits it to a screen with full white, red, green and blue pictures.
- Photos and videos are saved in the phone's camera folder, so they show in the main view of the Photos app.
- **File size** can be small, medium or large, and the app shows how much a minute takes.
- Videos have an exact frame rate. Camera frames are repeated or left out where needed, so sound stays in step.
- **Check geometry** reads a crosshatch test pattern on the CRT and says what to change next, one control at a time. It knows the service menu controls of the BeoVision 3-28, Sony BVM-D14H5 and Olympus OEV203, and says when it is good enough or doesn't get better any more. The set has to stand upright, because the phone uses gravity to know how it looks at the screen.
- **Copy report** copies what the phone's camera can do and what it really did in each recording.

## Code

- `sync/`: refresh detection, frame planning, band hold and frame rate conforming. Plain Kotlin, tested against a simulated CRT.
- `video/`: draws camera frames with the look onto the preview, videos and photos. Records sound.
- `geometry/`: finds a test grid, works out its errors and gives advice. Plain Kotlin, tested against drawn grids with known errors.
- `ui/`: the screen. `UiApi.kt` is what it shows and what it can ask for.
- `CameraController.kt` runs Camera2, and `MainActivity.kt` connects the parts.

The debug build has a `PreviewActivity` that shows the screen without a camera.

## Build

Needs JDK 17 or later and Android SDK 36.

```
./gradlew testDebugUnitTest assembleDebug
```

`app/debug.keystore` is a throwaway debug key with the standard Android password. It is in the repo so that each build installs over the last one. Don't use it for a store release.
