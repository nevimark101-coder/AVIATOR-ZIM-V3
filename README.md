# AVIATOR ZIM V3

A permission-based Android screen-text monitor prototype for the Tecno Spark 40 / Android 15.

## Features
- Uses Android's official screen-sharing permission prompt.
- Shows a persistent foreground-service notification while capture is active.
- Runs on-device ML Kit text recognition; no screenshots are uploaded to a server.
- Looks for visible multiplier strings such as 1.45x and stores up to 200 observations locally.

## Install
1. Open the repository's Actions tab.
2. Open the latest Build Android APK run.
3. When the run succeeds, download the artifact named aviator-zim-v3-debug-apk.
4. Extract the ZIP and install app-debug.apk on the Tecno Spark 40. If Android asks, allow installation from that browser/file manager.
5. Open AVIATOR ZIM V3, tap START SCREEN MONITORING, and approve Android's screen-sharing prompt.

## Use
Keep the Aviator screen visible while monitoring. Return to the app and tap REFRESH HISTORY to see captured values. Tap STOP MONITORING to stop screen sharing. Android may stop capture when the app/game uses protected content or when the system ends the projection.

## Important limitations
- This app does not bypass Winbucks, Android security, or protected-screen restrictions.
- OCR can miss, misread, or duplicate values depending on screen layout and image quality. Check observations against the actual game history.
- Historical multipliers describe what has already happened. They cannot reliably predict or guarantee the next crash point.
- This is an early prototype, not yet device-tested on your phone. The APK must pass the GitHub Actions build before it is installable.
