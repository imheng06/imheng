# Screen Coach

An Android app that watches your screen while you play a game or do a task, and gives you short advice in Khmer or English. Works on Android 10 and newer.

It only looks and advises. It never taps or controls the phone.

## Use it

1. Install the APK and open the app.
2. Paste a key: a free Gemini key (aistudio.google.com) or a paid Claude key (platform.claude.com). It is encrypted on the phone.
3. Write what you are doing, for example "Mobile Legends, I play tank".
4. Tap **Start watching**, allow "display over other apps", then allow sharing the entire screen.
5. Open your game and tap the green eye: **Look now**, **Ask**, **Pause** or **Stop**.

## Good to know

- The whole screen is sent to the AI company you chose. Tap **Pause** before opening private things.
- An answer takes a few seconds, so it helps with strategy and mistakes, not split-second reactions.
- Apps that block screenshots (banking, some video) appear black and are not sent.
- Automatic looking skips unchanged screens and pauses itself after 100 looks.

## Development

| Command | Does |
|---|---|
| `./gradlew assembleDebug` | builds `app/build/outputs/apk/debug/app-debug.apk` |
| `./gradlew testDebugUnitTest lintDebug` | unit tests and lint |
| `./gradlew connectedDebugAndroidTest` | drives the whole app on a phone or emulator, with a fake AI |

GitHub Actions runs all of these on every push, with emulators for Android 11, 14 and 15.
