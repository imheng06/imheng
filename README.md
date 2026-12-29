# Screen Coach

An Android app in which Claude watches your screen while you play a game or do a task, and gives you short advice in Khmer or English. Works on Android 10 and newer.

It only looks and advises. It never taps or controls the phone.

## Use it

1. Install the APK, open the app and paste your Claude key. This is needed only once; the app tests the key right away.
2. Tap **Start** and allow what Android asks. The app moves out of the way and keeps working in the background.
3. Open your game. Tap the green eye whenever you want help, or let Claude watch by itself every 30 seconds.

**Pause** and **Stop** are on the card that opens with the eye, and Stop is also in the notification.

## Good to know

- **Cost:** Claude is paid per use with your own key. A tap uses the best model, and looking by itself uses the small one, which costs 40 times less. The card shows what you have spent since Start. Looking by itself pauses after about an hour.
- **Privacy:** the whole screen is sent to Claude. Tap **Pause** before opening private things. The key is encrypted on the phone and never leaves it, except to Claude.
- **Speed:** an answer takes a few seconds, so it helps with strategy and mistakes, not split-second reactions.
- **Smoothness:** the screen is copied only at the moment of a look, never in between.
- Apps that block screenshots (banking, some video) appear black and are not sent.
- **Android 15** greys out "Display over other apps" for apps installed from a file. The app explains how to allow it.

## Development

| Command | Does |
|---|---|
| `./gradlew assembleDebug` | builds `app/build/outputs/apk/debug/app-debug.apk` |
| `./gradlew testDebugUnitTest lintDebug` | unit tests and lint |
| `./gradlew connectedDebugAndroidTest` | uses the whole app on a phone or emulator, with a fake Claude |

GitHub Actions runs the tests on every push, with an Android 15 emulator.
